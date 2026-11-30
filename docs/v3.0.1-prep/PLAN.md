# LittleBit Chat v3.0.1 — Preparation Plan and Ledger

Status: **planning only**. No runtime code changed on this branch.
Branch: `feat/v3.0.1-prep` (from `4561b2d`, the verified v3.0.0 handoff commit on `feat/v3.0.0-complete`).
`main` is not touched. Nothing is merged or published from this branch.

Sources: Google Drive research folder `OfflineAI/Freebuff research` (files `03_VISION_IMPLEMENTATION.md`, `04_TTS_AND_VOICE_IMPLEMENTATION.md`, `10_IMPLEMENTATION_RISKS.md`). Local copies live in the untracked `_sources/drive/` folder and are not committed.

## 1. Priorities

1. **libmtmd vision** (`llama.cpp` multimodal projector), highest priority.
2. **Offline TTS** upgrades (neural and platform paths).
3. **Offline ASR** upgrades (rolling dictation, optional neural ASR).

## 2. Verified facts (checked this session)

| # | Claim | Evidence | Status |
|---|---|---|---|
| F-1 | Pinned llama.cpp is `6aee50801d091f78b3baacd505f5e95d8e8f6838` | `git ls-tree HEAD third_party/` shows the gitlink | Verified |
| F-2 | `tools/mtmd/` exists upstream at that pin (`mtmd.h`, `CMakeLists.txt`, `mtmd-model.cpp`) | raw.githubusercontent.com returned HTTP 200 for all three | Verified upstream |
| F-3 | `mtmd.h` exposes `mtmd_init_from_file`, `mtmd_bitmap_init(nx, ny, rgb)`, `mtmd_support_vision`, `mtmd_default_marker`, `mtmd_context_params` with `use_gpu`, `warmup`, `image_max_tokens` | `mtmd.h` lines 109–144, 202 | Verified upstream |
| F-4 | Local `third_party/llama.cpp` and `third_party/MNN` are **empty** in this workspace, so the libmtmd source cannot be built or read locally | `ls third_party/llama.cpp` empty | Verified (limitation) |
| F-5 | `NativeEngine` struct is at `llama_jni.cpp:59` and `llama_jni.cpp` has 1759 lines | `grep`, `wc -l` | Verified |
| F-6 | `llama_jni` links `llama log android ${ANDROID_VULKAN_LIBRARY}`; `mtmd` is not linked yet | `android-app/app/src/main/cpp/CMakeLists.txt:139-143` | Verified |
| F-7 | Kotlin `2.0.21`, AGP `8.7.3` | `android-app/build.gradle.kts:3-6` | Verified |
| F-8 | `LlamaJni.kt` and `SdNative.kt` declare `external fun` (35 declarations in total) | grep | Verified |

## 3. Blueprint claims NOT yet verified (must be checked before coding)

