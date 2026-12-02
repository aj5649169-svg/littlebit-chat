#include "mnn_engine.h"

#include "mnn_cpu_sd_ops.h"
#include "mnn_tokenizer.h"
#include "mnn_forward.h"
#include "mnn_diagnostics.h"

#include <MNN/Interpreter.hpp>
#include <MNN/MNNForwardType.h>
#include <MNN/expr/Executor.hpp>
#include <MNN/expr/ExecutorScope.hpp>
#include <MNN/expr/ExprCreator.hpp>
#include <MNN/expr/MathOp.hpp>
#include <MNN/expr/Module.hpp>
#include <MNN/expr/NeuralNetWorkOp.hpp>

#include <algorithm>
#include <android/log.h>
#include <cctype>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <dirent.h>
#include <fstream>
#include <memory>
#include <random>
#include <sstream>
#include <stdexcept>
#include <string>
#include <sys/stat.h>

namespace littlebit {
namespace {

using namespace MNN::Express;
namespace MX = MNN::Express;

constexpr float kLatentScale = 0.18215f;
constexpr int kTextLen = 77;
constexpr int kUnetInputChannels = 4;

struct Cancelled : std::runtime_error {
    Cancelled() : std::runtime_error("Cancelled") {}
};

std::string lower(std::string value) {
    std::transform(value.begin(), value.end(), value.begin(),
                   [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
    return value;
}

bool isModel(const std::string& name) {
    return name.size() > 4 && lower(name.substr(name.size() - 4)) == ".mnn";
}

struct Bundle {
    std::string dir;
    std::string textEncoder;
    std::string unet;
    std::string vaeDecoder;
    std::string vaeEncoder;
    std::string alphas;
    bool vocab = false;
    bool merges = false;
};

Bundle resolve(const std::string& dir) {
    Bundle bundle;
    bundle.dir = dir;
    DIR* handle = opendir(dir.c_str());
    if (!handle) return bundle;
    while (dirent* entry = readdir(handle)) {
        const std::string name = entry->d_name;
        if (name == "." || name == "..") continue;
        const std::string lname = lower(name);
        const std::string path = dir + "/" + name;
        if (lname == "vocab.json") { bundle.vocab = true; continue; }
        if (lname == "merges.txt") { bundle.merges = true; continue; }
        if (lname == "alphas.txt") { bundle.alphas = path; continue; }
        if (!isModel(name)) continue;
        const bool encoder = lname.find("encoder") != std::string::npos;
        const bool decoder = lname.find("decoder") != std::string::npos;
        if (lname.find("unet") != std::string::npos) {
            bundle.unet = path;
        } else if (lname.find("text_encoder") != std::string::npos ||
                   (lname.find("clip") != std::string::npos && !encoder && !decoder)) {
            bundle.textEncoder = path;
        } else if (lname.find("vae") != std::string::npos && decoder) {
            bundle.vaeDecoder = path;
        } else if (lname.find("vae") != std::string::npos && encoder) {
            bundle.vaeEncoder = path;
        }
    }
    closedir(handle);
    return bundle;
}

std::string missing(const Bundle& b) {
    if (b.textEncoder.empty()) return "MNN bundle is missing text_encoder.mnn.";
    if (b.unet.empty()) return "MNN bundle is missing unet.mnn.";
    if (b.vaeDecoder.empty()) return "MNN bundle is missing vae_decoder.mnn.";
    if (!b.vocab || !b.merges) return "MNN bundle is missing CLIP vocab.json/merges.txt.";
    return {};
}

std::vector<float> loadAlphas(const std::string& path) {
    std::vector<float> values;
    if (path.empty()) return values;
    std::ifstream file(path);
    if (!file) return values;
    float value = 0.f;
    while (file >> value) values.push_back(value);
    if (values.size() < 1000) values.clear();
    return values;
}

// SD 1.5 scaled-linear beta schedule (beta_start 0.00085, beta_end 0.012).
std::vector<float> scaledLinearAlphas() {
    std::vector<float> alphas(1000);
    const float start = std::sqrt(0.00085f);
    const float end = std::sqrt(0.012f);
    float product = 1.f;
    for (int i = 0; i < 1000; ++i) {
        const float t = start + (end - start) * static_cast<float>(i) / 999.f;
        product *= 1.f - t * t;
        alphas[i] = product;
    }
    return alphas;
}

struct ModuleHandle {
    MX::Module* pointer = nullptr;
    ModuleHandle() = default;
    explicit ModuleHandle(MX::Module* module) : pointer(module) {}
    ~ModuleHandle() { if (pointer) MX::Module::destroy(pointer); }
    ModuleHandle(const ModuleHandle&) = delete;
    ModuleHandle& operator=(const ModuleHandle&) = delete;
    explicit operator bool() const { return pointer != nullptr; }
    MX::Module* operator->() const { return pointer; }
    MX::Module* get() const { return pointer; }
};

ModuleHandle loadModule(
    const std::string& path,
    const std::vector<std::string>& inputs,
    const std::vector<std::string>& outputs,
    const std::shared_ptr<MX::Executor::RuntimeManager>& runtime) {
    MX::Module::Config config;
    config.shapeMutable = false;
    __android_log_print(ANDROID_LOG_INFO, "LittleBitMNN", "load begin %s", path.c_str());
    auto* module = MX::Module::load(inputs, outputs, path.c_str(), runtime, &config);
    __android_log_print(ANDROID_LOG_INFO, "LittleBitMNN", "load end %s module=%p", path.c_str(), module);
    return ModuleHandle(module);
}

int inputDimension(MX::Module* module, const std::string& name, int dim, int fallback) {
    const MX::Module::Info* info = module ? module->getInfo() : nullptr;
    if (!info) return fallback;
    int index = -1;
    for (size_t i = 0; i < info->inputNames.size(); ++i) {
        if (info->inputNames[i] == name) { index = static_cast<int>(i); break; }
    }
    if (index < 0 && info->inputs.size() == 1) index = 0;
    if (index < 0 || index >= static_cast<int>(info->inputs.size())) return fallback;
    const auto& shape = info->inputs[index].dim;
    if (dim < 0 || dim >= static_cast<int>(shape.size())) return fallback;
    return shape[dim] > 0 ? shape[dim] : fallback;
}

// Element count of a tensor shape, or 0 when any dimension is unusable.
int64_t tensorElements(const std::vector<int>& shape) {
    int64_t total = 1;
    for (int dim : shape) {
        if (dim <= 0) return 0;
        total *= dim;
    }
    return total;
}

// A host vector is copied into a fresh tensor, so its element count must match
// the declared shape exactly: a mismatch would copy past the tensor's storage.
void requireElements(size_t actual, const std::vector<int>& shape) {
    const int64_t expected = tensorElements(shape);
    if (expected <= 0 || actual != static_cast<size_t>(expected)) {
        throw std::runtime_error("MNN input data does not match the requested tensor shape.");
    }
}

VARP floatInput(const std::vector<float>& values, const std::vector<int>& shape) {
    requireElements(values.size(), shape);
    VARP input = _Input(shape, NCHW, halide_type_of<float>());
    // writeMap returns null when MNN could not allocate the host tensor; the
    // old code memcpy'd straight into that null pointer.
    float* data = input->writeMap<float>();
    if (!data) throw std::runtime_error("MNN could not allocate an input tensor.");
    std::memcpy(data, values.data(), values.size() * sizeof(float));
    return input;
}

VARP intInput(const std::vector<int32_t>& values, const std::vector<int>& shape) {
    requireElements(values.size(), shape);
    VARP input = _Input(shape, NCHW, halide_type_of<int>());
    int* data = input->writeMap<int>();
    if (!data) throw std::runtime_error("MNN could not allocate an integer input tensor.");
    std::memcpy(data, values.data(), values.size() * sizeof(int32_t));
    return input;
}

VARP constFloat(const std::vector<float>& values, const std::vector<int>& shape) {
    requireElements(values.size(), shape);
    return _Const(values.data(), shape, NCHW, halide_type_of<float>());
}

struct PreparedModule {
    MX::Module* module = nullptr;
    const char* name = "unknown";

    std::vector<VARP> run(const std::vector<VARP>& inputs) {
        if (!module) throw std::runtime_error("MNN module is missing.");
        for (const auto& input : inputs) {
            if (!input.get() || !input->getInfo()) {
                throw std::runtime_error("MNN module input is invalid.");
            }
        }
        // Ordinary upstream onForward propagates resize/execute failures as an
        // empty vector. Do not enable the optional resize cache: its pinned
        // StaticModule/Pipeline implementation discards allocation errors.
        __android_log_print(ANDROID_LOG_INFO, "LittleBitMNN", "forward begin module=%p inputs=%zu", module, inputs.size());
        std::ostringstream metadata;
        metadata << name << " onForward inputs=";
        for (const auto& input : inputs) {
            const auto* info = input->getInfo();
            metadata << '[';
            for (int dim : info->dim) metadata << dim << ',';
            metadata << "]type=" << int(info->type.code) << '/' << int(info->type.bits)
                     << " layout=" << int(info->order) << ' ';
        }
        clearMnnDiagnostics();
        try {
        auto outputs = checkedForward(module, inputs, [](const VARP& output) {
            return output.get() && output->getInfo() && output->readMap<float>();
        });
        __android_log_print(ANDROID_LOG_INFO, "LittleBitMNN", "forward end module=%p outputs=%zu", module, outputs.size());
        return outputs;
        } catch (const std::exception& failure) {
            throw std::runtime_error(metadata.str() + ": " + failure.what() + " native=" + mnnDiagnostics());
        }
    }
};

std::vector<float> readNchw(VARP value, std::vector<int>* shape) {
    VARP converted = _Convert(value, NCHW);
    const MX::Variable::Info* info = converted->getInfo();
    if (!info) throw std::runtime_error("MNN returned a tensor without shape information.");
    // Rank is validated by each caller: CLIP embeddings are rank 3, latents and
    // decoded images are rank 4.
    if (info->dim.empty()) throw std::runtime_error("MNN returned a tensor without dimensions.");
    if (shape) *shape = info->dim;
    const float* data = converted->readMap<float>();
    if (!data) throw std::runtime_error("MNN could not read a tensor result.");
    return std::vector<float>(data, data + info->size);
}

std::shared_ptr<MX::Executor::RuntimeManager> makeRuntime(
    bool gpu, int threads, const std::string& cache, std::string* backend) {
    MNN::ScheduleConfig config;
    config.type = gpu ? MNN_FORWARD_OPENCL : MNN_FORWARD_CPU;
    config.numThread = std::max(1, threads);
    if (gpu) config.mode = MNN_GPU_MEMORY_BUFFER | MNN_GPU_TUNING_FAST;
    MNN::BackendConfig backendConfig;
    backendConfig.precision = MNN::BackendConfig::Precision_Low;
    backendConfig.power = MNN::BackendConfig::Power_High;
    backendConfig.memory = MNN::BackendConfig::Memory_Low;
    config.backendConfig = &backendConfig;

    auto executor = MX::ExecutorScope::Current();
    if (executor) {
        executor->lazyEval = false;
    }
    // MNN's own OpenCL diagnostics explain why the runtime was rejected
    // (dlopen failure, no GPU device, context/queue creation). Capture them so
    // the device log names the cause instead of only our summary line.
    clearMnnDiagnostics();
    if (executor) {
        executor->setGlobalExecutorConfig(config.type, backendConfig, config.numThread);
    }
    // setGlobalExecutorConfig can silently fall back to CPU. Do not create a
    // RuntimeManager with a null requested runtime or report it as OpenCL.
    const auto runtimes = MX::Executor::getRuntime();
    const auto selected = runtimes.first.find(config.type);
    if (selected == runtimes.first.end() || !selected->second) {
        std::ostringstream message;
        message << (gpu ? "OpenCL runtime initialization failed." : "CPU runtime initialization failed.");
        const std::string detail = mnnDiagnostics();
        if (!detail.empty()) message << " native=" << detail;
        message << " availableBackends=";
        for (const auto& runtime : runtimes.first) message << int(runtime.first) << ',';
        throw std::runtime_error(message.str());
    }
    auto runtime = std::shared_ptr<MX::Executor::RuntimeManager>(
        MX::Executor::RuntimeManager::createRuntimeManager(config));
    __android_log_print(ANDROID_LOG_INFO, "LittleBitMNN", "runtime backend=%s threads=%d", gpu ? "OpenCL" : "CPU", config.numThread);
    if (!runtime) return nullptr;
    if (gpu && !cache.empty()) runtime->setCache(cache);
    runtime->setHint(MNN::Interpreter::WINOGRAD_MEMORY_LEVEL, 0);
    if (!gpu) runtime->setHint(MNN::Interpreter::DYNAMIC_QUANT_OPTIONS, 2);
    if (backend) *backend = gpu ? "OpenCL GPU" : "CPU";
    return runtime;
}

void ensureNotCancelled(const CancelFn& cancelled) {
    if (cancelled && cancelled()) throw Cancelled();
}

}  // namespace

bool MnnEngine::validateBundle(const std::string& dir, std::string* error) {
    const Bundle bundle = resolve(dir);
    const std::string problem = missing(bundle);
    if (!problem.empty()) {
        if (error) *error = problem;
        return false;
    }
    ClipTokenizer tokenizer;
    std::string tokenizerError;
    if (!tokenizer.load(dir, &tokenizerError)) {
        if (error) *error = tokenizerError;
        return false;
    }
    return true;
}

bool MnnEngine::generate(
    const std::string& dir,
    const ImageRequest& request,
    int threads,
    std::vector<uint8_t>* rgb,
    const ProgressFn& progress,
    const CancelFn& cancelled,
    std::string* backend,
    std::string* error) {
    // Names the phase a failure came from, so a device-side report says which
    // module broke instead of only quoting a generic MNN message.
    std::string stage = "load";
    try {
        const Bundle bundle = resolve(dir);
        const std::string problem = missing(bundle);
        if (!problem.empty()) throw std::runtime_error(problem);
        if (request.width < 64 || request.height < 64 || request.width > 1024 || request.height > 1024 ||
            request.width % 64 != 0 || request.height % 64 != 0) {
            throw std::runtime_error("Image size must be a multiple of 64 between 64 and 1024 px.");
        }
        ClipTokenizer tokenizer;
        std::string tokenizerError;
        if (!tokenizer.load(dir, &tokenizerError)) throw std::runtime_error(tokenizerError);

        const int latentW = request.width / 8;
        const int latentH = request.height / 8;

        if (progress) progress(kPhaseLoading, 0, 1);
        ensureNotCancelled(cancelled);

        std::vector<float> alphas = loadAlphas(bundle.alphas);
        if (alphas.empty()) alphas = scaledLinearAlphas();

        int steps = std::clamp(request.steps, 1, 40);
        const bool turbo = request.turbo;
        if (turbo) steps = std::clamp(steps, 1, 8);
        const float cfg = turbo ? 1.5f : 7.5f;

        // MNN evaluates Expr graphs lazily unless an executor scope is active on
        // the calling thread. Without one, ExecutorScope::Current() in
        // makeRuntime() returns null, the `lazyEval = false` there is skipped,
        // and every sampler op stays retained in the graph until the next
        // readMap — the stall/OOM path upstream's diffusion pipeline avoids by
        // entering a scope for the whole run.
        MNN::BackendConfig executorConfig;
        executorConfig.memory = MNN::BackendConfig::Memory_Low;
        executorConfig.precision = MNN::BackendConfig::Precision_Low;
        const auto executor = MX::Executor::newExecutor(MNN_FORWARD_CPU, executorConfig, std::max(1, threads));
        if (!executor) throw std::runtime_error("MNN could not create an executor.");
        MX::ExecutorScope executorScope(executor);
        // GroupNorm/SplitGeLU are OpenCL-only in MNN 3.6.2. Register the CPU
        // ports before any module creates a session, so the CPU retry of this
        // OpenCL bundle does not fail at execution creation.
        registerCpuSdOps();
        stage = "runtime";

        auto runtime = makeRuntime(request.useGpu, threads, dir + "/.mnncache", backend);
        if (!runtime) throw std::runtime_error("MNN could not create a runtime.");

        // ---- Text encoder -------------------------------------------------
        stage = "text encoder";
        const std::vector<int32_t> negativeIds = tokenizer.encode(request.negative, kTextLen);
        const std::vector<int32_t> promptIds = tokenizer.encode(request.prompt, kTextLen);
        std::vector<float> embeddings;
        int hidden = 0;
        {
            ModuleHandle text = loadModule(
                bundle.textEncoder, {"input_ids"}, {"last_hidden_state"}, runtime);
            if (!text) throw std::runtime_error("MNN could not load text_encoder.mnn.");
            // Official SD runner uses a negative/positive pair. Exported Input
            // dimensions are placeholders, not an inference batch contract.
            const int batch = 2;
            PreparedModule prepared{text.get(), "text_encoder"};
            auto encodeBatch = [&](const std::vector<int32_t>& first,
                                   const std::vector<int32_t>& second) {
                std::vector<int32_t> ids;
                if (batch == 2) {
                    ids.insert(ids.end(), first.begin(), first.end());
                    ids.insert(ids.end(), second.begin(), second.end());
                } else {
                    ids = first;
                }
                auto outputs = prepared.run({intInput(ids, {batch, kTextLen})});
                if (outputs.empty() || outputs[0].get() == nullptr) throw std::runtime_error("MNN text encoder returned no output.");
                std::vector<int> shape;
                std::vector<float> values = readNchw(outputs[0], &shape);
                if (shape.size() != 3 || shape[0] != batch || shape[1] != kTextLen || shape[2] <= 0) throw std::runtime_error("MNN text encoder returned an unexpected shape.");
                if (shape[0] == 2) {
                    embeddings = std::move(values);
                } else {
                    embeddings.insert(embeddings.end(), values.begin(), values.end());
                }
                hidden = shape[2];
            };
            if (batch == 2) {
                encodeBatch(negativeIds, promptIds);
            } else {
                // Batch one runs the encoder twice. Both passes must agree on the
                // hidden size, or the unconditional/conditional slices built
                // below are taken from a mismatched layout.
                encodeBatch(negativeIds, {});
                const int negativeHidden = hidden;
                encodeBatch(promptIds, {});
                if (negativeHidden != hidden) {
                    throw std::runtime_error(
                        "MNN text encoder returned inconsistent embedding sizes.");
                }
            }
            if (hidden <= 0) throw std::runtime_error("MNN text encoder returned an empty embedding.");
            // Both branches must leave exactly two CLIP rows: `embeddingFor`
            // slices with begin()+per and begin()+2*per, so a short buffer would
            // read past its end. The batch-two branch validated only inside its
            // own `if`, which left the single-batch path unchecked.
            if (embeddings.size() != static_cast<size_t>(2) * kTextLen * hidden) {
                throw std::runtime_error("MNN text encoder output does not match the CLIP contract.");
            }
            ensureNotCancelled(cancelled);
        }
        if (progress) progress(kPhaseLoading, 1, 1);

        // ---- Optional VAE encoder (img2img / inpainting) ------------------
        stage = "vae encoder";
        std::vector<float> initLatent;
        std::vector<float> maskedLatent;
        const bool hasPhoto = request.photo.size() == static_cast<size_t>(request.width) * request.height * 3;
        const bool hasMask = request.mask.size() == static_cast<size_t>(request.width) * request.height;
        if (hasPhoto) {
            if (bundle.vaeEncoder.empty()) {
                throw std::runtime_error(
                    "This MNN bundle has no vae_encoder.mnn, so photo edits cannot be encoded. "
                    "Use text-to-image, or import a bundle that includes vae_encoder.mnn.");
            }
            ModuleHandle vaeEncode = loadModule(
                bundle.vaeEncoder, {}, {}, runtime);
            if (!vaeEncode) throw std::runtime_error("MNN could not load vae_encoder.mnn.");
            PreparedModule prepared{vaeEncode.get(), "vae_encoder"};
            auto encodeImage = [&](const std::vector<uint8_t>& pixels, bool masked) {
                std::vector<float> input(static_cast<size_t>(3) * request.width * request.height);
                for (int y = 0; y < request.height; ++y) {
                    for (int x = 0; x < request.width; ++x) {
                        const size_t pixel = static_cast<size_t>(y) * request.width + x;
                        const bool zero = masked && hasMask && request.mask[pixel] >= 128;
                        for (int c = 0; c < 3; ++c) {
                            const float value = zero ? 0.f : pixels[pixel * 3 + c] / 127.5f - 1.f;
                            input[(static_cast<size_t>(c) * request.height + y) * request.width + x] = value;
                        }
                    }
                }
                VARP sample = floatInput(input, {1, 3, request.height, request.width});
                auto outputs = prepared.run({sample});
                if (outputs.empty() || outputs[0].get() == nullptr) throw std::runtime_error("MNN VAE encoder returned no output.");
                std::vector<int> shape;
                std::vector<float> values = readNchw(outputs[0], &shape);
                if (shape != std::vector<int>({1, 4, latentH, latentW})) {
                    throw std::runtime_error("MNN VAE encoder returned an unexpected latent shape.");
                }
                for (float& value : values) value *= kLatentScale;
                return values;
            };
            initLatent = encodeImage(request.photo, false);
            if (hasMask) maskedLatent = encodeImage(request.photo, true);
            ensureNotCancelled(cancelled);
        }

        // ---- UNet ---------------------------------------------------------
        std::mt19937 rng;
        rng.seed(request.seed < 0 ? std::random_device()() : static_cast<uint32_t>(request.seed));
        std::normal_distribution<float> normal(0.f, 1.f);
        std::vector<float> noise(static_cast<size_t>(4) * latentH * latentW);
        for (float& value : noise) value = normal(rng);

        const bool img2img = hasPhoto && !initLatent.empty();
        int effective = steps;
        std::vector<int> timesteps;
        if (img2img) {
            const float strength = std::clamp(request.strength, 0.02f, 1.f);
            effective = std::clamp(static_cast<int>(std::floor(steps * strength)), 1, steps);
        }
        timesteps.resize(effective);
        const int stride = std::max(1, 1000 / steps);
        // Standard deterministic grid: highest timestep first, 1 last.
        for (int i = 0; i < effective; ++i) {
            timesteps[i] = 1 + (steps - 1 - (steps - effective + i)) * stride;
        }

        stage = "sampler";
        int unetBatch = 1;
        int unetChannels = kUnetInputChannels;
        std::vector<float> latent;
        {
            ModuleHandle unet = loadModule(
                bundle.unet,
                {"sample", "timestep", "encoder_hidden_states"},
                {"out_sample"},
                runtime);
            if (!unet) throw std::runtime_error("MNN could not load unet.mnn.");
            unetBatch = 2;
            unetChannels = inputDimension(unet.get(), "sample", 1, kUnetInputChannels);
            if (unetChannels != 4 && unetChannels != 9) {
                throw std::runtime_error("MNN UNet expects an unsupported input channel count.");
            }
            const bool inpainting = unetChannels == 9 && hasPhoto && hasMask && !maskedLatent.empty();
            if (unetChannels == 9 && !inpainting) {
                throw std::runtime_error("MNN inpainting UNet requires a photo, mask and VAE encoder.");
            }
            PreparedModule prepared{unet.get(), "unet"};

            latent.assign(static_cast<size_t>(4) * latentH * latentW, 0.f);
            if (img2img) {
                const float alpha = alphas[std::clamp(timesteps[0], 0, 999)];
                const float signal = std::sqrt(alpha);
                const float noiseScale = std::sqrt(std::max(0.f, 1.f - alpha));
                for (size_t i = 0; i < latent.size(); ++i) {
                    latent[i] = signal * initLatent[i] + noiseScale * noise[i];
                }
            } else {
                latent = noise;
            }
            const bool blendMask = hasPhoto && hasMask && !inpainting;
            VARP maskConst;
            if (inpainting || blendMask) {
                std::vector<float> maskValues(static_cast<size_t>(latentH) * latentW);
                for (int y = 0; y < latentH; ++y) {
                    for (int x = 0; x < latentW; ++x) {
                        const int sx = std::min(request.width - 1, x * request.width / latentW);
                        const int sy = std::min(request.height - 1, y * request.height / latentH);
                        maskValues[static_cast<size_t>(y) * latentW + x] =
                            request.mask[static_cast<size_t>(sy) * request.width + sx] >= 128 ? 1.f : 0.f;
                    }
                }
                maskConst = constFloat(maskValues, {1, 1, latentH, latentW});
            }
            VARP initConst;
            if (blendMask && img2img) initConst = constFloat(initLatent, {1, 4, latentH, latentW});
            VARP maskedConst;
            if (inpainting) maskedConst = constFloat(maskedLatent, {1, 4, latentH, latentW});

            std::vector<VARP> ets;
            // Keep the input allocation alive across forwards, as in upstream
            // StableDiffusion::load/unet; only its contents change each step.
            VARP latentInput = floatInput(latent, {1, 4, latentH, latentW});
            VARP timeInput = intInput({0}, {1});
            auto buildSample = [&](const std::vector<float>& values) {
                requireElements(values.size(), {1, 4, latentH, latentW});
                float* data = latentInput->writeMap<float>();
                if (!data) throw std::runtime_error("MNN could not map the latent input.");
                std::memcpy(data, values.data(), values.size() * sizeof(float));
                VARP base = latentInput;
                if (inpainting) {
                    VARP concat = _Concat({base, maskConst, maskedConst}, 1);
                    if (unetBatch == 2) concat = _Concat({concat, concat}, 0);
                    return concat;
                }
                if (unetBatch == 2) return _Concat({base, base}, 0);
                return base;
            };
            auto embeddingFor = [&](bool conditional) {
                const size_t per = static_cast<size_t>(kTextLen) * hidden;
                if (unetBatch == 2) {
                    return constFloat(embeddings, {2, kTextLen, hidden});
                }
                const size_t offset = conditional ? per : 0;
                std::vector<float> single(embeddings.begin() + offset, embeddings.begin() + offset + per);
                return constFloat(single, {1, kTextLen, hidden});
            };
            VARP condEmbedding = embeddingFor(true);
            VARP uncondEmbedding = embeddingFor(false);

            // The UNet timestep is a one-element int tensor per call; MNN may
            // fail to allocate it under memory pressure, so never write through
            // the raw writeMap pointer unchecked.
            auto timestepInput = [&](int timestep) {
                int* data = timeInput->writeMap<int>();
                if (!data) throw std::runtime_error("MNN could not map the timestep input.");
                data[0] = timestep;
                return timeInput;
            };
            auto predict = [&](const std::vector<float>& values, int timestep) {
                std::vector<VARP> outputs;
                if (unetBatch == 2) {
                    outputs = prepared.run(
                        {buildSample(values), timestepInput(timestep), condEmbedding});
                } else {
                    auto uncond = prepared.run(
                        {buildSample(values), timestepInput(timestep), uncondEmbedding});
                    // A subsequent forward may reuse the module's output
                    // storage. Materialize the unconditional prediction first.
                    std::vector<int> uncondShape;
                    auto uncondValues = readNchw(uncond[0], &uncondShape);
                    VARP uncondSnapshot = constFloat(uncondValues, uncondShape);
                    auto cond = prepared.run(
                        {buildSample(values), timestepInput(timestep), condEmbedding});
                    if (uncond.empty() || cond.empty()) throw std::runtime_error("MNN UNet returned no output.");
                    VARP difference = _Subtract(_Convert(cond[0], NCHW), uncondSnapshot);
                    outputs = {_Add(uncondSnapshot, _Multiply(_Const(cfg), difference))};
                }
                if (outputs.empty() || outputs[0].get() == nullptr) throw std::runtime_error("MNN UNet returned no output.");
                // Pipeline modules may return NC4HW4; channel/batch splits and
                // the sampler expect a plain NCHW tensor.
                VARP converted = _Convert(outputs[0], NCHW);
                // The noise prediction always has four channels, including for a
                // nine-channel inpainting UNet. Validate it before it is combined
                // elementwise with the sampled latent: a mismatched shape is
                // broadcast or rejected deep inside MNN, far from this frame.
                {
                    const MX::Variable::Info* info = converted->getInfo();
                    const std::vector<int> expected = {unetBatch, kUnetInputChannels, latentH, latentW};
                    if (!info || info->dim != expected) {
                        throw std::runtime_error("MNN UNet output does not match the sampled latent shape.");
                    }
                }
                if (unetBatch == 2) {
                    // _Split returns an empty vector (null data pointer) when the
                    // output does not match the CFG batch; indexing it then
                    // dereferences null. Validate before touching any element.
                    auto split = _Split(converted, {1, 1}, 0);
                    if (split.size() != 2 || !split[0].get() || !split[1].get()) {
                        throw std::runtime_error("MNN could not split the UNet CFG output.");
                    }
                    VARP difference = _Subtract(split[1], split[0]);
                    return _Add(split[0], _Multiply(_Const(cfg), difference));
                }
                return converted;
            };

            const auto pndmStep = [&](VARP sample, VARP modelOutput, int index, VARP* keep) {
                int timestep = timesteps[index];
                int previous = 0;
                float alphaPrev = alphas[0];
                if (index + 1 < effective) {
                    previous = timesteps[index + 1];
                    alphaPrev = alphas[std::clamp(previous, 0, 999)];
                }
                if (index != 1) {
                    if (ets.size() >= 4) ets[ets.size() - 4] = VARP();
                    ets.push_back(modelOutput);
                } else {
                    timestep = timesteps[0];
                    alphaPrev = alphas[std::clamp(timesteps[1], 0, 999)];
                }
                const int last = static_cast<int>(ets.size()) - 1;
                if (index == 0) {
                    *keep = sample;
                } else if (index == 1) {
                    modelOutput = _Multiply(_Add(modelOutput, ets[last]), _Const(0.5f));
                    sample = *keep;
                } else if (last == 1) {
                    modelOutput = _Multiply(_Subtract(_Multiply(_Const(3.f), ets[last]), ets[last - 1]), _Const(0.5f));
                } else if (last == 2) {
                    VARP value = _Subtract(_Multiply(_Const(23.f), ets[last]), _Multiply(_Const(16.f), ets[last - 1]));
                    value = _Add(value, _Multiply(_Const(5.f), ets[last - 2]));
                    modelOutput = _Multiply(value, _Const(1.f / 12.f));
                } else if (last >= 3) {
                    VARP value = _Subtract(_Multiply(_Const(55.f), ets[last]), _Multiply(_Const(59.f), ets[last - 1]));
                    value = _Add(value, _Multiply(_Const(37.f), ets[last - 2]));
                    value = _Subtract(value, _Multiply(_Const(9.f), ets[last - 3]));
                    modelOutput = _Multiply(value, _Const(1.f / 24.f));
                }
                const float alpha = alphas[std::clamp(timestep, 0, 999)];
                const float beta = 1.f - alpha;
                const float betaPrev = 1.f - alphaPrev;
                const float sampleCoeff = std::sqrt(alphaPrev / std::max(alpha, 1e-6f));
                const float denom = alpha * std::sqrt(betaPrev) +
                    std::sqrt(alpha * beta * alphaPrev);
                VARP result = _Multiply(_Const(sampleCoeff), sample);
                return _Subtract(result,
                    _Multiply(_Const((alphaPrev - alpha) / std::max(denom, 1e-6f)), modelOutput));
            };

            const auto lcmStep = [&](VARP sample, VARP modelOutput, int index, VARP* keep) {
                (void)keep;
                const int timestep = timesteps[index];
                const float alpha = alphas[std::clamp(timestep, 0, 999)];
                const float alphaPrev = index + 1 < effective
                    ? alphas[std::clamp(timesteps[index + 1], 0, 999)]
                    : 1.f;
                VARP x0 = _Divide(
                    _Subtract(sample, _Multiply(_Const(std::sqrt(std::max(0.f, 1.f - alpha))), modelOutput)),
                    _Const(std::sqrt(std::max(alpha, 1e-6f))));
                VARP previous = _Multiply(_Const(std::sqrt(alphaPrev)), x0);
                previous = _Add(previous,
                    _Multiply(_Const(std::sqrt(std::max(0.f, 1.f - alphaPrev))), modelOutput));
                return previous;
            };

            VARP sample = constFloat(latent, {1, 4, latentH, latentW});
            VARP keep;
            for (int i = 0; i < effective; ++i) {
                ensureNotCancelled(cancelled);
                __android_log_print(ANDROID_LOG_INFO, "LittleBitMNN", "sample begin step=%d timestep=%d", i, timesteps[i]);
                VARP predicted = predict(latent, timesteps[i]);
                std::vector<int> predictionShape;
                auto predictionValues = readNchw(predicted, &predictionShape);
                predicted = constFloat(predictionValues, predictionShape);
                __android_log_print(ANDROID_LOG_INFO, "LittleBitMNN", "scheduler begin step=%d", i);
                VARP next = turbo ? lcmStep(sample, predicted, i, &keep)
                                  : pndmStep(sample, predicted, i, &keep);
                if (blendMask) {
                    VARP mask3 = _Concat({maskConst, maskConst, maskConst, maskConst}, 1);
                    next = _Add(_Multiply(mask3, next), _Multiply(_Subtract(_Const(1.f), mask3), initConst));
                }
                std::vector<int> shape;
                latent = readNchw(next, &shape);
                sample = constFloat(latent, {1, 4, latentH, latentW});
                // Validate before the next iteration feeds this latent back into
                // floatInput: a mismatched shape would otherwise copy the host
                // vector past the tensor it was allocated for.
                if (shape != std::vector<int>({1, 4, latentH, latentW})) {
                    throw std::runtime_error("MNN returned an unexpected latent shape during sampling.");
                }
                // Report only after this step's inference and latent read complete.
                if (progress) progress(kPhaseSampling, i + 1, effective);
            }
            if (latent.size() != static_cast<size_t>(4) * latentH * latentW) {
                throw std::runtime_error("MNN UNet produced an unexpected latent size.");
            }
            ensureNotCancelled(cancelled);
        }

        // ---- VAE decoder --------------------------------------------------
        stage = "vae decoder";
        if (progress) progress(kPhaseVae, 0, 1);
        {
            ModuleHandle decoder = loadModule(
                bundle.vaeDecoder, {"latent_sample"}, {"sample"}, runtime);
            if (!decoder) throw std::runtime_error("MNN could not load vae_decoder.mnn.");
            PreparedModule prepared{decoder.get(), "vae_decoder"};
            std::vector<float> scaled = latent;
            for (float& value : scaled) value /= kLatentScale;
            VARP input = floatInput(scaled, {1, 4, latentH, latentW});
            auto outputs = prepared.run({input});
            if (outputs.empty() || outputs[0].get() == nullptr) throw std::runtime_error("MNN VAE decoder returned no output.");
            VARP normalized = _Relu6(_Add(_Multiply(outputs[0], _Const(0.5f)), _Const(0.5f)), 0.f, 1.f);
            std::vector<int> shape;
            std::vector<float> pixels = readNchw(normalized, &shape);
            if (shape.size() != 4 || shape[0] != 1 || shape[1] != 3 ||
                shape[2] != request.height || shape[3] != request.width) {
                throw std::runtime_error("MNN VAE decoder returned an unexpected image shape.");
            }
            rgb->assign(static_cast<size_t>(request.width) * request.height * 3, 0);
            for (int y = 0; y < request.height; ++y) {
                for (int x = 0; x < request.width; ++x) {
                    const size_t pixel = static_cast<size_t>(y) * request.width + x;
                    for (int c = 0; c < 3; ++c) {
                        const float value = pixels[(static_cast<size_t>(c) * request.height + y) * request.width + x];
                        (*rgb)[pixel * 3 + c] = static_cast<uint8_t>(std::clamp(value, 0.f, 1.f) * 255.f + 0.5f);
                    }
                }
            }
        }
        if (progress) progress(kPhaseVae, 1, 1);
        ensureNotCancelled(cancelled);
        return true;
    } catch (const Cancelled&) {
        if (error) *error = "Cancelled";
        return false;
    } catch (const std::exception& exception) {
        __android_log_print(ANDROID_LOG_ERROR, "LittleBitMNN", "failed stage=%s error=%s", stage.c_str(), exception.what());
        if (error) {
            const std::string message = exception.what();
            // Messages that already name their module stay as they are; the rest
            // gain the phase they failed in.
            const bool labelled = message.rfind("MNN ", 0) == 0 || message.rfind("Image ", 0) == 0 ||
                                  message.rfind("This MNN", 0) == 0;
            *error = labelled || stage.empty() ? message : stage + ": " + message;
        }
        return false;
    } catch (...) {
        if (error) *error = "MNN image generation failed unexpectedly.";
        return false;
    }
}

}  // namespace littlebit
