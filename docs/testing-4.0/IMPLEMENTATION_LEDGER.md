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

* Brace/paren balance and leftover-pattern scans (`Uri.parse`, `prefs.edit()`) over the edited
  Kotlin sources: clean.
* `docs/testing-4.0/QODANA_TRIAGE.md` row-by-row against the SARIF appendix.
* **Not run:** Gradle, Kotlin compiler, Rust compiler, lint, detekt, any emulator or device.
  No JDK/SDK/Rust exists in this workspace and AGENTS.md forbids installing them; CI is the
  compiler.
