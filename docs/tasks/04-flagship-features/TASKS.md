# Folder 04 — Missing v2.0.0 Flagship Capabilities (`release/v2.0.0-core`)

**Target Branch:** `release/v2.0.0-core` (PR #25 — NOT merged to `main` yet; ALL commits go directly on `release/v2.0.0-core`).
**Enforcement:** Follow `AGENTS.md` Section 2 strictly. ZERO skipping, ZERO `sleep`, ZERO fake `"Coming Soon"` stubs. If any task is genuinely blocked by a hard repository rule (zero new Gradle deps / pinned `third_party/`), mark it `[NOT DONE]` with exact technical evidence.

**Status Legend:**
- `[ ]` Pending
- `[x]` Completed (MUST include exact `file:line` proof)
- `[NOT DONE]` Blocked (MUST include exact technical blocker)

---

## FEAT-01 — On-Device Voice Input (Offline Android `SpeechRecognizer`)
- **Status:** `[x]`
- **Priority:** `P1 — High`
- **Implementation:**
  1. `android.permission.RECORD_AUDIO` added at `app/src/main/AndroidManifest.xml:19`, requested at runtime **only** on the first mic tap (`ui/ChatScreen.kt:1134`, launched at `:1350`). No network permission is added; `app/src/offline/AndroidManifest.xml` still declares none and `:app:verifyOfflineReleaseManifest` keeps it that way.
  2. New `engine/OfflineAsrController.kt` (`class:33`) — prefers `SpeechRecognizer.createOnDeviceSpeechRecognizer()` on API 31+ (`:118`), falls back to the device recogniser with `RecognizerIntent.EXTRA_PREFER_OFFLINE = true` on every path (`:89`), and classifies errors into an actionable `NO_OFFLINE_PACK` message (`:233`). `stop()` (`:61`) delivers the final transcript; `cancel()` abandons it.
  3. Mic button in the composer: `ui/ChatScreen.kt:1320` (`TextField` trailing slot, `48.dp` target, pulse ring while listening), partial transcript placeholder (`:1304-1305`), and a unified notice row that names a missing offline speech pack.
  4. `ui/ChatViewModel.kt:283` exposes the controller, `:290`/`:294` the `dictating`/`dictationNotice` state, `:302` `startDictation()`, `:314` `appendDictation()` (typed text is never lost — the transcript is appended, not substituted). `ui/PermissionLabels.kt` labels the microphone for the permission rationale.
  5. Special-use query for `android.speech.RecognitionService` at `AndroidManifest.xml:28` so speech packs resolve on Android 11+.
- **Acceptance:** Offline dictation works with zero new Gradle deps and zero network permissions in the `offline` flavor; a missing pack shows "Install a speech pack…" instead of failing silently.
- **Proof (`file:line`):** `AndroidManifest.xml:19`, `:28`, `engine/OfflineAsrController.kt:33`, `:58`, `:61`, `:89`, `:118`, `:233`, `ui/ChatScreen.kt:1134`, `:1304`, `:1320`, `:1350`, `ui/ChatViewModel.kt:283`, `:302`, `:314`.

---

## FEAT-02 — Offline TTS Resilience & Actionable Missing-Voice Flow
- **Status:** `[x]`
- **Priority:** `P1 — High`
- **Implementation:**
  1. `engine/OfflineTtsController.kt:42` `needsInstall: StateFlow<Boolean>` is set on `NO_VOICE` / engine init failure / a failed speak (`:57`, `:101`, `:109`, `:150`), so "no offline voice" is no longer a silent no-op.
  2. Inline notice with a one-tap **Install voice** button at `ui/ChatScreen.kt:1218`, launching `TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA` (`:1224`) with a `com.android.settings.TTS_SETTINGS` fallback when no handler exists.
  3. TTS is stopped on backgrounding, on chat exit and on every new send: `ui/ChatViewModel.kt:697`, `:1121`, `:1729`, `:3262`.
- **Acceptance:** Zero silent TTS failures; a missing voice pack always offers an actionable one-tap fix.
- **Proof (`file:line`):** `engine/OfflineTtsController.kt:42`, `:57`, `:101`, `:109`, `:150`, `ui/ChatScreen.kt:1218`, `:1224`, `ui/ChatViewModel.kt:697`, `:1729`.

---

## FEAT-03 — Prompt Lab (Interactive A/B Prompt & Sampler Comparison)
- **Status:** `[x]`
- **Priority:** `P2 — Medium`
- **Implementation:**
  1. `ui/PromptInspectorScreen.kt:129` adds the **Inspector / Prompt Lab** switch; the read-only inspector is untouched and the lab is a separate branch (`:144`).
  2. `ui/PromptInspectorScreen.kt:276` `PromptLabPanel` — prompt field, `LabPresetRow` A/B selectors (`:305-306`, `:346`), Run and Cancel.
  3. `ui/ChatViewModel.kt:2065` `runPromptLab(prompt, presetA, presetB)` runs both presets **sequentially** on the inference thread under `engineMutex`, capped at `LAB_MAX_TOKENS = 160` (`:2186`, used at `:2099`), and never touches `messages`/`store` — the active chat history is not mutated. `LabRun` (`:2039`) carries output, TTFT, decode `t/s` and token count from `GenerateResult`.
  4. `ui/PromptInspectorScreen.kt:338-339` renders A/B side by side; `ui/ChatViewModel.kt:2142` `cancelPromptLab()` stops the native call and marks the run cancelled.
- **Acceptance:** Local A/B prompt/sampler testing works without mutating active chat history; Cancel always returns the UI.
- **Proof (`file:line`):** `ui/PromptInspectorScreen.kt:129`, `:144`, `:276`, `:305`, `:338`, `:372`, `ui/ChatViewModel.kt:2039`, `:2065`, `:2142`, `:2186`.

---

## FEAT-04 — Resumable In-App Hugging Face Downloads (`standard` Flavor ONLY)
- **Status:** `[x]`
- **Priority:** `P1 — High`
- **Implementation:**
  1. New `app/src/standard/java/com/littlebit/chat/data/ResumableModelDownloader.kt` — `class:16`, `download():64`, `pause():88`, `resume():94`, `cancel():108`, `Range: bytes=<n>-` request header at `:221`, `.part` file kept across pauses, `200`-instead-of-`206` truncation handled at `:147`. Progress/speed/state are exposed as `StateFlow` and `java.net.HttpURLConnection` is the only transport (no new Gradle deps).
  2. New `app/src/offline/java/com/littlebit/chat/data/ResumableModelDownloader.kt` — identical signature (`download():39`, `pause():43`, `resume():45`, `cancel():51`, same `State`/`Progress` types) that performs **zero** network I/O and reports `State.FAILED` with an explanation; the source set contains no `java.net.*` or OkHttp import at all (only the KDoc sentence at `:11` mentions it).
  3. `ui/ChatViewModel.kt:257`/`:260`/`:266`/`:269` own the single downloader instance, expose `modelDownload` and `startModelDownload(entry)`, and shut it down in `onCleared()`.
  4. `ui/ModelHubScreen.kt:519`/`:551` uses in-app download only when `BuildConfig.WEB_SEARCH` (i.e. `standard`); the `offline` flavor keeps `openInChrome(entry.url)`. `DownloadRow` (`:821`) renders bytes, speed, Pause/Resume/Cancel (`:794`).
- **Acceptance:** `standard` downloads and resumes GGUF/TAESD in-app; `offline` has zero network permissions and zero network imports.
- **Proof (`file:line`):** `standard/.../ResumableModelDownloader.kt:16`, `:64`, `:88`, `:94`, `:108`, `:221`, `offline/.../ResumableModelDownloader.kt:16`, `:39`, `ui/ChatViewModel.kt:266`, `:269`, `ui/ModelHubScreen.kt:519`, `:821`.

---

## FEAT-05 — Vision `mmproj` Attachment Support in Chat (Audit & Scoped Implementation)
- **Status:** `[x]`
- **Priority:** `P2 — Medium`
- **Audit (requirement 1):** `tools/mtmd` **does exist** at the pinned `third_party/llama.cpp` commit `6aee508`, and the submodule's own CMake supports it standalone:

  ```cmake
  option(LLAMA_BUILD_MTMD "llama: build tools/mtmd library standalone" OFF)
  if (LLAMA_BUILD_MTMD AND NOT (LLAMA_BUILD_COMMON AND LLAMA_BUILD_TOOLS))
      add_subdirectory(tools/mtmd)
  endif()
  ```

  Its `vendor/CMakeLists.txt` even says `# mtmd needs these even when common is not built`, so vision does **not** drag in `llama-common`, curl, the server or any example. `third_party/` was read only; the submodule stays at `6aee508` with no edits.
- **Implementation (requirement 2 — real, not a stub):**
  1. **Build:** `cpp/CMakeLists.txt:118` sets `LLAMA_BUILD_MTMD ON`, adds `${LLAMA_CPP_DIR}/tools/mtmd` to the include path (`:139`) and links `mtmd` into `libllama_jni.so` (`:147`). `MTMD_VIDEO` self-disables because `LLAMA_SUBPROCESS` is off, so no ffmpeg code is built.
  2. **Native load:** `llama_jni.cpp:1606` `nativeLoadMmproj` binds an mmproj to the already-loaded model via `mtmd_init_from_file` (`:1625`), follows the text model's GPU/thread settings, refuses a projector without vision support (`:1631`), and the projector is freed with the model in `nativeUnload` (`:1807`) and by `nativeFreeMmproj` (`:1642`).
  3. **Native generate:** `llama_jni.cpp:1660` `nativeVisionGenerate` packs `0xAARRGGBB` pixels into RGB, builds `mtmd_bitmap_init` (`:1720`) + `mtmd_input_text` (`:1731`), tokenizes with `mtmd_tokenize` (`:1734`) and prefills through `mtmd_helper_eval_chunks` after clearing the KV cache (`:1744`), then hands the logits to the **existing** `runSamplingLoop`, so vision replies stream token-by-token, honour stop strings, thinking budget, `t/s` metrics and Stop, exactly like a text turn.
  4. **Kotlin:** `LlamaJni.nativeLoadMmproj` (`engine/LlamaJni.kt:107`) and the other three vision externals through `:122`; `LlamaEngine.visionReady` (`:200`), `loadVisionProjector` (`:209`), `generateVision` (`:225`) and the `argb` branch inside `runGeneration` (`:316`).
  5. **Chat wiring:** the composer's **+** menu stages the projector (`ChatViewModel.importVisionProjector`, `ui/ChatViewModel.kt:352`) and attaches a photo (`attachVisionImage`, `:397`); the projector is re-bound automatically after every model load (`:1676`); a turn with a photo injects the projector's own marker into the prompt, records `[image: name]` in the transcript (`:1933`), and routes through `generateReply(..., vision = …)` so every retry re-sends the pixels (`:1947`). Tapping the photo button without a projector says exactly what to load, so there is no dead button.
  6. **UI:** `ui/ChatScreen.kt:1441` (48 dp photo button), `:1610` ("Attach a photo (vision)"), `:1627` ("Vision projector (mmproj)"), plus a removable composer chip and a dismissible error row.
- **Verification:** the exact mtmd call sequence was compiled against the pinned headers with the host compiler (`g++ -std=c++17 -fsyntax-only` over `mtmd.h`/`mtmd-helper.h`, exit 0), because `AGENTS.md` §2 forbids a local NDK/Gradle build. The Android link itself is verified by CI.
- **Named limitation:** the picture is not persisted per message. `ChatMessage` has no image column, and adding one means a store-version bump plus a migration that this folder does not allocate, so the transcript records `[image: name]` in the user's own text instead. The model genuinely receives the pixels; re-reading an old chat shows the note, not the thumbnail.
- **Proof (`file:line`):** `cpp/CMakeLists.txt:118`, `:139`, `:147`, `cpp/llama_jni.cpp:1606`, `:1625`, `:1642`, `:1660`, `:1720`, `:1734`, `:1744`, `:1807`, `engine/LlamaJni.kt:107`, `:118`, `engine/LlamaEngine.kt:200`, `:209`, `:225`, `:316`, `ui/ChatViewModel.kt:352`, `:397`, `:1676`, `:1933`, `:1947`, `ui/ChatScreen.kt:1441`, `:1610`, `:1627`.
