// mnn_cpu_sd_ops.h
//
// MNN 3.6.2 (7e3c6fb5225d3ccf22807ee641332669df34650d) implements the
// transformer-fused diffusion operators GroupNorm (OpType 304), SplitGeLU and
// FmhaV2 only for the OpenCL (and CUDA plugin) backends. The `-opencl` Stable
// Diffusion bundle that Image Studio stages contains those fused ops, so a CPU
// retry of that bundle fails at execution creation ("Don't support type
// [GroupNorm]"); once GroupNorm and SplitGeLU exist it fails at FmhaV2, which
// the UNet uses 16 times and the VAE decoder once.
//
// This translation unit adds CPU executions for exactly those three op types,
// ported from the upstream OpenCL buffer kernels
// (source/backend/opencl/execution/cl/groupnorm_buf.cl and splitgelu_buf.cl).
// It is compiled into the pinned MNN static target by
// image-runtime/src/main/cpp/CMakeLists.txt and registered from the engine
// before a module is loaded.

#ifndef LITTLEBIT_MNN_CPU_SD_OPS_H
#define LITTLEBIT_MNN_CPU_SD_OPS_H

namespace littlebit {

// Registers the CPU GroupNorm/SplitGeLU/FmhaV2 executions in MNN's CPU creator map.
// Must run after MNN has registered its own CPU ops (the engine calls it after
// creating the executor) and before Module::load creates a session. Idempotent.
void registerCpuSdOps();

}  // namespace littlebit

#endif  // LITTLEBIT_MNN_CPU_SD_OPS_H
