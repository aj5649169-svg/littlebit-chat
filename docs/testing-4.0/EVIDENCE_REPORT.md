# Testing 4.0 — Evidence Report

Base commit: `afa1eec` (matches `feat/testing-4.0` at push time). Scope: this batch only.
Status legend: `PASS` verified by a run, `CI` run only in GitHub Actions, `NOT RUN` not executed, `NOT DONE` not implemented, `BLOCKED` needs an external input.

## 1. Ownership and lease safety
| Item | Status | Evidence |
| --- | --- | --- |
| `beginUse` result checked in image render | PASS (source) | `ChatViewModel.kt` ~922–931 |
| Refused image render never touches native state | PASS (source) | same block, `return@launch` before native call |
| Image `finally` defers refused release | PASS (source) | `ChatViewModel.kt` ~970–981 |
| Deferred recovery on every release path | PASS (source) | `claimEngine` ~2532, `releaseEngine` ~2562, `retryDeferredReleases` ~2588 |
| Deferred release never forced while a use is open | PASS (source) | `retryDeferredReleases` |
| Unreadable authority fails closed | PASS (JVM test) | `EngineCoordinatorTest` — **CI only** |
| Only exact success code counts | PASS (JVM test) | `EngineCoordinatorTest` — **CI only** |
| Speech does not use coordinator | PASS (source audit) | `OfflineAsrController` |

Limit: Kotlin cannot be compiled locally. All JVM tests above run in CI only and are NOT RUN here.

## 2. Actual Rust execution
| Item | Status | Evidence |
| --- | --- | --- |
| C harness against the static library | PASS | `rust/littlebit-core/tests/abi/owner_abi_harness.c`; 27/27, exit 0; `docs/testing-4.0/evidence/rust-owner-abi-runtime.txt` |
| Rust unit tests | PASS | `cargo test --release`: 64 passed, 0 failed at that batch's commit. The crate now holds 88 unit `#[test]` plus `tests/property.rs`; the count is re-established by `rust-core.yml`, not by this historical line. |
| Clippy | PASS | `cargo clippy --all-targets --release -- -D warnings` clean |
| Format | PASS | `cargo fmt --all -- --check` |
| JNI export parity | PASS | `scripts/verify-jni-exports.py`: 39 declared externals exported |
| Packaged `lb_*` symbols | PASS (archive) | 25 distinct symbols in `libllama_jni.so` (earlier CI runs) |
| Rust executes inside the Android app on a device | NOT RUN | no device access |

