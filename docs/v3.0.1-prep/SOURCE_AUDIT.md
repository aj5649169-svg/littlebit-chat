# Reference Source Audit — v3.0.1-prep

Scope: every non-trivial mechanism added on `feat/v3.0.1-prep` (GGUF vision, offline
speech, MNN Stable Diffusion rendering, diagnostics) was compared against the actual
upstream source that ships the same mechanism. Nothing in this file is quoted from
memory or from a generated summary: each entry names the exact path and line range
that was opened in this workspace or in the extracted reference archive.

Reference trees used:

| Tree | Version / commit | Location |
| --- | --- | --- |
| llama.cpp (pinned submodule) | `6aee50801d091f78b3baacd505f5e95d8e8f6838` | `third_party/llama.cpp` |
| MNN reference checkout | `7e3c6fb5225d3ccf22807ee641332669df34650d` (3.6.2) | `_sources/mnn.zip` → local reference copy |
| Edge Gallery | `1.0.23` | `_sources/gallery-1.0.23.zip` |
| Local Dream | `2.8.1` | `_sources/local-dream-2.8.1.zip` |
| Antigravity research notes | delivered handoff docs | `_sources/drive/03_VISION.md`, `04_TTS.md`, `10_RISKS.md`, `_sources/handoff/`, `_sources/hp/` |

`_sources/` is reference material and is deliberately untracked.

## 1. GGUF vision (libmtmd)

Upstream, pinned `tools/mtmd`:

- `third_party/llama.cpp/tools/mtmd/mtmd.h:78-83` — `struct mtmd_input_text { text, text_len, add_special, parse_special }`.
- `mtmd.h:138` — `mtmd_default_marker()`.
- `mtmd.h:144-148` — `mtmd_init_from_file(mmproj, text_model, ctx_params)`; returns `nullptr` on failure.
- `mtmd.h:322-340` — `mtmd_tokenize(ctx, output, text, bitmaps, n_bitmaps)` contract: number of bitmaps must equal the number of markers; **return 0 success, 1 bitmap/marker count mismatch, 2 media preprocessing error**.
- `mtmd.h:409` — the text model passed to `mtmd_init_from_file()` is required at eval time.
- `mtmd-helper.h:154` — `mtmd_helper_get_n_pos()`; `mtmd-helper.h:166-174` — `mtmd_helper_eval_chunks(ctx, ctx_llama, chunks, n_past, seq_id, logits_last, &new_n_past)`.
- `mtmd.cpp:1838-1841` and `1881` — the count-mismatch path that yields return code `1`; `mtmd.cpp:1934`, `1955`, `2079` — preprocessing failure paths that yield `2`.

- `mtmd.h:119-120` — `int image_min_tokens;` / `int image_max_tokens;` on `mtmd_context_params`, both documented as "(default: read from metadata)"; `mtmd_context_params_default()` at `mtmd.h:140` returns `-1` for both (`mtmd.cpp:602-603`).
- `mtmd-model.cpp:4557-4558` — the params are stored as `hparams.custom_image_{min,max}_tokens` before `load_hparams()`.
- `mtmd-model.cpp:672-680` (`PROJECTOR_TYPE_QWEN25VL`) — `set_limit_image_tokens(8, 4096)`, then the metadata keys `clip.vision.image_min_pixels` / `image_max_pixels` are read **only** when the custom value is `<= 0`; a positive custom token count is not converted to pixels anywhere in this branch. `mtmd-model.cpp:1402-1405` then prints the unmodified pixel limits with a "(custom value)" suffix.
- `mtmd-model.cpp:581-586`, `:607-612` and `mtmd_model::image_max_tokens()` at `:4600-4606` — only the DeepSeek-VL4 projectors actually apply the custom token cap (`dsv4_max_n_token = max(custom, 16)`).

Consequence for the blueprint's `image_min_tokens = 128` / `image_max_tokens = 512`: passing those values
would not cap Qwen2.5-VL visual tokens and would suppress a projector's own stricter pixel metadata, so
both stay at the pinned defaults. The reachable budget controls are the 896 px preprocessing cap and the
`mtmd_helper_get_n_pos()` vs `llama_n_ctx()` check at `llama_jni.cpp:1796-1798`.

