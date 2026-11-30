# Folder 07 — KV Cache Blocking & Image Studio Recovery (`release/v2.0.0-core`)

**Inspected source revision:** `f818fb1` (`release/v2.0.0-core`, verified with
`git ls-remote` before editing). This work sits on `ea66875` (folder-06 proof
corrections) and is a fast-forward of that branch.

**Device:** Realme P3 Ultra / RMX5030, Android 16, 12 GB RAM, Mali-G615.

**Status meaning:** `[x]` means the source deliverable in this folder is
implemented and covered statically/in CI. It does **not** mean the physical
device accepted it: the device column is tracked separately and is still
`[NOT DONE]` for every task because this environment has no phone and no
Android toolchain (AGENTS.md forbids local JDK/SDK/NDK/Gradle).

---

## REG-07-01 — Remove automatic disk KV saves from interactive chat

**Status:** `[x]` source + tests (physical device `[NOT DONE]`)

**Root cause fixed:** Folder 06 deferred the sidecar write by 1.5 s but still
scheduled it automatically after every completed reply, then held
`engineMutex` with `EngineOwner.KV_SAVE` for a synchronous `saveKvCache` JNI
call. On the new APK that native write ran 26.2 s and 31.0 s; the following
Send queued behind the single inference dispatcher.

**What changed**

1. No reply schedules a save. The `scheduleKvCacheSave(...)` call in
   `generateReply` is gone (`ui/ChatViewModel.kt:3513`), and the 1.5 s deferred
   job, its cancellation helper and `KV_SAVE_IDLE_DELAY_MS` are deleted. This is
   a removal of the automatic serialization, **not** a SendGuard wrapped around
   the old wait: the KV gate exists only for the user's explicit save.
2. Disk persistence is off by default and the old default-on population
   migrates to off without touching an explicit user choice:
   `data/SettingsStore.kt:190` reads
   `KvCachePolicy.DEFAULT_DISK_PERSISTENCE = false`
   (`engine/KvCachePolicy.kt:23`). Only a user toggle ever wrote
   `save_kv_cache`, so an absent key (old default) becomes off while a stored
   value is preserved (`migrateStored`, `engine/KvCachePolicy.kt:26`).
3. Saving is now one explicit, labelled action:
   `saveKvCacheNow()` (`ui/ChatViewModel.kt:4340`). It refuses a disabled
   cache, an unloaded model or a busy engine
   (`KvCachePolicy.manualSaveAllowed`, `engine/KvCachePolicy.kt:35`), claims
   the engine as `EngineOwner.KV_SAVE`, and reports the real outcome.
4. A manual save is exclusive and truthful. `kvSaving` participates in `busy`
   (`ui/ChatViewModel.kt:856`) and in `SendGuard` (`ui/SendGuard.kt:37`,
   `:106`): a Send tapped during the write is refused with a named reason
   instead of being accepted and then stalled.
5. Native ownership is retained until the JNI call actually returns:
   `KvCacheSaveOwnership` (`engine/KvCachePolicy.kt:46`, `:52`, `:60`) hands out
   one ticket and refuses a stale release; `kvSaving` clears from
   `job.invokeOnCompletion` (`ui/ChatViewModel.kt:4407`) and the
   `KV_SAVE_EXITED` record is written only after the blocking call
   (`ui/ChatViewModel.kt:4391`). No cancellation is advertised, so
   `KV_SAVE_CANCEL_REQUESTED` can never be mistaken for an acknowledgement.
6. Restore and file safety are preserved: `tryWarmKvCache`
   (`ui/ChatViewModel.kt:4246`) still validates every metadata field and
   discards only an incompatible sidecar; `saveKvCacheAfterTurn`
   (`ui/ChatViewModel.kt:4294`) still uses the native temp file plus
   `KvCacheStore.commit` atomic promotion, and now returns 0 for a short chat
   or failed commit so Settings does not claim a save that did not happen.
   In-memory prefix reuse and chat history are untouched.

**Settings truthfulness:** the switch is now "Keep KV cache on disk", explains
that nothing is written automatically, and exposes "Save cache now" with the
measured outcome/blocker (`ui/SettingsScreen.kt:400-431`).

**Tests**

- Default/migration and no-automatic-save policy, manual-save gating and the
  fake blocking writer / stale-ticket cases: `test/.../KvCachePolicyTest.kt:19`.
- Competing Send while saving is refused by name: `SendGuardTest.kt` (KV_SAVE
  case).
- Existing sidecar identity/atomic-commit/prune coverage: `KvCacheTest.kt`.

**Physical-device acceptance (NOT DONE):** with an upgraded install that had
the old default-on preference, finish TX1 then send TX2/TX3/TX4 at 1 s, 3 s and
5 s. Each must reach `ENGINE_LOCK_ACQUIRED` promptly and no `KV_SAVE_STARTED`
may appear unless the user pressed Save. Then press "Save cache now" once and
confirm: the button shows Saving…, chat refuses a Send with the KV reason, and
`KV_SAVE_STARTED`/`KV_SAVE_DONE`/`KV_SAVE_EXITED` are sequential with no second
Save. Reopen the chat and confirm restore; confirm in-memory reuse still works.

