# LittleBit Chat v3.0.0 — Session Handoff

## Current state
- Work branch: `feat/v3.0.0-complete` at `5a0e682edd36e465d93dd91bdae57faf783592d3`
- Draft PR (open, not merged, owner review pending): https://github.com/aj5649169-svg/littlebit-chat/pull/31
- Base: `c701aa4786c46f1e41ee8cdee32749eb93d112ab` (`main`). `main` was restored to `c701aa4` after an unintended push; see Disclosures.
- Recovery checkpoint: branch `recovery/pre-v3-base` at `c701aa4`.
- PR #30 was merged before the work was finished and cannot be reopened; PR #31 replaces it.

## Commits on the work branch
- `0731c8d`: recovery patch from the OpenCode MNN handoff (38 files), applied with `git apply --check --index` then `git apply --index`.
- `2749781`: `get()` null checks and `latent` hoisted out of scope (MNN compile fixes).
- `5a0e682`: CLIP tokenizer fix. The final BPE piece now gets `</w>`, and the leading-space `Ġ` logic is removed (`android-app/image-runtime/src/main/cpp/mnn_tokenizer.cpp`).

## Pins
- MNN `third_party/MNN` at `7e3c6fb5225d3ccf22807ee641332669df34650d` (matches `MNN_COMMIT.txt`).
- llama.cpp `third_party/llama.cpp` at `6aee50801d091f78b3baacd505f5e95d8e8f6838` (unchanged).

## CI on `5a0e682` (all SUCCESS)
- APK Build, PR run 46494579696 (run_number 136). Artifact `app-debug-apk` (id 15414872416, 31,489,081 bytes, sha256 `ee47b32c61db5f369cb68a658eb7dcfd461176aeff0f156d57f8201a1902329f`, expires 2027-02-28). Download: https://api.github.com/repos/aj5649169-svg/littlebit-chat/actions/artifacts/15414872416/zip (requires a GitHub login).
- APK Build, push run 46492669804. Artifact `app-release-apk`.
- Static Analysis, PR run 46494579644 (run_number 18). Detekt and Android Lint in run 46492669834 (push).
- Qodana, PR run 46494581927 (run_number 22). Artifact `qodana-report` (id 15414011936). Push run 46492670121 had 13 warnings: Obsolete Gradle Dependency ×7, Missing ABI Support for ChromeOS ×2, `@RequiresApi` vs `@TargetApi` ×2, Target SDK not latest ×1, Newer Library Versions ×1. Recorded, not fixed.
- CodeQL: PR check run 142116285575 "No new alerts in code changed by this pull request". Push run 46492668224 Analyze (actions) also passed.

## Native and Kotlin audit (static review, no defects found after `5a0e682`)
- Native: `mnn_tokenizer.cpp/.h`, `sd_jni.cpp`, `mnn_engine.h/.cpp`, `CMakeLists.txt`, `exports.map`.
- Kotlin: `ImageBundleModel.kt`, `SdNative.kt`, `ImageStallWatchdog.kt`, `ImageModelGuard.kt`, `ImageModelStaging.kt`, `ImageStudio.kt`, `ImageProgress.kt`.
- JNI parity: 12 `Java_com_littlebit_chat_studio_SdNative_*` exports match 12 `external fun` declarations.
- Manifest has no INTERNET permission. `maestro-regression.yml` has no `workflow_run` trigger.

## MNN model bundle (Stable Diffusion 1.5, 8-bit)
- Source: Hugging Face `taobao-mnn/stable-diffusion-v1-5-mnn-general` (Apache-2.0). Mirror: ModelScope `MNN/stable-diffusion-v1-5-mnn`.
- Required in one folder: `text_encoder.mnn` (or `clip*.mnn`), `unet.mnn`, `vae_decoder.mnn`, `vocab.json`, `merges.txt`. `.weight` files alongside the `.mnn` files are needed.
- Optional: `vae_encoder.mnn` (enables photo edits). The source repo does not include it.
- Download the files into one folder and import that folder in the app (Image Studio model import).

## Disclosures
- An earlier `cloud_git` push without `branch` sent commits `c701aa4..5a0e682` to `main`, including workflow changes. The owner authorized a rollback; `heads/main` was moved back to `c701aa4` and verified. Do not repeat; always pass an explicit `branch`.
- Node 20 deprecation warning in `.github` workflows is recorded, not fixed. Fixing it needs owner approval for workflow edits.

## Not verified
- Compilation on device, on-device generation, OpenCL behaviour, and model compatibility are verified only by CI build success, not by device tests.
- Device acceptance is pending for the owner: a real image, consecutive generations, VQA, audible TTS, offline ASR, engine switching, and a stable chat.
- Maestro device regression #2 is manual-only and was not investigated or rerun.

## Not started
- Phase 2 vision (libmtmd): NOT STARTED.
- Phase 3 TTS/ASR: NOT STARTED.
- Phase 4 UnifiedEngineCoordinator: NOT STARTED.
- Research docs `01_`–`10_` have not been read in this chat; the v3.0.1 docs (`03_VISION`, `04_TTS`, `02`, `05`–`08`, `10`) are plan only.
- Local Dream (CC BY-NC 4.0) and Edge Gallery archives are in `_sources/` only. They are not extracted, not read, and not copied. `_sources/` is untracked and must not be committed.

## Dependency licenses (from Qodana)
- androidx annotations 23.0.0, kotlin-stdlib 2.0.21, kotlin-stdlib-jdk7/jdk8 1.8.20, kotlinx-coroutines 1.7.3: all Apache-2.0.
