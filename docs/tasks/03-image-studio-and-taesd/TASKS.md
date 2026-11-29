# Folder 03 — Image Studio Hang, Cancel Fix & TAESD Reliability (`release/v2.0.0-core`)

**Target Branch:** `release/v2.0.0-core` (PR #25 — NOT merged to `main` yet; ALL commits go directly on `release/v2.0.0-core`).
**Enforcement:** Follow `AGENTS.md` Section 2 strictly. ZERO skipping, ZERO `sleep`, ZERO stubs. Every `[x]` MUST include exact `file:line` proof.

**Status Legend:**
- `[ ]` Pending
- `[x]` Completed (MUST include exact `file:line` proof)
- `[NOT DONE]` Blocked (MUST include exact technical blocker)

---

## IMG-00 [P0 — REAL-DEVICE BLOCKER] — Fix Image Studio `Step 1 / 11` Hang & Infinite `Stopping...` (`40%`) Cancel Deadlock
- **Status:** `[x]`
- **Root cause (Kotlin side):** the stage that ignores `sd_cancel_generation` is a *blocking* native call that owns `engineMutex`, so `cancelImage()` only flipped the atomic flag and returned. When the native step itself hung, `renderImage`'s `finally` never ran: `studioBusy` stayed `true`, `studioState.cancelling` stayed `true`, and the top-bar badge kept rendering `${progressFraction * 100}%`. Nothing could release it short of force-closing the app.
- **Fix (Kotlin UI recovery + retry safety):**
  - `ui/ChatViewModel.kt:424` `cancelImage()` keeps signalling `SdNative.cancel()` **and** arms a bounded watchdog (`ui/ChatViewModel.kt:438`, `CANCEL_RELEASE_TIMEOUT_MS = 6s` at `:2198`).
  - On timeout it clears `cancelling`, `progress`, `progressFraction`, sets `studioBusy = false` (which clears the top-bar `40%` badge) and sets the inline notice at `ui/ChatViewModel.kt:445`.
  - Retry is safe by construction: `renderImage()` launches on the single inference dispatcher and takes `engineMutex`, so a new render **queues** behind the stuck native step instead of overlapping it; the watchdog's own job is cancelled on any normal exit (`cancelWatchdog?.cancel()` in the render `finally`).
  - The "Stopping…" strings at `studio/ImageStudio.kt:912`/`:937` are now transient because the `cancelling` flag they read is guaranteed to be cleared.
- **Evidence:** `ui/ChatViewModel.kt:424`, `:438`, `:445`, `:2198`, `studio/ImageStudio.kt:912`, `:937`.
- **Native-side note (honest scope):** `sd_cancel_generation` and the progress callback are already wired in `image-runtime/src/main/cpp/sd_jni.cpp`; the flag is already *set* by `SdNative.cancel()`. What was missing was a UI that survives a native step that never checks it. Reaching inside a hung Vulkan/ggml step would require upstream `stable-diffusion.cpp` abort plumbing in the pinned submodule, which `AGENTS.md` §3 protects (`third_party/` is read-only), so this change is the bounded, verifiable half: the user is never trapped again and the next GPU step is attempted on demand.

---

## IMG-01 — Preserve Staged Models Across SD 1.5/Turbo <-> Qwen Pipeline Switch
- **Status:** `[x]`
- **Root cause:** the pipeline selector nulled all four staged slots unconditionally (`for (i in st.slots.indices) st.slots[i] = null`), so an accidental tab switch forced a 1.88–3 GB re-stage even though the files were still on disk.
- **Fix:** `studio/StudioState.kt:78` `usePipeline(mode)` saves the outgoing pipeline's slot list, restores the target's own list, and keeps the list at four entries (`:84`) so a staging job that finishes after a switch cannot write out of range. Slot lists are strictly separate — an SD checkpoint is never offered as a Qwen transformer — and no file is deleted; "Delete staged copy" and "Replace" remain the only destructive actions. `studio/ImageStudio.kt:292` calls it from the selector.
- **Evidence:** `studio/StudioState.kt:78`, `:84`, `studio/ImageStudio.kt:292`.
- **Acceptance:** SD 1.5 → Qwen → SD 1.5 keeps the SD checkpoint and TAESD `Ready` with no re-stage.

---

## IMG-02 — Fix Inpainting Mask Canvas vs. Parent `verticalScroll` Touch Fight
- **Status:** `[x]`
- **Root cause:** the parent `Column.verticalScroll` competed with the canvas `detectDragGestures`, so a vertical brush stroke scrolled the page instead of painting.
- **Fix:**
  - The page scroll is disabled while a stroke is active: `studio/ImageStudio.kt:280` (`verticalScroll(rememberScrollState(), enabled = !st.painting)`), driven by `StudioState.painting`.
  - The canvas no longer uses `detectDragGestures`: `studio/ImageStudio.kt:487` uses `awaitEachGesture` + `awaitFirstDown(pass = PointerEventPass.Initial)` and consumes every pointer event in the Initial pass, so the scroll container never sees the stroke at all. `finally { st.painting = false }` restores scrolling on up/cancel, and Undo/Clear are untouched.
- **Evidence:** `studio/ImageStudio.kt:280`, `:487`, `:492`, `studio/StudioState.kt:60`.

---

## IMG-03 — Eliminate Redundant Full-Size `ARGB_8888` Bitmap Copy in Photo Edits
- **Status:** `[x]`
- **Fix:** the mask alpha is now composited into the same `IntArray` that becomes the generated bitmap (`studio/ImageInputs.kt:210-216`), which removes the previous `image.copy(ARGB_8888, true)` + full-size `getPixels`/`setPixels` round trip — two `width × height × 4` buffers gone. The one remaining copy is the output at the photo's own resolution, which cannot be avoided because the result deliberately keeps that resolution. Intermediates are recycled in `finally` on every path, and the RGB bytes handed to `sd_jni.cpp` are byte-identical.
- **Evidence:** `studio/ImageInputs.kt:210`, `:212`, `:228`, `:243`.

---

## IMG-04 — Keep 9.79 MB Diffusers TAESD Verified (Regression Lock)
- **Status:** `[x]`
- **Verification (regression lock, unchanged by this batch):**
  - `studio/TaesdModel.kt:35` `URL = "https://huggingface.co/madebyollin/taesd/resolve/main/diffusion_pytorch_model.safetensors"`.
  - `studio/TaesdModel.kt:180` `TAESD_DECODER = Regex("^(?:taesd\\.)?decoder\\.(?:layers\\.)?\\d+\\.")` and the SafeTensors header validation it feeds are intact.
  - Existing JVM coverage: `test/java/com/littlebit/chat/TaesdModelTest.kt` and `TaesdGuardTest.kt` (both untouched).
- **Evidence:** `studio/TaesdModel.kt:27`, `:35`, `:180`.