---

## REG-07-02 — Stop while waiting for the engine

**Status:** `[x]` source + tests (physical device `[NOT DONE]`)

**Root cause fixed:** `stopGeneration()` only set `stopRequested` and called
`engine.stop()`; it never cancelled the queued Send coroutine. A Stop while
`stage=WAITING_FOR_ENGINE owner=KV_SAVE` therefore waited for the inference
dispatcher to free (7.1 s and 6.0 s on the device) before any cancellation
state could run.

**What changed**

1. `sendFrom` keeps the accepted turn's job (`ui/ChatViewModel.kt:2142`,
   `activeSendJob` at `:2365`).
2. `stopGeneration` now handles `PENDING`/`PREPARING`/`WAITING_FOR_ENGINE`/
   `FORMATTING` with no native call active on the control path
   (`ui/ChatViewModel.kt:2367-2411`): it records `STOP_WAITING` (`:2396`),
   concludes and consumes the transaction, cancels the queued coroutine, clears
   Sending/Stop state on Main and shows a Retry banner immediately.
3. `SendCoordinator.cancelWaiting` (`ui/SendTransaction.kt:142`) is the atomic
   terminal transition. It refuses `GENERATING`/`FINALIZING` (native ownership
   must not be dropped), consumes the waiting turn so a new Send is accepted,
   and every later continuation checks its transaction id — the abandoned turn
   cannot generate, commit or overwrite the newer reply. The late `catch` and
   `finally` blocks are id-checked too (`ui/ChatViewModel.kt:2286`, `:2297`,
   `:2308`), so a cancelled coroutine that resumes after a new Send cannot clear
   the new turn's Sending id, banner or `isGenerating`.
4. The existing native prefill/token-loop stop checks are unchanged. A Stop
   that really is inside native work still uses `engine.stop()`.

**Tests:** `SendTransactionTest.kt:125` (waiting cancel frees the slot, stale
continuation rejected, new Send accepted) and `:142` (generating/finalizing
refused). No duplicate user message is created because Retry calls
`retryLastSend()`/`regenerateAssistant`, which reuse the committed user row.

**Physical-device acceptance (NOT DONE):** Stop during WAITING (including
behind a manual KV save), during prefill, during streaming and during
finalization; confirm the waiting Stop leaves Sending within ~1 s, the real
native owner still finishes, no ghost reply appears, and the next Send starts
cleanly. Measure the `STOP_WAITING` → cleared-UI gap and the later
`CANCELLED`/native return separately.

---

## REG-07-03 — Image Studio CPU baseline correction

**Status:** `[x]` source corrective patch (full device acceptance `[NOT DONE]`)

**Source evidence and fix:** the pinned header
`include/stable-diffusion.h@2988060` documents `params_backend = "disk"` as
reloading parameters from the model file on demand and warns it is slower;
`disk` is never selected implicitly. `sd_ctx_params_init` defaults to
`n_threads = sd_get_num_physical_cores()`, `conditioning_cache_size = 4`,
`disable_prefetch = false` and `params_backend = nullptr` (upstream
`src/stable-diffusion.cpp`; upstream docs `docs/backend.md`,
`docs/performance.md`). The old render overrode all of that with
`params_backend="disk"`, `disable_prefetch=true`, `conditioning_cache_size=0`,
`eager_load=false` and four hard-coded threads — a weight-streaming profile for
a 1.88 GB SD1.5 Q8 checkpoint on a 12 GB phone.

The corrected profile (`image-runtime/src/main/cpp/sd_jni.cpp`):

- `c.params_backend = nullptr` (`:507`): weights stay on the runtime backend;
  no on-demand checkpoint reload during sampling.
- `c.disable_prefetch = false` (`:505`): asynchronous next-segment prefetch is
  allowed again.
- `c.conditioning_cache_size = 4` (`:506`): the upstream C-API default.
- `c.n_threads = clamp(sd_get_num_physical_cores(), 2, 8)` (`:503`): the
  upstream physical-core choice instead of a fixed 4.
- `c.enable_mmap = true` retained: the checkpoint stays file-backed so a 12 GB
  phone does not pay for a second anonymous copy.
- `c.diffusion_flash_attn` is off for the CPU baseline and on only for a real
  GPU attempt (`:581`), matching upstream's default rather than forcing it on
  CPU.

**Truthful backend reporting:** `nativeBackendPlan()`
(`sd_jni.cpp:412`, `SdNative.kt:101`) reports the actual plan (for this device:
`CPU (Mali Vulkan guard)`); `BACKEND_REQUEST`/`BACKEND_DISCOVERY` record that
instead of the false "GPU then CPU". The resolved attempt backend is shown in
the Studio progress caption (`ImageStudio.kt:658`, `:934`) and logged as
`SELECTED_BACKEND` from the native snapshot.

