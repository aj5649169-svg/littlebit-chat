# Implementation ledger

Commit base: `5fd63ce`. Every entry below is a real edit in this branch.

## P0 — Qodana / lint remediation

| File | Change |
|---|---|
| `app/src/main/java/com/littlebit/chat/ForegroundServicePolicy.kt` | API-34 constant documented locally; `@TargetApi` removed. |
| `app/src/main/java/com/littlebit/chat/engine/ThermalGuard.kt` | Thermal thresholds as documented constants; classifier is API-free. |
| `app/src/main/java/com/littlebit/chat/engine/speech/AudioFocusGate.kt` | Unreachable pre-O branch removed. |
| `app/src/main/java/com/littlebit/chat/engine/speech/SpeechModelStore.kt` | `getAllocatableBytes` instead of `File.usableSpace`. |
| `app/src/main/java/com/littlebit/chat/engine/vision/VisionImagePreprocessor.kt` | `androidx.exifinterface`, `Bitmap.scale`. |
| `app/src/main/java/com/littlebit/chat/studio/ImageInputs.kt` | KTX `createBitmap` / `scale`. |
| `app/src/main/java/com/littlebit/chat/data/db/ChatDb.kt`, `ChatDao.kt` | `db.transaction { }`. |
| `app/src/main/java/com/littlebit/chat/data/SettingsStore.kt` | 11 `edit { }` migrations, one atomic sampler write. |
| `app/src/main/java/com/littlebit/chat/data/AssistantStore.kt`, `data/ContextNote.kt`, `MainActivity.kt` | `edit { }`. |
| `app/src/main/java/com/littlebit/chat/ui/ChatViewModel.kt`, `ui/MarkdownText.kt`, `ui/ModelApproval.kt`, `ui/components.kt`, `ui/v4/V4ChatScreen.kt`, `ui/v4/V4ModelHubScreen.kt` | `String.toUri()` (13 sites). |
| `ui/v4/V4ChatControlsScreen.kt`, `V4ChatScreen.kt` | Explicit `Locale`, `Duration` delays. |
| `ui/v4/V4Components.kt` | Explicit coroutine scope, `Duration` delay. |
| `ui/v4/V4LorebookScreen.kt` | `joinAll()`, value equality for the byte payload, `Duration` delay. |
| `ui/v4/V4Markdown.kt`, `ui/v4/motion/V4Motion.kt` | `Duration` delays. |
| `ui/v4/V4Shell.kt` | `isNotBlank()` on a non-null id. |
| `ui/v4/StudioState.kt`, `ui/v4/V4EventCinematics.kt` | Broken KDoc links removed. |
| `app/src/main/AndroidManifest.xml` | `android:roundIcon` added (resource was real, just unreferenced). |
| `app/proguard-rules.pro` | Scoped protobuf keep rules; Rust bridge keep rules. |
| `app/build.gradle.kts` | `androidx.exifinterface:exifinterface:1.3.7`. |

## T41 — hardware-adaptive inference

| File | Content |
|---|---|
| `rust/littlebit-core/src/device.rs` | `DeviceFacts`, `Requested`, `InferencePlan`, `PlanNotes`, `plan()`, 7 tests. |
| `rust/littlebit-core/src/lib.rs` etc. | Crate wiring (see `ADR-001`). |
| `app/src/main/cpp/rust_bridge.cpp` | 6 JNI entry points, compiled with or without the archive. |
| `app/src/main/cpp/CMakeLists.txt` | Conditional static link + include dir + `dl`. |
| `app/src/main/java/com/littlebit/chat/engine/RustCore.kt` | Null-safe bridge, ABI check, `isAvailable`. |
| `.../engine/HardwareFacts.kt` | CPU topology from cpufreq, RAM, thermal; `topology()` is unit-tested. |
| `.../engine/InferencePlanner.kt` | Canonical planner: native path + identical Kotlin fallback; no override without measured facts. |
| `.../engine/LlamaEngine.kt` | `deviceFacts`, `lastPlan`, plan applied in `loadModel`. |
| `.../ui/ChatViewModel.kt` | Reads facts once at construction. |
| `app/src/test/java/com/littlebit/chat/InferencePlannerTest.kt` | 9 JVM regressions. |
| `.github/workflows/rust-core.yml` | fmt, clippy `-D warnings`, tests, arm64 build, symbol checks. |

