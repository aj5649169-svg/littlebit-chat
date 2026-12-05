# Testing 4.0 — task ledger

Repository: `aj5649169-svg/littlebit-chat`
Working branch: `feat/testing-4.0` (local work branch `t44-t45-work`)
Push target: `feat/testing-4.0` (remote was `afa1eec`; `main` is not touched)
Baseline for the Qodana SARIF: `5fd63ce` (current `main` at the time it was produced).

Status vocabulary:

| Mark | Meaning |
|---|---|
| `IMPLEMENTED` | Code written and reviewed by reading. Not compiled or executed locally. |
| `HOST-VERIFIED` | A tool ran on this host and passed (Rust tests, C harness, lint script). |
| `CI-VERIFIED` | GitHub Actions ran on the exact commit. Filled in only after CI finishes. |
| `DEVICE-VERIFIED` | Ran on physical hardware. None so far. |
| `NOT RUN` | Written but never executed. |
| `NOT DONE` | Not written, or infeasible in this repository. |
| `BLOCKED` | Needs an external permission or artifact. |

Local toolchain limits: this host has Python and Git only. No JDK, Android SDK, NDK, CMake, Gradle or Rust toolchain (AGENTS.md forbids installing them). Kotlin compiles, JVM tests and `cargo fmt/clippy/test` run only in CI; the earlier C ABI harness evidence is recorded in `evidence/`.

## P0 — security and quality

| ID | Task | Status | Evidence |
|---|---|---|---|
| P0-SEC-01 | CodeQL inventory | `DONE` | `feat/testing-4.0` had 0 open alerts; `main` has 7 (`.cxx` generated files and `third_party/`). `SECURITY_TRIAGE.md`. |
| P0-SEC-02 | Rule-level review of reachable findings | `IMPLEMENTED` | `SECURITY_TRIAGE.md`. |
| P0-SEC-03 | `Application backup allowed` in `third_party/` | `IMPLEMENTED` (disposition) | `android-app/settings.gradle.kts` includes only `:app` and `:image-runtime`. `SECURITY_TRIAGE.md`. |
| P0-SEC-04 | Backup and extraction rules cover chats, keys, diagnostics | `IMPLEMENTED` | `AndroidManifest.xml` (`allowBackup="false"`), `res/xml/backup_rules.xml`, `res/xml/data_extraction_rules.xml`. Not compiled locally. |
| P0-QD | 88 Qodana SARIF results (QD-001…QD-088) | `IMPLEMENTED` | `QODANA_TRIAGE.md`, one row per result. |
| P0-QD-076 | `network_security_config` unresolved (SARIF `error`) | `IMPLEMENTED` (scanner false positive) | File at `android-app/app/src/standard/res/xml/network_security_config.xml`. Documented, not suppressed. |
| P0-CI-1124 | 1124 problems in CI run 47317134728 | `PARTIAL` | Category reconciliation in `QODANA_TRIAGE.md`. The per-problem list is not in the repository, so it cannot be matched line by line. |

## T40 — baseline and performance

| ID | Task | Status | Evidence |
|---|---|---|---|
| T40-BASE | Debug APK breakdown | `HOST-VERIFIED` (measured from CI artifact) | `BASELINE.md`: offline 96.72 MiB, standard 97.21 MiB, DEX 63.8 %, native 35.4 %, `libllama_jni.so` 43.03 MiB (artifact run 15829908493). |
| T40-REL | Release APK breakdown | `BLOCKED` | Needs the `full-build` label on draft PR #39. Not triggered, per instructions. |
| T40-PERF | Tokens/s, TTFT, memory, thermal | `NOT RUN` | Needs a physical device. |
| T40-ARCH | Rust runtime decision | `IMPLEMENTED` | `ADR-001-rust-policy-core.md`. |

## Workstreams

