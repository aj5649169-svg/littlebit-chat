# v3.2.0 repair and engine audit — working ledger

Repair branch: `feat/v3.2.0-repair` @ `fd87e6b` (green). Performance branch: `perf/v3.2.0-engine`.

## Phase A — repair gate: GREEN

| Gate | Result | Evidence |
| --- | --- | --- |
| Static analysis #60 | success | run 46869976603, Detekt + Android Lint on `fd87e6b` |
| Qodana #65 | success | run 46869976227, `Qodana Scan` success 11:26:40Z, no new findings |
| Build Android APK #177 | success | run 46869976367 on `fd87e6b` |

Root cause of APK #176 (`024b9a0`): `VersionMetadataTest.kt:19` asserted `VERSION_CODE 301`
/ `VERSION_NAME "3.0.1"` while `app/build.gradle.kts:79-80` ships `320` / `3.2.0`.
608 tests ran, 1 failed. Fixed in `fd87e6b` by updating the release-stamp guard, not by
removing it. All native libraries and Kotlin release sources compiled before that test gate.

Earlier Qodana attempts 1–2 failed on Maven Central HTTP 429; attempt 3 passed unchanged.

## Phase B — six upstream audits

Archives were downloaded from the Drive folder (`1OaCtaqhZt9HHRMjTpPAS2tp2J6Rwllig`)
and extracted, not inferred from names: `llama.cpp-1.1.0`, `llama.cpp-6aee508…`,
`llama.cpp-master`, `ChatterUI-0.10.0`, `gallery-1.0.23`, `gallery-main`,
`pocketpal-ai-1.25.1`, `mlc-llm-main`, `MNN-master`, `MNN-7e3c6fb…`,
`mediapipe-samples-main`, `local-dream-master`. The second folder URL in the request does
not exist.

| Upstream | Revision studied | Mechanism | Applicability |
| --- | --- | --- | --- |
| llama.cpp | pinned `6aee508` + `master` | `llama_process`, `llama_memory_seq_rm`, `llama_batch_ext_init` present in both; Q1_0 kernels | Already used; API parity confirmed |
| ChatterUI | 0.10.0 | `rnllama` context: `n_ctx 4096`, `n_batch 512`, `use_mmap`+`use_mlock`, `stopCompletion()`, optional KV save after every completion | KV-save pattern already removed here (measured 26–31 s writes) |
| PocketPal AI | 1.25.1 | `GenerationSlot` lease: FIFO acquirers, abort signal, `end()` after last write, engine bound at grant | Equivalent to `EngineCoordinator` + deferred `releaseEngine`; queueing not needed for one UI owner |
| Google AI Edge Gallery | 1.0.23 | LiteRT-LM `Engine`/`EngineConfig`, `Accelerator` | **Incompatible** runtime/model format; only compaction ideas |
| MLC LLM | main | prefix cache: forked/reused sequences, lazy commit, rollback, recycle + `TryFreeMemory` | Single-sequence app already covers reuse via token LCP + tail `seq_rm`; multi-seq eviction not applicable |
| MNN | `7e3c6fb` | prompt cache: text common prefix → token split → delta prefill; stale-history full re-prefill; disk prefix cache | Our token-level LCP is stricter; no gain |

## Historical LittleBit Chat comparison (verified)

- **llama.cpp pin unchanged since v1.1.0**: `6aee508` at `v1.1.0`, `v1.3.5`,
  `v2.0.0-core`, `feat/v3.0.0-complete`, `feat/v3.0.1-prep`, `HEAD`. A newer engine
  cannot explain a decode difference across those releases.
- **v3.0.0 ≠ v3.0.1 JNI**: `c7794e01…` vs `b8cc7ae4…`; v3.0.1 adds 300 lines of libmtmd
  vision. The earlier "byte-identical" claim is disproven.
- **Mali ubatch cap**: `f5276bb` (v2.0.0) documents G615/G715 stalls above 32 tokens per
  ubatch; before it, GPU loads received 128. `HEAD` caps Mali at 32, non-Mali GPU 128,
  CPU 64. Kept.
