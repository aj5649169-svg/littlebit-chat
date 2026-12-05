# Benchmarks and performance lab

## Status: NOT RUN — no numbers are claimed

No device, no emulator and no APK were available. Nothing in this file is a measurement, and no
speedup percentage is asserted anywhere in this branch.

## Non-negotiable rules for whoever runs this

* Compare the **same** build type, flavour, model file (record `sha256`), quantization, context,
  sampler, seed, backend and prompt. A comparison across quantizations is not a comparison.
* Warm up once, then take at least 5 runs; report **median and p95** plus the raw values and the
  spread. A single run is not evidence.
* Decode throughput excludes TTFT: `tokens / (end - first_token_time)`.
* Report peak PSS/RSS from `dumpsys meminfo`, not from the app's own estimate.
* Record thermal status before and after; a throttled run is a different configuration.
* Host/JVM/CI numbers are not phone numbers. Keep the columns separate.

## Metrics to capture

| Metric | Tool |
|---|---|
| Model load (cold/warm) | `adb logcat` timestamps around `loadModel`, or the in-app diagnostics line |
| Prefill tokens/s, TTFT, decode tokens/s | existing `ReplyTiming` + `engine.benchmarkContext()` |
| Peak PSS/RSS | `adb shell dumpsys meminfo com.littlebit.chat` |
| UI frame time / jank | `adb shell dumpsys gfxinfo com.littlebit.chat framestats` |
| Cancellation latency | Stop tap → native return, from the trace log |
| Energy | `adb shell dumpsys batterystats` delta over a fixed workload |
| APK size | `BASELINE.md` procedure |

## Candidate matrix

| Model | Why | Expected load |
|---|---|---|
| Q4_K_M GGUF (small, ~1–2 GB) | ordinary quant path, CPU and Vulkan | both backends |
| LittleBit 0.55-bit Q1_0 | the custom path that must not regress | CPU (KleidiAI) |
| Qwen3-class reasoning model | ` thinking` parsing and Fast mode | CPU/Vulkan |
| Vision model + matching `mmproj` | projector path | CPU/Vulkan |

## T48 status: candidate preset selection and profile persistence wired (CI-unverified on device)

**NOT DONE:** measured-benchmark autotuning. The per-turn `BenchmarkScore` is recorded in diagnostics only; no measured result is written to `PresetProfileStore`, so the saved profile is still the heuristic `livePreset`. No speedup is claimed.

* Selection: `PresetRecommender.recommend` (`android-app/app/src/main/java/com/littlebit/chat/engine/PresetRecommender.kt`)
  chooses a candidate preset from the device facts and the fit tier. It runs at model load in
  `ChatViewModel.kt` (~2266–2280), with no benchmark run.
* Persistence: `PresetProfileStore` (`PresetProfile.kt`) keeps one profile per model. A stored profile is
  loaded only when its hardware key matches. Otherwise it is invalidated and recomputed.
* Invalidation keys: hardware key (RAM class, big/little core counts, thermal, Vulkan availability) and
  model key (file name and size). Covered by `PresetRecommenderTest.kt` (JVM, CI only; not run locally).
* NOT DONE: `rust/littlebit-core/src/bench.rs` (median, nearest-rank p95, decode-dominated score, `best()`)
  is not connected to these profiles. Feeding measured `BenchmarkPreset` results into the store is still
  open. Benchmarks remain opt-in and are never run automatically.
* NOT RUN: no measured tokens/s, TTFT or memory from any device. The selected presets are not performance evidence.
