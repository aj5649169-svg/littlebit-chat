# LittleBit Chat v3.0.0 — Session Handoff

## Current state
- Branch: `feat/v3.0.0-complete`
- Base: `c701aa4786c46f1e41ee8cdee32749eb93d112ab` (repo HEAD on `main`)
- Recovery checkpoint: branch `recovery/pre-v3-base` at `c701aa4`
- Source of recovered work: OpenCode MNN handoff (`mnn-migration.patch`, `BASE_COMMIT.txt`, `MNN_COMMIT.txt`, `STATUS.txt`, `files/`), applied with `git apply --check --index` then `git apply --index` (no conflicts).

## Recovery verification
- Tracked paths changed by patch: 32 (822 insertions, 1,623 deletions), matching `STATUS.txt`.
- Untracked files restored separately: `ImageBundleModel.kt`, `mnn_engine.cpp/.h`, `mnn_tokenizer.cpp/.h`.
- MNN submodule `third_party/MNN` pinned at `7e3c6fb5225d3ccf22807ee641332669df34650d`, which matches `MNN_COMMIT.txt` and is advertised by `https://github.com/alibaba/MNN.git`.
- llama.cpp pin `third_party/llama.cpp` unchanged at `6aee50801d091f78b3baacd505f5e95d8e8f6838`.
- JNI parity (static check only): 12 `Java_com_littlebit_chat_studio_SdNative_*` exports in `sd_jni.cpp` match the 12 `private external fun` declarations in `SdNative.kt`.

## Image engine (Phase 1) — code review status
- `mnn_engine.cpp` implements: bundle resolution, CLIP tokenization hook, text encoder (batch 1 or 2), optional VAE encoder for img2img/inpainting, UNet with classifier-free guidance, PNDM (standard) and LCM (turbo) stepping, mask blending, VAE decode to RGB, cancellation checks, and exception-to-error mapping.
- No TODO/stub markers were found in `mnn_engine.cpp`, `mnn_tokenizer.cpp` or `sd_jni.cpp`.
- NOT yet verified: compilation (no local toolchain by policy; relies on GitHub Actions), on-device image generation, OpenCL behaviour, and exact MNN model bundle compatibility.

## Not started / not done
- Phase 1 CI gate: not yet run (no commit pushed to a PR at time of writing).
- Phase 2 vision (libmtmd): NOT STARTED.
- Phase 3 TTS/ASR: NOT STARTED. MediaPipe audio compatibility not yet checked.
- Phase 4 UnifiedEngineCoordinator: NOT STARTED.
- Research docs `01_`–`10_` in the Drive folder have not been read in this chat.
- Local Dream (CC BY-NC 4.0) and Edge Gallery archives are downloaded to `_sources/` only; not extracted, not read, and must not be copied. `_sources/` is untracked and must not be committed.

## CI results
- `0731c8d` (recovery commit): `build` failed on MNN compile errors in `mnn_engine.cpp` (VARP `!` and out-of-scope `latent`). Detekt, CodeQL, Analyze (actions/c-cpp/python) passed. Android Lint failed as a knock-on effect of the native build failure. Qodana was still running.
- `2749781` (fix: `get()` null checks, `latent` hoisted): pushed. Detekt, CodeQL, Analyze (actions/c-cpp/python) passed. `build`, `qodana` and `Android Lint` still IN_PROGRESS at last poll; results pending.
- Phase 1 gate is NOT yet satisfied: it needs `build`, `qodana`, `Android Lint`, Detekt, CodeQL and Static Analysis green on one commit.

## Known blockers
- Physical-device proof is pending for every image, VQA, TTS and ASR feature. CI success is not device proof.
- Remaining research documents and the Phase 1 spec (`02_IMAGE_ENGINE_CODEX_PROMPT.md`) need reading before claiming spec coverage.

## Exact next actions
1. Commit the staged recovery and this handoff as one scoped commit.
2. Push `feat/v3.0.0-complete` and open a dev PR against `main`.
3. Check the four CI workflows on that exact commit (Build Android APK, Static Analysis, Qodana, CodeQL), reading full logs on any failure.
4. Read `02_IMAGE_ENGINE_CODEX_PROMPT.md` and compare its acceptance list against the engine code; fix gaps only after CI results.
