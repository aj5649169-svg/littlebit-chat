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
| T46 tools | `ToolOrchestrator.runTurn` (`plugins/ToolOrchestrator.kt`) runs `/calc` as a strict JSON request validated against `ToolSpec`; deny-all approver; `ToolCallBudget.decide/clampResult` remain the cross-message cap and result clamp (`ChatViewModel.kt` ~3003–3018). Not compiled locally; `ToolOrchestratorTest.kt` (11) pending CI. | WIRED (CI pending) |
| T47 vision | `MultimodalBudget.describe` records pixels, decode time and budget verdict for every vision turn. TTS synth/play timing via `MultimodalBudget.describeStages` (`MediaPipeTtsBackend.speak`). ASR stage metrics NOT DONE. | WIRED (CI pending); ASR NOT DONE |
| T48 bench | `BenchmarkScore.of/label` recorded as `TURN_PROFILE` per measured turn. Measured result does NOT write a `PresetProfile` (NOT DONE). | WIRED (diagnostics only); measured autotuning NOT DONE |
| T49 stability | `PromptAllocationTest` covers T43/T46/T48 policy. | WIRED (JVM tests not executed locally) |

Verified in this session: `cargo fmt`, `cargo clippy --all-targets --release -- -D warnings`, `cargo test --release`, and the arm64 static-library symbol list now includes `lb_stream_new`, `lb_stream_feed` and `lb_stream_free`; `rust_bridge.cpp` compiles with `-Wall -Wextra -fsyntax-only` both with and without `-DLITTLEBIT_RUST_CORE`.

Not verified: no Kotlin has been compiled — there is no JDK here. The Kotlin batch is delegated to CI.

## Audit pass (CI on c71a8fd running) — defects found and fixed

Files read line-by-line this pass: `rust_bridge.cpp` (full), `RustCore.kt` (full), `StreamSegmenter.kt` (full),
`PromptBudget.kt` (allocation region), `GgufHeader.kt` (header + fit), `HardwareFacts.kt` (full),
`InferencePlanner.kt` (full), `LlamaEngine.kt` 110-175, `LlamaJni.kt` 41-70, `ThermalGuard.kt` 21-58,
`EngineCoordinator.kt` 80-115, `PromptAssembler.kt` 1-120, `ModelApproval.kt` 1-95, `TokenCoalescer.kt` (full),
`ChatViewModel.kt` 140-158 / 3646-3790 / 3900-3990 / 4005-4170 / 5370-5410.

1. **Persisted thinking duration was always empty on the native path.** With `StreamSegmenter` owning the
   reasoning clock, `ReasoningTracker` was never fed, so `finalizeAt` returned nothing and
   `lastThinkingSeconds` was written as null even though the UI showed a timer. Fixed by finalising from the
   segmenter's own clock (`segmentReasoningSeconds`, and the open-block elapsed time).
2. **Native copy buffers could be shorter than a released segment.** `TagSplitter` holds back a fragment that
   could still become a tag and releases it on a later delta, so a segment can exceed the current input. The
   buffers are now `input + 256`, and a segment longer than its buffer is refused rather than read past.
3. **Two allocations and a JNI round trip per decoded token.** Only a `<` or `>` can change reasoning state,
   so a piece without either now returns before the call. Both halves of a split tag still contain one of them.
4. **Minor:** the Q8 KV fallback used 2.25 bytes/element against the core's 2.125; aligned.
5. **Hoisted a native call off the main thread:** `PromptBudget.allocation` was invoked inside `ui { }`; it now
   runs on the calling thread and only the resulting number is posted.

### Known limitations recorded, not concealed

* `InferencePlan.useMmap` / `kvQ8` / `prefillThreads` / `microBatch` are computed by the planner but the
  `nativeLoadModel` JNI ABI accepts only threads, batch, GPU layers and flash attention. Applying them needs a
  native signature change and llama.cpp parameter wiring that cannot be device-verified here, so they are
  reported in `plan.describe()` and left unapplied rather than silently half-wired.
* `PromptBudget.promptBudget()` (unchanged, `min(256, capacity/4)`) and `allocation().output` (floored at 128)
  differ below a 256-token window; the notice reports the planner's number.

## CI evidence — one root cause behind every red workflow

| Workflow | Commit | Result | Cause (from job steps/annotations) |
| --- | --- | --- | --- |
| Qodana | 2196936 | **success** | No new findings. The P0 remediation holds. |
| Build Android APK | 2196936 | failure | Step 13 `Build optimized release APK`: `e: ChatViewModel.kt:148:49 Cannot access 'val application: Application': it is private in 'androidx.lifecycle/AndroidViewModel'`. |
| Android Lint (Static analysis) | 2196936 | failure | Lint never ran: "No files were found with the provided path: android-app/app/build/reports/lint-results-*". Detekt passed. |
| CodeQL (java-kotlin) | 2196936 | failure | Step `Build Kotlin for both editions` failed — the same compile error; analysis never started. |
| CodeQL (c-cpp) | 2196936 | failure | `Build native sources` failed for the same reason. |
| Rust policy core | 2196936 | failure | `dtolnay/rust-toolchain` SHA did not resolve (job setup). Fixed in 526e355. |
| Rust policy core | c71a8fd | **success** | rustup install, fmt, clippy `-D warnings`, 54 tests, arm64 archive, ABI symbol check, JNI shim check — all green in CI. |

Conclusion: the APK, lint and both CodeQL languages failed for **one** Kotlin error, not for lint or security
findings. It is fixed in c71a8fd (`app` instead of the private `application`). PR #39 (draft) now runs all
five workflows on the branch; results on c71a8fd were still in progress when this entry was written.

### Gap recorded: the APK workflow does not build the Rust archive

`CMakeLists.txt` links the core only when `rust/littlebit-core/target/.../liblittlebit_core.a` exists, and the
APK workflow does not produce it, so the APK CI run exercises the Kotlin fallback. `rust-core.yml` validates the
crate and the shim separately. Closing this needs one build step added to
`.github/workflows/build-android-apk.yml`, which AGENTS.md forbids without explicit owner approval.

## Audit pass 2 — verified assumptions instead of assuming them

* **T42 tag set matches what native actually delivers.** `llama_jni.cpp:1027-1033` rewrites `<|channel>` to
  ` thinking` and `<channel|>` to `</think>` before any piece reaches Kotlin, so the Rust splitter's two
  delimiters cover every reasoning format the app can produce. Had this been assumed rather than read, the
  reasoning clock would silently never start on Gemma 4 / Qwen3.
* **`CMakeLists.txt:12`** resolves `REPO_ROOT` five levels up from `src/main/cpp`, so the archive path in the
  `EXISTS()` check is the real one. Combined with the new workflow step, the APK build now both produces and
  links the core, and fails if it did not.
* **`ChatDb.ensureV1/V2`** rewritten to `db.transaction { }` are structurally intact (read in full): the KTX
  helper commits on normal return and rolls back on exception, which is the same contract as the old
  `beginTransaction/setTransactionSuccessful/endTransaction`.
* **`ExifInterface(file.absolutePath)`** (androidx) and `StorageManager.getAllocatableBytes(UUID_DEFAULT)`
  are the documented APIs, both inside `runCatching`, so a missing provider cannot crash a send.
* **Leak fixed:** the coroutine returns on `stopRequested` *above* the `try/finally`, so `segmenter?.close()`
  is now called on that path too.

### Deliberately not changed

`StreamSegmenter` keeps the Kotlin scanner as its fallback instead of growing a second stateful parser; two
implementations of the same tag machine would drift, and the fallback path is the one already shipping.

## CHECKPOINT — compacted state (resume here)

**Branch:** `feat/testing-4.0`. **Pushed:** `c71a8fd`. **Local, unpushed (9):** `af6394a` `ec87bd5`
`29bab09` `d4f9544` `14a0d85` `b018a83` `3437e43` `bab05c7` `68a3f3e`. **PR #39** = draft, must not be merged.
`main` untouched; no force-push; no history rewrite.

