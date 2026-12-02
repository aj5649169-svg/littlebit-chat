// mnn_cpu_sd_ops.cpp
//
// CPU executions for the transformer-fused Stable Diffusion operators that
// MNN 3.6.2 only ships for OpenCL/CUDA:
//
//   * GroupNorm  (OpType 304) - see upstream
//     source/backend/opencl/execution/buffer/GroupNormBufExecution.cpp and
//     source/backend/opencl/execution/cl/groupnorm_buf.cl
//   * SplitGeLU  (OpType_SplitGeLU) - see upstream
//     source/backend/opencl/execution/buffer/SplitGeluBufExecution.cpp and
//     source/backend/opencl/execution/cl/splitgelu_buf.cl
//   * FmhaV2     (OpType_FmhaV2) - see upstream
//     source/backend/opencl/execution/buffer/SelfAttentionBufExecution.cpp and
//     source/backend/opencl/execution/cl/self_attention_buf.cl
//
// The mathematics below is a direct port of those kernels, including the
// optional per-channel prefix add, the optional SiLU tail on GroupNorm and the
// erf-based GELU on SplitGeLU. Only the storage handling is CPU-specific: the
// CPU backend keeps feature tensors in NC4HW4 (four lanes per spatial
// position) and may run FP16 (MNN_ARM82 + Precision_Low), so both layouts and
// both element widths are supported.
//
// The file is compiled into the pinned MNN target (not third_party/) and its
// entry point is called by MnnEngine after the CPU creator map exists.

#include "mnn_cpu_sd_ops.h"

#include <MNN/MNNDefine.h>

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <limits>
#include <memory>
#include <mutex>
#include <new>
#include <thread>
#include <vector>

#include "MNN_generated.h"
#include "backend/cpu/CPUBackend.hpp"
#include "backend/cpu/compute/CommonOptFunction.h"
#include "core/Backend.hpp"
#include "core/BufferAllocator.hpp"
#include "core/Execution.hpp"
#include "core/TensorUtils.hpp"

namespace littlebit {
namespace {

using namespace MNN;

// Logical NCHW view of a tensor. MNN drops trailing dimensions (a 3D tensor is
// [N, C, H] with W == 1), and NC4HW4 rounds the channel extent up to four.
struct View {
    int n = 0;
    int c = 0;
    int h = 1;
    int w = 1;
    bool packed = false;