**RAM validation (source):** the memory-backed profile is not assumed. Before
`new_sd_ctx`, native sums the checkpoint plus TAESD bytes and reads
`MemAvailable` from `/proc/meminfo` (`sd_jni.cpp:374`, `:557`). The checkpoint
plus a 1.5 GB sampler/VAE working set must fit without swapping; otherwise the
render falls back to upstream `params_backend="disk"` (`:560`) instead of
OOM-ing. The chosen profile is published as `nativeProfile()`
(`sd_jni.cpp:454`, `SdNative.kt:109`), recorded as `MEMORY_PROFILE`
(`ChatViewModel.kt:690`) and shown in the Studio caption
(`ImageStudio.kt:934`), so a real run states `resident` or `disk-lowram` rather
than guessing.

**Not done / blockers:** no physical device and no Android toolchain, so the
CPU baseline has not been timed and no complete image has been produced. Vulkan
selection was intentionally not added as a toggle: the Mali/Immortalis guard
still refuses Vulkan on this device, and exposing an override without a
verified driver path would reintroduce the process-terminating crash. TAESD
size/model guards and the cancel/ack ownership path from folder 06 are
unchanged.

**Owner retest (must not be marked complete from source):**
1. Small SD1.5 text-to-image, 256×256, 4–8 steps, CPU — record
   `MODEL_LOAD_STARTED`, `SAMPLING_STARTED`, each `STEP_COMPLETED`, VAE and
   total time, and confirm a complete image.
2. Same checkpoint via img2img and inpainting (photo + mask, 512×384, 13 steps,
   strength .75, TAESD) — confirm step progress advances and an output appears.
3. Cold and warm runs; confirm `BACKEND_REQUEST=CPU (Mali Vulkan guard)` and no
   silent GPU claim.
4. Cancel during sampling: measure `CANCEL_ACKNOWLEDGED`, confirm a later
   render and a later chat load both succeed with no leak.
5. Report actual durations/backend; if any step still exceeds the watchdog
   without a counter change, attach the native log.

---

## REG-07-04 — Prompt Lab output rendering

**Status:** `[x]` source + tests (physical device `[NOT DONE]`)

The A/B engine and sampler behaviour are untouched (`runPromptLab` still runs
each preset on a reset, empty cache). The rendering bug was that
`LabResultCard` printed `run.output` raw, so supported models showed literal
`think` tags. It now runs the stored output through
`ThinkBlocks.normalizeChannels` + `ThinkBlocks.split`
(`ui/PromptInspectorScreen.kt:422`) and renders reasoning under a separate
"Reasoning" label while keeping the answer and all metrics. Errors still stay
in `labError`; no raw reasoning is written to diagnostics.

**Tests:** `ThinkBlocksTest.promptLabOutputSplitsStructuralTags` pins that no
structural tag reaches the answer text.

**Physical-device acceptance (NOT DONE):** run A and B again, confirm two valid
results, no raw `think` tags, unchanged TTFT/t/s/token metrics, and ordinary
chat still accepts a Send after the lab finishes/cancels.

---

## Verification ledger

| Task | Status | Exact `file:line` proof | CI evidence | Physical-device evidence / blocker |
|---|---|---|---|---|
| REG-07-01 | `[x]` source | `ChatViewModel.kt:3513` (no per-turn save), `:4340` (manual save), `:856` (busy), `SettingsStore.kt:190`, `KvCachePolicy.kt:23/26/35/46`, `SendGuard.kt:37/106` | Pending this push | `[NOT DONE]`: no device; run the 1/3/5 s Send sequence and one manual save as above |
| REG-07-02 | `[x]` source | `ChatViewModel.kt:2365` (job), `:2367-2411` (control path), `:2396`, `:2286/2297/2308` (late-continuation id guards), `SendTransaction.kt:142` | Pending this push | `[NOT DONE]`: no device; Stop at WAITING/prefill/stream/finalize and measure |
| REG-07-03 | `[x]` source patch | `sd_jni.cpp:503/505/506/507/512/581`, `:374/557-560` (RAM check), `:621` (profile), `:412/454`, `SdNative.kt:101/109`, `ImageStudio.kt:934` | Pending this push | `[NOT DONE]`: no device/toolchain; complete image, phases, cold/warm and cancel still unmeasured |
| REG-07-04 | `[x]` source | `PromptInspectorScreen.kt:422`; test in `ThinkBlocksTest` | Pending this push | `[NOT DONE]`: no device; rerun A/B and inspect rendered output |

**Release decision:** NO MERGE / NO RELEASE until the owner physically verifies
consecutive chat Send (no 20–31 s wall), Stop while waiting/streaming, a
complete Image Studio output, and two clean Prompt Lab results.