| # | Claim | Why it matters | Status |
|---|---|---|---|
| U-1 | libmtmd is "already vendored" (the blueprint's wording) | Only upstream is verified; local submodule is empty, so the CMake `add_subdirectory` path must be confirmed in CI | [NOT DONE] — needs CI build |
| U-2 | `mtmd` file opening works with the Android SAF fd path (`0002-android-saf-fd.diff`) | Determines whether the mmproj must be staged to `filesDir` | [NOT DONE] — needs `third_party` read in CI, or staging decision |
| U-3 | `ChatSql.DATABASE_VERSION` 2→3, `ChatDb.kt:59-75` migration | Line refs not checked in this session | [NOT DONE] |
| U-4 | `GgufHeader` can read `general.architecture == "clip"` from mmproj | Guards the projector slot | [NOT DONE] |
| U-5 | `mediapipe tasks-audio:1.2.0` compiles under Kotlin `2.0.21`, is 16 KiB aligned, and adds no INTERNET permission | Gate for TTS/ASR plan A | [NOT DONE] — Day-1 CI smoke branch required, owner approval for new Gradle dep |

## 4. Scope and boundaries (from AGENTS.md and the research risk register)

- No local compilation. Verification runs only in GitHub Actions.
- `offline` flavor: no `INTERNET` or `ACCESS_NETWORK_STATE`. Networking stays in `src/standard/`.
- No edits to `third_party/`, `scripts/apply-patches.sh`, or `.github/workflows/` without scoped owner approval.
- No new Gradle dependencies without scoped owner approval (this includes `tasks-audio`).
- Local Dream is CC BY-NC 4.0. Its code is not copied (R-07). Only `alibaba/MNN` (Apache-2.0) and public math are referenced.
- Edge Gallery's ML Kit backends are excluded (Play Services, not offline, and the device is not on the allowlist — R-series in `04`).
- Ledger `[x]` only with file:line and a CI run. Otherwise `[NOT DONE]` with a blocker.

## 5. Vision (libmtmd) work plan

| ID | Item | Files (planned) | Status |
|---|---|---|---|
| V-1 | Add `mtmd` target via `add_subdirectory(${LLAMA_CPP_DIR}/tools/mtmd)` with `MTMD_VIDEO OFF`; link `mtmd` into `llama_jni` | `android-app/app/src/main/cpp/CMakeLists.txt` | [NOT DONE] — blocked: `third_party` edit and CI verification |
| V-2 | JNI: `nativeLoadProjector`, `nativeUnloadProjector`, `nativeSupportsVision`, `nativeGenerateMultimodal`, with cancel checks between chunks | `llama_jni.cpp`, `LlamaJni.kt`, `scripts/verify-jni-exports.py` | [NOT DONE] |
| V-3 | `mmproj` GGUF guard (`general.architecture == "clip"`) and `ModelInfo` vision fields | `GgufHeader.kt`, `engine/LlmEngine.kt:3-9` | [NOT DONE] |
| V-4 | Kotlin preprocessing: `inJustDecodeBounds`, longest edge ≤ 896 px, EXIF via `android.media.ExifInterface`, RGB24 ≤ 2.4 MB, max 2 images/turn | new `VisionImagePreprocessor.kt` | [NOT DONE] |
| V-5 | Attachments in DB: thumbnails in `filesDir/attachments/<chatId>/`, `attachments_json` column, v2→v3 migration, orphan cleanup on delete | `ChatDb.kt`, `ChatSql` | [NOT DONE] — depends on U-3 |
| V-6 | Composer: attach button (48 dp), Gallery via `PickVisualMedia`, disabled state without mmproj | `ChatScreen.kt` | [NOT DONE] |
| V-7 | Disable speculative pre-warm when images are attached | `ChatViewModel.kt` (guard near existing `attachment != null`) | [NOT DONE] |
| V-8 | Mali: keep projector on CPU by default; retry CPU on Vulkan init failure | `llama_jni.cpp` | [NOT DONE] |

Token budget: `image_min_tokens 128`, `image_max_tokens 512` as the blueprint proposes. Both fields are verified in `mtmd.h` (`image_max_tokens`); `image_min_tokens` is not yet checked and is [NOT DONE].

## 6. TTS work plan (after vision)

| ID | Item | Status |
|---|---|---|
| T-1 | Unified `TtsService` contract and queue, separate synthesis from playback | [NOT DONE] |
| T-2 | `TtsPlaybackController`: pause/resume, speed via `PlaybackParams` (API 23+), sentence prefetch, `ACTION_AUDIO_BECOMING_NOISY`, audio focus | [NOT DONE] |
| T-3 | Text normalizer: abbreviation-safe split, emoji verbalization, skip `<think>` and code fences | [NOT DONE] |
| T-4 | Plan A (Kokoro via `tasks-audio`) gated by U-5; Plan B = Android `TextToSpeech` upgrade (no new dep) | [NOT DONE] — blocked on U-5 and owner approval |
| T-5 | Unload neural TTS on `TRIM_MEMORY_RUNNING_CRITICAL` and during Image Studio | [NOT DONE] |

## 7. ASR work plan

| ID | Item | Status |
|---|---|---|
| A-1 | Rolling dictation for `SpeechRecognizer` (restart on brief pauses), keep `EXTRA_PREFER_OFFLINE` | [NOT DONE] |
| A-2 | PCM capture with amplitude flow for the mic waveform; release `AudioRecord` in `finally` | [NOT DONE] |
| A-3 | Optional Parakeet via `tasks-audio` (~614 MB model); never store raw mic PCM on disk | [NOT DONE] — blocked on U-5 and owner approval |

## 8. Risks carried forward (from `10_IMPLEMENTATION_RISKS.md`)

R-01 LiteRT-LM avoided (Kotlin metadata blocker). R-02 tasks-audio gate. R-04 Mali Vulkan vs OpenCL contention (never run concurrently). R-06 vision token explosion (capped). R-08 `INTERNET` leakage (`verifyOfflineReleaseManifest` must stay active). R-10 16 KiB page alignment (verify every `.so` with `llvm-readelf`).

## 9. Test and acceptance (device acceptance is owner-only)

- CI: APK build, static analysis, JNI export verification, offline manifest check, 16 KiB alignment check.
- Owner device list (Realme P3 Ultra): load Qwen2.5-VL-3B Q4_K_M + mmproj F16, two-turn VQA on one photo, Cancel during ViT encode, no OOM or Vulkan abort; audible TTS; offline ASR; engine switching; stable chat.
- Nothing in this ledger is marked as device-verified. Device results are owner-reported only.

## 10. Next steps

1. Owner approves scoped edits to `third_party/`, the workflow, and the `tasks-audio` Gradle dependency, if they want V-1 and U-5 done.
2. Confirm U-1 through U-5 in a CI-only branch, not locally.
3. Implement V-3 and V-4 first, since they touch no native code.