| ID | Task | Status | Evidence |
|---|---|---|---|
| T41 | Hardware-adaptive inference | `IMPLEMENTED` (host Rust/Kotlin offline; CI pending; device `NOT RUN`) | Native cap probe (`nativeProbeCapabilities`: Vulkan family/NEON/dotprod/i8mm/SVE), effective config (`nativeEffectiveConfig`), split decode vs prefill thread pool (`nativeSetThreadPool`), `device.rs` + `InferencePlanner.kt` synced via shared `t41_policy_vectors.csv`, `ThermalHysteresis`, boundary RAM/thermal refresh (`ChatViewModel`), safety-clamped `PresetProfile` invalidation across backend/config/version. Mali/Gemma4 guards intact. |
| T42 | Incremental stream splitting | `IMPLEMENTED` (CI pending; device `NOT RUN`) | `stream.rs` + `ffi.rs` (`Utf8Decoder` + code-fence/inline-code aware `TagSplitter` + channel/thought/control tokens), stack-buffered `rust_bridge.cpp`, `llama_jni.cpp` channel & tail flush fix, `StreamSegmenter.openResilient` mid-stream recovery, `TokenCoalescer.appendAndDrainDelta` 32ms batching, `ChatViewModel` multi-block reasoning duration + `ReplyTiming.thinkingMs` persistence, `V4Markdown` memoized streaming/math/charts/wide tables, shared `t42_stream_vectors.tsv`. |
| T43 | Context window and budget enforcement | `IMPLEMENTED` (CI pending; device `NOT RUN`) | Authoritative `ContextPlanner` using `PromptBudget.allocation` (`context.rs`) + real `engine.countTokens`, bounded `LexicalContextRetriever` (`RetrievalMode.LEXICAL`, never labeled semantic), incremental `ChatSummary.selectIncrementalFold`, complete KV fingerprint/signature (`customTemplate`, `thinkingBudget`, projector, FA, mmap, effective KV type), `KvCacheStore.prune` disk byte cap + manual-only persistence preserved, shared `t43_context_vectors.csv`. Semantic embeddings: `NOT DONE` (causal chat GGUFs only; interface `LocalEmbeddingProvider` documented in `RESEARCH.md`). |
| T44 | GGUF pre-flight and projector compatibility | `IMPLEMENTED` (Kotlin/Rust compile + JVM tests via CI pending); device model matrix `NOT RUN` | `model.rs` now validates metadata, duplicate keys, tensor table, checked arithmetic, alignment and tensor bounds; `validate_window` distinguishes `Incomplete` (-7, prefix ended, inconclusive) from `Truncated` (-2, file itself broken). `lb_gguf_inspect` + `nativeGgufInspect` return flags, compatibility bits, geometry and `general.file_type`; ABI `0x0004_0200`. `ModelValidation.kt` maps the report to actionable messages and is wired into `loadFromFile` (before `releaseModel()`), `attachProjector`/`registerProjector`, `ModelApproval.HeaderSummary`, SAF/direct/copy paths. Ordinary GGUF and LittleBit Q1_0 accepted; projector-as-text, text-as-projector, diffusion-as-text, retired quant slots (5/6/33/34/35) and an implausible tensor type (-12) refused. `COMPATIBILITY.md` lists residual limits. |
| T45 | Memory budgeting and arbitration | ownership `HOST-VERIFIED` (C ABI harness, 27/27); role budgeting `IMPLEMENTED` (JVM tests via CI pending); prewarm/benchmark arbitration beyond admission gating `NOT DONE` (admission at `ChatViewModel.kt` 4722 benchmark, 4832 prewarm; no further arbitration in this batch) | One authority: `scheduler::Ownership` behind `lb_owner_*`. Kotlin uses `Native` when the handle is non-zero and a `Mirror` otherwise. Unreadable state and `-1` answers fail closed. Engine claims covered: chat, image, vision, prewarm, benchmark, compaction, prompt lab, model load, KV save (`ChatViewModel.kt` claim sites). Deferred hand-backs retry on every release path (claim, release, image `finally`). `RamBudgetEstimator.admit` now gates prewarm, benchmark, vision, image, TTS and ASR with per-role overhead and low-memory/headroom rules; image decides before releasing the chat model; TTS/ASR fall back instead of risking a kill. |
| T46 | Bounded tool orchestration | `IMPLEMENTED` (JVM not compiled locally; CI: Static analysis green on `7788eb7` after Detekt fix, run 47487065823; Kotlin unit tests not in these workflows) | `plugins/ToolOrchestrator.kt`: model emits one strict JSON request (`MiniJson.parse`, rejects trailing/truncated), validated against a typed `ToolSpec` (unknown/missing keys, wrong kinds, overlong strings, non-finite numbers refused). Sensitive tools need a `ToolApprover` decision; a model `approved` field is ignored. Caps: `MAX_STEPS=4`, `TURN_TIMEOUT_MS=10000`, `MAX_REQUEST_CHARS=1024`; cancellation checked at each step boundary; results clamped by `ToolCallBudget.clampResult` and kept in a separate `Trace`. `/calc` routed through `runTurn` in `ChatViewModel.kt` (~2990–3015) with `ToolCallBudget.decide` kept as cross-message cap. Tests: `ToolOrchestratorTest.kt` (11). Only the calculator is registered; no shell, network or file tools added. |
| T47 | Multimodal optimisation | `IMPLEMENTED` (not compiled locally; CI: Static analysis green on `7788eb7`; Kotlin unit tests not in these workflows) | `MultimodalBudget.describe(width,height,decodeMs,convertMs)` logged per vision turn (`ChatViewModel.kt` ~782–798 image-generation stages; `VisionImagePreprocessor.kt` ~220–226 vision stages). `VisionImagePreprocessor.toRgb` reuses a per-thread `IntArray` (`scratchFor`); decode and convert are timed separately. New: `MultimodalBudget.describeStages(operation, stages)` pure formatter (clamps negatives) used by `MediaPipeTtsBackend.speak` (~147–190) for synth/play timing. `MultimodalBudgetTest.kt` (6 tests). ASR stage metrics `NOT DONE`: the `MediaPipeAsrEngine.kt` `workerLoop` (~220–300) has no stage hook, and adding timing there was not compiled or verified. Measured latency: `NOT RUN`. |
| T48 | Automatic preset selection, persistence, invalidation | heuristic presets `IMPLEMENTED` (not compiled locally; CI: Static analysis green on `7788eb7`; Kotlin unit tests not in these workflows); measured autotuning `NOT DONE` | `PresetRecommender.kt` (pure heuristic). `PresetProfile.kt`: versioned Base64url codec (`java.util.Base64`, runs on the JVM) and SharedPreferences store (`littlebit_preset_profiles`), invalidated on hardware/model mismatch. Load path `ChatViewModel.kt` ~2352–2381 applies presets as `min` caps; save at ~2365 stores only the heuristic `livePreset`. Tests: `PresetRecommenderTest.kt` (12). NOT DONE: `vm.benchmark` (`ChatViewModel.kt` ~4683–4742) records a per-turn `BenchmarkScore` in diagnostics (~4451) but never writes a `PresetProfile`. Linking a measured result to a profile needs a benchmark-to-`CandidatePreset` mapping that cannot be run or verified without a device. Rust `bench.rs` (median, percentile, score, best) exists but is not connected to profile selection. Store invalidation needs an Android `Context` and cannot be JVM-tested: documented limit. Measured gains: `NOT RUN`. |
| T49 | Regression and stability | host fixtures + C ABI 27/27 and JNI parity `HOST-VERIFIED`; JVM suite `IMPLEMENTED`, not run by CI workflows (APK workflow excluded by policy); device stress and lifecycle `NOT RUN` | Logs: `evidence/rust-owner-abi-runtime.txt`. Rust scheduler unit tests (8) cover arbiter generation, phase and stop, and ownership handles. Device instrumentation, cross-device matrix and stress runs: `NOT RUN`. |
| RUST-CORE | Rust crate, C ABI, JNI shim, CMake hook | `IMPLEMENTED` (CI pending) | `cargo fmt --check`, `cargo clippy --all-targets --release -D warnings`, `cargo test --release` run via CI; `scripts/verify-jni-exports.py` OK (42 declared externals). |

## Competitor research

`RESEARCH.md`: ChatterUI, PocketPal, Google AI Edge Gallery / LiteRT-LM, MNN, MLC LLM, SmolChat, llama.cpp, Candle. Each row has a source URL. Drive archives were not read (no credential).

## Blockers

- T40 release APK and all performance numbers: `full-build` label (not applied) and a physical device.
- Kotlin compile and JVM tests: CI only.
- Semantic embeddings: no embedding model in the repository.
- Google Drive reference folder: no credential.
- CodeQL `.cxx` exclusion: needs a `codeql.yml` edit, a protected path that needs owner approval.
- Qodana per-problem list for the 1124 CI findings: not in the repository.