Our call sites, verified line by line against those signatures:

- `android-app/app/src/main/cpp/llama_jni.cpp:12-13` — includes `<mtmd.h>` and `<mtmd-helper.h>`.
- `llama_jni.cpp:1654` — `mtmd_init_from_file(path, e->model, params)`.
- `llama_jni.cpp:1757` — `mtmd_bitmap_init(width, height, rgb.data())`.
- `llama_jni.cpp:1765` — `mtmd_input_text{prompt.c_str(), prompt.size(), false, true}` (special tokens are already applied by the chat template, so `add_special=false`; `parse_special=true` so the media marker is recognised).
- `llama_jni.cpp:1774` — `mtmd_tokenize(e->mtmd, chunks.get(), &text, bitmaps, 1)`; return code mapped exactly as the header documents (1 → marker/bitmap mismatch, 2 → preprocess failure).
- `llama_jni.cpp:1825` — `mtmd_helper_eval_chunks(...)` with `n_past = 0`, `seq_id = 0`.

Decision recorded: vision is `libmtmd` from the pinned llama.cpp, not LiteRT-LM. The
projection file is loaded by `mtmd_init_from_file` itself, so no separate projector
parser is needed.

## 2. MNN Stable Diffusion graph

Upstream MNN (`transformers/diffusion/engine/src/stable_diffusion.cpp`):

- `load()` at `:42`; latent input `mLatentVar = _Input({1, 4, 64, 64}, NCHW, float)` at `:84`; `mLatentVar->writeMap<int8_t>()` at `:87` forces the input allocation; `mSampleVar = _Concat({mLatentVar, mLatentVar}, 0)` at `:90` builds the 2-batch CFG sample.
- `forwardWithResizeCache(index, inputs)` at `:162`; the three graph stages are invoked at `:137` (text encoder), `:145` (UNet), `:153` (VAE decoder).
- Denoise loop: latent upload `memcpy(mLatentVar->writeMap<int8_t>(), ...)` at `:260`; `_Concat({plms, plms}, 0)` at `:278`; UNet call at `:279`; `_Split(noise_pred, {2}, 0)` at `:284` (CFG split); `step_plms` at `:290`, defined at `:197`.
- VAE: `latent * _Const(1 / 0.18215)` at `:304`, `_Relu6(image * 0.5 + 0.5, 0, 1)` at `:311`.
- `express/NeuralNetWorkOp.cpp:553-574` — `_Split(value, size_splits, axis)`: output count is derived from `size_splits`, so a CFG split of the 2-batch output must be exactly `{2}`.

Local Dream 2.8.1 (`app/src/main/cpp/src/PipelineSd15Cpu.hpp`) was read as the
"known-good Android integration" of the same graphs: `beginDenoise()` at `:116-186`
binds the `sample`, `timestep` and encoder inputs on a freshly created interpreter and
session, and the VAE statistics pass at `:100-113` copies host tensors with explicit
`latent_count * sizeof(float)` memcpys. That is the shape/count discipline our JNI
mirrors.

Our renderer (`android-app/image-runtime/src/main/cpp/mnn_engine.cpp`):

- `:164-181` — `tensorElements(shape)` and `requireElements(actual, shape)`; every
  input write now refuses a count that does not match the declared shape instead of
  writing past the tensor (the `writeMap` helper at `:183-190`).
- `:193-205` — `intInput()` / `timestepInput()` build 1-D inputs through the same
  checked path; the UNet timestep is `int32`, matching upstream's
  `mTimestepVar = _Input({1}, NCHW, halide_type_of<int>())` at stable_diffusion.cpp:86.
- `:307-308` — latent dimensions are derived as `width / 8`, `height / 8`.
- `:402-403` — the VAE encoder output must be exactly `{1, 4, latentH, latentW}`.
- `:417`, `:436-461` — noise and latent buffers are sized from the same
  `4 * latentH * latentW` element count before any `memcpy`.

## 3. SIGSEGV investigation

Crash evidence (owner logcat):

