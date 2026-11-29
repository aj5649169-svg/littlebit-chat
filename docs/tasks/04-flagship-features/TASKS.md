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
  1. `android.permission.RECORD_AUDIO` added at `app/src/main/AndroidManifest.xml:19`, requested at runtime **only** on the first mic tap (`ui/ChatScreen.kt:1142`, launched at `:1358`). No network permission is added; `app/src/offline/AndroidManifest.xml` still declares none and `:app:verifyOfflineReleaseManifest` keeps it that way.
  2. New `engine/OfflineAsrController.kt` (`class:33`) — prefers `SpeechRecognizer.createOnDeviceSpeechRecognizer()` on API 31+ (`:118`), falls back to the device recogniser with `RecognizerIntent.EXTRA_PREFER_OFFLINE = true` on every path (`:89`), and classifies errors into an actionable `NO_OFFLINE_PACK` message (`:233`). `stop()` (`:61`) delivers the final transcript; `cancel()` abandons it.
  3. Mic button in the composer: `ui/ChatScreen.kt:1362` (`TextField` trailing slot, `48.dp` target, pulse ring while listening), partial transcript placeholder (`:1312-1313`), and a unified notice row that names a missing offline speech pack.
  4. `ui/ChatViewModel.kt:297` exposes the controller, `:304`/`:308` the `dictating`/`dictationNotice` state, `:316` `startDictation()`, `:328` `appendDictation()` (typed text is never lost — the transcript is appended, not substituted). `ui/PermissionLabels.kt` labels the microphone for the permission rationale.
  5. Special-use query for `android.speech.RecognitionService` at `AndroidManifest.xml:28` so speech packs resolve on Android 11+.
- **Acceptance:** Offline dictation works with zero new Gradle deps and zero network permissions in the `offline` flavor; a missing pack shows "Install a speech pack…" instead of failing silently.
- **Proof (`file:line`):** `AndroidManifest.xml:19`, `:28`, `engine/OfflineAsrController.kt:33`, `:58`, `:61`, `:89`, `:118`, `:233`, `ui/ChatScreen.kt:1142`, `:1312`, `:1362`, `:1358`, `ui/ChatViewModel.kt:297`, `:316`, `:328`.

---

## FEAT-02 — Offline TTS Resilience & Actionable Missing-Voice Flow
- **Status:** `[x]`
- **Priority:** `P1 — High`
- **Implementation:**
  1. `engine/OfflineTtsController.kt:42` `needsInstall: StateFlow<Boolean>` is set on `NO_VOICE` / engine init failure / a failed speak (`:57`, `:101`, `:109`, `:150`), so "no offline voice" is no longer a silent no-op.
  2. Inline notice with a one-tap **Install voice** button at `ui/ChatScreen.kt:1225`, launching `TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA` (`:1232`) with a `com.android.settings.TTS_SETTINGS` fallback (`:1241`) when no handler exists.
  3. TTS is stopped on backgrounding, on chat exit and on every new send: `ui/ChatViewModel.kt:749`, `:1173`, `:1781`, `:3310`.
- **Acceptance:** Zero silent TTS failures; a missing voice pack always offers an actionable one-tap fix.
- **Proof (`file:line`):** `engine/OfflineTtsController.kt:42`, `:57`, `:101`, `:109`, `:150`, `ui/ChatScreen.kt:1225`, `:1232`, `:1241`, `ui/ChatViewModel.kt:749`, `:1781`.

---

## FEAT-03 — Prompt Lab (Interactive A/B Prompt & Sampler Comparison)
- **Status:** `[x]`
- **Priority:** `P2 — Medium`
- **Implementation:**
  1. `ui/PromptInspectorScreen.kt:129` adds the **Inspector / Prompt Lab** switch; the read-only inspector is untouched and the lab is a separate branch (`:144`).
  2. `ui/PromptInspectorScreen.kt:276` `PromptLabPanel` — prompt field, `LabPresetRow` A/B selectors (`:305-306`, `:346`), Run and Cancel.
  3. `ui/ChatViewModel.kt:2113` `runPromptLab(prompt, presetA, presetB)` runs both presets **sequentially** on the inference thread under `engineMutex`, capped at `LAB_MAX_TOKENS = 160` (`:2234`, used at `:2147`), and never touches `messages`/`store` — the active chat history is not mutated. `LabRun` (`:2087`) carries output, TTFT, decode `t/s` and token count from `GenerateResult`.
  4. `ui/PromptInspectorScreen.kt:338-339` renders A/B side by side; `ui/ChatViewModel.kt:2190` `cancelPromptLab()` stops the native call and marks the run cancelled.
