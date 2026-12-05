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

## T48 status: measured profiles are wired, no number is measured

The earlier revision of this section said measured autotuning was `NOT DONE`. That is
stale: `MeasuredProfile.kt` and `PresetAutotuner` are wired into the app.

* Selection: `PresetRecommender.recommend` (`android-app/app/src/main/java/com/littlebit/chat/engine/PresetRecommender.kt`)
  picks a candidate preset from device facts and the fit tier at model load
  (`ChatViewModel.kt:2371`), then `PresetAutotuner.select` lets a measured preset win —
  only for the exact hardware/model identity and only when it is not above the live
  RAM/thermal preset, so a measurement can never raise a safety cap.
* Recording: `ChatViewModel.benchmark` (`ChatViewModel.kt:4940`) writes the measurement
  under an identity rebuilt from the run itself (backend tag, config tag with threads and
  batch, engine version), so a CPU/Vulkan switch cannot persist numbers under a
  configuration that never ran. Stopped, thermally blocked and sub-16-token runs are
  skipped with `MEASURED_SKIPPED`.
* Invalidation keys: hardware key (RAM class, core counts, thermal, Vulkan) and model key
  (file name and size); a mismatch drops the profile instead of reusing it.
* Tests: `PresetAutotunerTest` (8) and `PresetRecommenderTest` (12), JVM, CI only.
* Rust `bench.rs` (median, nearest-rank p95, decode-dominated score, `best()`) is still not
  the source of the persisted preset; the Kotlin autotuner owns that decision.

**NOT RUN:** no measured tokens/s, TTFT or memory from any device, and no speedup is
claimed. The selected presets are not performance evidence.