- `SIGSEGV code 1 (SEGV_MAPERR) fault addr 0x0` in `libsd_jni.so`
- Build ID `0ef244b59c4c93633c8cb1d2e4ac7339f14e539d`, thread `LittleBit image`
- `Java_com_littlebit_chat_studio_SdNative_nativeRender+1500`
- Repro: `taobao-mnn/stable-diffusion-v1-5-mnn-opencl`, 512×512, 15 steps, Realme P3
  Ultra, crash reported at Step 1/15.

What the audit establishes:

1. The fault address is `0x0`, i.e. a null dereference, not a wild pointer.
2. At the reported step the graph is in the UNet stage — the `_Concat({latent, latent}, 0)`
   → UNet → `_Split(noise_pred, {2}, 0)` path above.
3. Our input maps are now element-count-checked (`tensorElements`/`requireElements`),
   and the previously added null guard in the engine entry point is defensive: it
   converts a null handle into a Kotlin-visible error instead of a crash.

What cannot be established without more evidence:

- The exact frame beyond `nativeRender+1500`: the symbol archive from the
  `native-symbols` workflow covers builds from commit `df3ccc2` onward, and the crash
  predates it. `llvm-symbolizer`/`addr2line` against Build ID
  `0ef244b59c4c93633c8cb1d2e4ac7339f14e539d` has no matching symbol file, so the
  offset cannot be attributed to a source line.

Therefore the null-guard commit (`90a9660`) and the element-count checks in this
branch are recorded as **defensive corrections, not a confirmed root-cause fix**. The
hypothesis that best fits the evidence (null GPU/OpenCL buffer handed to the UNet
session on the target SoC) remains a hypothesis until a symbolicated build reproduces
it.

The target device is a Realme P3 Ultra (RMX5030): MediaTek Dimensity 8350 Ultra with a
**Mali-G615 MC6** GPU. The earlier version of this note named an Adreno GPU, which
would have pointed the OpenCL investigation at the wrong driver; Adreno-specific
workarounds (for example `adreno` tuning env vars or Qualcomm-only properties) must not
be added for this target.

## 4. Offline speech

Edge Gallery `Android/src/app/src/main/java/com/google/ai/edge/gallery/ui/common/tts/TtsPlaybackController.kt`:

- `:123-129` — `internal interface AudioFocusController { fun requestFocus(onFocusLost: () -> Unit) }`
- `:131-134` — `NoOpAudioFocusController` for environments without audio.
- `:137-161` — `AndroidAudioFocusController`: builds an `AudioFocusRequest` with
  `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK` at `:146`, and maps
  `AUDIOFOCUS_LOSS` / `AUDIOFOCUS_LOSS_TRANSIENT` to `onFocusLost()` at `:155-156`.
- `:308`, `:324`, `:340` — controller injected into the playback controller; `:906`,
  `:1068` — `requestFocus(onFocusLost = ::pause)` before playback.

Our layer (`android-app/app/src/main/java/com/littlebit/chat/engine/speech/`):

- `AudioFocusGate.kt:1-91` — same pattern with explicit `Event { PAUSE, DUCK, RESUME, STOP }`,
  a `request((Event) -> Unit): Boolean` that is idempotent, and an `abandon()` that
  always unregisters the noisy receiver and abandons the request. Beyond Edge Gallery
  it handles `AUDIOFOCUS_GAIN` as an explicit `RESUME` and the
  `ACTION_AUDIO_BECOMING_NOISY` broadcast as a `PAUSE`.
- `SpeechQueue.kt:1-67` — clause state machine (`IDLE/SPEAKING/PAUSED/FINISHED`);
  `pause()` holds the index so `resume()` restarts the current clause instead of
  skipping it; `advance()` is only legal while `SPEAKING`.
- `SpeechText.kt` — sentence/comma clause splitter with a per-clause length cap.
- `OfflineTtsController.kt` — speaks one clause at a time, tags utterance ids with the
  session so a `done` from a stopped reply cannot advance its replacement, marshals all
  engine and listener calls to the main looper, and abandons audio focus on
  stop/finish/failure.

Deliberate deviation from Edge Gallery: `AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK` is
ignored rather than ducked. `android.speech.tts.TextToSpeech` has no mid-utterance
volume ramp, and re-speaking the clause to lower it would repeat words.