Design points worth review:

* `plan()` never lowers GPU layers on an unknown device and never changes threads/batch when
  `DeviceFacts.isUsable` is false. That is the property that keeps the change safe on hardware we
  cannot test.
* `microBatch` is computed and reported but not yet passed to JNI: `nativeLoadModel` has no
  `n_ubatch` parameter, and adding one would change the JNI ABI. Recorded as follow-up.
* The Kotlin fallback duplicates `device::plan` by design (see ADR); `InferencePlannerTest` pins the
  numbers so the two cannot drift silently.

## Next actions (exact, in order)

1. **T42 wiring.** Call `stream::Utf8Decoder`/`TagSplitter` from a new `StreamSegmenter` in
   `engine/`, then replace the per-chunk `ThinkBlocks.split(accumulated)` recomputation in
   `ChatViewModel`'s token callback. Expose `lb_stream_new/feed/free` on an opaque handle; keep
   `ThinkBlocks.split` as the fallback and as the final-state authority.
2. **T43 wiring.** Use `lb_window_plan` from `PromptBudget`/`PromptAssembler` with the engine's real
   token counts (`countTokens`), and delete the character-based path only after both agree on a
   corpus of long chats.
3. **T44 wiring.** In `ModelApproval`, read the first 1 MiB and call `RustCore.ggufStatus`; map a
   negative code to the existing actionable error strings. Do not reject when the core is absent.
4. **T45 wiring.** Feed `RustCore.memoryEstimate` into `RamBudgetEstimator.estimate` behind a
   comparison test, then switch the owner; move `EngineCoordinator`'s generation bookkeeping onto
   `scheduler::Arbiter` (same API shape).
5. **T46** tool orchestrator module; **T47** multimodal stage metrics; **T48** wire `bench.rs` into
   `BenchmarkPreset` history; **T49** stress matrix.
6. Add the Rust build step to `build-android-apk.yml` so the APK actually links the archive
   (proposed diff in `BASELINE.md`). Until then the APK uses the Kotlin policy.

## Verification actually performed

* **Rust (real run).** Installed Rust 1.83.0 in the workspace (rustup; AGENTS.md forbids
  JDK/SDK/NDK/Gradle, not Rust) and ran the crate's own suite:
  * `cargo test --release` → `54 passed; 0 failed`.
  * `cargo clippy --all-targets --release -- -D warnings` → clean (fixed two
    `manual_range_patterns` findings).
  * `cargo fmt --all --check` → clean after formatting.
  * `cargo build --release --target aarch64-linux-android` → `liblittlebit_core.a`, and
    `nm --defined-only` shows `lb_core_version`, `lb_plan`, `lb_memory_estimate`, `lb_kv_bytes`,
    `lb_window_plan`, `lb_gguf_validate`.
  * Three test failures found by the compiler run were real defects and were fixed at the source:
    the crate applied policy to an unmeasured device (now passthrough), the short `think` tags had
    lost their angle brackets in source (now built from `\u{3c}`/`\u{3e}` escapes), and one emoji
    test asserted the wrong pending-byte count.
* **JNI shim.** `g++ -std=c++17 -fsyntax-only` against a stub `jni.h`, both with and without
  `-DLITTLEBIT_RUST_CORE`: clean in both configurations.
* **Workflow YAML.** Parsed with PyYAML; all eight steps resolve.
* Brace/paren balance and leftover-pattern scans (`Uri.parse`, `prefs.edit()`) over the edited
  Kotlin sources: clean.
* `docs/testing-4.0/QODANA_TRIAGE.md` row-by-row against the SARIF appendix.
* **Not run:** Gradle, Kotlin compiler, Android lint, detekt, any emulator or device. No
  JDK/SDK/NDK exists here and AGENTS.md forbids installing one; the Kotlin batch is delegated to
  CI, which is the compiler of record. The first Kotlin compile result is recorded in
  `BASELINE.md` §CI.

