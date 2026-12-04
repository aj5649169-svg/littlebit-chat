# Testing 4.0 — task ledger

Repository: `aj5649169-svg/littlebit-chat`
Working branch: `freebuff/444c2a580e2fc9d037b560b0`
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

Local toolchain limits: no JDK, Android SDK, NDK, CMake or Gradle (AGENTS.md forbids installing them). Kotlin compiles and JVM tests run only in CI. The Rust toolchain (1.83.0) and a C compiler are available.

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
| T41 | Hardware-adaptive inference | `HOST-VERIFIED` (Rust policy); Kotlin/JNI `IMPLEMENTED` | Rust `device.rs` policy (8 tests). `InferencePlanner`/`HardwareFacts` cap `useMmap`, `kvQ8`, `n_ubatch`, `n_threads_batch`; the plan can only lower hardware caps. Persistent profiles are in T48. Fresh resource measurements: `NOT RUN` (no device). |
| T42 | Incremental stream splitting | `HOST-VERIFIED` (Rust); Kotlin path `IMPLEMENTED` | `lb_stream_*` → `RustCore.stream*` → `StreamSegmenter.feed`. Rust tests cover piece-size sweep and malformed tags. |
| T43 | Context window and budget enforcement | `PARTIAL` | `PromptBudget.allocation` → `RustCore.windowPlan`. Enforcement is the measured-prompt loop (`ChatViewModel.kt` ~3728–3832). `PromptBudgetTest.kt` ~57–73 is `NOT RUN` locally. KV reuse: manual save only (`DEFAULT_DISK_PERSISTENCE=false`), restore fails closed at `tryWarmKvCache` (~5130), unchanged. Semantic search: `NOT DONE` (needs an embedding model that is not in the repository). |
| T44 | GGUF pre-flight and projector compatibility | `IMPLEMENTED` (Kotlin not run); Rust validator `HOST-VERIFIED` | `ModelApproval.HeaderSummary` reads a 4 MiB prefix; window-ended codes are inconclusive. `COMPATIBILITY.md` lists what is and is not checked. Device model matrix: `NOT RUN`. |
| T45 | Memory budgeting and arbitration | ownership `HOST-VERIFIED` (C ABI harness, 27/27); budgeting `PARTIAL` | One authority: `scheduler::Ownership` behind `lb_owner_*`. Kotlin uses `Native` when the handle is non-zero and a `Mirror` otherwise. Unreadable state and `-1` answers fail closed. Engine claims covered: chat, image, vision, prewarm, benchmark, compaction, prompt lab, model load, KV save (`ChatViewModel.kt` claim sites). Deferred hand-backs retry on every release path (claim, release, image `finally`). Prewarm and benchmark memory arbitration in the scheduler: `NOT WIRED`. |
| T46 | Bounded tool orchestration | `IMPLEMENTED` (JVM not run) | `ToolCallBudget` gates `/calc`: per-turn cap, input cap, result clamp. `ToolCallBudgetTest` runs only in CI. |
| T47 | Multimodal optimisation | `IMPLEMENTED` (not compiled locally) | `MultimodalBudget.describe(width,height,decodeMs,convertMs)` logged per vision turn. `VisionImagePreprocessor.toRgb` reuses a per-thread `IntArray` (`scratchFor`); decode and convert are timed separately. `MultimodalBudgetTest.kt` (5 tests). Measured latency: `NOT RUN`. |
| T48 | Automatic preset selection, persistence, invalidation | `IMPLEMENTED` (not compiled locally); codec tests cover round-trip, malformed records and key change | `PresetRecommender.kt` (pure). `PresetProfile.kt`: versioned Base64url codec (`java.util.Base64`, runs on the JVM) and SharedPreferences store. Load path `ChatViewModel.kt` ~2266–2280 applies presets as `min` caps. Tests: `PresetRecommenderTest.kt` (12). Store invalidation needs an Android `Context` and cannot be JVM-tested: documented limit. Measured gains: `NOT RUN`. |
| T49 | Regression and stability | `HOST-VERIFIED` (Rust 64 tests, C ABI 27/27, JNI parity script); JVM suite `IMPLEMENTED`, CI pending | Logs: `evidence/rust-owner-abi-runtime.txt`. Device instrumentation: `NOT RUN`. |
| RUST-CORE | Rust crate, C ABI, JNI shim, CMake hook | `HOST-VERIFIED` | `cargo fmt --check` OK, `cargo clippy --all-targets --release -D warnings` clean, `cargo test --release` 64 passed, `scripts/verify-jni-exports.py` OK (39 declared externals). |

## Competitor research

`RESEARCH.md`: ChatterUI, PocketPal, Google AI Edge Gallery / LiteRT-LM, MNN, MLC LLM, SmolChat, llama.cpp, Candle. Each row has a source URL. Drive archives were not read (no credential).

## Blockers

- T40 release APK and all performance numbers: `full-build` label (not applied) and a physical device.
- Kotlin compile and JVM tests: CI only.
- Semantic embeddings: no embedding model in the repository.
- Google Drive reference folder: no credential.
- CodeQL `.cxx` exclusion: needs a `codeql.yml` edit, a protected path that needs owner approval.
- Qodana per-problem list for the 1124 CI findings: not in the repository.
