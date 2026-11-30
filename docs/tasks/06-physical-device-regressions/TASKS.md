# Folder 06 — Physical-Device Regression Fixes (`release/v2.0.0-core`)

**Base revision:** `fbdbb30` (the inspected head; includes the prior folders and the macros fix).
**Status legend:** `[ ]` pending · `[x]` implemented (exact `file:line` proof below) · `[NOT DONE]` blocked (blocker stated).
**Verification rule:** source-fixed, CI-verified and physical-device-verified are separate. Nothing below claims a device result: no APK was installed in this session.

---

## REG-00 — Preserve the already-fixed silent Send defect

- **Status:** `[x]`
- **Finding:** the corrected regex is present and untouched. `character/Macros.kt:26` uses
  `Regex("\\{\\{\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*\\}\\}", IGNORE_CASE)`, so `}}` reaches the
  regex engine as a literal brace pair instead of a quantifier. No macro, prompt-assembly,
  transaction, streaming or fallback code was changed to "fix" this again.
- **Proof:** `android-app/app/src/main/java/com/littlebit/chat/character/Macros.kt:26`;
  existing coverage in `android-app/app/src/test/java/com/littlebit/chat/MacrosTest.kt`.
- **Verification:** source — read and diffed (`git show fbdbb30`). CI — not run in this session.
  Physical device — pending the owner's retest; three-turn Send was already confirmed by the owner
  in the previous session.

## REG-01 — 25–28 s chat transaction completion delay

- **Status:** `[x]` (source) — device measurement pending
- **Root cause (source-proven ordering, device timing still required):**
  `settings.saveKvCache` defaults to `true` (`data/SettingsStore.kt:184`). The old
  `generateReply` called `saveKvCacheAfterTurn()` *inline* before returning
  (`ChatViewModel.kt`, old G-return path). That function runs `llama_state_save_file` for the
  whole context plus `assembleForTurn`, `store.allMessages`, `KvCacheStore.commit/prune`, all
  while `engineMutex` and the transaction were still held. The old `GENERATION_RETURNED` was
  logged *after* that work, which is why it looked like the JNI call took 25 s. The native
  status in the device log was `0` (natural completion), not `1` (stopped).
- **Fix:**
  - Native return is now measured separately: `NATIVE_GENERATE_ENTER` at
    `ChatViewModel.kt:3272`, `NATIVE_RETURNED` with the real JNI duration at `:3335`.
  - `DRAFT_FLUSH_JOINED` (`:3352`), `MESSAGE_COMMITTED` (`:3444`), `STORE_SYNCED`
    (`:3448`) and `GENERATION_RETURNED` (`:3457`) expose each post-generation stage.
  - `TURN_COMPLETED` is emitted from `endTurn()` with the whole accepted-turn duration
    (`ChatViewModel.kt:2917`), so READY is distinguishable from native completion.
  - The KV sidecar moved off the reply path: `scheduleKvCacheSave` (`:4272`) waits
    `KV_SAVE_IDLE_DELAY_MS` (1.5 s), cancels on a new Send (`:2102`, `:4312`), and re-checks
    the coordinator under `engineMutex` before writing. It claims `EngineOwner.KV_SAVE`
    (`:2007`) so it can never race an active native owner. Saves are keyed by the turn's
    `sessionId`, not whichever chat is on screen later (`:4224`).
  - Lifecycle now has an explicit `FINALIZING` stage (`ui/SendTransaction.kt:24`) between
    native return and the terminal outcome.
- **Remaining honest limit:** if a user sends *while* the native write is already running, that
  Send waits on `engineMutex` like any other native owner. The composer is already READY and
  the wait is labelled `WAITING_FOR_ENGINE`; it is not a frozen "Sending…" bubble. Actual
  stage durations must be read from the new events on the Realme.
- **Proof:** `ChatViewModel.kt:2102`, `:2339`, `:2917`, `:3272`, `:3335`, `:3444`, `:3448`,
  `:3454`, `:3457`, `:4224`, `:4272`, `:4312`; `SettingsStore.kt:184`;
  `SendTransaction.kt:23`.
- **Verification:** source — read and diffed. CI — not run. Physical — pending instrumented
  APK.

## REG-02 — Stop and operation ownership during real generation

- **Status:** `[x]` (source) — device measurement pending
- **Confirmed by source + the device log:** native `nativeGenerate` returns `1` only when
  `e->stop` was observed; the device reported `status=0`. `STOP_REQUESTED` was therefore
  arriving after the native call had already returned, during the old inline KV save. Stop was
  never a slow kernel cancellation in that recording.