Antigravity's `_sources/drive/04_TTS.md` was the research input for this design.

Neural backends (added under the owner's scoped §4 approval for
`com.google.mediapipe:tasks-audio:1.2.0`):

- `engine/speech/MediaPipeSpeech.kt` — one factory for both tasks; cache dirs
  `mediapipe_tts_cache` / `mediapipe_asr_cache`; `ASR_SAMPLE_RATE_HZ = 16000`,
  `ASR_CHUNK_SAMPLES = 1600` (100 ms). Nothing here reaches the network.
- `engine/speech/MediaPipeTtsBackend.kt` — `TextToSpeech` + `SynthesisOptions`,
  `listVoices()` for the default voice, `synthesizeAsync(...).get()` on a caller-supplied
  IO dispatcher, then `PcmPlayer.play(samples, sampleRateHz)` (24 kHz Kokoro output).
  Implements the existing `TtsBackend` contract, so `SpeechQueue`/`AudioFocusGate` are
  unchanged.
- `engine/speech/MediaPipeAsrEngine.kt` — `AudioTranscriber` streaming loop over
  `AudioRecord(VOICE_RECOGNITION, 16 kHz, MONO, PCM_16BIT)`; float chunks, `prewarm()`,
  interim previews, finals deduped by `from-to-text`, `finishStream()` at stop; the
  transcriber stays open between dictations and is closed on `release()`.
- `OfflineTtsController.kt` / `OfflineAsrController.kt` choose the neural backend when
  `SpeechModelStore.hasTts()` / `hasAsr()` is true and fall back to the platform
  `TextToSpeech` / `SpeechRecognizer` path otherwise, so no platform voice is ever
  labelled neural and an absent model never breaks dictation.
- Models are imported by the user (Settings → Storage → speech models) into
  app-private storage; the Offline flavour contains no download code and, per
  `src/offline/AndroidManifest.xml`, no `INTERNET`/`ACCESS_NETWORK_STATE` permission
  (the two permissions `datatransport` merges in are removed with `tools:node="remove"`).

Note: `_sources/drive/10_RISKS.md` was searched for the SIGSEGV evidence and does not
contain it; the crash facts above come only from the owner's logcat.

## 5. Diagnostics

- `engine/InFlightMarker.kt` — writes a marker (kind + timestamp, no message text)
  before a native/image operation and clears it on clean completion.
- `data/PreviousExit.kt` — reads `ActivityInfo`-style `ApplicationExitInfo` on API 30+
  and reports `REASON_CRASH_NATIVE` with the Build ID and timestamp.
- `ui/ChatViewModel.kt` — arms the marker before model loads / image renders and
  surfaces `PREVIOUS_EXIT` once per launch.
- `engine/VulkanCrashGuard` delegates to the same marker so there is one breadcrumb
  format.

## 6. Gaps

- `third_party/MNN` is not initialised in this workspace; the MNN references above
  were read from an extracted reference copy of the same pinned commit.
- No symbol file exists for the crashed Build ID, so the SIGSEGV offset is not
  attributed to a source line (Section 3).
- Physical-device acceptance (real audio focus transitions, Realme P3 Ultra image
  render) is owner-only and is not claimed here.

## 7. Speech lifecycle contracts (v3.0.1 repair batch)

These are the rules the code now enforces, with the file that enforces them. They were written
from the source, not from a device run.

- **Model identity beats "ready".** `MediaPipeTtsBackend.isReady()` compares
  `SpeechModelStore.ttsStamp(context)` with the stamp the engine was opened from, so importing a
  different Kokoro bundle — or deleting the installed one — makes the resident engine stale instead
  of silently reused. `prepare()` closes the stale engine *before* deciding whether the replacement
  is usable, so a bad import cannot leave several hundred megabytes resident.
- **No abandoned native close.** `release()` waits 3 s for an in-flight clause; when that times out
  it sets `deferredClose` and the last `speak()` to return performs `closeEngine()` + `player.release()`.
  `closing` is already true, so no new clause can enter while it closes. Earlier code logged and
  returned, leaking the task for the process lifetime.