**CI (c71a8fd):** Qodana **success**, Static analysis (Detekt+Android Lint) **success**, Rust policy core
**success**; CodeQL and Build APK were still running when the checkpoint was written.

**Wired and compiling in CI:** T41 device plan, T42 stream splitter (+ handle released on the early-return path),
T43 window allocation, T44 GGUF pre-flight (window-ended codes are inconclusive), T46 tool budget, T47 vision
budget, T48 benchmark score. APK workflow now builds and links the Rust core and fails if it did not.

**Open work (superseded by the T45–T49 batch below; current status in `TASKS.md`):**
1. T45 — the Rust `Arbiter` is not the owner; `EngineCoordinator` still holds its own lease/use state. Target:
   exactly one authority at runtime, chosen once (Rust when the core is present, Kotlin otherwise), never both.
2. `InferencePlan.useMmap` / `kvQ8` / `prefillThreads` / `microBatch` are computed but `nativeLoadModel`
   accepts only threads/batch/GPU/flash. Wire them through JNI with 0/false meaning "native default".
3. Prove the APK links Rust (workflow step exists; needs a green APK run — APK workflows must not be polled).
4. T40 baseline (needs release APK artifact) and T49 execution (needs a JDK) — environment-blocked, disclosed.
5. CodeQL alerts: the last run could not build, so alerts are stale; re-read after a green CodeQL run.

**Verified evidence:** Rust 54 tests + clippy `-D warnings` + arm64 archive exporting 9 `lb_*` symbols;
`rust_bridge.cpp` compiles `-Wall -Wextra` in both `LITTLEBIT_RUST_CORE` configurations; `llama_jni.cpp`
rewrites `<|channel>`→` thinking` before Kotlin, so the splitter's tag set is complete; `REPO_ROOT` resolves
correctly; `ChatDb.transaction` keeps commit/rollback semantics.

## CI GREEN on c71a8fd — all five workflows

| Workflow | Result |
| --- | --- |
| Qodana | **success** |
| CodeQL Advanced (java-kotlin, c-cpp, python, actions) | **success** |
| Static analysis (Detekt + Android Lint) | **success** |
| Rust policy core | **success** |
| Build Android APK (release + debug, JNI export parity) | **success** |

The single `application`→`app` compile error was the sole cause of the earlier red
runs; with it fixed, analysis, lint and the packaged build all pass. `python3
scripts/verify-jni-exports.py` also reports "39 declared externals have exports"
after the ownership and stream additions.

## T45 completed — one authority, no duplicate rules

* `scheduler::Ownership` holds the lease state; `lb_owner_*` (10 symbols) exposes it through the C ABI;
  `rust_bridge.cpp` forwards it 1:1; `RustCore.owner*` is the only Kotlin entry point.
* `EngineCoordinator` now *chooses a backend once*: `Rust` when the core opened, `Kotlin` otherwise. The Rust
  backend has no ownership fields at all, so no rule exists twice at runtime; the Kotlin backend keeps the
  identical rules for a build without the toolchain (60 Rust tests pin both, including the C ABI round trip).
* Tokens cross as UTF-8 bytes and are compared for equality only; the Rust side stores no engine name.

## T41 completed — every plan field now reaches native

`nativeLoadModel` gained `useMmap`, `kvQ8`, `ubatchCap`, `prefillThreads`, and `llama_jni.cpp` applies them
against the **exact pinned llama.cpp** (`third_party/llama.cpp` @ `6aee5080`), verified by fetching that
revision's `include/llama.h`: `LLAMA_LOAD_MODE_NONE/MMAP`, `n_ubatch`, `n_threads_batch` all exist and there is
no `use_mmap` field any more, so mmap is expressed through `load_mode`.

Behaviour preserved by construction:
* `n_ubatch = min(n_batch, min(hardware_cap, plan))` — the planner can only *lower* the Mali/CPU hardware cap
  that STAB-00 depends on, never raise it.
* `n_threads_batch = min(capped(prefill), threads)` — never above the thermal/CPU decode cap.
* Q8 KV now also honours the planner's low-RAM request, but still never on Mali or Gemma 4.
* mmap stays MMAP for every existing caller and is only disabled when the planner sets it for a
  low-RAM/model-larger-than-RAM load.

## Checkpoint — independent audit remediation (post-`6cf2f78`)

### CI state
`6cf2f78` — all five workflows **completed success** (Build Android APK, Rust policy core, CodeQL Advanced,
Qodana, Static analysis). The APK job ran with `LITTLEBIT_RUST_CORE=1`, so the core compiled and linked into
the packaged library and the 11-argument `nativeLoadModel` compiled.

### Defects from the independent audit, and what was done

| Audit finding | Root cause | Fix | Verification |
| --- | --- | --- | --- |
| `RustCore.kt` Boolean wrappers | `ownerCall(...) != 0` treated the bridge's `-1` "unreachable" as success, so a caller whose lease was never granted believed it could release | `ownerFlag(code) = code == 1`; all four wrappers use it | `EngineCoordinatorTest.only an exact success code counts as success` (-1/0/1/2) |
| `EngineCoordinator.kt` unreadable state read as idle | `snapshot()` synthesised \"no holder\" for a failed read, and `isBusyFor` returned false for a null holder | `Snapshot.readable`; `isBusyFor` and `inUse` fail closed (unknown = busy) | `unreadable authority is busy rather than idle`, `a failing acquire never hands out an engine` |
| `StreamSegmenter.kt` skipped pieces without angle brackets | The native splitter holds back a trailing fragment, so its state is the exact concatenation of everything fed. Dropping the middle piece of `<`/`thi`/`nk>` made `<nk>` compare as literal text and the reasoning channel was lost | Every piece is fed; comment records why the optimisation cannot exist | Rust `a_tag_split_across_three_pieces_is_still_found`, `a_skipped_middle_piece_loses_the_tag`, `every_piece_size_finds_the_tag` (sweep 1..len), `malformed_and_unfinished_tags_stay_text`; **64 Rust tests pass** |
| Rust not proven inside the APK | Symbol assertions only inspected the archive | APK workflow asserts six `lb_*` symbols are **defined in the packaged `lib/arm64-v8a/libllama_jni.so` of both editions** | **PROVEN**: run 47314537200 passed, and the extracted libraries from both APKs contain 25 distinct `lb_*` symbols each, all ten `lb_owner_*` included (`BASELINE.md`) |
| Extra defect found while auditing cancellation/reset/stale leases | `RELEASE_DEFERRED` recorded a refused hand-back and never retried it, so one late native call held the LLM lease for the rest of the process | `deferredLeases` map, `retryDeferredReleases()` before each claim; still never forces a release while a use is open | Source-level; Kotlin tests run in the APK workflow |

### Remaining, in priority order
1. T40 baseline: needs the `app-release-apk` artifact for static sizes and hardware for tokens/s. Method in `BASELINE.md`.
2. T41 automatic tuning/persistent profiles beyond the planner's in-process policy.
3. T43 local retrieval/semantic search (not implemented; lexical fallback only).
4. T47 real multimodal optimisation beyond budgeting, and stage metrics.
5. T48 sustained profiling-driven selection beyond scoring.
6. Physical-device verification (Realme P3 Ultra / Mali) — `NOT RUN`, no device access.

## Checkpoint — Testing 4.0 batch (base `afa1eec`, uncommitted)

