//
// mnn_engine.h
//
// In-process Alibaba MNN Stable Diffusion 1.5 pipeline used by Image Studio.
// The implementation follows the public MNN Express module contract and the
// Apache-2.0 `transformers/diffusion` algorithm (PNDM/LCM scheduling, CLIP
// text conditioning, UNet noise prediction, VAE encode/decode). No code from
// non-free projects is used.
//
#ifndef LITTLEBIT_MNN_ENGINE_H
#define LITTLEBIT_MNN_ENGINE_H

#include <cstdint>
#include <functional>
#include <string>
#include <vector>

namespace littlebit {

enum ProgressPhase {
    kPhaseLoading = 1,
    kPhaseSampling = 2,
    kPhaseVae = 3,
};

struct ImageRequest {
    std::string prompt;
    std::string negative;
    int width = 512;
    int height = 512;
    int steps = 15;
    float strength = 0.75f;
    long long seed = -1;
    bool turbo = false;
    bool useGpu = false;
    // Optional img2img/inpainting source: interleaved RGB, width*height*3.
    std::vector<uint8_t> photo;
    // Optional one-channel mask, width*height, 255 = repaint.
    std::vector<uint8_t> mask;
};

using ProgressFn = std::function<void(int phase, int step, int total)>;
using CancelFn = std::function<bool()>;

class MnnEngine {
public:
    // Resolves a staged MNN bundle directory and reports whether the required
    // text encoder, UNet, VAE decoder and CLIP tokenizer data are present.
    static bool validateBundle(const std::string& dir, std::string* error);

    // Runs one generation. On success `*rgb` holds width*height*3 interleaved
    // RGB bytes. Weights are staged sequentially so only one large module is
    // resident at a time.
    static bool generate(
        const std::string& dir,
        const ImageRequest& request,
        int threads,
        std::vector<uint8_t>* rgb,
        const ProgressFn& progress,
        const CancelFn& cancelled,
        std::string* backend,
        std::string* error);
};

}  // namespace littlebit

#endif  // LITTLEBIT_MNN_ENGINE_H