## 3. Feature work (T40–T49)
| Task | Status | Notes |
| --- | --- | --- |
| T40 release APK breakdown | BLOCKED | needs `full-build` label on draft PR #39; debug baseline only (`BASELINE.md`) |
| T40 performance | NOT RUN | needs hardware |
| T41 hardware-adaptive profiles | PARTIAL | planner caps exist; no new tuning this batch |
| T42 response architecture | PARTIAL | no further change identified |
| T43 retrieval / prompt budget | PARTIAL | `PromptBudget.allocation` + prompt loop enforcement (`ChatViewModel.kt` ~3728–3832), CI tests |
| T43 semantic search | NOT DONE | no embedding model in repository |
| T43 KV cache | PARTIAL | disk persistence manual-only; restore fails closed (`tryWarmKvCache` ~5130) |
| T44 model/projector compatibility | PARTIAL | see `COMPATIBILITY.md` |
| T45 memory arbitration | PARTIAL | Rust ownership authority; prewarm/benchmark memory arbitration NOT DONE |
| T46 model-driven bounded tools | IMPLEMENTED + CI-VERIFIED | `ToolProtocol.kt` publishes the protocol, extracts exactly one fenced block (truncated/empty/doubled refused) and formats the observation; `ChatViewModel.send` strips the request, appends the real observation as the next user turn and regenerates from it, bounded by `MAX_ROUNDS=1`, the stop flag and the transaction; `ToolOrchestrator.kt` keeps strict JSON, typed specs, approver gate, `MAX_STEPS=4`, 10 s timeout, 1024-char cap; `/calc` keeps `ToolCallBudget` as the cross-message cap. Regenerate/continue strip any block. Tests: `ToolOrchestratorTest` 11 + `ToolProtocolTest` 11. Kotlin not compiled locally. |
| T47 multimodal optimisation + ASR stages | IMPLEMENTED + CI-VERIFIED | ASR: `MediaPipeAsrEngine.workerLoop` times `transcribe`/`flush`/`prewarm`, reports via `onStages` + `Log.d`, and skips the warm-up inference for a cancelled session; `OfflineAsrController` records `ASR_STAGES`. Vision: `applyOrientation` scales to `preRotationSize` before the EXIF matrix (one fewer full-size ARGB frame) with the same fitted geometry for all eight orientations. TTS synth/play timing retained. Tests: `MultimodalBudgetTest` 6 + `VisionImagePreprocessorTest` new pre-rotation case. Device latency NOT RUN. |
| T47 device timing | NOT RUN | needs hardware |
| T48 measured presets and hardware tuning | IMPLEMENTED + CI-VERIFIED | `MeasuredProfile.kt`: `PresetMeasurement`, versioned codec that drops undecodable/non-finite records, `PresetAutotuner.select` (measured wins only for the exact hardware/model identity, then clamped by live safety) and `record` (higher score wins; newer run on a tie). `ChatViewModel.load` consults it before the heuristic; `ChatViewModel.benchmark` writes the measurement under the identity cached at load. Tests: `PresetAutotunerTest` 8 + `PresetRecommenderTest` 12. Measured gains NOT RUN. |
| T48 store invalidation on device | NOT RUN | needs Android `Context` |
| T49 regression and stability | IMPLEMENTED + CI-VERIFIED (automated); device stress NOT RUN | Tool round cancellation at every boundary + send-transaction ownership; ASR/TTS release still close the native model exactly once; `onSystemMemoryPressure` keeps freeing speech bundles first; vision peak memory reduced by one full-size frame; preset identity includes GPU family, backend, config and engine build. Rust 64 tests + C harness PASS; Kotlin tests via CI; device stability NOT RUN. |
| CI evidence (T46–T49 batch) | CI-VERIFIED | Push `9fc5e40`: Build Android APK run `47492504006` (job `145588202090`) success — `Test and build debug APK` 07:10:31–07:15:41 running `testOfflineDebugUnitTest`, `testStandardDebugUnitTest`, both compiles and both debug APKs, then native-link and JNI-export verification; Rust policy core `47492503963` success; Static analysis `47492503994` Detekt + both-flavor lint success; CodeQL `47492504026` actions/python/java-kotlin success (both editions compiled 07:11:06–07:14:33); Qodana `47492503962` success. CodeQL `c-cpp` `47492504026` job `145588357478` success (07:09:03–07:24:05). All five PR workflows are green on `9fc5e40`. |

## 4. Security and Qodana
- Qodana: 88 SARIF results reconciled by category (`QODANA_TRIAGE.md`). CI run 47317134728 (1124 problems) reconciled by category only; per-problem list not in the repository → NOT DONE for per-item closure.
- CI for `fc35dd6`: Rust policy core run 47331953228 success; Qodana run 47331953224 success; CodeQL Advanced run 47331953227: Analyze (java-kotlin), (python), (actions) and (c-cpp) all success (c-cpp job 145037562617 completed 12:26:44Z). This is CI on the feature branch only; no alert closure is claimed from it.
- CodeQL: `main` 7 open c-cpp alerts itemised (63–69); alert 1 closed (fixed). Remaining 59 open alerts are not in the readable export → PARTIAL (`SECURITY_TRIAGE.md`).
- `.cxx` exclusion needs a protected `codeql.yml` edit → BLOCKED on owner approval.

## 5. Competitor research
Eight projects reviewed with source URLs in `RESEARCH.md`: ChatterUI, PocketPal, Google AI Edge Gallery / LiteRT-LM, MNN, MLC LLM, SmolChat, llama.cpp, Candle.

## 6. Device-testing limits (separate)
Not verified on hardware: tokens/s, TTFT, memory, thermal behaviour, Realme P3 Ultra / Mali behaviour, the release APK size breakdown, and whether Rust runs inside the app on a device. No device-verified claim is made anywhere in this batch.

## 7. Verification run in this batch
- `cargo fmt --all -- --check`, `cargo clippy --all-targets --release -- -D warnings`, `cargo test --release` (64 passed), C harness (27 PASS), `scripts/verify-jni-exports.py`, `git diff --check`. Results recorded in the ledger.
- Kotlin: not compiled locally (AGENTS.md: no local JDK/SDK). CI is the executor.