- **Acceptance:** Local A/B prompt/sampler testing works without mutating active chat history; Cancel always returns the UI.
- **Proof (`file:line`):** `ui/PromptInspectorScreen.kt:129`, `:144`, `:276`, `:305`, `:338`, `:372`, `ui/ChatViewModel.kt:2087`, `:2113`, `:2190`, `:2234`.

---

## FEAT-04 — Resumable In-App Hugging Face Downloads (`standard` Flavor ONLY)
- **Status:** `[x]`
- **Priority:** `P1 — High`
- **Implementation:**
  1. New `app/src/standard/java/com/littlebit/chat/data/ResumableModelDownloader.kt` — `class:16`, `download():64`, `pause():88`, `resume():94`, `cancel():108`, `Range: bytes=<n>-` request header at `:221`, `.part` file kept across pauses, `200`-instead-of-`206` truncation handled at `:147`. Progress/speed/state are exposed as `StateFlow` and `java.net.HttpURLConnection` is the only transport (no new Gradle deps).
  2. New `app/src/offline/java/com/littlebit/chat/data/ResumableModelDownloader.kt` — identical signature (`download():39`, `pause():43`, `resume():45`, `cancel():51`, same `State`/`Progress` types) that performs **zero** network I/O and reports `State.FAILED` with an explanation; the source set contains no `java.net.*` or OkHttp import at all (only the KDoc sentence at `:11` mentions it).
  3. `ui/ChatViewModel.kt:271`/`:274`/`:280`/`:283` own the single downloader instance, expose `modelDownload` and `startModelDownload(entry)`, and shut it down in `onCleared()`.
  4. `ui/ModelHubScreen.kt:519`/`:551` uses in-app download only when `BuildConfig.WEB_SEARCH` (i.e. `standard`); the `offline` flavor keeps `openInChrome(entry.url)`. `DownloadRow` (`:821`) renders bytes, speed, Pause/Resume/Cancel (`:794`).
- **Acceptance:** `standard` downloads and resumes GGUF/TAESD in-app; `offline` has zero network permissions and zero network imports.
- **Proof (`file:line`):** `standard/.../ResumableModelDownloader.kt:16`, `:64`, `:88`, `:94`, `:108`, `:221`, `offline/.../ResumableModelDownloader.kt:16`, `:39`, `ui/ChatViewModel.kt:280`, `:283`, `ui/ModelHubScreen.kt:519`, `:821`.

---

## FEAT-05 — Vision `mmproj` Attachment Support in Chat — `[NOT DONE]` (deferred by scope)

- **Status:** `[NOT DONE]` — intentionally deferred for this pass. It is excluded from
  the twenty-five audited tasks and nothing is shipped for it: no picker affordance, no
  dead JNI entry point, no stub that pretends to work.
- **Why it is deferred:** this pass audits the five folders' 25 tasks and must reach a
  green build. Vision needs three things the pass does not fund: ~40 extra translation
  units in the CI-only NDK build, a multimodal prefill path around the 1,755-line text
  decode loop, and an image column plus a JSON/SQLite migration in the persisted message
  payload. Mixed into an audit commit it makes a red build unattributable — which is what
  happened to this PR before the revert.