- **Fix:**
  - Stop is correlated with its transaction, stage and native state:
    `STOP_REQUESTED tx=… stage=… owner=… native=…` (`ChatViewModel.kt:2363`).
  - A Stop after native return is recorded as `STOP_AFTER_NATIVE` (`:2372`, `:3342`) instead of
    being reported as a cancellation.
  - A real native stop is acknowledged as `STOP_ACKNOWLEDGED` (`:3342`).
  - Stop is still called directly on the UI/notification thread and never queued on the
    inference dispatcher; it still only targets `CHAT`/`NONE` (`:2357`).
  - `FINALIZING` is exempt from the double-tap guard (`:2347`) so an intentional Stop during
    finalization is not swallowed.
  - Prefill cancellation was verified in native source: the loop condition itself checks
    `!e->stop.load()` (`llama_jni.cpp:1479`), so Stop is observed at chunk granularity during
    prefill, not only during sampling.
- **Proof:** `ChatViewModel.kt:2339–2374`, `:3342`; `llama_jni.cpp:1479`, `:1594`.
- **Verification:** source. CI — not run. Physical — pending; needs a long-response Stop at
  prefill, streaming and finalization, plus one from the notification.

## REG-03 — Functional chat state and duplicate output

- **Status:** `[x]` (source) — visual check pending
- **Fix:**
  - `pendingSendMessageId` is cleared on the first visible assistant token
    (`ChatViewModel.kt:3238`), not only in terminal cleanup (`:2269`). The accepted user bubble
    keeps its message; only the "Sending…" label ends.
  - `Telemetry` no longer prints the HUD line's TTFT and t/s on top of the caption that already
    contains them. It renders only resident memory through `ReplyTiming.residentText()`
    (`engine/ReplyTiming.kt:41`, `ui/ChatScreen.kt:1651`). The caption, tappable details sheet
    and Minimal/Detailed/Off settings are unchanged.
  - The Send/Stop control still reads the existing `isGenerating`; the new stage only labels
    diagnostics, so no button behaviour was redesigned.
- **Proof:** `ChatViewModel.kt:2269`, `:3238`; `ReplyTiming.kt:41`; `ChatScreen.kt:1648–1660`.
- **Verification:** source. CI — not run. Physical — screenshot comparison pending.

## REG-04 — Prompt Lab error isolation, fair A/B runs and cancellation

- **Status:** `[x]` (source) — device check pending
- **Fix:**
  - The lab has its own `labError` / `labStage` (`ChatViewModel.kt:2656`, `:2660`). Refusals and
    failures no longer touch `chatError`; a valid run clears the stale refusal (`:2703`).
  - Refusals name the owner that is actually blocking: generating, summarizing, benchmarking,
    studio, loading, RAM dialog (`:2690`).
  - `labRunning` is part of `busy` and `busyForLlmLoad` (`:446`, `:835`, `:518`) and is a
    `SendGuard` gate (`ui/SendGuard.kt:34`, `:95`), so chat, benchmark, summaries and model
    loads cannot overlap the lab.
  - Cancel targets the lab's own claim only (`:2803`), does not drop ownership, and clears
    `labRunning` only in the run's `finally` after `engine.generate` returns (`:2777–2779`).
  - Both sides run the same formatted prompt with `engine.reset()` before each
    (`:2729`), so A/B is not biased by the other side's KV cache. The chat's cache is
    invalidated before and after the lab (`:2719`, `:2757`).
  - `LAB_RUN_STARTED` / `LAB_RUN_FINISHED` / `LAB_CANCEL_REQUESTED` / `LAB_FAILED` events make
    the stages visible without user content.
- **Proof:** `ChatViewModel.kt:446`, `:518`, `:835`, `:2656`, `:2690`, `:2729`, `:2777`,
  `:2803`; `SendGuard.kt:34`, `:95`; `PromptInspectorScreen.kt:313`, `:331`, `:345`.
- **Verification:** source. CI — not run. Physical — pending: run A/B, Cancel mid-B, then Send
  immediately.

## REG-05 — Image Studio native generation, backend selection and progress

- **Status:** `[NOT DONE]` (full acceptance) — partial source fixes landed
- **Implemented:**
  - Progress now uses the native callback's denominator, not our estimate:
    `studio/ImageProgress.kt:114` and the tracker fraction at `:270`. The reported device case
    (2 requested steps at 0.75 strength → estimate 1, native total 2) now renders `Step 1 / 2`
    instead of `Step 1 / 1`.
  - Native step `0` is no longer logged as a completed sampler step, and the authoritative
    denominator is recorded: `ChatViewModel.kt:676`.
  - Image failures log a content-free `type at file:line` instead of the native error string
    (`ChatViewModel.kt:779`).
  - Existing Mali CPU preference (`image-runtime/src/main/cpp/sd_jni.cpp:466–484`) is
    unchanged. No Vulkan toggle was added: there is no verified safe GPU path on this Mali
    driver, and a native driver crash cannot be caught in Kotlin.
- **Blocker:** the acceptance criteria require a completed image on the Realme, measured
  cold/warm phase durations, and a verified Vulkan/CPU backend decision. This session has no
  physical device and no local Android toolchain; compiling or claiming device timing would be
  fabrication. `sd_jni.cpp` backend labels the *attempt* (CPU/GPU) before `new_sd_ctx`; the
  upstream pinned API available here does not expose a post-init resolved backend, so a
  truthful "driver actually chose X" readout cannot be added without reading the submodule
  (not checked out here).