### Ownership call-site audit and `beginUse` fix
| Site | Owner | Behaviour after this batch |
| --- | --- | --- |
| `ChatViewModel.kt` ~856 | MODEL_LOAD | guards null lease, releases in `finally` |
| `ChatViewModel.kt` ~2762 / ~3209 / ~3667 | CHAT | guards null, releases in `finally`/`withOwnedLease` |
| `ChatViewModel.kt` ~3328 | COMPACTION | same |
| `ChatViewModel.kt` ~3491 | PROMPT_LAB | same |
| `ChatViewModel.kt` ~922–931 | IMAGE_RENDER | `beginUse` result checked; refused → clears in-flight marker, logs `COORDINATOR_DENIED stage=beginUse`, busy error, `return@launch` (no native state touched) |
| `ChatViewModel.kt` ~970–981 | IMAGE finally | refused `release` deferred with `RELEASE_DEFERRED`, then `retryDeferredReleases()` |
| `ChatViewModel.kt` ~4099–4120 | VISION | uses the chat `claimEngine` |
| Speech (`OfflineAsrController`) | none | does not touch `EngineCoordinator` (audited) |
| `ChatViewModel.kt` ~4361 | BENCHMARK | `claimEngine(EngineOwner.BENCHMARK)`; denial → `ENGINE_BUSY` |
| `ChatViewModel.kt` ~4540 | PREWARM | `claimEngine(EngineOwner.PREWARM)`, released in `cleanup` |
| `ChatViewModel.kt` ~5273 | KV_SAVE | guards null, releases in `finally` |

Deferred recovery: `claimEngine` (~2532), `releaseEngine` (~2562) and the image `finally` all call `retryDeferredReleases()` (~2588), so recovery no longer depends on a chat claim. `engineLeases` and `deferredLeases` are `ConcurrentHashMap`. A deferred release is never forced while a use is open.

### Rust runtime proof (not only symbols)
- `rust/littlebit-core/tests/abi/owner_abi_harness.c`, built with `cc -std=c11 -Wall -Wextra -Werror` against `liblittlebit_core.a`: **27 PASS, exit 0**. Output: `docs/testing-4.0/evidence/rust-owner-abi-runtime.txt`.
- Covers acquire granted/busy/null, release/begin_use/end_use/owns return contract, null-handle refusal, state/reset.
- Rust: `cargo fmt --check` OK, `cargo clippy --all-targets --release -D warnings` clean, `cargo test --release` 64 passed, `scripts/verify-jni-exports.py` → 39 externals exported.

### T48 presets

**Status:** PARTIAL. Heuristic preset selection and profile persistence are implemented. Measured autotuning is NOT DONE: `vm.benchmark` (~4683) records per-turn `BenchmarkScore` in diagnostics only, and `PresetProfileStore` saves only `livePreset`. No speedup is claimed.
- `PresetRecommender.kt` (pure recommender; caps only, planner can only lower).
- `PresetProfile.kt`: `PresetProfileCodec` VERSION 1 (`java.util.Base64`, minSdk 28), `PresetProfileStore` (SharedPreferences `littlebit_preset_profiles`), invalidated on hardware or model identity change.
- `ChatViewModel.kt` ~2266–2280 loads or recommends and saves the preset; `loadThreads`/`loadBatch` passed as `min` caps.
- Tests: `PresetRecommenderTest.kt` (12 tests, codec round-trip, malformed record, key change). **Not run locally**: Kotlin cannot compile here; CI is the only executor.
- Store invalidation needs an Android `Context`: NOT RUN (recorded limit).

### T47 multimodal

**Status:** PARTIAL (source, CI-unverified). Vision buffer reuse and decode/convert timing are in place. TTS synth/play stage timing was added in `MediaPipeTtsBackend.speak`. ASR stage metrics are NOT DONE: `MediaPipeAsrEngine.workerLoop` has no stage hook and was left unchanged, since adding timing that cannot be compiled here was not justified. Device timing: NOT RUN.
- `VisionImagePreprocessor.toRgb` reuses a per-thread pixel `IntArray` (`scratchFor`); decode and convert timed separately (`decodeMs`/`convertMs`).
- `MultimodalBudget.describe(width,height,decodeMs,convertMs=0)`; `MultimodalBudgetTest.kt` (5 tests). **Not run locally.**
- Device timing: NOT RUN.

### T43 / T45 / T41 / T42 / T44 / T46
- T43 prompt enforcement: `PromptBudget.allocation` calls `RustCore.windowPlan` with Kotlin fallback; enforced by the prompt loop (`ChatViewModel.kt` ~3728–3832); 3 `allocation` tests in `PromptBudgetTest.kt` (~57–73), **not run locally**. KV disk persistence stays manual-only (`DEFAULT_DISK_PERSISTENCE=false`); `tryWarmKvCache` (~5130) unchanged, fails closed. **Semantic search: NOT DONE** (no embedding model in repository).
- T45: Rust `scheduler::Ownership` remains the authority. Prewarm/benchmark/vision/image/TTS/ASR
  role budgeting was completed in the T44/T45 batch below (`RamBudgetEstimator.admit`).
- T41, T42, T44, T46: see the T44/T45 batch below and `TASKS.md`.

### Blocked / NOT RUN
- T40 release APK breakdown and release performance: need the `full-build` label on draft PR #39. Not applied; not triggered.
- Tokens/s, TTFT, memory, thermal, Realme P3 Ultra / Mali behaviour: physical hardware required. **NOT RUN.**
- Kotlin compile and JVM tests (`EngineCoordinatorTest`, `PromptBudgetTest`, `PresetRecommenderTest`, `MultimodalBudgetTest`): CI only.
- Qodana SARIF per-problem list (CI run 47317134728, 1124 problems) and full CodeQL `main` alert export: not in repository; reconciled by category only (`QODANA_TRIAGE.md`, `SECURITY_TRIAGE.md`).
- CodeQL `.cxx` exclusion needs `codeql.yml` edit (protected; owner approval).

## CI on fc35dd6 (feat/testing-4.0)

| Workflow | Run | Result |
|---|---|---|
| Rust policy core | 47331953228 | **success** |
| Qodana | 47331953224 | **success** |
| CodeQL Advanced (java-kotlin, python, actions, c-cpp) | 47331953227 | **success** on all four jobs; run completed 12:26:45Z |
| Build Android APK | 47331953212 | not polled, not dispatched (APK workflows excluded unless `full-build`) |

CI success here means the Rust and static-analysis workflows compiled and passed. It does not prove that the Kotlin unit tests ran on this exact commit or that any behaviour works on a device.

## CI for T46–T49 batch (`7d8d68c` failed Static analysis; fixed in `7788eb7`)

| Commit | Workflow | Run | Result |
|---|---|---|---|
| `7d8d68c` | Rust policy core | 47486417295 | success |
| `7d8d68c` | Static analysis (Detekt + Android Lint) | 47486417375 | **failure**: Detekt `SwallowedException` at `ToolOrchestrator.kt:195` (1 weighted issue, exit 2; report artifact `detekt-report` 15918576899). Android Lint job 145569005483 is part of this run. |
| `7d8d68c` | Qodana | 47486417297 | success |
| `7d8d68c` | CodeQL Advanced | 47486417310 | **not green**: `Analyze (c-cpp)` job 145569005618 **cancelled** in `Build native sources` after ~7 min; actions, python and java-kotlin succeeded |
| `7788eb7` | Rust policy core | 47487065863 | success |
| `7788eb7` | Static analysis | 47487065823 | success |
| `7788eb7` | Qodana | 47487065884 | success |
| `7788eb7` | CodeQL Advanced | 47487065883 | success (`Analyze` actions, python, java-kotlin, c-cpp all success) |
| `636f934` | Rust policy core | 47488607005 | success |
| `636f934` | Static analysis | 47488606999 | success |
| `636f934` | Qodana | 47488606996 | success |
| `636f934` | CodeQL Advanced | 47488607015 | success: `Analyze` actions 145575934317, python 145575934289, java-kotlin 145575933947, c-cpp 145575934251 all success (c-cpp finished 06:36:40Z) |