- **Defaults unchanged v1.1 → HEAD**: context 2048, threads 4, batch 512, Vulkan on,
  99 requested layers, flash on. Mali always F16 KV / no flash attention.
- **Prefill chunking**: `n_batch = min(n_ubatch, logical_batch)` — 32 tokens per chunk on
  Mali, 64 CPU, 128 non-Mali GPU. v1.1 used 128/64; the only difference is the Mali cap.
- **KV persistence regression** (already fixed on this branch): automatic sidecar writes
  of 26.2 s / 31.0 s and Stop delayed 7.1 s / 6.0 s; now manual and off by default.
- **Streaming**: 32 ms `TokenCoalescer`, single inference executor, Main-confined snapshot
  writes; native decode rate is independent of the displayed rate.

## Quantization and kernel audit

- **0.55-bit is upstream `GGML_TYPE_Q1_0`**, not a custom kernel: generic and ARM NEON
  `ggml_vec_dot_q1_0_q8_0` (`ggml/src/ggml-cpu/arch/arm/quants.c:140`, `vdot` path plus
  `table_b2b_0` expansion), Vulkan `dequant_q1_0`, `mul_mat_vec_q1_0_{f32,f16}`,
  `mul_mat_vec_id_q1_0`, `get_rows_q1_0`, `cpy_*q1_0`, and MMQ inclusion in
  `non_lut_quant_types` (`ggml-vulkan.cpp:2474`). No 4x8 repack path exists for Q1_0.
- **Our patch does not alter kernels**: `patches/0001-littlebit.diff` touches only
  `llama-adapter`, `llama-arch`, `llama-graph`, `llama-model-loader`, `llama-model`.
  It adds GGUF keys (`littlebit.format_version`, `eff_bits`, `residual`, `use_itq`),
  factor loading (`lb_g`/`lb_v`/`lb_u`), and replaces the matmul only when
  `littlebit_enabled` and the exact `lb_u` tensor is in `model.littlebit`.
- **Standard GGUF path is untouched by construction**: `create_tensor` returns the
  ordinary `load(tn, ne, flags)` whenever the model lacks the LittleBit key or the
  tensor is not a projection weight; the graph override only fires for a registered
  LittleBit weight. Q2_K/IQ2/Q3/Q4/Q5/Q6/Q8 keep their own upstream kernels.
- **Measurement risk, not a defect**: Vulkan MMQ selection for Q1_0 uses `tc_mmq`
  (32-element tile description) while the Q1_0 block is 128 elements; upstream registers
  dedicated dmmv/dequant shaders, so prefill throughput on Q1_0 deserves a matched
  benchmark before any change. No speculative kernel change made.

## Phase C — implemented

1. **Vulkan partial-offload ladder** (`llama_jni.cpp` model load): full requested layers →
   half layers → CPU, instead of the previous full → CPU binary fallback. A device that
   cannot fit an 8B model entirely in Vulkan memory now keeps decode on the GPU instead
   of dropping to CPU/KleidiAI (~1 tok/s on 8B Q4). Every Vulkan attempt still uses the
   Mali F16 KV cache, disabled flash attention and 32-token ubatch. The working full-offload
   path is unchanged, and a new `ctx_init_attempt` stage records which attempt won.

### Rejected or deferred (no evidence)

- Removing/raising the Mali 32-token ubatch cap — contradicts STAB-00 evidence.
- Porting a server-style multi-sequence prefix cache (MLC) — single-user engine.
- GPU vision projector (ChatterUI) — competes with the LLM on the same Mali GPU.
- Q1_0 kernel/repack changes — needs matched prefill measurements first.
- Dropping the Kotlin `promptSize` pre-tokenization — output budgeting depends on it and
  the measured cost is a few milliseconds per turn; not worth the behavioural risk.

## Device evidence status

No device or emulator exists in this workspace. The 4.6–5.1 vs 1.1–1.3 tok/s reports
remain uncontrolled (quantization, thermal state, background load). `ctx_init` /
`ctx_init_attempt` now name the effective layer count, ubatch, threads and Mali flag so a
single device log can confirm whether the slow run was CPU fallback.