- **Remaining action for the owner/next pass:** install the instrumented APK, run SD1.5
  text-to-image (512x512, 8 steps, no TAESD) and record `MODEL_LOAD_STARTED`,
  `SAMPLING_STARTED`, `STEP_COMPLETED step=n/total requested=m`, `VAE_DECODE_STARTED`,
  `COMPLETED`, `SELECTED_BACKEND`; then img2img and a real inpainting checkpoint + mask;
  then Cancel mid-sampling and a subsequent successful render.
- **Proof:** `studio/ImageProgress.kt:114`, `:270`; `ChatViewModel.kt:676`, `:779`;
  `sd_jni.cpp:466–484`; test `ImageProgressTest.kt:91`.

## REG-06 — Accurate, privacy-safe diagnostics

- **Status:** `[x]` (source)
- **Fix:**
  - `Diagnostics.describeFailure` (`data/Diagnostics.kt:93`) records throwable types plus the
    first `com.littlebit.chat` frame (`file:line`). It never records messages, prompts, replies,
    photos, masks, absolute paths or keys.
  - `EngineInitState` now separates a real loader failure (`UnsatisfiedLinkError`, keeps the
    `dlopen` text) from a Kotlin/init failure (`ExceptionInInitializerError`,
    `NoClassDefFoundError` → `the native bridge failed to initialize.`) instead of blaming a
    missing `.so` for every `LinkageError`
    (`engine/EngineInitState.kt:33`, `:70–78`).
  - JNI return and application completion are separate events (`NATIVE_RETURNED` vs
    `MESSAGE_COMMITTED` / `STORE_SYNCED` / `TURN_COMPLETED`), with terminal and cancellation
    outcomes (`STOP_ACKNOWLEDGED`, `STOP_AFTER_NATIVE`, `COMPLETED`, `CANCELLED`, `FAILED`).
  - Native, send, lab and image failure paths now use the content-free descriptor
    (`ChatViewModel.kt:3344`, `:779`, `:2787`).
  - Existing bounded file, rotation, export and clear controls are untouched.
  - Build identity already comes from `BuildConfig.VERSION_NAME/VERSION_CODE`; no commit SHA is
    exposed by existing build metadata and no workflow/Gradle change was made to invent one.
- **Proof:** `Diagnostics.kt:93`; `EngineInitState.kt:33`, `:70–78`;
  `ChatViewModel.kt:3335`, `:3322`, `:2917`, `:779`; tests `DiagnosticsTest.kt:70`,
  `EngineInitStateTest.kt`.
- **Verification:** source. CI — not run. Physical — pending a diagnostics export from a fresh
  report.

---

## Final ledger

| Task | Status | Proof | Automated verification | Physical-device verification |
|---|---|---|---|---|
| REG-00 | `[x]` | `Macros.kt:26` | not run | owner retest |
| REG-01 | `[x]` source | `ChatViewModel.kt:3272`, `:3335`, `:3443–3454`, `:4272` | not run | pending instrumented APK |
| REG-02 | `[x]` source | `ChatViewModel.kt:2339–2374`, `:3342`; `llama_jni.cpp:1479` | not run | pending |
| REG-03 | `[x]` source | `ChatViewModel.kt:2269`, `:3238`; `ReplyTiming.kt:41`; `ChatScreen.kt:1651` | not run | pending |
| REG-04 | `[x]` source | `ChatViewModel.kt:2656`, `:2729`, `:2787`, `:2803`; `SendGuard.kt:34` | not run | pending |
| REG-05 | `[NOT DONE]` | `ImageProgress.kt:114`; `ChatViewModel.kt:676` | not run | blocked: no device/toolchain |
| REG-06 | `[x]` source | `Diagnostics.kt:93`; `EngineInitState.kt:74–78` | not run | pending |

**Confirmed root causes:** REG-00 regex; REG-01/02 inline, default-on KV serialization inside
the transaction (ordering proven in source; duration still to be measured); REG-03 stale
`pendingSendMessageId` + duplicate TTFT/rate rows; REG-04 global error channel + immediate
ownership release; REG-05 estimate-first denominator + step-0 "completed" event; REG-06
message-bearing failure logs + LinkageError misclassification.

**Unresolved hypotheses:** the exact split of the 25 s between `llama_state_save_file`,
`store.replaceMessages` and `persistDraft` join is not measured. The new events
(`DRAFT_FLUSH_JOINED`, `MESSAGE_COMMITTED`, `STORE_SYNCED`, `KV_SAVE_STARTED/DONE`) answer it
on the next device run.

**Release decision:** NO MERGE / NO RELEASE until the owner confirms chat completion, Stop,
Prompt Lab and image generation on the Realme.