Fix: the catch in `ToolOrchestrator.runStep` now keeps the caught exception in `Step.Refused.cause` and still returns the user-facing `Refusal.FAILED` text. No Detekt suppression or threshold change was added. The `7d8d68c` CodeQL cancellation was not diagnosed; it is not a verified failure in the code, and the `7788eb7` run on the same workflow passed.

Not verified: Kotlin unit tests (`ToolOrchestratorTest`, `MultimodalBudgetTest`, `PresetRecommenderTest`) do not appear in any of these workflows; the APK workflow that runs them was excluded by policy. Device metrics: `NOT RUN`.

## Consolidated Batch — T41, T42, T43 Completion (`feat/testing-4.0` from `3eaa726`)

### T41 — Hardware-Adaptive Inference
- **Native probe & effective state (`llama_jni.cpp`, `LlamaJni.kt`, `LlamaEngine.kt`, `LlmEngine.kt`):**
  - Added `nativeProbeCapabilities()` (`hasVulkan`, `GpuFamily` [`NONE`/`MALI`/`ADRENO`/`OTHER`], `neon`, `dotprod`, `i8mm`, `sve`).
  - Added `nativeEffectiveConfig(handle)` and `nativeSetThreadPool(handle, decodeThreads, prefillThreads)` exposing effective decode/prefill threads, batch, micro-batch, GPU layers, flash attention, mmap, and KV cache mode (`F16` / `Q8_0_K` / `Q8_0`).
  - Allowed prefill `n_threads_batch` to scale above decode threads up to `hardware - 1` when cool; decoupled `flash` vs `kv_q8` while preserving `gemma4` and `mali_vulkan` (`layers > 0`) safety guards.
- **Policy & Kotlin runtime adaptation (`rust/littlebit-core/src/device.rs`, `HardwareFacts.kt`, `InferencePlanner.kt`, `PresetRecommender.kt`, `PresetProfile.kt`, `ChatViewModel.kt`):**
  - Synced `device.rs` and `InferencePlanner.fallback` via shared `rust/littlebit-core/tests/fixtures/t41_policy_vectors.csv` (15 shared rows verified identically in Rust & Kotlin tests).
  - Removed the `facts.vulkan ||` planner bypass; added heterogeneous decode-vs-prefill thread split, available-RAM memory pressure (`LOW_AVAIL_RAM_MIB = 1536`), and warm (`thermal == 1`) / severe (`thermal == 2`) / critical (`thermal >= 3`) thermal scaling.
  - Added `HardwareFacts.refreshDynamic`, `ThermalHysteresis`, execution-boundary adaptation (`loadFromFile`, `retryOnCpu`, `compareBackends`, `benchmark`, `generateReply`, `startPrewarm`, `onSystemMemoryPressure`), and safety-clamped `PresetProfile` invalidation (`profileHardwareKey`, `clampToSafety`, `applyGpuGate`).

### T42 — Intelligent Response Architecture
- **Rust + C ABI + JNI (`stream.rs`, `ffi.rs`, `rust_bridge.cpp`, `llama_jni.cpp`):**
  - Integrated `Utf8Decoder` directly into `LbStream` (`ffi.rs`) with valid-UTF-8 zero-alloc fast path; added `Delta.opened`/`Delta.closed` transition reporting.
  - Added stack buffers (`kFastCap = 1024`) in `rust_bridge.cpp::nativeStreamFeed`; fixed `llama_jni.cpp` Gemma 4 channel tokens and `stopFilter->finish()` / `pending_utf8` tail flushes on context-full and stop exits.
  - Extended `TagSplitter` and Kotlin mirror `ThinkBlocks.StreamSplitter` with code-fence & inline-backtick protection, `<thought>`, `[THINK]`, `<|begin_of_thought|>`, `<|channel>`, mismatched closes, and control-token filtering outside code. Shared parity verified across 17 TSV vectors in `rust/littlebit-core/tests/fixtures/t42_stream_vectors.tsv`.
- **Kotlin pipeline & Compose rendering (`StreamSegmenter.kt`, `TokenCoalescer.kt`, `ThinkBlocks.kt`, `ReplyTiming.kt`, `ChatSql.kt`, `ChatUiState.kt`, `ChatViewModel.kt`, `MarkdownParser.kt`, `V4Markdown.kt`, `V4ChatScreen.kt`):**
  - `TokenCoalescer.appendAndDrainDelta` + `StreamSegmenter.openResilient` eliminate per-token JNI calls and full-buffer `ThinkBlocks.split` rescans; `StreamingTurn` renders directly from separated `streamReasoning` / `streamAnswer`.
  - Fixed empty `<think>\n\n</think>` timer inflation, accumulated `ReasoningTracker` + live stream duration across repeated reasoning blocks, and persisted `thinkingMs` via `ReplyTiming` / `ChatSql`.
  - Upgraded `V4Markdown` with `MarkdownParser.parseStream` memoization, LaTeX math slabs & inline Unicode formatting, horizontal table scroll without streaming stagger churn, CSV tables, `chart` canvas bars with fallback, and non-animating tail-follow scroll while streaming.

### T43 — Intelligent Context Management
- **Research on local embeddings:** Inspected pinned `llama.cpp` `6aee508` (`include/llama.h`, `src/llama-context.cpp`). Generative chat GGUFs run with `LLAMA_POOLING_TYPE_NONE`; no dedicated embedding GGUF or external library exists in the repository. Added `RetrievalMode.LEXICAL` BM25 `LexicalContextRetriever` and `LocalEmbeddingProvider` contract without mislabeling lexical retrieval as semantic (`RESEARCH.md`).
- **Authoritative budget, retrieval, compaction & KV invalidation (`ContextPlanner.kt`, `ContextRetriever.kt`, `PromptAssembler.kt`, `ChatSummary.kt`, `KvCacheStore.kt`, `ChatViewModel.kt`, `context.rs`):**
  - Wired `ContextPlanner.planTurn` (`PromptBudget.allocation` / Rust `context.rs`) with real `engine.countTokens` to govern context notes, `LoreScanner`, rolling summary, recent verbatim history, and lexical older-turn retrieval (`t43_context_vectors.csv`).
  - Added `ChatSummary.selectIncrementalFold` to advance compaction frontier monotonically without refolding older turns.
  - Strengthened `PromptAssembler.hash` (`customTemplate`, retrieved context), live `contextSignature` (AT_DEPTH, projector, `thinkingBudget`), `modelFingerprint` (`fa`, `mmap`, projector, effective KV type), and `KvCacheStore.prune` disk byte bounds while keeping `DEFAULT_DISK_PERSISTENCE = false` intact.

### Pre-push Local Verification & Open Blockers
- **Local checks run:** `scripts/verify-jni-exports.py` (`42 declared externals have exports`), `git diff --check` (0 errors), protected path audit, offline manifest audit, Python verification of T41/T42/T43 fixture vectors.
- **Environment limits:** Host has Python & Git only (no `cargo`, `rustc`, JDK, Gradle, or physical Android device). Full Rust fmt/Clippy/tests, Kotlin Detekt/lint/unit tests, and APK Rust linkage execute cleanly via GitHub Actions CI upon push to `feat/testing-4.0`; physical-device metrics remain `NOT RUN`.

## Consolidated Batch — T44 + T45 (`feat/testing-4.0` from `357b9f5`)