    int64_t elements() const {
        return static_cast<int64_t>(n) * c * h * w;
    }
};

View viewOf(const Tensor* tensor) {
    View view;
    view.packed = TensorUtils::getDescribe(tensor)->dimensionFormat == MNN_DATA_FORMAT_NC4HW4;
    const int dims = tensor->dimensions();
    if (dims < 2 || dims > 4) return view;
    int extent[4] = {1, 1, 1, 1};
    for (int i = 0; i < dims; ++i) extent[i] = tensor->length(i);
    view.n = extent[0];
    view.c = extent[1];
    if (dims >= 3) view.h = extent[2];
    if (dims >= 4) view.w = extent[3];
    return view;
}

// Offset of (n, c, h, w) for the two CPU layouts. NC4HW4 stores four adjacent
// channels at the innermost position, exactly the packing the upstream OpenCL
// buffer kernels consume.
inline int64_t layoutOffset(const View& view, int n, int c, int h, int w) {
    if (!view.packed) {
        return ((static_cast<int64_t>(n) * view.c + c) * view.h + h) * view.w + w;
    }
    const int c4 = (view.c + 3) / 4;
    return ((static_cast<int64_t>(n) * c4 + (c >> 2)) * view.h + h) * view.w * 4 +
           static_cast<int64_t>(w) * 4 + (c & 3);
}

void unpackToFloat(const Tensor* tensor, const View& view, const CoreFunctions* core, float* dst) {
    const int64_t total = view.elements();
    const uint8_t* src = tensor->host<uint8_t>();
    if (!view.packed) {
        if (core->bytes == 4) {
            std::memcpy(dst, src, static_cast<size_t>(total) * sizeof(float));
        } else {
            core->MNNLowpToFp32(reinterpret_cast<const int16_t*>(src), dst, static_cast<size_t>(total));
        }
        return;
    }
    const int c4 = (view.c + 3) / 4;
    for (int n = 0; n < view.n; ++n) {
        for (int ci = 0; ci < c4; ++ci) {
            for (int h = 0; h < view.h; ++h) {
                for (int w = 0; w < view.w; ++w) {
                    const uint8_t* block =
                        src + (((static_cast<int64_t>(n) * c4 + ci) * view.h + h) * view.w + w) * 4 *
                                  (core->bytes == 4 ? 4 : 2);
                    float lanes[4] = {0.f, 0.f, 0.f, 0.f};
                    if (core->bytes == 4) {
                        std::memcpy(lanes, block, sizeof(lanes));
                    } else {
                        core->MNNLowpToFp32(reinterpret_cast<const int16_t*>(block), lanes, 4);
                    }
                    for (int k = 0; k < 4; ++k) {
                        const int c = ci * 4 + k;
                        if (c < view.c) {
                            dst[((static_cast<int64_t>(n) * view.c + c) * view.h + h) * view.w + w] = lanes[k];
                        }
                    }
                }
            }
        }
    }
}

void packFromFloat(const float* src, Tensor* tensor, const View& view, const CoreFunctions* core) {
    const int64_t total = view.elements();
    uint8_t* dst = tensor->host<uint8_t>();
    if (!view.packed) {
        if (core->bytes == 4) {
            std::memcpy(dst, src, static_cast<size_t>(total) * sizeof(float));
        } else {
            core->MNNFp32ToLowp(src, reinterpret_cast<int16_t*>(dst), static_cast<size_t>(total));
        }
        return;
    }
    const int c4 = (view.c + 3) / 4;
    for (int n = 0; n < view.n; ++n) {
        for (int ci = 0; ci < c4; ++ci) {
            for (int h = 0; h < view.h; ++h) {
                for (int w = 0; w < view.w; ++w) {
                    uint8_t* block =
                        dst + (((static_cast<int64_t>(n) * c4 + ci) * view.h + h) * view.w + w) * 4 *
                                  (core->bytes == 4 ? 4 : 2);
                    float lanes[4] = {0.f, 0.f, 0.f, 0.f};
                    for (int k = 0; k < 4; ++k) {
                        const int c = ci * 4 + k;
                        if (c < view.c) {
                            lanes[k] = src[((static_cast<int64_t>(n) * view.c + c) * view.h + h) * view.w + w];
                        }
                    }
                    if (core->bytes == 4) {
                        std::memcpy(block, lanes, sizeof(lanes));
                    } else {
                        core->MNNFp32ToLowp(lanes, reinterpret_cast<int16_t*>(block), 4);
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// GroupNorm (OpType 304)
// ---------------------------------------------------------------------------

class CpuGroupNorm : public Execution {
public:
    CpuGroupNorm(Backend* backend, const Op* op) : Execution(backend) {
        const auto* param = op->main_as_GroupNorm();
        if (param) {
            mEpsilon = param->epsilon() > 0.f ? param->epsilon() : 1e-5f;
            mGroup = param->group() > 0 ? param->group() : 1;
            mSwish = param->bSwish() != 0;
            const bool hasGamma = param->gamma() && param->gamma()->size() > 0;
            const bool hasBeta = param->beta() && param->beta()->size() > 0;
            if (hasGamma != hasBeta ||
                (hasGamma && param->gamma()->size() != param->beta()->size())) {
                // One half of the affine pair (or mismatched sizes) is a
                // malformed op; normalizing without it would silently produce
                // a wrong image.
                mInvalid = true;
            } else if (hasGamma) {
                mGamma.assign(param->gamma()->begin(), param->gamma()->end());
                mBeta.assign(param->beta()->begin(), param->beta()->end());
                mAffine = true;
            }
        }
    }

    ErrorCode onResize(const std::vector<Tensor*>& inputs, const std::vector<Tensor*>& outputs) override {
        if (inputs.empty() || outputs.empty() || inputs[0]->dimensions() < 2 ||
            inputs[0]->dimensions() > 4 || outputs[0]->dimensions() != inputs[0]->dimensions()) {
            MNN_ERROR("CPU GroupNorm expects a 2D-4D input and matching output.\n");
            return INVALID_VALUE;
        }
        if (mInvalid) {
            MNN_ERROR("CPU GroupNorm has malformed gamma/beta parameters.\n");
            return INVALID_VALUE;
        }
        const View in = viewOf(inputs[0]);
        const View out = viewOf(outputs[0]);
        if (in.n != out.n || in.c != out.c || in.h != out.h || in.w != out.w) {
            MNN_ERROR("CPU GroupNorm output shape does not match its input.\n");
            return INVALID_VALUE;
        }
        if (in.c <= 0 || in.c % mGroup != 0) {
            MNN_ERROR("CPU GroupNorm channels (%d) are not divisible by %d groups.\n", in.c, mGroup);
            return INVALID_VALUE;
        }
        if (mAffine && static_cast<int>(mGamma.size()) < in.c) {
            MNN_ERROR("CPU GroupNorm gamma/beta size does not cover %d channels.\n", in.c);
            return INVALID_VALUE;
        }
        const int64_t elements = in.elements();
        // The workspace size is a product of four dimensions; reject a shape
        // whose element count does not fit the allocator's size type instead
        // of letting the byte count wrap around.
        if (elements <= 0 ||
            static_cast<uint64_t>(elements) > std::numeric_limits<size_t>::max() / sizeof(float)) {
            MNN_ERROR("CPU GroupNorm tensor is too large.\n");
            return INVALID_VALUE;
        }
        auto* backend = static_cast<CPUBackend*>(this->backend());
        auto* allocator = backend->getBufferAllocator();
        const size_t bytes = static_cast<size_t>(elements) * sizeof(float);
        mInput = allocator->alloc(bytes);
        mOutput = allocator->alloc(bytes);
        allocator->free(mInput);
        allocator->free(mOutput);
        return NO_ERROR;
    }

    ErrorCode onExecute(const std::vector<Tensor*>& inputs, const std::vector<Tensor*>& outputs) override {
        auto* backend = static_cast<CPUBackend*>(this->backend());
        auto* core = backend->functions();
        if ((core->bytes != 4 && core->bytes != 2) || (core->bytes == 2 && !core->MNNLowpToFp32) ||
            (core->bytes == 2 && !core->MNNFp32ToLowp)) {
            MNN_ERROR("CPU GroupNorm does not support this element width.\n");
            return NOT_SUPPORT;
        }
        if (!inputs[0]->host<uint8_t>() || !outputs[0]->host<uint8_t>()) {
            MNN_ERROR("CPU GroupNorm has no tensor storage.\n");
            return OUT_OF_MEMORY;
        }
        const View in = viewOf(inputs[0]);
        const View out = viewOf(outputs[0]);
        float* values = reinterpret_cast<float*>(mInput.ptr());
        float* result = reinterpret_cast<float*>(mOutput.ptr());
        if (!values || !result) {
            MNN_ERROR("CPU GroupNorm has no workspace.\n");
            return OUT_OF_MEMORY;
        }
        unpackToFloat(inputs[0], in, core, values);

        // Optional per-channel prefix add (upstream `DOUBLE_INPUTS`). Every
        // float tensor in the CPU backend is stored `core->bytes` wide, so
        // under Precision_Low this input is FP16 and must be widened first.
        if (inputs.size() > 1 && inputs[1]->getType().code == halide_type_float) {
            const int64_t biasCount = inputs[1]->elementSize();
            const uint8_t* biasData = inputs[1]->host<uint8_t>();
            const int64_t spatial = static_cast<int64_t>(in.h) * in.w;
            if (biasData && (biasCount >= static_cast<int64_t>(in.n) * in.c || biasCount >= in.c)) {
                std::vector<float> bias(static_cast<size_t>(biasCount));
                if (core->bytes == 4) {
                    std::memcpy(bias.data(), biasData, static_cast<size_t>(biasCount) * sizeof(float));
                } else {
                    core->MNNLowpToFp32(reinterpret_cast<const int16_t*>(biasData), bias.data(),
                                        static_cast<size_t>(biasCount));
                }
                for (int n = 0; n < in.n; ++n) {
                    for (int c = 0; c < in.c; ++c) {
                        const int64_t index = biasCount >= static_cast<int64_t>(in.n) * in.c
                                                  ? static_cast<int64_t>(n) * in.c + c
                                                  : c;
                        const float add = bias[index];
                        float* channel =
                            values + (static_cast<int64_t>(n) * in.c + c) * spatial;
                        for (int64_t i = 0; i < spatial; ++i) channel[i] += add;
                    }
                }
            }
        }

        const int channelsPerGroup = in.c / mGroup;
        const int64_t spatial = static_cast<int64_t>(in.h) * in.w;
        const int64_t count = static_cast<int64_t>(channelsPerGroup) * spatial;
        for (int n = 0; n < in.n; ++n) {
            for (int g = 0; g < mGroup; ++g) {
                const int first = g * channelsPerGroup;
                // Two passes, matching groupnorm_buf.cl: mean first, then the
                // squared deviation. The one-pass E[x^2] - mean^2 form loses
                // precision on post-conv activations with a large offset.
                double sum = 0.0;
                for (int c = first; c < first + channelsPerGroup; ++c) {
                    const float* channel = values + (static_cast<int64_t>(n) * in.c + c) * spatial;
                    for (int64_t i = 0; i < spatial; ++i) sum += channel[i];
                }
                const double mean = sum / static_cast<double>(count);
                double square = 0.0;
                for (int c = first; c < first + channelsPerGroup; ++c) {
                    const float* channel = values + (static_cast<int64_t>(n) * in.c + c) * spatial;
                    for (int64_t i = 0; i < spatial; ++i) {
                        const double delta = channel[i] - mean;
                        square += delta * delta;
                    }
                }
                const double variance = square / static_cast<double>(count);
                const float inverse = 1.f / std::sqrt(static_cast<float>(variance) + mEpsilon);
                for (int c = first; c < first + channelsPerGroup; ++c) {
                    float scale = inverse;
                    float shift = -static_cast<float>(mean) * inverse;
                    if (mAffine) {
                        scale *= mGamma[c];
                        shift = mBeta[c] - static_cast<float>(mean) * inverse * mGamma[c];
                    }
                    const float* source = values + (static_cast<int64_t>(n) * in.c + c) * spatial;
                    float* target = result + (static_cast<int64_t>(n) * in.c + c) * spatial;
                    for (int64_t i = 0; i < spatial; ++i) {
                        float v = source[i] * scale + shift;
                        if (mSwish) v = v / (1.f + std::exp(-v));
                        target[i] = v;
                    }
                }
            }
        }
        packFromFloat(result, outputs[0], out, core);
        return NO_ERROR;
    }

private:
    float mEpsilon = 1e-5f;
    int mGroup = 1;
    bool mSwish = false;
    bool mAffine = false;
    bool mInvalid = false;
    std::vector<float> mGamma;
    std::vector<float> mBeta;
    MemChunk mInput;
    MemChunk mOutput;
};

// ---------------------------------------------------------------------------
// SplitGeLU (OpType_SplitGeLU)
// ---------------------------------------------------------------------------

class CpuSplitGelu : public Execution {
public:
    CpuSplitGelu(Backend* backend) : Execution(backend) {
    }

    ErrorCode onResize(const std::vector<Tensor*>& inputs, const std::vector<Tensor*>& outputs) override {
        if (inputs.empty() || outputs.empty() || inputs[0]->dimensions() != 3 ||
            outputs[0]->dimensions() != 3) {
            MNN_ERROR("CPU SplitGeLU expects 3D input and output.\n");
            return INVALID_VALUE;
        }
        mLast = inputs[0]->length(2);
        mBatch = inputs[0]->length(0);
        mRows = inputs[0]->length(1);
        if (mLast <= 0 || mLast % 2 != 0 || mBatch <= 0 || mRows <= 0) {
            MNN_ERROR("CPU SplitGeLU expects an even last dimension.\n");
            return INVALID_VALUE;
        }
        mHalf = mLast / 2;
        // Row count and per-row byte count are multiplied below; keep both in
        // int64 so a forged shape cannot wrap the tensor bounds check.
        const int64_t rowCount = static_cast<int64_t>(mBatch) * mRows;
        if (rowCount <= 0 ||
            static_cast<uint64_t>(rowCount) >
                std::numeric_limits<size_t>::max() / (static_cast<size_t>(mLast) * 4)) {
            MNN_ERROR("CPU SplitGeLU tensor is too large.\n");
            return INVALID_VALUE;
        }
        if (outputs[0]->length(0) != inputs[0]->length(0) ||
            outputs[0]->length(1) != inputs[0]->length(1) || outputs[0]->length(2) != mHalf) {
            MNN_ERROR("CPU SplitGeLU output shape does not match its input.\n");
            return INVALID_VALUE;
        }
        if (viewOf(inputs[0]).packed != viewOf(outputs[0]).packed) {
            MNN_ERROR("CPU SplitGeLU input and output layouts differ.\n");
            return NOT_SUPPORT;
        }
        auto* backend = static_cast<CPUBackend*>(this->backend());
        auto* allocator = backend->getBufferAllocator();
        mScratch = allocator->alloc(static_cast<size_t>(mLast) * sizeof(float));
        allocator->free(mScratch);
        return NO_ERROR;
    }

    ErrorCode onExecute(const std::vector<Tensor*>& inputs, const std::vector<Tensor*>& outputs) override {
        auto* backend = static_cast<CPUBackend*>(this->backend());
        auto* core = backend->functions();
        if ((core->bytes != 4 && core->bytes != 2) || (core->bytes == 2 && !core->MNNLowpToFp32) ||
            (core->bytes == 2 && !core->MNNFp32ToLowp)) {
            MNN_ERROR("CPU SplitGeLU does not support this element width.\n");
            return NOT_SUPPORT;
        }
        if (!inputs[0]->host<uint8_t>() || !outputs[0]->host<uint8_t>()) {
            MNN_ERROR("CPU SplitGeLU has no tensor storage.\n");
            return OUT_OF_MEMORY;
        }
        const View in = viewOf(inputs[0]);
        const View out = viewOf(outputs[0]);
        const int channels = in.c;
        const bool packed = in.packed;
        const int c4 = (channels + 3) / 4;
        float* scratch = reinterpret_cast<float*>(mScratch.ptr());
        if (!scratch) {
            MNN_ERROR("CPU SplitGeLU has no workspace.\n");
            return OUT_OF_MEMORY;
        }
        const float* bias = nullptr;
        std::vector<float> biasValues;
        if (inputs.size() > 1 && inputs[1]->getType().code == halide_type_float &&
            inputs[1]->elementSize() >= mLast) {
            const int64_t count = inputs[1]->elementSize();
            const uint8_t* data = inputs[1]->host<uint8_t>();
            if (data) {
                biasValues.resize(static_cast<size_t>(count));
                if (core->bytes == 4) {
                    std::memcpy(biasValues.data(), data, static_cast<size_t>(count) * sizeof(float));
                } else {
                    core->MNNLowpToFp32(reinterpret_cast<const int16_t*>(data), biasValues.data(),
                                        static_cast<size_t>(count));
                }
                bias = biasValues.data();
            }
        }

        if (!packed) {
            const uint8_t* source = inputs[0]->host<uint8_t>();
            uint8_t* target = outputs[0]->host<uint8_t>();
            const size_t lastBytes = static_cast<size_t>(mLast) * core->bytes;
            const int64_t rows = static_cast<int64_t>(in.n) * channels;
            for (int64_t row = 0; row < rows; ++row) {
                const uint8_t* inputRow = source + static_cast<size_t>(row) * lastBytes;
                if (core->bytes == 4) {
                    std::memcpy(scratch, inputRow, lastBytes);
                } else {
                    core->MNNLowpToFp32(reinterpret_cast<const int16_t*>(inputRow), scratch, mLast);
                }
                if (bias) {
                    for (int i = 0; i < mLast; ++i) scratch[i] += bias[i];
                }
                uint8_t* outputRow =
                    target + static_cast<size_t>(row) * static_cast<size_t>(mHalf) * core->bytes;
                if (core->bytes == 4) {
                    float* out = reinterpret_cast<float*>(outputRow);
                    for (int i = 0; i < mHalf; ++i) out[i] = gelu(scratch[mHalf + i]) * scratch[i];
                } else {
                    float tmp[4];
                    int16_t* out = reinterpret_cast<int16_t*>(outputRow);
                    int i = 0;
                    for (; i + 4 <= mHalf; i += 4) {
                        for (int k = 0; k < 4; ++k) {
                            tmp[k] = gelu(scratch[mHalf + i + k]) * scratch[i + k];
                        }
                        core->MNNFp32ToLowp(tmp, out + i, 4);
                    }
                    for (; i < mHalf; ++i) {
                        tmp[0] = gelu(scratch[mHalf + i]) * scratch[i];
                        core->MNNFp32ToLowp(tmp, out + i, 1);
                    }
                }
            }
            return NO_ERROR;
        }

        // NC4HW4: the last dimension is packed with four channels innermost.
        const uint8_t* source = inputs[0]->host<uint8_t>();
        uint8_t* target = outputs[0]->host<uint8_t>();
        for (int n = 0; n < in.n; ++n) {
            for (int ci = 0; ci < c4; ++ci) {
                for (int k = 0; k < 4; ++k) {
                    const int c = ci * 4 + k;
                    if (c >= channels) continue;
                    for (int h = 0; h < mHalf; ++h) {
                        const int64_t leftOffset = layoutOffset(in, n, c, h, 0);
                        const int64_t rightOffset = layoutOffset(in, n, c, h + mHalf, 0);
                        const float left = readElement(source, leftOffset, core);
                        const float right = readElement(source, rightOffset, core);
                        const float addLeft = bias ? bias[h] : 0.f;
                        const float addRight = bias ? bias[h + mHalf] : 0.f;
                        const float value = gelu(right + addRight) * (left + addLeft);
                        writeElement(target, layoutOffset(out, n, c, h, 0), value, core);
                    }
                }
            }
        }
        return NO_ERROR;
    }

private:
    static float gelu(float x) {
        // Upstream splitgelu_buf.cl: 0.5 * x * (1 + erf(x / sqrt(2))).
        return 0.5f * x * (1.f + std::erf(x * 0.7071067932881648f));
    }

    static float readElement(const uint8_t* base, int64_t offset, const CoreFunctions* core) {
        if (core->bytes == 4) return reinterpret_cast<const float*>(base)[offset];
        int16_t raw = reinterpret_cast<const int16_t*>(base)[offset];
        float value = 0.f;
        core->MNNLowpToFp32(&raw, &value, 1);
        return value;
    }

    static void writeElement(uint8_t* base, int64_t offset, float value, const CoreFunctions* core) {
        if (core->bytes == 4) {
            reinterpret_cast<float*>(base)[offset] = value;
            return;
        }
        int16_t raw = 0;
        core->MNNFp32ToLowp(&value, &raw, 1);
        reinterpret_cast<int16_t*>(base)[offset] = raw;
    }

    int mLast = 0;
    int mHalf = 0;
    int mBatch = 0;
    int mRows = 0;
    MemChunk mScratch;
};

// ---------------------------------------------------------------------------
// FmhaV2 (OpType_FmhaV2)
// ---------------------------------------------------------------------------

// Upstream ships FmhaV2 only for OpenCL buffer mode
// (source/backend/opencl/execution/buffer/SelfAttentionBufExecution.cpp and
// execution/cl/self_attention_buf.cl) and as a CUDA plugin, so a CPU retry of
// the -opencl bundle fails with "Don't support type [FmhaV2]" once GroupNorm is
// available. The converter (tools/converter/source/onnx/onnx_model_graph_opt.py,
// fuse_qkv) builds the single input as np.dstack of Q/K/V reshaped to
// [batch, seq, heads * 3 * dim], so the fused vector of each head is
// [Q(dim), K(dim), V(dim)] and the output is [batch, seq, heads * dim].
// Attention is softmax(Q * K^T / sqrt(dim)) * V per batch/head pair.
// FmhaV2Param only carries `heads`: there is no mask, bias or grouped-KV
// variant of this operator to support.
class CpuFmhaV2 : public Execution {
public:
    CpuFmhaV2(Backend* backend, const Op* op) : Execution(backend) {
        auto* param = op->main_as_FmhaV2Param();
        mHeads = param ? param->heads() : 0;
    }

    ErrorCode onResize(const std::vector<Tensor*>& inputs, const std::vector<Tensor*>& outputs) override {
        mCore = static_cast<CPUBackend*>(this->backend())->functions();
        if (inputs.size() != 1 || outputs.size() != 1 || inputs[0] == nullptr || outputs[0] == nullptr) {
            MNN_ERROR("CPU FmhaV2 expects one input and one output.\n");
            return INVALID_VALUE;
        }
        Tensor* input = inputs[0];
        Tensor* output = outputs[0];
        if (input->dimensions() != 3 || output->dimensions() != 3 || mHeads <= 0) {
            MNN_ERROR("CPU FmhaV2 expects 3D tensors and a positive head count.\n");
            return INVALID_VALUE;
        }
        mIn = viewOf(input);
        mOut = viewOf(output);
        mBatch = input->length(0);
        mSeq = input->length(1);
        // Every index derived from these extents is computed in int64. The
        // fused feature is heads * 3 * dim, so widen the divisor and the
        // element-count products instead of multiplying ints that a malformed
        // graph could overflow.
        const int64_t fused = input->length(2);
        const int64_t heads = mHeads;
        const int64_t lane = 3 * heads;
        if (mBatch <= 0 || mSeq <= 0 || fused <= 0 || lane <= 0 || fused % lane != 0) {
            MNN_ERROR("CPU FmhaV2 fused feature size is not heads * 3 * dim.\n");
            return INVALID_VALUE;
        }
        const int64_t dim = fused / lane;
        const int64_t merged = heads * dim;
        if (dim <= 0 || merged <= 0 || merged > std::numeric_limits<int>::max()) {
            MNN_ERROR("CPU FmhaV2 feature size is out of range.\n");
            return INVALID_VALUE;
        }
        mDim = static_cast<int>(dim);
        if (output->length(0) != mBatch || output->length(1) != mSeq ||
            output->length(2) != merged) {
            MNN_ERROR("CPU FmhaV2 output shape does not match its input.\n");
            return INVALID_VALUE;
        }
        const int64_t inputCount = static_cast<int64_t>(mBatch) * mSeq * fused;
        const int64_t outputCount = static_cast<int64_t>(mBatch) * mSeq * merged;
        const int64_t taskCount = static_cast<int64_t>(mBatch) * heads;
        const uint64_t floatLimit = std::numeric_limits<size_t>::max() / sizeof(float);
        if (inputCount <= 0 || outputCount <= 0 || taskCount <= 0 ||
            taskCount > std::numeric_limits<int>::max() ||
            static_cast<uint64_t>(inputCount) > floatLimit ||
            static_cast<uint64_t>(outputCount) > floatLimit) {
            MNN_ERROR("CPU FmhaV2 tensor is too large.\n");
            return INVALID_VALUE;
        }
        mScale = 1.f / std::sqrt(static_cast<float>(mDim));
        return NO_ERROR;
    }

    ErrorCode onExecute(const std::vector<Tensor*>& inputs, const std::vector<Tensor*>& outputs) override {
        const CoreFunctions* core = mCore ? mCore : static_cast<CPUBackend*>(this->backend())->functions();
        if (core == nullptr || (core->bytes != 4 && core->bytes != 2) ||
            (core->bytes == 2 && (core->MNNLowpToFp32 == nullptr || core->MNNFp32ToLowp == nullptr))) {
            MNN_ERROR("CPU FmhaV2 does not support this element width.\n");
            return NOT_SUPPORT;
        }
        if (inputs[0]->host<uint8_t>() == nullptr || outputs[0]->host<uint8_t>() == nullptr) {
            MNN_ERROR("CPU FmhaV2 has no tensor storage.\n");
            return OUT_OF_MEMORY;
        }

        const int batch = mBatch;
        const int seq = mSeq;
        const int heads = mHeads;
        const int dim = mDim;
        const int fused = 3 * heads * dim;
        const int merged = heads * dim;
        const int64_t inputCount = static_cast<int64_t>(batch) * seq * fused;
        const int64_t outputCount = static_cast<int64_t>(batch) * seq * merged;
        // MNN builds this target with -fno-exceptions, so allocation failure is
        // reported through nothrow arrays instead of std::vector throwing.
        std::unique_ptr<float[]> source(new (std::nothrow) float[static_cast<size_t>(inputCount)]);
        std::unique_ptr<float[]> target(new (std::nothrow) float[static_cast<size_t>(outputCount)]);
        if (!source || !target) {
            MNN_ERROR("CPU FmhaV2 could not allocate its fp32 workspace.\n");
            return OUT_OF_MEMORY;
        }
        // Both buffers are planar [batch, seq, feature] from here on; the layout
        // and element width of the real tensors are handled by the conversion.
        unpackToFloat(inputs[0], mIn, core, source.get());

        const int tasks = static_cast<int>(static_cast<int64_t>(batch) * heads);
        std::atomic<bool> failed(false);
        auto runTask = [&](int task) -> bool {
            const int b = task / heads;
            const int h = task % heads;
            const int64_t srcRow = fused;
            std::unique_ptr<float[]> q(new (std::nothrow) float[static_cast<size_t>(seq) * dim]);
            std::unique_ptr<float[]> k(new (std::nothrow) float[static_cast<size_t>(seq) * dim]);
            std::unique_ptr<float[]> vt(new (std::nothrow) float[static_cast<size_t>(seq) * dim]);
            std::unique_ptr<float[]> v(new (std::nothrow) float[static_cast<size_t>(seq) * dim]);
            if (!q || !k || !vt || !v) return false;
            for (int s = 0; s < seq; ++s) {
                const float* row = &source[(static_cast<int64_t>(b) * seq + s) * srcRow];
                const int64_t base = static_cast<int64_t>(h) * 3 * dim;
                for (int d = 0; d < dim; ++d) {
                    q[static_cast<size_t>(s) * dim + d] = row[base + d];
                    k[static_cast<size_t>(s) * dim + d] = row[base + dim + d];
                    v[static_cast<size_t>(s) * dim + d] = row[base + 2 * static_cast<int64_t>(dim) + d];
                }
            }
            // V transposed to [dim, seq] keeps the value accumulation contiguous.
            for (int s = 0; s < seq; ++s) {
                for (int d = 0; d < dim; ++d) {
                    vt[static_cast<size_t>(d) * seq + s] = v[static_cast<size_t>(s) * dim + d];
                }
            }
            // Tiling over query rows bounds the score buffer at block * seq.
            const int block = 64;
            std::unique_ptr<float[]> scores(new (std::nothrow) float[static_cast<size_t>(block) * seq]);
            if (!scores) return false;
            for (int q0 = 0; q0 < seq; q0 += block) {
                const int rows = std::min(block, seq - q0);
                for (int i = 0; i < rows; ++i) {
                    const float* qi = &q[static_cast<size_t>(q0 + i) * dim];
                    float* row = &scores[static_cast<size_t>(i) * seq];
                    for (int j = 0; j < seq; ++j) {
                        const float* kj = &k[static_cast<size_t>(j) * dim];
                        float acc0 = 0.f;
                        float acc1 = 0.f;
                        float acc2 = 0.f;
                        float acc3 = 0.f;
                        int d = 0;
                        for (; d + 3 < dim; d += 4) {
                            acc0 += qi[d] * kj[d];
                            acc1 += qi[d + 1] * kj[d + 1];
                            acc2 += qi[d + 2] * kj[d + 2];
                            acc3 += qi[d + 3] * kj[d + 3];
                        }
                        for (; d < dim; ++d) acc0 += qi[d] * kj[d];
                        row[j] = (acc0 + acc1 + acc2 + acc3) * mScale;
                    }
                    // Stable softmax over the key axis, as softmax_inside.cl.
                    float maxValue = row[0];
                    for (int j = 1; j < seq; ++j) maxValue = std::max(maxValue, row[j]);
                    float sum = 0.f;
                    for (int j = 0; j < seq; ++j) {
                        row[j] = std::exp(row[j] - maxValue);
                        sum += row[j];
                    }
                    const float inv = sum > 0.f ? 1.f / sum : 0.f;
                    for (int j = 0; j < seq; ++j) row[j] *= inv;
                }
                for (int i = 0; i < rows; ++i) {
                    const float* row = &scores[static_cast<size_t>(i) * seq];
                    // Row stride and head offset are separate int64 products:
                    // `(int64) b * seq` keeps the batch term wide, and the
                    // head term is widened before it is multiplied by dim.
                    const int64_t outRow = static_cast<int64_t>(b) * seq + q0 + i;
                    const int64_t outOffset =
                        outRow * merged + static_cast<int64_t>(h) * dim;
                    if (outOffset < 0 || outOffset + dim > outputCount) return false;
                    float* dst = &target[static_cast<size_t>(outOffset)];
                    for (int d = 0; d < dim; ++d) {
                        const float* vd = &vt[static_cast<size_t>(d) * seq];
                        float acc0 = 0.f;
                        float acc1 = 0.f;
                        float acc2 = 0.f;
                        float acc3 = 0.f;
                        int j = 0;
                        for (; j + 3 < seq; j += 4) {
                            acc0 += row[j] * vd[j];
                            acc1 += row[j + 1] * vd[j + 1];
                            acc2 += row[j + 2] * vd[j + 2];
                            acc3 += row[j + 3] * vd[j + 3];
                        }
                        for (; j < seq; ++j) acc0 += row[j] * vd[j];
                        dst[d] = acc0 + acc1 + acc2 + acc3;
                    }
                }
            }
            return true;
        };

        // One task per batch/head pair, spread over a small fixed pool. MNN has
        // already split the operators that can use its own thread count, so the
        // cap avoids nested oversubscription on phone CPUs.
        const int workers = std::min(tasks, 8);
        if (workers <= 1) {
            if (!runTask(0)) failed.store(true);
        } else {
            std::vector<std::thread> pool;
            pool.reserve(static_cast<size_t>(workers));
            for (int w = 0; w < workers; ++w) {
                pool.emplace_back([&, w]() {
                    for (int task = w; task < tasks; task += workers) {
                        if (failed.load()) return;
                        if (!runTask(task)) {
                            failed.store(true);
                            return;
                        }
                    }
                });
            }
            for (auto& thread : pool) thread.join();
        }
        if (failed.load()) {
            MNN_ERROR("CPU FmhaV2 could not allocate a worker workspace.\n");
            return OUT_OF_MEMORY;
        }
        packFromFloat(target.get(), outputs[0], mOut, core);
        return NO_ERROR;
    }

private:
    int mHeads = 0;
    int mBatch = 0;
    int mSeq = 0;
    int mDim = 0;
    float mScale = 1.f;
    View mIn;
    View mOut;
    const CoreFunctions* mCore = nullptr;
};

// ---------------------------------------------------------------------------
// Registration
// ---------------------------------------------------------------------------

class GroupNormCreator : public CPUBackend::Creator {
public:
    Execution* onCreate(const std::vector<Tensor*>&, const std::vector<Tensor*>&, const Op* op,
                        Backend* backend) const override {
        return new CpuGroupNorm(backend, op);
    }
};

class SplitGeluCreator : public CPUBackend::Creator {
public:
    Execution* onCreate(const std::vector<Tensor*>&, const std::vector<Tensor*>&, const Op*,
                        Backend* backend) const override {
        return new CpuSplitGelu(backend);
    }
};

class FmhaV2Creator : public CPUBackend::Creator {
public:
    Execution* onCreate(const std::vector<Tensor*>&, const std::vector<Tensor*>&, const Op* op,
                        Backend* backend) const override {
        return new CpuFmhaV2(backend, op);
    }
};

}  // namespace

void registerCpuSdOps() {
    static std::once_flag once;
    std::call_once(once, []() {
        // Initializes MNN's CPU creator map if it is not ready yet. The engine
        // calls this after Executor::newExecutor, but make the contract hold
        // even if that changes.
        MNNGetExtraRuntimeCreator(MNN_FORWARD_CPU);
        CPUBackend::addCreator(OpType_GroupNorm, new GroupNormCreator());
        CPUBackend::addCreator(OpType_SplitGeLU, new SplitGeluCreator());
        CPUBackend::addCreator(OpType_FmhaV2, new FmhaV2Creator());
    });
}

}  // namespace littlebit