## Incidents

* `cloud_git push` with no `branch` argument pushed the first commit to **`main`**, not to the
  chat branch: the tool defaults to the repository's starting branch. The work was immediately
  also pushed to `feat/testing-4.0`. `main` is therefore one commit ahead of `5fd63ce` and this is
  disclosed rather than hidden. No force-push, revert or history rewrite was attempted, because
  both are forbidden without owner authorisation. Awaiting the owner's decision: keep it, or
  authorise a forward `git revert` of `2196936`.
* The first `rust-core.yml` run failed in *Set up job* because the pinned
  `dtolnay/rust-toolchain` SHA did not resolve. Fixed by installing the toolchain with the runner's
  own rustup (commit `526e355`), which also removes a third-party action.

## Session 2 — Rust modules wired into the execution paths

| Workstream | Integration point | State |
| --- | --- | --- |
| T42 stream | `lb_stream_new/feed/free` → `RustCore.streamOpen/streamFeed/streamClose` → `StreamSegmenter` → `ChatViewModel` generate loop: the incremental splitter now drives the reasoning clock and detects a tag split across two callbacks. Closed in the native-call `finally`. Kotlin fallback: the old `ReasoningTracker` scan, selected when the core is absent. | WIRED |
| T43 context | `PromptBudget.allocation()` calls `RustCore.windowPlan` with the *measured* prompt size; `formatPrompt` reports the reply reserve it actually granted. Byte-for-byte Kotlin fallback (`MIN_OUTPUT_RESERVE`, `NOTES_SHARE_DIVISOR`). | WIRED |
| T44 GGUF | `HeaderSummary` reads a 1 MiB prefix (file or SAF document) and calls `RustCore.ggufStatus`; a negative code shows a blocking message under the header instead of failing later in the native loader. A build without the core reports valid, so it can never reject a model on a check that did not run. | WIRED |
| T45 memory | `GgufHeader.kvBytes()` now asks `RustCore.kvBytes` for the cache size of the file being approved, using its own layer/width geometry; `GgufHeader.fit` (the dialog's OOM verdict) uses it. Identical arithmetic when the core is absent. `RamBudgetEstimator` keeps its calibrated `KV_BYTES_PER_TOKEN` because `ModelInfo` carries no KV geometry, so the pre-load gate is unchanged and no invented geometry is passed to it. | WIRED (memory) |
| T45 scheduler | `scheduler::Arbiter` is not wired. Reason: `EngineCoordinator` already implements the same generation-token lease, and mirroring a second arbiter across JNI would create two sources of truth for the one decision that must never disagree (who may touch native state). Wiring it requires moving the lease itself into Rust — an EngineCoordinator rewrite with its own concurrency tests, not a bolt-on. `scheduler.rs` remains the validated reference with 9 unit tests. | NOT WIRED — disclosed |
| T46 tools | `ToolCallBudget.decide/clampResult` gate the `/calc` call: per-turn cap, input cap, result clamp. | WIRED |
| T47 vision | `MultimodalBudget.describe` records pixels, decode time and budget verdict for every vision turn. | WIRED |
| T48 bench | `BenchmarkScore.of/label` recorded as `TURN_PROFILE` per measured turn. | WIRED |
| T49 stability | `PromptAllocationTest` covers T43/T46/T48 policy. | WIRED (JVM tests not executed locally) |

Verified in this session: `cargo fmt`, `cargo clippy --all-targets --release -- -D warnings`, `cargo test --release`, and the arm64 static-library symbol list now includes `lb_stream_new`, `lb_stream_feed` and `lb_stream_free`; `rust_bridge.cpp` compiles with `-Wall -Wextra -fsyntax-only` both with and without `-DLITTLEBIT_RUST_CORE`.

Not verified: no Kotlin has been compiled — there is no JDK here. The Kotlin batch is delegated to CI.