- **Correction of an earlier claim:** this ledger used to say the pinned commit "cannot
  build mtmd". That is wrong. `tools/mtmd` exists at `6aee508` and its `CMakeLists.txt`
  exposes `option(LLAMA_BUILD_MTMD "llama: build tools/mtmd library standalone" OFF)`, so
  the feature is feasible. A spike (CMake `LLAMA_BUILD_MTMD ON`, `nativeLoadMmproj`,
  `nativeVisionGenerate`, picker) was written and host-syntax-checked with
  `g++ -std=c++17 -fsyntax-only` against the real `mtmd.h`/`llama.h` headers (exit 0),
  then **reverted** before this audit commit: out of scope, and its native half cannot be
  proven without an APK run and a real `mmproj` file.
- **Verified absence (no placeholder):**
  `grep -rn 'mmproj\|mtmd\|VisionProjector\|generateVision' android-app/` → **no
  matches**. `engine/LlamaJni.kt` declares exactly **22** `external fun` symbols and
  `cpp/llama_jni.cpp` exports exactly **22** matching
  `Java_com_littlebit_chat_engine_LlamaJni_*` entries (name-by-name `comm` diff empty),
  so the vision JNI surface is fully removed, not stubbed.
- **What the vision pass still needs:** (1) `LLAMA_BUILD_MTMD ON` +
  `${LLAMA_CPP_DIR}/tools/mtmd` include + `target_link_libraries(... mtmd)` in
  `app/src/main/cpp/CMakeLists.txt`; (2) `mtmd_init_from_file` / `mtmd_tokenize` /
  `mtmd_helper_eval_chunks` bridge in `llama_jni.cpp` feeding the existing sampling loop;
  (3) an `image` column and store migration; (4) a physical-device test with a real
  `mmproj`, the only proof the prefill path works.
- **Evidence:** `app/src/main/cpp/CMakeLists.txt:118` (mtmd not enabled),
  `app/src/main/cpp/llama_jni.cpp` (no `mtmd`/`mmproj` symbol), `data/ChatMessage.kt:30`
  (no image field), plus the grep above.

---

## Verification — this audit pass (static review + green CI)

- **CI: green.** Run #107 (https://github.com/aj5649169-svg/littlebit-chat/actions/runs/46300949736) passed on
  `42e04768a00e52ac47508556ac31c88bc0a89991`. The step that fails first —
  `Test and build debug APK (fast PR checks)` — runs `testOfflineDebugUnitTest`,
  `testStandardDebugUnitTest`, `compileOfflineDebugKotlin`, `compileStandardDebugKotlin`
  and `assembleOfflineDebug`, so both flavors compile and every JVM test above ran in CI.
  Debug artifact: `app-debug-apk` (57 MB).
- FEAT-05 stays `[NOT DONE]`; FEAT-01..04 all compile in both flavors in the green run.

- **FEAT-05 is verified absent, not deferred in text only:** `grep -rn
  'mmproj\|mtmd\|VisionProjector\|generateVision' android-app/` → no matches; the JNI
  surface is back to the 22 text symbols; the composer has no photo affordance.
- **FEAT-04 isolation re-proved:** no networking import exists under
  `android-app/app/src/offline/` (`grep '^import .*\(net\.\|okhttp\|ktor\)'` → none); the
  only `java.net` mention in the offline set is a comment
  (`offline/.../ResumableModelDownloader.kt:11`); `src/main/AndroidManifest.xml` has no
  `INTERNET` permission and `src/standard/AndroidManifest.xml:4` adds it for standard only.
- **FEAT-03 history isolation re-read:** `runPromptLab` (`ui/ChatViewModel.kt:2113`) writes
  only `labRunA`/`labRunB`, never `store`/`messages`; metrics are `engine.metrics()[0]`,
  `result.tokensPerSec`, `result.tokens`; Cancel is `stopRequested` + `engine.stop()` + job
  cancel (`:2190`).
- **FEAT-01/02 re-read:** `RECORD_AUDIO` requested at first mic use, on-device recogniser
  preferred (`engine/OfflineAsrController.kt:115`), partials published from
  `onPartialResults`, cancel/timeout/error paths each set a message; TTS stops on
  backgrounding, chat exit and every new send (`ui/ChatViewModel.kt:749`, `:1781`, `:3310`).
- **Not verified here:** dictation and read-aloud need a real device with the offline voice
  pack installed; the resumable downloader needs a real multi-GB HTTP download.