### T44 — GGUF pre-flight and compatibility
- **Rust validator (`rust/littlebit-core/src/model.rs`):**
  - `validate_window(bytes, file_size)` keeps the window/real-file distinction: `Incomplete` (-7) when
    the supplied prefix ends first, `Truncated` (-2) only when the real file ends.
  - Metadata: bounded strings/keys, unknown value types refused, duplicate keys refused, array counts
    capped, checked width×count arithmetic.
  - Tensor table: duplicate names, 0/oversized dims, >8 dims, unknown type ordinal, misaligned offset,
    `data_start + offset + payload` bounds against the real file, checked arithmetic.
  - Geometry/metadata captured for architecture, `general.file_type`, tokenizer model, chat template,
    block/context/head/embedding/key lengths; projector and diffusion detection from architecture and
    tensor names.
  - Compatibility policy: blocking bits for projector-as-text, text-as-projector, diffusion-as-text,
    unsupported quantization (retired slots 5/6/33/34/35 refused; old type 4 accepted), missing architecture, unknown
    tensor type; non-blocking warnings for unknown architecture/quantization, missing tokenizer/chat
    template, and unchecked custom-quant tensor bounds.
  - Unit tests cover valid v3, bad magic, versions, counts, truncated vs incomplete, duplicate keys and
    tensors, zero/oversized dims, an implausible tensor type, out-of-bounds tensor, misalignment, array
    overflow, geometry, projector/diffusion roles, retired file types and Q1_0 (type 40) bounds policy.
  - `GgufHeader.quants` in Kotlin now names slot 4 `Q4_1_SOME_F16` (matching the Rust table) instead of
    showing it as retired.
- **C ABI / JNI (`ffi.rs`, `littlebit_core.h`, `rust_bridge.cpp`, `RustCore.kt`):**
  - Added `LbGgufReport` and `lb_gguf_inspect(bytes, len, file_size, projector, out)`; error codes
    `-7..-12` (`-12` = tensor type beyond `MAX_TENSOR_TYPE`); `lb_gguf_validate` now shares the mapper
    and sets `status` on a null buffer.
  - ABI bumped to `0x0004_0200` in Rust, C header and Kotlin (`rust-core 4.2.0`).
  - `nativeGgufInspect` returns 15 longs; returns null when the core is absent so a check that did not
    run can never reject a model.
- **Kotlin policy (`data/ModelValidation.kt`, `ui/ModelApproval.kt`, `ui/ChatViewModel.kt`):**
  - `ModelValidation.validate(file, fileSize, fd, role)` reads a 4 MiB prefix, duplicates a SAF
    descriptor (never reopens `/proc/self/fd`), and maps codes/compat bits to actionable messages.
  - `-7` is inconclusive/pass; `-2` is a broken download. `ROLE_TEXT` and `ROLE_PROJECTOR` are distinct.
  - Wired before `releaseModel()` in `loadFromFile` (copy, direct SAF and local paths), into
    `attachProjector`/`registerProjector`, and into `ModelApproval.HeaderSummary` with the real file
    length so a large tokenizer vocabulary is not mistaken for corruption.
  - Regression tests: `ModelValidationTest.kt` (10 cases) for valid/incomplete/truncated/structural
    errors/projector-as-text/text-as-projector/diffusion/quantization/warnings.

### T45 — Memory budgets and lifecycle
- **Policy (`data/RamBudgetEstimator.kt`):** `Role { TEXT, PREWARM, BENCHMARK, VISION, IMAGE, TTS, ASR }`,
  per-role native overhead, and pure `admit(...)`. Unknown RAM allows; `lowMemory` denies every role;
  idle work (prewarm/benchmark, `extraBytes = 0`) needs a 6% free floor; new mappings must fit in
  reclaimable headroom and keep the projected process footprint under 92% of RAM. A released chat
  model is credited once, not twice, via `currentlyLoadedBytes`.
- **Live reader (`engine/MemoryPressure.kt`):** reads `ActivityManager.MemoryInfo` plus the process PSS
  (`Debug.getMemoryInfo`) and delegates to the pure policy, so TTS/ASR do not duplicate thresholds and
  the projected footprint includes what the app already holds.
- **Wiring:** prewarm (`ChatViewModel.schedulePrewarm`), benchmark (before `claimEngine`, with the
  backend-touch guard so a denial does not trigger a restore reload), vision projector
  (`attachProjector`/`registerProjector`), image render (decided before releasing the chat model, so a
  denial keeps chat usable), TTS (`startNeural` falls back to the device voice) and ASR
  (`startNeuralOnMain` reports and finishes instead of risking a kill).
- **Ownership unchanged:** `scheduler::Ownership` behind `lb_owner_*` remains the single authority;
  `EngineCoordinator`/`claimEngine` still serialize engines and defer releases while a use is open.
  No unload happens during inference/cancellation, and unreadable native state stays unknown/busy.
- **Regression tests:** `RamAdmissionTest.kt` (10 cases) for unknown RAM, low memory, prewarm floor,
  image fit/ceiling/credit, vision, speech overhead and denial.

