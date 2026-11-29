# Folder 01 — CRITICAL BUG AUDIT, SILENT SEND FIX & STABILITY (`release/v2.0.0-core`)

**Target Branch:** `release/v2.0.0-core` (PR #25 — NOT merged to `main` yet; ALL commits go directly on `release/v2.0.0-core`).
**Enforcement:** Follow `AGENTS.md` Section 2 strictly. ZERO skipping, ZERO `sleep`, ZERO stubs. Every `[x]` MUST include exact `file:line` proof and what triggered the bug.

**Status Legend:**
- `[ ]` Pending
- `[x]` Completed (MUST include exact `file:line` proof + root-cause explanation)
- `[NOT DONE]` Blocked (MUST include exact technical blocker)

---

## STAB-00 [P0 — ABSOLUTE BLOCKER] — Audit & Completely Fix Silent "Hi" Send Button No-Op + Dead Benchmark Button
- **Status:** `[x]`
- **Root-cause analysis (the exact silent lines):**
  1. `ui/ChatViewModel.kt` `send()` began with `if (busy) return` — no bubble, no banner, no crash. `busy` is a five-flag OR (`studioBusy`, `summarizing`, `isGenerating`, `benchmarking`, `loadProgress >= 0f`, plus `ramWarning != null`), so any one stuck flag made Send inert with zero feedback.
  2. `sendFrom()` returned a bare `false` on `busy`, on a blank draft and on `!engine.isLoaded`, and its callers (`resend`, `regenerate`) propagated that `false` without a message.
  3. `benchmark()` began with `if (busy || !isLoaded) return` and then used `?: return` for a missing model path — the "dead Benchmark… button" in Settings.
  4. A Stop that landed between dispatch and `commitUser()` hit `if (stopRequested) return@withLock`, which returned **after** `input` had already been cleared: the typed text was destroyed with no message.
  5. `catch (e: Exception) { if (!stopRequested) chatError = e.message }` in `benchmark()` wrote `null` for a message-less exception, so a failed run also showed nothing.
- **Fix:**
  - New pure-Kotlin `ui/SendGuard.kt` (`SendGuard.Gate:20`, `Snapshot:39`, `Decision:54`, `decide:63`, `benchmarkBlocker:118`) names every gate and its exit path.
  - `ChatViewModel.sendSnapshot():1656` feeds it; `send():1671` takes the RELOAD branch for a remembered model (so `lastModelName` still one-tap reloads instead of reading as "no model") and otherwise sets `chatError` for any refusal.
  - `sendFrom():1687` reports instead of returning `false` silently; the mid-send stop now restores the draft and explains (`ChatViewModel.kt:1826`).
  - `benchmark():2751` is gated by `SendGuard.benchmarkBlocker` (`ChatViewModel.kt:2803`) and reports a missing model/path and message-less failures.
  - **Mali Vulkan defaults (requirement 6).** `cpp/llama_jni.cpp` detects the Mali/Immortalis family by backend name (`:395`), logs the forced profile (`:1132`), caps the never-safe wider default so Mali uses a 32-token ubatch (`:1171-1172`), and forces `LLAMA_FLASH_ATTN_TYPE_DISABLED` + F16 K/V instead of the AUTO + Q8_0 path that lets the Mali driver kill the process before the probe can report (`:1193-1197`). A failed `llama_process` returns a non-zero, human-readable error to Kotlin (`prefill_decode: rc=<n> chunk=<m>`, `:1499`) instead of returning silently.
- **Evidence:** `ui/SendGuard.kt:63`, `ui/ChatViewModel.kt:1708`, `:1723`, `:1739`, `:1826`, `:2799`, `:2803`, `cpp/llama_jni.cpp:1171`, `:1197`, `:1499`.
- **Acceptance:** Tapping Send with a loaded model at a 512-token context always appends the message or shows a specific banner; pure-JVM coverage in `test/java/com/littlebit/chat/SendGuardTest.kt` (`a loaded model with a draft always sends`, `every busy owner names itself and its exit`, `a remembered model reloads instead of reading as no model`).

---

## STAB-01 — End-to-End `ExceptionInInitializerError` & Native Init Guard Verification
- **Status:** `[x]`
- **Verification (already implemented on this branch; re-confirmed, not duplicated):**
  1. `engine/LlamaJni.kt` has **zero** `init { System.loadLibrary(...) }` blocks; loading is confined to `@Synchronized fun load(): String?` at `LlamaJni.kt:25`, which records `EngineInitState.describe(t)` instead of throwing.
  2. `engine/EngineInitState.kt:39` `unwrap()` follows `ExceptionInInitializerError.exception` → `cause` (8 hops max, cycle-safe); `describe():57` returns a `<= 180`-char line; `readable():77` keeps ordinary messages.
  3. `LittleBit inference` executor wraps every runnable and posts `EngineInitState.describe(t)` to `chatError` (`ui/ChatViewModel.kt:100-101`); `sendFrom`/`benchmark`/`summarize` rethrow `CancellationException` and report everything else.
  4. JNI parity: `LlamaJni.kt` declares exactly 22 `external fun` symbols (`grep -c 'external fun'` = 23 including the doc-comment line) and `cpp/llama_jni.cpp` exports the matching 22 `Java_com_littlebit_chat_engine_LlamaJni_*` entry points; no signature was added or removed in this change.
- **Evidence:** `engine/LlamaJni.kt:25`, `engine/EngineInitState.kt:39`, `:57`, `:77`, `ui/ChatViewModel.kt:100`.

---

## STAB-02 — Explicit Runtime RAM Headroom Check & Graceful Low-Memory Abort
- **Status:** `[x]`
- **Root cause:** the pre-load check only asked "is this `Risk.SAFE`?", so an estimate at or above physical RAM still reached `llama_model_load_*` and let the kernel's low-memory killer end the process with no explanation.
- **Fix:**
  - `data/RamBudgetEstimator.kt` gains `LoadGate { SAFE, WARN_NEAR_LIMIT, BLOCK_CRITICAL_OOM }`, `LoadDecision` and `loadGate():203`. Unknown RAM (`totalBytes <= 0`) is never refused; `BLOCK` fires when the credited estimate reaches physical RAM and carries an actionable message (smaller quant / 1K context / CPU).
  - `ui/ChatViewModel.kt:961` refuses a blocked local load with `chatError` before any allocation; `ui/ChatViewModel.kt:1321` does the same for a SAF document, reporting through the Model Hub `loadError`.
  - `WARN_NEAR_LIMIT` keeps the existing dialog with its "Load anyway" escape hatch, so a 12 GB phone at ~52 % of total RAM is not newly blocked.
  - `onSystemMemoryPressure()` still refuses to unload while `busy || isGenerating || benchmarking || studioBusy`, so a trim signal cannot race an active generation.
- **Evidence:** `data/RamBudgetEstimator.kt:203`, `ui/ChatViewModel.kt:961`, `:1321`.
- **Acceptance:** `test/java/com/littlebit/chat/RamBudgetTest.kt` — `loadGateRefusesAnEstimateAtOrAbovePhysicalRam`, `loadGateWarnsBeforeTheKernelHasToKill`, `loadGateAllowsAComfortableLoad`, `loadGateNeverRefusesAnUnknownDevice`, `loadGateCreditsTheOutgoingModelBeforeRefusing`.

---

## STAB-03 — `ImageInputs.kt` Explicit `OutOfMemoryError` Guard
- **Status:** `[x]`
- **Root cause:** mask rasterisation, the 2048 px photo decode, the scaled copy and the composited output were allocated without any `OutOfMemoryError` handling, so a failed capture killed the process from Image Studio.
- **Fix:** `studio/ImageInputs.kt:89` adds `outOfMemory(stage, error)`, which rethrows a readable `IllegalStateException` (the render path already surfaces `Exception.message` inline). Guards wrap the mask bitmap (`:99`, `:121`), the photo decode (`:137`), the scaled bitmap and its pixel array, the RGB conversion, and the final composition. Every failure path recycles the intermediate bitmaps it created (`mask()` recycles in `finally`, `generate()` recycles the working bitmap in `finally`).
- **Evidence:** `studio/ImageInputs.kt:89`, `:99`, `:121`, `:137`, `:177`, `:184`, `:193`, `:228`, `:243`.

---

## STAB-04 — Crash Log Diagnostics & R8 Stack Trace Readability
- **Status:** `[x]`
- **Root cause:** `last_crash.txt` was `Thread/Time` + a trace, so a release report carried no build identity and an R8-obfuscated trace — the missing `libllama_jni.so` could not be identified from it.
- **Fix:**
  - `data/CrashLog.kt:15` `format()` accepts `metadata` (blank values skipped) and a `causeChain` line, keeping the 3-argument call and output byte-identical for existing logs.
  - `data/CrashLog.kt:45` `causeChain()` prefers `ExceptionInInitializerError.getException` over `cause` and terminates on cycles/8 hops; `deviceMetadata():69` renders version/flavor/device/API from plain values (pure JVM, testable).
  - `onTrimMemory` (`MainActivity.kt:148`) forwards to `onSystemMemoryPressure` (`ui/ChatViewModel.kt:1140`), which unloads an idle model but returns while `busy || isGenerating || benchmarking || studioBusy` (`:1145`), so a trim signal can never race a live generation.
  - `MainActivity.kt:124` passes `BuildConfig.VERSION_NAME/VERSION_CODE/FLAVOR`, `Build.MANUFACTURER/MODEL/VERSION.RELEASE/SDK_INT`; `MainActivity.kt:133` passes the cause chain. `printStackTrace` still supplies every `Caused by:` frame.
  - `app/proguard-rules.pro:16` keeps `SourceFile,LineNumberTable,Exceptions`; the JNI callback `-keep` rules for `LlamaJni`, `ProgressCallback` and `TokenCallback` were already present and are untouched.
- **Evidence:** `data/CrashLog.kt:15`, `:45`, `:69`, `MainActivity.kt:124`, `:133`, `app/proguard-rules.pro:16`.
- **Acceptance:** `test/java/com/littlebit/chat/CrashLogTest.kt` — `theHeaderCarriesBuildAndDeviceIdentity`, `aBlankMetadataValueIsSkipped`, `theCauseChainNamesTheFailureBehindTheWrapper`, `aCyclicCauseChainTerminates`, `aCauseChainIsWrittenIntoTheHeader`.

---

## STAB-05 — Pure-JVM Regression Test Suite (Folder 01)
- **Status:** `[x]`
- **Files:**
  - `test/java/com/littlebit/chat/SendGuardTest.kt` (new) — 12 cases covering STAB-00: the loaded-at-512 send, the remembered-model reload, the explained no-model refusal, cloud/calculator paths, every busy gate, and the benchmark blocker table.
  - `test/java/com/littlebit/chat/EngineInitStateTest.kt` (existing) — STAB-01 wrapper unwrapping, blank-lib line, cycle termination, 180-char cap.
  - `test/java/com/littlebit/chat/RamBudgetTest.kt` (extended) — STAB-02 gate tiers, unknown device, credit-before-refuse.
  - `test/java/com/littlebit/chat/ChatUiStateTest.kt` (existing) — snapshot contract.
- **Acceptance:** JUnit 4 only, no Robolectric/Android types; run by `:app:testOfflineReleaseUnitTest` and `:app:testStandardReleaseUnitTest` in CI.
- **Evidence:** `test/java/com/littlebit/chat/SendGuardTest.kt:1`, `test/java/com/littlebit/chat/RamBudgetTest.kt:186`, `test/java/com/littlebit/chat/CrashLogTest.kt:38`.

---

## Verification — this audit pass (static review + green CI)

- **CI: green.** Run #107 (https://github.com/aj5649169-svg/littlebit-chat/actions/runs/46300949736) passed on
  `42e04768a00e52ac47508556ac31c88bc0a89991`. The step that fails first —
  `Test and build debug APK (fast PR checks)` — runs `testOfflineDebugUnitTest`,
  `testStandardDebugUnitTest`, `compileOfflineDebugKotlin`, `compileStandardDebugKotlin`
  and `assembleOfflineDebug`, so both flavors compile and every JVM test above ran in CI.
  Debug artifact: `app-debug-apk` (57 MB).
- The two Kotlin compile breaks are fixed: the `do/while` scoping (`ui/ChatScreen.kt:371`)
  and the DSL-marker `maxHeight` read (`ui/ChatScreen.kt:1008-1023`).

- **Build-breaking defect found and fixed:** `ui/ChatScreen.kt` used
  `do { val event = awaitPointerEvent(…) } while (event.changes.any { … })`. Kotlin does not
  scope a declaration made in the `do` body into the `while` condition, so `event` was
  unresolved and every run since `684a5d8` died with
  `org.jetbrains.kotlin.gradle.tasks.CompilationErrorException` (run #101/#102/#103, step
  "Test and build debug APK"). Rewritten as `while (true) { … if (…) break }`
  (`ui/ChatScreen.kt:371`), inside the same `awaitEachGesture` (`:364`).
- **JNI parity re-proved by name, not by count:** the 22 `external fun` names in
  `engine/LlamaJni.kt` and the 22 `Java_com_littlebit_chat_engine_LlamaJni_*` exports in
  `cpp/llama_jni.cpp` were diffed name-by-name (`comm`, both directions empty). Nothing is
  declared without an export or exported without a declaration; FEAT-05's four extra
  entry points are gone with the revert.
- **R8/JNI protection (STAB-04) verified:** `app/proguard-rules.pro:2` keeps `LlamaJni`,
  `:12` keeps `studio.SdNative`, `:3-6` keep both callback interfaces and their members,
  `:16` keeps `SourceFile,LineNumberTable,Exceptions`.
- **Tests re-derived by hand, not merely present:** every assertion in `SendGuardTest`
  (12), `RamBudgetTest`'s five `loadGate` cases — recomputed with the real constants
  `WEIGHT_OVERHEAD 1.15`, `KV_BYTES_PER_TOKEN 128 KiB`, `VULKAN_OVERHEAD_BYTES 320 MiB`,
  `TIGHT_TOTAL 0.62`, `DANGER_TOTAL 0.75`, `SMALL_DEVICE_BYTES 6.5 GiB` — `CrashLogTest`
  (8), `PromptBudgetTest` (6) and the three `ChatSummary.compactionBlocker` cases.
- **Not verified here (needs a phone):** the Mali ubatch cap and the forced
  flash-attention/KV settings (`cpp/llama_jni.cpp:1171`, `:1197`) — a Realme P3 Ultra run is
  the only proof.
