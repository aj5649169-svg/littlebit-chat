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

## T48 wiring plan (not done)

`rust/littlebit-core/src/bench.rs` already implements median, nearest-rank p95, a
decode-dominated score and `best()`. The follow-up is to feed `BenchmarkPreset` results into
`Sample`, persist the winning profile keyed by
`(device model, driver/OS, engine build, model sha256, quantization, context)` and invalidate a
stored profile when any of those change. Opt-in only; never run heavy benchmarking automatically.