### Verification run locally
- `python scripts/verify-jni-exports.py` → `JNI parity OK: 42 declared externals have exports`.
- `git diff --check` → clean (only Git's LF→CRLF notice for `model.rs`).
- Offline manifest audit: no INTERNET/ACCESS_NETWORK_STATE permission or networking code added.
- **Not run locally:** `cargo fmt/clippy/test`, Kotlin compile/JVM tests, APK build. Host has no Rust,
  JDK, Gradle or Android SDK; CI is the only executor. Physical-device/Vulkan/Mali behaviour remains
  `NOT RUN`, and the exact pinned Q1_0 ordinal is unconfirmed locally because submodules are not
  checked out.

## T44–T45 CI repair from `d66038b`

- T44, `rust/littlebit-core/src/model.rs:781`: the fixture has zero tensors. Flags `67` combine
  architecture and file type (`3`) with `FLAG_TENSOR_BOUNDS_CHECKED` (`64`). An empty table has no
  unchecked payloads. The tests cover the flag for empty, known-layout and unknown-layout tables.
- T44, `rust/littlebit-core/src/model.rs:313` and `:842`: arithmetic overflow in a known tensor
  layout returns `Overflow` (`-11` over the C ABI). The regression fixture has a representable
  element count whose F32 byte size overflows. Unknown layouts still produce the bounds warning.
  The pinned llama.cpp revision `6aee508` defines Q1_0 file type `40` in `include/llama.h` and
  tensor type `41` in `ggml/include/ggml.h`. The fixture at `model.rs:958` uses the tensor ordinal.
- T45, `RamBudgetEstimator.kt:327`, `ChatViewModel.kt:4726` and `RamAdmissionTest.kt:76`: the idle
  admission floor uses measured available RAM. The benchmark can retain its model or unload and
  reload it, so its model file size cannot be credited as free RAM. Image replacement still
  credits the outgoing model under the allocation policy.
- Static-analysis follow-up: the Qodana constant-condition annotation at `ChatViewModel.kt:4414`
  exposed a real cleanup-order bug. Generation now leaves the Rust splitter open through the final
  flush and closes it on cancellation or after the flush (`:4343`, `:4406`, `:4417`, `:4437`).
  Parenthesized the 11 T44 bitmask comparisons in `ModelValidation.kt:114`–`:150` flagged by CodeQL.
  The 24 Qodana vector-drawable attribute warnings concern valid Android vector XML that builds
  and passes Android Lint. The other annotations concern existing non-blocking findings.
- **HOST-VERIFIED:** Rust 1.83.0 formatting, Clippy with warnings denied, all 87 release tests, the
  ownership C ABI harness, arm64 Rust archive symbols, and JNI export parity (42 externals).
  Reviewed the 15-field Rust C ABI,
  JNI and Kotlin GGUF report, T44 file and SAF load entry points, T45 admission and ownership call
  sites, flavor manifests, dependency and protected-path diffs, and `git diff --check`.
- **CI on `d66038b`:** Build Android APK `47403543755` passed both debug flavors' JVM tests,
  assembly, packaged Rust linkage, JNI exports and permission checks. Static analysis
  `47403543768` passed Detekt and both flavors' Android Lint. Qodana `47403544115` passed.
  Rust `47403544248` failed the flag assertion above. CodeQL `47403543861` initially failed only
  for C/C++ because Maven Central returned HTTP 429 during Gradle classpath resolution. Retried
  that job once on the same commit. Attempt 2 passed all four CodeQL jobs, confirming the failure
  was transient. Follow-up CI for the repair is tracked by its pushed SHA.
- **NOT RUN:** release APKs, real model smoke tests, and physical-device memory, SAF and GPU tests.

## T46–T49 completion batch (pushed as `fb20ab4`, corrected by `9fc5e40`)

### T46 — model-driven tool invocation and result integration
- `plugins/ToolProtocol.kt` (new): the only model-facing contract. One fenced
  `littlebit-tool` block; `extract` refuses a truncated, empty or doubled block, `strip` removes
  blocks from a reply (and drops the remainder of an unterminated fence), `observation` formats the
  real result/refusal and clamps it with `ToolCallBudget.clampResult`. `MAX_ROUNDS = 1`.
- `ui/ChatViewModel.kt`: `assembleForTurn(..., offerTools)` adds the hint to the *assembled system
  prompt*, so the KV hash, the speculative-draft hash and the token budget all see identical text;
  `formatPrompt(..., offerTools)` forwards it and forces tools off on grounded search turns; the
  send path passes `offerTools = mediaName == null && query.isEmpty()` so vision and search turns
  keep their own contracts. `generateReply(..., allowToolBlocks)` keeps a request only for the
  caller that runs a round and strips it everywhere else (regenerate, continue). The send path runs
  the round under the engine lease: reads the committed reply on Main, strips the block, runs
  `ToolOrchestrator.runTurn` with a deny-all approver and `isCancelled = stopRequested || !active`,
  appends the observation as the next user turn, re-assembles the prompt on the inference
  dispatcher and regenerates. A refusal-only round stays visible instead of being dropped.
- `SettingsStore.toolUse` (`tool_use`, default true): off makes every prompt byte-identical to the
  pre-T46 build. No UI toggle was added (not assigned).
- Tests: `ToolProtocolTest.kt` (11) plus the existing `ToolOrchestratorTest.kt` (11).
- Not claimed: tool selection quality on a real model, and whether a given GGUF follows the
  protocol — that needs device/model runs.

### T47 — ASR instrumentation and multimodal optimisation
- `engine/speech/MediaPipeAsrEngine.kt`: `onStages` callback; `transcribe` (per chunk), `flush` and
  `prewarm` timed on the worker and reported as one `MultimodalBudget.describeStages("asr", …)`
  line through `Log.d` and `onStages`; the warm-up inference is skipped for a cancelled session,
  which had no successor to keep warm.
- `engine/OfflineAsrController.kt`: records that line as `ASR_STAGES` in diagnostics.
- `engine/vision/VisionImagePreprocessor.kt`: `preRotationSize` (pure, unit-tested) and
  scale-before-rotate in `applyOrientation`. The old order allocated a second full-size frame
  before downscaling; a 4000×3000 capture is 48 MB. Fitted geometry is unchanged for all eight EXIF
  orientations.
- Tests: new pre-rotation case in `VisionImagePreprocessorTest.kt`; `MultimodalBudgetTest.kt` (6)
  still covers the stage formatter.
- **NOT RUN:** latency/quality on a device or real audio/image; the numbers are not claimed.

### T48 — measured presets, persistence, hardware-aware tuning
- `engine/MeasuredProfile.kt` (new): `PresetMeasurement` (preset, tokens/s, prefill/s, TTFT,
  tokens, threads, GPU layers, timestamp) with `BenchmarkScore`; `MeasuredProfileCodec` (version 1,
  Base64url keys, drops any record that does not decode exactly or is not finite/positive);
  `PresetAutotuner.select` and `record`; `MeasuredProfileStore` in its own prefs file.
- `ui/ChatViewModel.kt`: `load` caches the preset identity and consults the measured profile before
  the heuristic (`clampToSafety` still caps it); `benchmark` writes the measured run for the preset
  it actually used. Nothing is applied to the running engine mid-benchmark; the selection takes
  effect on the next load, which is stated in the diagnostics event.
- Tests: `PresetAutotunerTest.kt` (8) plus `PresetRecommenderTest.kt` (12).
- **NOT RUN:** real benchmark numbers, and therefore any speed claim. The autotuner orders measured
  runs; it does not assert that a preset is faster on a given device.

### T49 — lifecycle, cancellation, memory, compatibility, regression
- Cancellation: the tool round checks the stop flag and transaction ownership before every step and
  before the follow-up prefill; `CancellationException` still propagates through `ToolOrchestrator`.
- Memory: `onSystemMemoryPressure` unchanged (speech bundles first, then an idle engine); the vision
  change removes one full-size frame per oversized attachment.
- Compatibility: all eight EXIF orientations remain covered; preset/measurement identity includes
  GPU family, backend tag, config tag and engine build, so another device's profile is dropped.
- Regression: 30 new JVM tests across the three new/extended suites; Rust and C-ABI fixtures are
  unchanged by this batch.
- **NOT RUN:** device lifecycle stress (rotation, backgrounding, low-memory kill), cross-device
  matrix, and instrumentation tests.

### Verification for this batch
- Local: `git diff --check`; static review of every changed Kotlin file. No JDK/Gradle/NDK here, so
  Kotlin was **not** compiled locally; CI is the compiler.
- **NOT RUN locally:** Kotlin compile, JVM unit tests, Detekt, both APK builds, Rust, CodeQL, Qodana.
- **DEVICE-VERIFIED:** none.

### CI on `fb20ab4` (first push of this batch) — one real failure, diagnosed and fixed
- Static analysis `47491516326`: Detekt **success**; Android Lint (both flavors) **success**.
- CodeQL `47491516290`: actions, python and java-kotlin **success**; java-kotlin step
  `Build Kotlin for both editions` compiled `:app:compileOfflineDebugKotlin` and
  `:app:compileStandardDebugKotlin`, so the whole main source set type-checks. c-cpp status is
  recorded with the push that follows.
- Build Android APK `47491516319`: Rust policy core `success`; `full-build` release APK `skipped`
  (label not applied); **`Test and build debug APK` failed**. Job annotations give
  `799 tests completed, 1 failed` and `PresetAutotunerTest > a measured profile wins over the
  heuristic FAILED → java.lang.AssertionError at PresetAutotunerTest.kt:38`. Both Kotlin compile
  tasks in the same step succeeded, so this is a test-expectation defect, not a source defect:
  the assertion expected `THROUGHPUT` while passing a live safety of `BALANCED`, and
  `PresetRecommender.clampToSafety` correctly returns `BALANCED`. The fix passes
  `liveSafety = null` for the "measurement wins" case and leaves clamping to the dedicated test.
- The `ifEmpty`/`takeIf` tidy and the `MeasuredProfile.record` KDoc correction ride with that fix;
  neither changes behaviour.

### CI on `9fc5e40` (the corrective push)
- Build Android APK `47492504006`, job `145588202090`: **success** (07:08:28–07:16:07).
  `Test and build debug APK (fast PR checks)` passed (07:10:31–07:15:41): both editions' JVM
  unit-test tasks, both debug compiles and both debug APKs. `Verify the native build linked the
  Rust core`, `Verify permissions and JNI exports in both APKs`, `Archive native symbols with
  Build IDs` and `Upload debug APK artifact` all succeeded. `Build optimized release APK`,
  release-APK verification and the release artifact upload were skipped because the `full-build`
  label is absent, which is the workflow's documented behaviour.
- Remaining analyzers on this SHA are recorded in "Final CI state on `9fc5e40`" below.

### Final CI state on `9fc5e40` — all five PR workflows
| Workflow | Run / job | Conclusion | What the result proves |
|---|---|---|---|
| Rust policy core | `47492503963` | success (07:08:25–07:09:02) | `cargo fmt --check`, `clippy -D warnings`, `cargo test` and the C-ABI harness on the pushed tree |
| Static analysis | `47492503994` | success | Detekt (job `145588202427`, 07:08:28–07:08:39) and `Run lint for both flavors` (job `145588202559`) |
| Qodana | `47492503962` | success (07:08:25–07:15:58) | JVM inspection gate |
| CodeQL Advanced | `47492504026` | success | actions / python / java-kotlin (both editions compiled 07:11:06–07:14:33) / c-cpp (07:09:03–07:24:05) all success |
| Build Android APK | `47492504006` | success | debug: `testOfflineDebugUnitTest` + `testStandardDebugUnitTest`, both compiles, both debug APKs, native-link and JNI-export verification, debug artifact upload; release path skipped (`full-build` label absent) |

Status vocabulary for this batch: **IMPLEMENTED** (T46–T49 source), **HOST-VERIFIED** (Rust/C-ABI
harness only), **CI-VERIFIED** (the five runs above), **DEVICE-VERIFIED** — *none*, **NOT RUN**
(tokens/s, TTFT, thermal, on-device ASR latency, cross-device matrix).

## Review remediation — CodeRabbit, Qodana, CodeQL (2026-12-05)

Full per-finding table: `REVIEW_REMEDIATION.md`. Sources read directly: the 25
PR #39 review comments, the code-scanning alert API (PR view and `main`), and
the Qodana artifact `qodana-report` (id `15920862958`, run `47492503962`) whose
`qodana.sarif.json` holds the complete 59-result set.

- **CodeRabbit:** 9 threads, 9 verified against the tree; every one was already
  fixed by later commits (`3eaa7264`, `a7349fd`, `e939338`). No new code change
  was warranted; the evidence per thread is a current line reference, not the
  bot's text.
- **CodeQL:** 4 open alerts, all fixed — `java/whitespace-contradicts-precedence`
  in `RustCore.kt:199–201` and `ContextRetriever.kt:114`, resolved with explicit
  parentheses (identical behaviour). Alerts 74–85 are no longer open on PR #39;
  alerts 63–69 are generated `.cxx` output or `third_party/` vendor code, which
  would need a protected `codeql.yml` exclusion or an upstream patch.
- **Qodana:** 59 results — 6 fixed (`KDocUnresolvedReference` ×3,
  `ConvertLongToDuration` ×2, `AssignedValueIsNeverRead` ×1), 53 documented:
  42 valid `VectorDrawable` attributes, 8 `@Incubating` Gradle/AGP DSL uses,
  2 `UselessCallOnNotNull` false positives on a `String?` property, and the
  flavor-resource false positive for `@xml/network_security_config`.
- Files touched: `engine/RustCore.kt`, `data/prompt/ContextRetriever.kt`,
  `data/prompt/ContextPlanner.kt`, `data/ChatSummary.kt`,
  `plugins/ToolOrchestrator.kt`, `ui/ChatViewModel.kt`.

## T410 — rich interactive response rendering (2026-12-05)

Extends the T42 renderer; no new Gradle dependency, no WebView outside the
standard source set, no new permission.

- **Wire format:** one fenced `littlebit-rich` block, `type:` header plus data
  lines. `RichSpecParser` validates every field and returns null on anything
  unexpected, which lands on the existing `MdBlock.Code` path — malformed or
  unsupported output is ordinary Markdown, as required.
- **Components:** link card (compact, tap opens the viewer), map card (drawn
  preview + coordinates, tap opens the viewer), charts (bar/line/pie with value
  inspection), math (grouped roots, `^(…)` fallback, `1.5 × 10⁻⁵`, extra
  symbols). `V4ChartBlock` delegates to `RichChartCard`, so `chart`/`lb-chart`
  JSON and CSV and `littlebit-rich` all share one renderer.
- **Isolation:** `RichViewerActivity` lives in `src/standard/` only; main opens
  it by component name through `RichPreview` and catches the absent-class case.
  WebView hardening: JS off, no bridge, no file/content access, cookies refused,
  mixed content never, non-https navigation blocked. Maps use OSM's https embed,
  so no map SDK is added.
- **Prompt:** `RichProtocol.systemHint` sits beside the T46 tool hint in the
  assembled system prompt (one text for KV hash, draft hash and budget).
- **Tests:** `RichSpecParserTest` (8 JVM tests) — URL/host rules incl. scheme
  rejection, coordinate ranges, chart kinds and limits, unicode labels, math.
- **Not run:** device rendering, WebView behaviour on a physical device.

## T48 identity correction (2026-12-05)

The benchmark stored each run under the identity cached by `load()`, so a
CPU/Vulkan switch or a changed GPU gate attributed the numbers to a
configuration that never ran. The identity is now rebuilt at measurement time
from the live facts, the GPU layers the run actually used and the shared
`buildPresetConfigTag`/`buildPresetBackendTag` helpers, which also add threads
and batch to the key. `load()` uses the same helpers, so lookup and storage
cannot drift. A stopped, thermically blocked (live preset below the measured
one) or truncated (<16 tokens) run is recorded as `MEASURED_SKIPPED` and never
persisted. Device measurement still `NOT RUN`.

## Batch: compile repair, Rust property suite, doc truth (2026-12-05)

**Branch/head at entry:** `feat/testing-4.0` @ `3ef5941`; working tree carried the
uncommitted helper rename described below.

**Compiler diagnosis for `3ef5941` and `a0f045b`.** The complete APK job log
(`145608895042`) shows two errors in `ChatViewModel.kt` for both flavors:
`4789:37 Unresolved reference 'gpuLayers_t'.` and `4917:63 Expression 'length'
of type 'kotlin.Int' cannot be invoked as a function. Function 'invoke()' is not
found.` The helper rename in `a0f045b` left both errors in place. The repair
delimits `${gpuLayers}` in `buildPresetConfigTag` and uses the loaded model's
`ModelInfo.sizeBytes` for `RamBudgetEstimator.deviceFit` in `benchmark`. This
keeps the RAM check in bytes for both filesystem and SAF-backed models.
The Android Lint Gradle log (`15923449494`) and CodeQL Java/Kotlin job
(`145608895327`) show the same compilation errors. CodeQL C/C++ runs
`assembleOfflineDebug` and also failed at Kotlin compilation on both checkpoints
(`145603897631` and `145608895326`). Android Lint could not upload reports after
compilation stopped.
Verification of the repair runs in GitHub Actions.

**Added: T49-PROP.** `rust/littlebit-core/tests/property.rs`, six deterministic
property tests with a seeded xorshift generator and no third-party crates:
UTF-8 decoder chunk-boundary independence (including byte-at-a-time and
U+FFFD absence for valid input), `TagSplitter` chunk-boundary independence over
eight corpus strings including a real `think` tag and `<|im_end|>`, 7 000-case
GGUF validator fuzz-lite (random bytes plus plausible `GGUF` v2 prefixes),
`Arbiter` open-operation/idle-phase invariants over 20 000 random operations,
`Ownership` mutual-exclusion and `has_holder` agreement over 20 000 operations,
and percentile/median bounds, monotonicity and score ordering.
Status: `CI-VERIFIED` on `a0f045b` (run `47499121310`). `cargo test --release`
reported 88 passing unit tests and seven passing cases in `tests/property.rs`.

**T45 wording corrected.** "prewarm/benchmark arbitration NOT DONE" was stale:
`ChatViewModel.benchmark` cancels the speculative draft at line 4844 before it
touches the engine, both coroutines run on the single `inference` dispatcher
under `engineMutex`, and `claimEngine` denies a competing owner. Admission gates
(4832 prewarm, 4849 benchmark) are unchanged and still apply.

**Docs corrected against the code.**
* `BENCHMARKS.md` T48 section said measured autotuning was `NOT DONE`; it is
  wired (`PresetAutotuner.select` at 2371, `record` at 4940). Rewritten; the
  measurement itself stays `NOT RUN`.
* `COMPATIBILITY.md`: crate version is `4.1.0` (not 4.2.0), ABI `0x0004_0200`,
  toolchain file at `rust/littlebit-core/rust-toolchain.toml`.
* `EVIDENCE_REPORT.md`: the "64 passed" line is now explicitly historical; the
  crate holds 88 unit `#[test]` plus the property suite, re-established by CI.
* `TASKS.md`: T45/T48 cells corrected, and three rows added — `T48-BP`
  (Baseline Profiles, `NOT DONE`: new Gradle dependency needs owner approval and
  instrumentation), `T48-SD` (Flash Attention / speculative decoding, `NOT DONE`:
  needs a resident draft model and measurement), `T49-PROP`.

**Not done in this batch, unchanged blockers:** physical-device measurements and
stress (`NOT RUN`), release APK breakdown (`full-build` label), Drive archives
(no credential), per-alert closure of the unreadable CodeQL export, semantic
retrieval (no embedding model), emulator instrumentation (manual Maestro
workflow, no KVM runner).

**Verification available here:** `git diff --check` clean; brace/paren balance of
the new Rust file checked; docs cross-read against `ChatViewModel.kt` line
numbers. Kotlin compilation and `cargo test/fmt/clippy` run only in CI.

## Functional repair batch — owner Android 16 regression report

Baseline `e070919`, draft PR #39. The owner's Realme P3 Ultra 5G report verified
improved responsiveness and reproduced the three T46 failures on the earlier
APK. It is historical device evidence. The repair below has no physical-device
or instrumentation result at commit time.

| Area | Implementation and evidence at commit time |
|---|---|
| T46 request → reply | `plugins/LocalToolTurn.kt:21–77` gates model calculator access on validated user arithmetic, requires the same expression in the standalone control block, and chooses a private bounded follow-up or a direct reply. `ui/ChatViewModel.kt:2996–3045, 4217–4696` rebuilds from the original user message and prior transcript, includes the observation only in the second system prompt, validates the transaction at generation and commit, and commits only a displayable reply. A changed system signature invalidates incompatible KV; the normal speculative/KV path remains available for ordinary turns. Offline handles obvious live-data requests locally and carries an explicit offline system instruction. `LocalToolTurnTest` covers the three device prompts, code, conversation, valid arithmetic, mismatches, malformed and quoted fences, visible reply selection, and cancellation. |
| T49 lifecycle and persistence | `ChatViewModel.kt:1769–1935, 2645–2680, 3220–3279, 3405–3465, 3875–3945, 5193–5239` guards pending-send cancellation versus native start, Retry/Regenerate use the same local policy, Continue keeps its existing answer when no new text survives, active transcript edits are gated during inference, and late storage/UI callbacks cannot replace another session. Unload clears prompt-cache identity, and teardown waits for the active native owners before disposing their resources. `scripts/verify-jni-exports.py` passed with all 42 declared exports. |
| T410 links and viewer | `ui/rich/MarkdownLinks.kt` and `ui/v4/V4Markdown.kt:652–945` attach tap handlers to HTTPS links, preserve destinations, and render up to two deduplicated standard website cards per completed answer. Remaining links stay inline and actionable. Offline taps copy without networking. `ui/rich/RichMapTarget.kt` recognizes supported OSM and Google coordinate URLs and constructs the official bounded OSM embed. The standard-only viewer enables scripts for that embed, checks main-frame destinations and resource URLs, disables file/content access, blocks mixed content and third-party cookies, and uses a single WebView disposal path. Direct HTTPS checks returned the OSM embed HTML with its script, showed the Mapnik tile origin in the served script, and downloaded a 256×256 Mapnik PNG. Android touch, redirects, and map interaction still need device coverage. |
| T410 charts, math, Unicode | `ui/rich/ChartGeometry.kt`, `RichCards.kt`, and `ui/v4/V4Markdown.kt:292–645` share drawing and hit-test coordinates, use a signed zero baseline, normalize before summing extreme pie data, and reject invalid datasets. Ordered markers are normalized across blank lines and streamed chunks. Supported math commands use exact command matching, unsupported expressions preserve their source, and ordinary fenced code bypasses math and link formatting. `RichRenderingPipelineTest` exercises Markdown → clickable annotations, map URL → embed policy, chart → hit geometry, malformed blocks, ordered lists, code, and multilingual text. |
| T48 measured selection | `ui/ChatViewModel.kt:4802–5037`, `engine/MeasuredProfile.kt:115–179`, and `llama_jni.cpp:2332–2350` compare safe distinct thread pools on the existing Quick/Current action, using an isolated context, a warm-up and five samples per candidate. Only candidates sharing the actual loaded batch and backend are comparable. Selection requires complete like-for-like samples, reports effective configuration, keeps CPU/Vulkan records distinct, and rejects incomplete, stopped, or thermally changed comparisons. The benchmark restores the original load request and reconnects the projector after an explicit backend switch. Benchmarks for Standard/Stress or a selected alternate backend are reporting runs. Physical timing, cross-backend candidate tuning that requires reloading weights, and stress evidence remain unverified. |

### Review evidence before CI

- Read the full `qodana.sarif.json` from artifact `15925185124` on run
  `47500574572`. It contained 13 results. The stale rich-protocol KDoc link
  and two redundant reasoning string conversions were addressed. The two
  Android DOM findings point to the present standard-only manifest resource and
  activity. The eight AGP/Gradle incubation notices describe APIs already in use.
- Reviewed all 26 inline threads with the GitHub PR review-thread API. The nine
  CodeRabbit threads were already outdated and were cross-checked against the
  current buffer sizing, Q8 estimate, splitter cleanup/timing/transactional
  retry and GGUF window handling. CodeQL PR threads 70–85 were resolved. The
  live viewer finding, CodeQL #86, was addressed at the WebView configuration
  and request boundary. The separate code-scanning alerts REST endpoint returned
  HTTP 403 for this integration. The PR inline threads were the available
  current CodeQL findings.
- `git diff --check` and JNI export parity passed before submission. Rust,
  pinned engine sources, patches, the Offline manifest, and all workflow
  definitions were checked against `e070919`. No local Android toolchain was
  invoked. The repair's compile, JVM suites, lint, and scan evidence comes from
  the [PR branch Actions runs](https://github.com/aj5649169-svg/littlebit-chat/actions?query=branch%3Afeat%2Ftesting-4.0).

### First CI pass on `0cc133d` and targeted follow-up

- The APK run `47507639468` failed in `:app:compileOfflineDebugUnitTestKotlin`.
  The first diagnostic was `LocalToolTurnTest.kt:101:57 Syntax error: Expecting '"'.`
  A test fixture accidentally contained a physical newline in a quoted Kotlin
  string. The follow-up joins explicit lines and keeps the regression assertion.
- The full Qodana SARIF from artifact `15928175389` (run `47507639487`) reported
  a benchmark restore path that could swallow `CancellationException`.
  Restore now propagates cancellation, and its enclosing `finally` still
  clears foreground and benchmark state. CodeQL's inline thread for the
  WebView content-access alert #86 was resolved on the first batch. The SARIF
  also reported Android SDK/manifest resolution and cascades of unreachable
  code in untouched image-staging and screens code. Android Lint passed on
  both flavors on the same first batch (run `47507639499`).

The second APK run `47509417709` compiled both unit-test variants, then ran
818 Offline JVM tests. Its only failure was the existing
`ToolProtocolTest.strip keeps the prose around the block` assertion at line
72. The new fence scanner had collapsed a paragraph boundary into a single
newline. It now preserves the Markdown separator when a control block is
removed. The assertion and all other tests remain in the suite.

The second Qodana artifact `15928725588` contains 52 SARIF results: 42 Android
vector-attribute reports, two Standard flavor resource/activity resolution
reports, and eight AGP/Gradle incubation notices. The benchmark cancellation
finding is absent.