- **Voice selection fails closed.** With a non-empty `tts.voices` list, the platform path now requires
  an installed, non-network voice for the current language; if none matches, or the assignment does
  not stick, it reports `NO_OFFLINE_VOICE` and refuses to speak. An engine that does not enumerate
  voices keeps the old behaviour (the language check is then the only signal).
- **Neural voices come from the bundle.** `resolveVoiceId()` prefers the requested id, then the
  bundle default (`af_heart`), then the first installed voice, so a bundle without the hardcoded id
  still speaks instead of failing every clause. Four unit tests in `TtsTest.kt` cover it.
- **ASR session ids are process-wide.** `MediaPipeAsrEngine` allocates ids from one `AtomicLong`, and
  `OfflineAsrController.stale()` additionally compares the engine instance, because a replacement
  engine restarts its own counter at 1 and a late callback would otherwise match the new session.
- **Handoff is awaited.** `OfflineTtsController.releaseModel()` / `OfflineAsrController.releaseModel()`
  are `suspend`; `MediaPipeAsrEngine.release()` joins its worker (2 s bound) and returns whether the
  transcriber is closed. `ChatViewModel.quietSpeechForEngineWork()` awaits both before a GGUF load or
  an image render, and low-memory trim does the same before `unloadModel`.
- **Forks own their images.** `AttachmentStore.copyToChat` returning null (missing source or failed
  copy) now drops `imagePath` in `ChatViewModel.fork` instead of keeping the *source chat's* path, so
  deleting the original can no longer blank or rewrite the fork.

## 8. MNN engine contracts checked against upstream 3.6.2

`third_party/MNN` was checked out read-only at the pinned commit
`7e3c6fb5225d3ccf22807ee641332669df34650d`. Files read in full or in the cited ranges:
`include/MNN/expr/Module.hpp` (1-140), `include/MNN/expr/Executor.hpp` (40-90),
`include/MNN/expr/ExecutorScope.hpp` (1-40), `include/MNN/Interpreter.hpp` (140-170),
`express/module/Module.cpp` (57-90, 200-260, 356-396, 521-534),
`express/module/StaticModule.cpp` (897-915),
`transformers/diffusion/engine/src/scheduler.cpp` (whole file, 37 lines),
`scheduler.hpp` (whole file), `stable_diffusion.cpp` (1-384).
Local files read in full: `mnn_engine.cpp` (680 lines), `mnn_engine.h`, `mnn_tokenizer.h`,
`mnn_tokenizer.cpp` (`encode`, `load`, merges parser), `sd_jni.cpp` (372 lines).

| Contract | Upstream | Local | Verdict |
|---|---|---|---|
| Beta schedule | `linspace(sqrt(0.00085), sqrt(0.012), 1000)`, `1-b²`, cumulative product | `scaledLinearAlphas()` | identical |
| Timestep grid | `1 + (iterNum-1-i)*(1000/iterNum)` | same expression | identical |
| PLMS update | `step_plms` push rule, `ets>=4` eviction, 3/16/5, 23/16/5, 55/59/37/9, `(α_prev-α)/denom` | `pndmStep` | identical |
| Resize sequencing | `Session_Resize_Check` → `onForward` → `Session_Resize_Fix` → prepared | `PreparedModule::run` | identical |
| Executor laziness | `exe->lazyEval = false` for the whole run | was skipped when `Current()` was null | **diverged, fixed** |
| CLIP embedding rows | upstream always encodes batch 2 into a fixed `{2,77}` input | one-pass fallback sliced without a size check | **fixed** |
| UNet output shape | upstream indexes `splitvar[1]` without validation | validated only for batch 2 | **widened to both** |

Two further observations that were deliberately **not** changed, because they are
upstream behaviour and not defects:

- `_Const`-based scalar arithmetic and `_Split` on the CFG batch are exactly what
  upstream does; the local guards around them only check shapes, they do not
  restructure the graph.
- `Module::Config::shapeMutable = false` matches upstream's diffusion config, so
  the resize calls are belt-and-braces rather than a dynamic-shape requirement.

Ranges **not** read: `express/module/DynamicModule.cpp`, the OpenCL backend,
`transformers/llm/**`, and the converter. They are outside the Stable Diffusion
1.5 inference path this engine uses.
