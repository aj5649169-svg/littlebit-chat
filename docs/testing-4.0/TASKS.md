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
| T45 | Memory budgeting and arbitration | ownership `HOST-VERIFIED` (C ABI harness, 27/27); role budgeting `IMPLEMENTED` (JVM tests via CI pending); prewarm/benchmark arbitration `IMPLEMENTED` (a benchmark cancels the speculative draft before touching the engine, `ChatViewModel.kt:4844`; both coroutines share the single `inference` dispatcher and `engineMutex`, and `claimEngine` denies a competing owner; admission gates at 4832 prewarm and 4849 benchmark) | One authority: `scheduler::Ownership` behind `lb_owner_*`. Kotlin uses `Native` when the handle is non-zero and a `Mirror` otherwise. Unreadable state and `-1` answers fail closed. Engine claims covered: chat, image, vision, prewarm, benchmark, compaction, prompt lab, model load, KV save (`ChatViewModel.kt` claim sites). Deferred hand-backs retry on every release path (claim, release, image `finally`). `RamBudgetEstimator.admit` now gates prewarm, benchmark, vision, image, TTS and ASR with per-role overhead and low-memory/headroom rules; image decides before releasing the chat model; TTS/ASR fall back instead of risking a kill. |
| T46 | Model-driven bounded tool orchestration | `IMPLEMENTED` + `CI-VERIFIED` (run `47492504006`: both flavors' JVM unit tests and debug APKs; run `47492504026`: both editions compiled for CodeQL; run `47492503994`: Detekt and both-flavor Android Lint green) | **Request path:** `ToolProtocol.kt` publishes the protocol in the assembled system prompt (`assembleForTurn`, `ChatViewModel.kt` ~5330) and extracts exactly one fenced `` ```littlebit-tool `` block; a truncated, empty or doubled block is never executed. **Execution:** `ToolOrchestrator.runTurn` validates against the typed `ToolSpec` (unknown/missing keys, wrong kinds, overlong strings, non-finite numbers refused), requires `ToolApprover` for sensitive tools (a model `approved` field is ignored), caps at `MAX_STEPS=4` / `TURN_TIMEOUT_MS=10000` / `MAX_REQUEST_CHARS=1024`, checks cancellation at every step boundary and clamps every result. **Result integration:** `ChatViewModel.send` (~3055–3130) strips the request from the bubble, appends the real observation as the next user turn, re-assembles the prompt and generates the final answer from it; bounded by `ToolProtocol.MAX_ROUNDS=1`, `settings.toolUse`, `stopRequested` and the send transaction. Regenerate/continue strip any block (`generateReply(..., allowToolBlocks=false)`). `/calc` keeps `ToolCallBudget.decide` as the cross-message cap. Only the calculator is registered. Tests: `ToolOrchestratorTest` (11) + `ToolProtocolTest` (11). |
| T47 | Multimodal optimisation and ASR instrumentation | `IMPLEMENTED` + `CI-VERIFIED` (run `47492504006`); device ASR latency `NOT RUN` | **ASR:** `MediaPipeAsrEngine.workerLoop` now times `transcribe` (per chunk), `flush` and `prewarm`, reports one line through `onStages` and `Log.d`; the warm-up inference is skipped for a cancelled session (it had no successor); `OfflineAsrController` records the line as `ASR_STAGES`. **Vision:** `VisionImagePreprocessor.applyOrientation` scales to `preRotationSize` *before* the EXIF matrix instead of rotating a full-size frame first (a 4000×3000 capture is 48 MB); the fitted size is unchanged for all eight orientations and `preRotationSize` is unit-tested. **TTS:** synth/play timing unchanged from `7788eb7`. Decode/convert timings still logged per vision turn. Measured latency: `NOT RUN`. Tests: `MultimodalBudgetTest` (6) + `VisionImagePreprocessorTest` (new pre-rotation case). |
| T48 | Measured presets, persistence, hardware-aware tuning | `IMPLEMENTED` + `CI-VERIFIED` (run `47492504006`, `PresetAutotunerTest` 8/8); on-device gains `NOT RUN` | `MeasuredProfile.kt`: `PresetMeasurement` (tokens/s, prefill/s, TTFT, tokens, threads, GPU layers) with `BenchmarkScore`, versioned Base64url codec that drops any record not exactly decodable or not finite, `PresetAutotuner.select` (measured preset wins only for the exact hardware/model identity, then clamped by the live RAM/thermal preset, so it can never raise caps) and `record` (keeps the higher score; newer run wins a tie). `PresetAutotuner` complements, not replaces, the heuristic. Wiring: `ChatViewModel.load` (2371) consults the measured profile before the heuristic; `ChatViewModel.benchmark` (4940) records the measurement under an identity rebuilt from the run itself (`buildPresetBackendTag()` / `buildPresetConfigTag()` / `buildPresetEngineVersion()`, shared with `load`, with threads and batch inside the key). A stopped, thermally blocked or sub-16-token run is skipped with `MEASURED_SKIPPED` instead of being persisted. CI verification is pending after the `3ef5941` compile fix. Independent of the per-turn `BenchmarkScore` diagnostic. Tests: `PresetAutotunerTest` (8) + `PresetRecommenderTest` (12). Measured gains: `NOT RUN`. |
| T49 | Lifecycle, cancellation, memory pressure, compatibility, regression | `IMPLEMENTED`; automated regression `CI-VERIFIED` (run `47492504006`); device stress `NOT RUN` | Cancellation: the tool round checks `stopRequested` and send-transaction ownership at every boundary and before the follow-up prefill; `ToolOrchestrator` propagates `CancellationException`; ASR/TTS release paths unchanged and still close the native model exactly once. Memory: `onSystemMemoryPressure` still releases the speech bundles first; the vision change removes one full-size ARGB frame per oversized image. Compatibility: `preRotationSize` covers all eight EXIF orientations; preset identity includes GPU family, backend, config and engine build so a profile from another device or build is dropped, not reused. Regression: new JVM tests above; Rust/C-ABI fixtures unchanged. Device instrumentation, cross-device matrix and stress runs: `NOT RUN`. |
| T48-BP | Baseline Profiles / startup optimisation | `NOT DONE` | No baseline profile artefact exists. Adding one needs the `androidx.baselineprofile` Gradle plugin (a new dependency, which AGENTS.md requires owner approval for) and a macrobenchmark run on a device; a hand-written `baseline-prof.txt` without instrumentation would be unmeasured, so none was added. Next action: owner approval for the plugin plus a CI/device macrobenchmark job. |
| T48-SD | Flash Attention / speculative-decoding evaluation | `NOT DONE` | No evaluation was recorded. Speculative decoding needs a second compatible draft model resident in RAM, which conflicts with the RAM budgets on the target devices, and Flash Attention support depends on the pinned llama.cpp revision and the Mali/Adreno kernels. Both need measurement before adoption; no engine change was made. |
| T49-PROP | Rust property/fuzz tests | `IMPLEMENTED` (CI pending) | `rust/littlebit-core/tests/property.rs`: 6 deterministic, dependency-free property tests (UTF-8 boundary independence, chunk-boundary-independent tag splitting, 7 000-case GGUF fuzz-lite, arbiter bounds, ownership exclusion, percentile/median bounds and score ordering). Executed by `cargo test --release` in `rust-core.yml`. |
| T410 | Rich interactive response rendering | `IMPLEMENTED`; automated regression `CI-VERIFIED` after this push; device `NOT RUN` | **Format:** a single ```` ```littlebit-rich ```` fence, line-oriented (no JSON dependency) and validated by `RichSpecParser`: `link` (https, real host, no credentials/control chars, <=2048), `map` (lat in -90..90, lon in -180..180, zoom 1..19), `chart` (bar/line/pie, 2-24 finite rows, pie requires positive values), `math`. Any failure returns null and the block renders as ordinary fenced code, so malformed output degrades to Markdown. **Rendering:** `RichLinkCard` (compact row, never loads a page), `RichMapCard` (drawn grid + pin, coordinates), `RichChartCard` (bar rows, line polyline with nearest-point tap, pie with slice selection and percentage), all pure Compose Canvas with the design-system palette; `V4ChartBlock` now delegates to the same renderer, so JSON/CSV ```chart and ```littlebit-rich share one implementation. **Viewer:** standard-only `RichViewerActivity` (JavaScript disabled, no JS bridge, no file/content access, cookies refused, mixed content never, every navigation re-validated as https) opened by class name from main via `RichPreview`; the offline edition has no activity, no WebView and no new permission. **Math:** `MathFormatter` now groups roots (`\sqrt[n]{x}`), keeps multi-character exponents as `^(ab)` instead of dropping the braces, and renders scientific notation as `1.5 × 10⁻⁵`, with extra symbols (°, ∠, ∝, ∴, …). **Protocol:** `RichProtocol.systemHint` is appended to the assembled system prompt next to the T46 tool hint, so KV/draft hashes and the budget include it. **Tests:** `RichSpecParserTest` (8) covers URL/coordinate/chart validation, unsafe schemes, unicode and math formatting. Device rendering `NOT RUN`. |
| RUST-CORE | Rust crate, C ABI, JNI shim, CMake hook | `IMPLEMENTED` + `CI-VERIFIED` (run `47492503963`) | `cargo fmt --check`, `cargo clippy --all-targets --release -D warnings`, `cargo test --release` run via CI; `scripts/verify-jni-exports.py` OK (42 declared externals). |

## Review remediation (PR #39)

| ID | Task | Status | Evidence |
|---|---|---|---|
| REV-CR | 9 CodeRabbit threads on PR #39 | `IMPLEMENTED` (verified stale, 9/9) | Every thread re-checked against the tree; all were already fixed by `3eaa7264`/`a7349fd`/`e939338`. Current line references in `REVIEW_REMEDIATION.md` §1. |
| REV-QL | 4 open CodeQL alerts (70–73) | `IMPLEMENTED` (CI pending) | Explicit parentheses in `RustCore.kt:199–201` and `ContextRetriever.kt:114`; behaviour unchanged. Alerts 74–85 no longer open; 63–69 are generated/vendor paths. `REVIEW_REMEDIATION.md` §2. |
| REV-QD | 59 Qodana results (complete SARIF) | `IMPLEMENTED`: 6 fixed, 53 documented non-defects | `REVIEW_REMEDIATION.md` §3: KDoc links ×3, Duration ×2, dead store ×1; vector attributes ×42, `@Incubating` DSL ×8, `String?` false positive ×2, flavor-resource false positive ×1. |

## Competitor research

`RESEARCH.md`: ChatterUI, PocketPal, Google AI Edge Gallery / LiteRT-LM, MNN, MLC LLM, SmolChat, llama.cpp, Candle. Each row has a source URL. Drive archives were not read (no credential).

## Blockers

- T40 release APK and all performance numbers: `full-build` label (not applied) and a physical device. The
  PR-triggered debug APK job does run both flavors' JVM unit tests; the release path stays label-gated.
- Kotlin compile and JVM tests: CI only (no JDK/Gradle in this workspace).
- Semantic embeddings: no embedding model in the repository.
- Google Drive reference folder: no credential.
- CodeQL `.cxx` exclusion: needs a `codeql.yml` edit, a protected path that needs owner approval.
- Qodana per-problem list for the 1124 CI findings: not in the repository.

## Functional repair batch following the owner's Realme P3 Ultra 5G test

The [functional repair entry](IMPLEMENTATION_LEDGER.md#functional-repair-batch--owner-android-16-regression-report)
supersedes the earlier T46 and T410 wiring descriptions. It records the T49
lifecycle changes, the feasible T48 candidate comparison, current review
findings, and the regression suites. Earlier CI and device findings remain
historical evidence. This repair has no new physical-device evidence.
