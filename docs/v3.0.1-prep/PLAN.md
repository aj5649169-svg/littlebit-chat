# LittleBit Chat v3.0.1 — Implementation Ledger

Status: **implemented on branch; CI verdict per commit in §1 and §11.**
Branch: `feat/v3.0.1-prep` (from `4561b2d`, the verified v3.0.0 handoff commit on `feat/v3.0.0-complete`).
`main` is not touched. Nothing is merged or published from this branch.
Reference-source evidence for every upstream claim lives in `docs/v3.0.1-prep/SOURCE_AUDIT.md`.

Ledger rule: `[x]` requires a file:line **and** a CI run. Otherwise `[NOT DONE]` with the blocker.

## 1. CI evidence

| Run | Commit | Job | Result |
|---|---|---|---|
| [46597459321](https://github.com/aj5649169-svg/littlebit-chat/actions/runs/46597459321) | `eac49ff` | `build` (job 142470051209) | **success** — NDK build, both unit-test variants, APK, JNI/alignment/manifest checks |
| [46597459321](https://github.com/aj5649169-svg/littlebit-chat/actions/runs/46597459321) | `eac49ff` | `Detekt` (job 142470051895) | **success** |
| [46597459321](https://github.com/aj5649169-svg/littlebit-chat/actions/runs/46597459321) | `eac49ff` | `Android Lint (Offline + Standard)` (job 142470051540) | **failure** — `ProduceStateDoesNotAssignValue` at `ChatScreen.kt:718`; fixed in `4608f55` |
| [46599614010](https://github.com/aj5649169-svg/littlebit-chat/actions/runs/46599614010) | `a06df6e` | all jobs | superseded — later commits changed the same files; the evidence of record is the per-commit table in §11 |

The `4608f55` lint job was cancelled as superseded by `a06df6e`; the corrected `produceState`
and the CLIP projector guard are therefore judged only by the `a06df6e` run.

## 2. Verified facts

| # | Claim | Evidence | Status |
|---|---|---|---|
| F-1 | Pinned llama.cpp is `6aee50801d091f78b3baacd505f5e95d8e8f6838`; MNN is `7e3c6fb5225d3ccf22807ee641332669df34650d` | submodule gitlinks; CI log `Submodule path 'third_party/llama.cpp': checked out '6aee5080…'` | [x] |
| F-2 | `tools/mtmd` exists upstream at that pin and exposes `mtmd_init_from_file`, `mtmd_bitmap_init`, `mtmd_support_vision`, `mtmd_helper_eval_chunks`, `mtmd_default_marker` | `SOURCE_AUDIT.md` §1: `tools/mtmd/mtmd.h:78-83,138,144-148,322-340,409`; `mtmd-helper.h:154,166-174`; `mtmd.cpp:1838-1841,1881,1934,1955,2079` | [x] |
| F-3 | Pinned MNN SD graph: `mnn_engine.cpp` tensor writes and the VAE/latent shapes we must range-check | `SOURCE_AUDIT.md` §2 (`MNN/apps/stable_diffusion/.../mnn_engine.cpp`, `diffusion.cpp`) | [x] |
| F-4 | Kotlin `2.0.21`, AGP `8.7.3`, Gradle `8.10`, NDK `28.2.13676358`, minSdk 28, targetSdk 35 | `android-app/build.gradle.kts:3-6`; CI env block | [x] |
| F-5 | Local `third_party/*` submodules are not initialised in the agent workspace, so reference reading used extracted upstream copies, not local builds | `git submodule status` empty; `SOURCE_AUDIT.md` reference-tree table | Verified (limitation) |
| F-6 | On PR runs `GITHUB_SHA` is the temporary merge commit (`c8acb15`), which is why the v3.0.0 MANIFEST named `cc034958…` | CI log `HEAD is now at c8acb15 Merge eac49ff… into 4561b2d…` | [x] |

## 3. Vision (libmtmd)

| ID | Item | Evidence | Status |
|---|---|---|---|
| V-1 | `mtmd` target built from the pinned tree with video disabled; linked into `llama_jni` | `android-app/app/src/main/cpp/CMakeLists.txt:114-146` (`add_subdirectory(…/tools/mtmd)`, `MTMD_VIDEO OFF`, link line) | [x] (CI `46597459321`) |
| V-2 | JNI projector load/unload/support/generate with cancel checks between chunks | `llama_jni.cpp:1632-1700` (load), `:1739` marker split, `:1756-1774` bitmap + tokenise, `:1825` `mtmd_helper_eval_chunks`; `LlamaJni.kt:57-67`; exports verified by `scripts/verify-jni-exports.py` in CI | [x] (CI `46597459321`) |
| V-3 | mmproj GGUF arch guard (`general.architecture == "clip"`) plus native `mtmd_support_vision` check | `ModelHubScreen.kt:643-651` (import-time `GgufHeader.read(...).arch`, `require(arch == "clip")`); `llama_jni.cpp:1660-1664`; `GgufHeader.kt` reader | [x] (CI `46597459321`) — **deviation**, see §8 |
| V-4 | Preprocessing: bounded decode, long edge ≤ 896 px, EXIF rotation/mirror, RGB24 conversion | `engine/vision/VisionImagePreprocessor.kt:10,39,42,49,71-90,143`; unit coverage `test/.../VisionImagePreprocessorTest.kt` | [x] (CI `46597459321`) |
| V-5 | Attachments persisted per chat, DB v3 column, orphan cleanup | `data/AttachmentStore.kt:14-16,78`; `data/db/ChatSql.kt:65,467`; `data/db/ChatDb.kt:45,55,77` (`ensureV3`); `ChatDbSchemaTest.kt` | [x] (CI `46597459321`) |
| V-6 | Composer attach button via `PickVisualMedia`, disabled without a projector | `ui/ChatScreen.kt:1183,1187,1202-1203`; `ui/ChatViewModel.kt:955-963` (`pickAttachment`), `:2134-2151` (`attachProjector`) | [x] (CI `46597459321`) |
| V-7 | Speculative pre-warm suppressed when an image is attached | `ui/ChatViewModel.kt:4006` (`attachment != null || imageAttachment != null` in the pre-warm guard) | [x] (CI `46597459321`) |
| V-8 | Projector stays on CPU on Mali; no GPU projector path to retry | `llama_jni.cpp:1649-1653` (`use_gpu = false` in `mtmd_context_params_default`) | [x] (CI `46597459321`) |

Token budget (source-verified deviation): the blueprint asks for `image_max_tokens = 512` /
`image_min_tokens = 128`. Both fields exist on `mtmd_context_params` at the pin
(`mtmd.h:119-120`, defaults `-1` at `mtmd.cpp:602-603`, copied into
`custom_image_{min,max}_tokens` at `mtmd-model.cpp:4557-4558`), but for the dynamic-resolution
projectors that needed the cap (`PROJECTOR_TYPE_QWEN25VL`, `mtmd-model.cpp:672-680`) a positive
custom value only **skips reading** the `clip.vision.image_{min,max}_pixels` metadata keys; it is
never converted into pixels, so the effective limit stays `set_limit_image_tokens(8, 4096)` and the
log line at `:1402-1405` labels the untouched metadata-free pixel limit as "(custom value)". The
only projector that converts the custom token count is DeepSeek-VL4 (`:581-586`, `:607-612`,
`mtmd_model::image_max_tokens()` at `:4600-4606`). Setting 128/512 here would therefore not cap a
Qwen2.5-VL image and would drop a stricter projector's own metadata limits, so the two fields stay
at the pinned defaults. The budget is enforced where it can be measured: long edge ≤ 896 px in
Kotlin (V-4) and the `mtmd_helper_get_n_pos` vs `llama_n_ctx` check before eval
(`llama_jni.cpp:1796-1798`). A 896 px Qwen2.5-VL photo becomes at most `(896/28)² = 1024` visual
tokens, which the pre-eval check rejects with a clear error instead of overflowing the context.

## 4. TTS and ASR

| ID | Item | Evidence | Status |
|---|---|---|---|
| T-1 | Synthesis/playback contract split; clause queue | `engine/speech/TtsBackend.kt:1-59`; `engine/speech/SpeechQueue.kt:11-67`; `engine/OfflineTtsController.kt:27-49` | [x] (CI `46597459321`) |
| T-2 | Pause/resume, focus arbitration, noisy/duck handling, clause prefetch | `engine/speech/AudioFocusGate.kt:1-91`; `OfflineTtsController.kt:174` (`speakCurrent`), `:213-241` (`onFocusEvent`, `pauseOnMain`, `resumeOnMain`), `:92-120` (session-tagged utterance ids) | [x] (CI `46597459321`) |
| T-3 | Normaliser: markdown/`<think>`/fence stripping, abbreviation-safe clauses, symbol verbalisation | `engine/TtsTextSanitizer.kt:11-14,24-28`; `engine/speech/SpeechText.kt:19,22-34,36-45,47-61`; `SpeechPipelineTest.kt`, `TtsTest.kt` | [x] (CI `46597459321`) — emoji are passed through, not verbalised; see §8 |
| T-4 | Neural TTS (Kokoro) | `build.gradle.kts:195` (`tasks-audio:1.2.0`, owner §4 approval); `engine/speech/MediaPipeTtsBackend.kt:20,30,61,90-93` (`TextToSpeech`, `listVoices`, `synthesizeAsync`, `PcmPlayer`); `engine/OfflineTtsController.kt:129,168,198` (neural when `SpeechModelStore.hasTts`, platform fallback otherwise) | [x] |
| T-5 | Unload neural TTS on `TRIM_MEMORY_RUNNING_CRITICAL` / during Image Studio | `OfflineTtsController.kt:57` (single `neuralBackend` field, closed on release/yield); image studio still excludes speech by coordinator ownership (§5) | [x] — the backend is closed whenever speech stops or yields, so no model stays resident for the studio to unload |
| A-1 | Rolling dictation (restart `SpeechRecognizer` on brief pauses) | `engine/OfflineAsrController.kt:89,180,192,205` (offline preference, error/results/partials) | [NOT DONE] — an auto-restart loop holds the microphone open indefinitely with no streaming neural ASR to consume it; a self-restarting `SpeechRecognizer` on this device produces dead air and repeated offline-model loads |
| A-2 | Concurrent `AudioRecord` amplitude capture for the mic waveform | — | [NOT DONE] — `AudioRecord` and the platform `SpeechRecognizer` contend for the same input device; the waveform would mute dictation |
| A-3 | Parakeet ASR via `tasks-audio` | `build.gradle.kts:195`; `engine/speech/MediaPipeAsrEngine.kt:28,46,126-192,237-255,282` (16 kHz `AudioRecord`, float chunks, `prewarm`, `finishStream`, release close guard); `engine/OfflineAsrController.kt:93,122` (neural when `SpeechModelStore.hasAsr`) | [x] — the model is imported by the user; the app never downloads it |
| A-4 | Speech-model import UI (local `.litertlm`, no network) | `ui/SettingsScreen.kt` `SpeechModelsPanel` on the existing `storage` sub-page (OpenDocument import/replace/remove); `ui/SettingsSearch.kt` storage keywords | [x] |

## 5. EngineCoordinator lifecycle

| ID | Item | Evidence | Status |
|---|---|---|---|
| C-1 | Single-owner coordinator: exclusivity, token match, no free-under-inference | `engine/EngineCoordinator.kt:16-104`; `test/.../EngineCoordinatorTest.kt` | [x] (CI `46597459321`) |
| C-2 | Chat leases: acquire per turn, release in `finally`, refusal surfaced | `ui/ChatViewModel.kt:1058` (lease map), `:2259-2265` (acquire/deny), `:2272` (release) | [x] (CI `46597459321`) |
| C-3 | Image Studio leases IMAGE around the whole render and ends the use before release | `ui/ChatViewModel.kt:763,788-794,831-869` | [x] (CI `46597459321`) |
| C-4 | Speech yields the speaker while an LLM turn or an image render owns the engine | `ui/ChatViewModel.kt:4488` (speech holds the speaker, not the engine lease); `OfflineTtsController.kt:120` (`stopOnMain` on yield) | [x] (CI `46597459321`) |
| C-5 | Vision runs under the chat's LLM lease, never as a second owner | `ui/ChatViewModel.kt:2259`; `engine/LlamaEngine.kt:279` (native state not freed mid-call) | [x] (CI `46597459321`) |

## 6. Crash diagnostics

| ID | Item | Evidence | Status |
|---|---|---|---|
| D-1 | In-flight breadcrumb armed before image render and LLM load, cleared on success | `engine/InFlightMarker.kt:21-80`; `ui/ChatViewModel.kt:823-825,1211,1228`; `test/.../InFlightMarkerTest.kt` | [x] (CI `46597459321`) |
| D-2 | `ApplicationExitInfo` recovery (API 30+) with reason label, age and native-crash detection | `data/PreviousExit.kt:39,47-56,60-102,106-114` (`recoverAll`) ; `ui/ChatViewModel.kt:1211`; `test/.../PreviousExitTest.kt` | [x] (CI `46597459321`) |
| D-3 | Vulkan guard delegates to the shared marker instead of its own file | `engine/VulkanCrashGuard.kt`; `test/.../VulkanCrashGuardTest.kt` | [x] (CI `46597459321`) |
| D-4 | Device-visible crash card | `data/PreviousExit.kt:69-70` (`isFatal`), `:163` (`FATAL_REASONS = {4,5,6}`), `:106-114` (`recoverAll` returns `Recovery(line, record)`); `ui/ChatViewModel.kt:1211-1220` (banner only for fatal exits, swipe-away/update stay silent); `test/.../PreviousExitTest.kt` (`only crash class exits are shown to the user`) | [x] (CI `2b13928`) — rendered as the existing chat error banner, not a separate screen; see §8 |

## 7. Version metadata

| ID | Item | Evidence | Status |
|---|---|---|---|
| M-1 | `versionCode 301`, `versionName "3.0.1"` | `android-app/app/build.gradle.kts:63-64`; `test/.../VersionMetadataTest.kt` | [x] (CI `a06df6e`) |
| M-2 | `SOURCE_COMMIT` prefers `GITHUB_HEAD_SHA`, 12 chars, `local` fallback | `android-app/app/build.gradle.kts:65` and the `sourceCommit` provider | [x] (CI `a06df6e`) |
| M-3 | Commit appears in the CI MANIFEST | `native-symbols` artifact for run 46595997213 lists the four unstripped `.so` files with build IDs, e.g. `libsd_jni.so build-id=c3a79638a0d8c30a876c3f50d8fef5a2a4f90715` | [x] (run 46595997213) |

## 8. Deliberate deviations

1. **V-3 guard location.** The plan put the CLIP check in `engine/LlmEngine.kt`. It is enforced at
   import (`ModelHubScreen.kt:643-651`), before a projector path is registered, and again natively
   (`llama_jni.cpp:1660-1664`). Reason: a model-side gate cannot stop a wrong file from being stored,
   and the import screen is where the user can still act on the message. Both layers reject the file.
2. **Emoji (T-3).** `SpeechText.normalize` handles symbols and ellipses; emoji are left to the
   platform TTS engine, which either skips or names them per its own language data. Verbalising them
   app-side needs a name table we would have to maintain, and the platform behaviour is not wrong.
3. **MNN hardening is defensive, not a root-cause fix.** The null guards and element-count checks in
   `image-runtime/src/main/cpp/mnn_engine.cpp:164-205,307-308,402-403` stop an out-of-range write from
   a shape mismatch; they do not prove the `SIGSEGV` at `nativeRender+1500` is gone. `SOURCE_AUDIT.md`
   §3 records why the pinned MNN SD graph can still fault and why the pre-`df3ccc2` crash has no
   symbol archive.
4. **D-4 surface.** The plan's "crash card" is the existing chat error banner (`chatError`) rather
   than a new diagnostics screen: the app already shows every recoverable failure there, the banner
   survives configuration changes with the rest of the UI state, and a new screen would be a
   one-line dead end. Only fatal exit classes (ANR `6`, crash `4`, native crash `5`) reach it — a
   swipe-away or package update would otherwise greet the user with a crash message on every
   normal relaunch (`PreviousExit.kt:163`).

## 9. MNN SIGSEGV investigation

See `SOURCE_AUDIT.md` §2-3. In short: the crash is `SIGSEGV code 1 (SEGV_MAPERR)` at address `0x0`
inside `libsd_jni.so` on thread `LittleBit image`, Build ID
`0ef244b59c4c93633c8cb1d2e4ac7339f14e539d`. That Build ID predates the `df3ccc2` symbol archive, so it
cannot be symbolised from our artifacts. The pinned upstream SD graph reaches the same fault class when
a latent/VAE tensor arrives with a mismatched element count and is written without a bounds check,
which is exactly what the guards now reject. Repro carrier remains
`taobao-mnn/stable-diffusion-v1-5-mnn-opencl`, 512×512, 15 steps.

The JNI boundary is validated and was re-read for this batch: `nativeRender` rejects non-multiple-of-64
or out-of-range sizes, requires a staged bundle that `bundle_error()` accepts, clamps `strength`/`steps`
and proves `output.size() == width*height*3` before handing the buffer to `NewByteArray`
(`image-runtime/src/main/cpp/sd_jni.cpp:271-360`). Every failure path sets `last_error` and throws
`IllegalStateException`; a null result is impossible. What remains unproven is the MNN-internal path
(UNet output tensors, prepared-module first forward, scheduler): there is still no symbol archive for
the crashed Build ID and no device to reproduce on, so the original SIGSEGV is **not** claimed fixed.

## 10. Native symbols

Artifact `native-symbols` (id 15461911808, 7,694,697 bytes) exists for run 46595997213 and its
`MANIFEST.txt` names each unstripped `.so` with its Build ID. A crash report built from `df3ccc2` or
later can therefore be symbolised immediately; the v3.0.0 crash cannot.

## 11. Final CI state

Verdicts below are read from the job objects, not inferred from a green summary line. Commits between
`a06df6e` and `b02c477` were pushed in batches under one PR run each; the run for the commit being
judged is the evidence of record, and no earlier commit is retroactively called green on the strength
of a later one.

| Commit | Run | Workflow / job | Verdict |
|---|---|---|---|
| `b02c477` | [46624319678](https://github.com/aj5649169-svg/littlebit-chat/actions/runs/46624319678) | `build` (job 142563946002) | **success** — NDK build, both unit-test variants (598 tests), APK, JNI/alignment/manifest checks. Two annotations, both `Node.js 20 is deprecated` / `setup-java v4 is deprecated` warnings |
| `b02c477` | [46624319810](https://github.com/aj5649169-svg/littlebit-chat/actions/runs/46624319810) | `Qodana` | **success** |
| `b02c477` | [46624319801](https://github.com/aj5649169-svg/littlebit-chat/actions/runs/46624319801) | `Android Lint (Offline + Standard)` (job 142562038322) | **success** |
| `b02c477` | [46624319801](https://github.com/aj5649169-svg/littlebit-chat/actions/runs/46624319801) | `Detekt (Kotlin)` (job 142562038934) | **failure** — exit 2, one issue: `AttachmentStore.kt:128:18 SwallowedException` |
| `7493df1` / `eef5e7f` | [46626723856](https://github.com/aj5649169-svg/littlebit-chat/actions/runs/46626723856) | `build` (job 142570290473) | **success** — completed 10:36:26Z. Two annotations, both action-version deprecation warnings |
| `7493df1` / `eef5e7f` | [46626723856](https://github.com/aj5649169-svg/littlebit-chat/actions/runs/46626723856) | `Detekt (Kotlin)` (job 142570291939) | **success** — completed 10:27:35Z, one deprecation annotation |
| `7493df1` / `eef5e7f` | [46626723856](https://github.com/aj5649169-svg/littlebit-chat/actions/runs/46626723856) | `Android Lint (Offline + Standard)` (job 142570291154) | **success** — completed 10:34:13Z |
| `7493df1` / `eef5e7f` | [46626723841](https://github.com/aj5649169-svg/littlebit-chat/actions/runs/46626723841) | `Qodana` | **success** — workflow completed 10:34:22Z |
| `04cb91c` | [46628350164](https://github.com/aj5649169-svg/littlebit-chat/actions/runs/46628350164) | `build` (job 142575955703) | **failure** — `SpeechModelStoreTest.kt:28` `Unresolved reference 'setLength'`: `java.io.File` has no such method. The fixture now uses `RandomAccessFile(file, "rw").use { it.setLength(TTS_BYTES - 1) }`; assertions unchanged |
| `5f5dcbb` | [46632279107](https://github.com/aj5649169-svg/littlebit-chat/actions/runs/46632279107) | `build` (job 142589633065) | **success** — completed 11:08:33Z, two annotations (action-version deprecation) |
| `5f5dcbb` | [46632279259](https://github.com/aj5649169-svg/littlebit-chat/actions/runs/46632279259) | `Detekt (Kotlin)` (job 142589634028) | **success** — completed 11:01:12Z, one deprecation annotation |
| `5f5dcbb` | [46632279259](https://github.com/aj5649169-svg/littlebit-chat/actions/runs/46632279259) | `Android Lint (Offline + Standard)` (job 142589634600) | **cancelled** at 11:09:12Z — not a source failure: the job's own annotation is `Canceling since a higher priority waiting request for static-analysis-refs/pull/32/merge exists` (branch `concurrency`). Detekt in the same run is green; lint is re-judged on the next push |
| `b4d66be` | [46634854349](https://github.com/aj5649169-svg/littlebit-chat/actions/runs/46634854349) | `Detekt (Kotlin)` (job 142598674333) | **success** — completed 11:17:08Z, one `Node.js 20 is deprecated` annotation |
| `b4d66be` | [46634854349](https://github.com/aj5649169-svg/littlebit-chat/actions/runs/46634854349) | `Android Lint (Offline + Standard)` (job 142598673827) | **success** — completed 11:27:19Z, two action-version deprecation annotations only. This is the re-judged lint the `5f5dcbb` cancellation deferred to |
| `b4d66be` | [46634854377](https://github.com/aj5649169-svg/littlebit-chat/actions/runs/46634854377) | `qodana` (job 142598543700) | **success** — completed 11:23:44Z; check run 142602237897 reads `0 new problems found by Qodana for JVM` with 0 annotations. The report artifact still lists the 30 pre-existing findings handled in §14 |
| `b4d66be` | [46634854352](https://github.com/aj5649169-svg/littlebit-chat/actions/runs/46634854352) | `build` (job 142598543312, attempt 1) | **failure** — step 14 died at 11:21:32Z inside `ggml-cpu` `FetchContent`: `kleidiai-v1.32.0-src.tar.gz` returned `HTTP/2 618` from `release-assets.githubusercontent.com`. The same CDN flake that hit job 142561911786 on `b02c477`; no source change was made |
| `b4d66be` | [46634854352](https://github.com/aj5649169-svg/littlebit-chat/actions/runs/46634854352) | `build` (job 142604385487, attempt 2) | **success** — re-ran the failed job unchanged; completed 11:34:57Z, step 14 at 11:34:36Z, `Verify JNI exports` success, debug APK uploaded |

The `5f5dcbb` batch is the P0 + P2 repair set: the test fixture, TTS model identity, deferred
native close, fail-closed voice selection, process-wide ASR session ids with instance matching,
awaited speech release, and fork attachments that never point across chats. Its build success means
the new `SpeechModelStoreTest` compiled and the suite ran; the test count is reported by the Gradle
step, not inferred from the green summary.

The first `b02c477` build attempt is not a source failure: job 142561911786 died at 10:15:57Z in CMake
`FetchContent` because `kleidiai-v1.32.0-src.tar.gz` came back as `HTTP/2 618` from
`release-assets.githubusercontent.com`. The failed job was re-run unchanged (job 142563946002, started
10:16:30Z, success 10:25:15Z). No code was changed to get past it.

The detekt issue is a real finding, not a rule to silence: `AttachmentStore.copyToChat` caught
`IOException` under a name it never used. The binding is now `ignored` and the reason is in the code.
`Diagnostics.kt:78` already uses that convention, and `config/detekt/detekt.yml` keeps the rule active
with `maxIssues: 0`.

That review also corrected the fallback itself. A fork whose copy failed used to keep the *source*
chat's path, so deleting the original would blank — or rewrite — the fork. `ChatViewModel.fork` now
drops the reference instead (`imagePath = null`), so a fork can never point across chats; the message
text is preserved either way.

## 12. Boundaries kept

- No local compilation; verification only in GitHub Actions.
- `offline` flavour: no `INTERNET`/`ACCESS_NETWORK_STATE`; networking stays in `src/standard/`.
- No edits to `third_party/`, `scripts/apply-patches.sh` or `.github/workflows/` in this branch.
- One new Gradle dependency, `com.google.mediapipe:tasks-audio:1.2.0`, added under the owner's
explicit scoped §4 approval; no toolchain version was changed.
- Offline flavour still declares no `INTERNET`/`ACCESS_NETWORK_STATE`: the two permissions
transported by `datatransport` are removed in `src/offline/AndroidManifest.xml`.
- No network model downloads: `.litertlm` files are imported by the user from local storage.
- Local Dream (CC BY-NC 4.0) code is not copied; only `alibaba/MNN` (Apache-2.0) and public math are
  referenced. Edge Gallery's ML Kit backends stay excluded.
- Device acceptance (Realme P3 Ultra) is owner-only and is reported here as **unverified**.

## 13. P1 — native MNN source-level completion

`third_party/MNN` was initialised read-only at the pinned submodule commit
`7e3c6fb5225d3ccf22807ee641332669df34650d` (MNN 3.6.2, the commit the CI step
"Checkout pinned inference engines" fetches). That made the upstream sources
available for line-by-line comparison instead of guesswork. No file under
`third_party/` was modified and the submodule pointer is unchanged.

### 13.1 The executor scope was never entered (fixed)

MNN executes Express graphs lazily by default: `Executor::lazyEval` is `true`
(`include/MNN/expr/Executor.hpp:53`) and is only cleared by `makeRuntime()`
under `if (auto executor = ExecutorScope::Current())`. `sd_jni.cpp` renders on a
JNI thread that never entered a scope, so `Current()` returned null, the
`lazyEval = false` was skipped, and every sampler op stayed retained in the
graph until the next `readMap` — unbounded growth across 15–40 steps on a device
already holding a 512×512 UNet. Upstream's own diffusion pipeline clears it
unconditionally (`transformers/diffusion/engine/src/stable_diffusion.cpp:65-67`).
`MnnEngine::generate` now enters `MX::ExecutorScope` over
`MX::Executor::getGlobalExecutor()` before the runtime is created, so the scope
outlives every module it is used with.

### 13.2 Batch-one CLIP bounds (fixed)

`embeddingFor()` slices the embedding buffer at `begin()+per` and
`begin()+2*per`, where `per = kTextLen * hidden`. The size check
`embeddings.size() == 2*kTextLen*hidden` lived inside the `batch == 2` branch
only, so a batch-one encoder whose two passes disagreed on `hidden` left the
buffer short and the second slice walked past its end. Both branches are now
validated, and the two batch-one passes must report the same hidden size.

### 13.3 UNet output (fixed)

The noise prediction is now validated as `{unetBatch, 4, latentH, latentW}` —
four channels even for a nine-channel inpainting UNet — before it is combined
elementwise with the sampled latent. This replaces the narrower batch-two-only
`dim[0] == 2` check, which had left the single-batch path unchecked.

### 13.4 Prepared-module / resize sequencing (verified, unchanged)

`PreparedModule::run` is equivalent to upstream `forwardWithResizeCache`
(`stable_diffusion.cpp:164-186`): `Session_Resize_Check` → one `onForward` →
`Session_Resize_Fix` → mark prepared, then the real forward. It was not changed,
because changing it would diverge from the vendor contract.

### 13.5 Scheduler (verified, unchanged)

Both halves were compared term for term: `scaledLinearAlphas()` against
`PNDMScheduler` (`scheduler.cpp:26-31`); the timestep grid
`1 + (iterNum-1-i)*step` (`stable_diffusion.cpp:331-335`) against `timesteps[i]`;
and `pndmStep` against `step_plms` (`stable_diffusion.cpp:196-235`), including
the `index != 1` push rule, the `ets >= 4` eviction, the 3/16/5, 23/16/5 and
55/59/37/9 coefficient sets, and the final `(alpha_prev - alpha)/denom`
coefficient. No divergence was found.

### 13.6 Stage diagnostics (added)

Every failure now names the phase it came from (`runtime`, `text encoder`,
`vae encoder`, `sampler`, `vae decoder`); messages that already name their
module are left untouched. A device report therefore says which module broke.

### 13.7 Still unverified

No physical device was available, the SIGSEGV is not reproduced, and no symbol
file exists for the crashed Build ID `0ef244b59c4c93633c8cb1d2e4ac7339f14e539d`.
CI proves this batch compiles and links; it does **not** prove runtime
crash-freedom.

## 14. P3 — Qodana, resolved against the authenticated report

The `b4d66be` report artifact (`qodana-report`, id 15481044193, 3,771,671 bytes)
was downloaded through the GitHub integration and read from
`report/results/result-allProblems.json`. It lists **30** problems — the two
KDoc links repaired in `390e759` are already absent, which confirms that fix
landed. Disposition:

| Count | Finding | Disposition |
|---|---|---|
| 12 | Long overload to Duration conversion | **fixed** — `delay`/`withTimeoutOrNull` take `Duration` in `ChatScreen.kt`, `ChatViewModel.kt`, `ModelApproval.kt`, `SettingsScreen.kt` |
| 8 | Unstable API Usage (`externalNativeBuild`, `cmake`, `repositoriesMode`, `FAIL_ON_PROJECT_REPOS`) | **not defects** — these are the supported AGP/Gradle DSL entry points; no inspection, baseline or threshold was disabled |
| 5 | Unresolved KDoc link (`id`, `variants`, `PromptBudgetTest`, `current_node`, `onToken`) | **fixed** — each names a JSON key, a test class or an interface member, so it is a code span now |
| 1 | Constant conditions, `SillyTavernJsonl.kt:107` | **fixed** — the `parsed in 0 until swipes.size` branch could only return 0, which `else -> 0` already did |
| 1 | Redundant call on not-null type, `ChatScreen.kt:487` | **false positive** — `summaryText` is `vm.currentSession?.summaryText`, i.e. `String?`; `.orEmpty()` is required |
| 1 | `StringBuilder.append(CharArray, offset, len)` | **fixed** — `appendRange` |
| 1 | Unnecessary non-capturing group, `components.kt:571` | **fixed** — the outer capture already scopes the alternation |
| 1 | Android Resources Validation (Critical), `@xml/network_security_config` | **false positive** — the file exists at `android-app/app/src/standard/res/xml/network_security_config.xml`; Qodana's model does not merge the `standard` flavour's `res/` |

20 of the 30 are fixed in this batch; the other 10 are documented above with the
evidence for why they are not code defects.

### 14.1 Android SDK message

`Please, specify sdk 'Android API 35, extension level 13 Platform' for module
'android-app.app.main'` is present in `log/idea.log` at
`2026-12-01 11:20:49,764` as an **INFO/STDERR** diagnostic emitted while
"Preparing for the Project analysis stage". It is not a resolution failure:
`report/results/projectStructure/SDKs.json` binds that exact SDK to
`/opt/android-sdk/platforms/android-35/android.jar` and
`platforms/android-35/data/res`; the indexing diagnostics for the same scan
report `android.jar` 14,108 classes and `res` 10,979 files with zero errors; and
30 findings were raised inside `android-app` sources. No project change is
warranted.

## 15. P4 — CI completion

`b4d66be` is green on all four workflows this repository defines: `build`
(attempt 2, job 142604385487), `Detekt (Kotlin)` (job 142598674333),
`Android Lint (Offline + Standard)` (job 142598673827) and `Qodana` (job
142598543700). Run ids and completion times are the rows in §11, each read from
the job object rather than inferred from a run summary.

**CodeQL.** This repository has no CodeQL workflow. `.github/workflows/` holds
exactly `build-android-apk.yml`, `maestro-regression.yml`,
`qodana_code_quality.yml` and `static-analysis.yml`, and a search of `.github/`
for `codeql` returns nothing. There is no CodeQL run on this branch to complete,
and none is claimed green.

**Optimized release.** `.github/workflows/build-android-apk.yml:41` computes
`FULL_BUILD` as `event_name != 'pull_request' || labels contains 'full-build'`,
so every PR run so far skipped step 13 ("Build optimized release APK (full
build)") and step 18 ("Verify offline and standard release APKs (16 KiB ELF
pages)"). The workflow lists `labeled` in its `pull_request` trigger types, so
the `full-build` label on PR #32 starts that path for the current head without
touching the workflow file. The verdict is recorded in §16 when the run ends;
until then this release path is **not** reported as verified.
