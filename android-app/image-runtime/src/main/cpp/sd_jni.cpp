#include <jni.h>
#include <stable-diffusion.h>
#include <algorithm>
#include <atomic>
#include <cctype>
#include <cstdio>
#include <cstring>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>
#include <sys/stat.h>
#include <vector>

namespace {
std::mutex active_lock;
sd_ctx_t *active = nullptr;
std::mutex cache_lock;
sd_ctx_t *cached = nullptr;
std::string cached_key;
std::mutex render_lock;
std::mutex error_lock;
std::string last_error;

// One progress channel, three producers. stable-diffusion.cpp@2988060 reuses the
// same sd_progress_cb_t for tensor loading (index / total tensors, ~686 for an
// SD1.5 checkpoint), sampling (step / effective steps) and VAE tiling.
enum Phase { PHASE_IDLE = 0, PHASE_LOADING = 1, PHASE_SAMPLING = 2, PHASE_VAE = 3, PHASE_DONE = 4 };

// IMG-00-B: the progress channel is one coherent record, published under one
// mutex. The UI used to read four unrelated atomics that could belong to
// different attempts, and it inferred "sampling" from matching denominators —
// which labelled the initial loading snapshot "Step 1 / 11, 40%".
//
// `attempt_phase` is the phase of the current native attempt. `phase` is what
// the UI displays within that attempt. A new GPU->CPU attempt is a new attempt:
// it may show loading again, but with an explicit "Retrying on CPU" prefix.
struct ProgressState {
    int phase = PHASE_IDLE;
    int attempt_phase = PHASE_IDLE;
    int step = 0;
    int total = 0;
    int requested = 0;
    int attempt = 0;
    int max_step = 0;
    bool sampling_started = false;
    bool weights_done = false;
    std::string backend = "CPU";
    // "resident" keeps weights on the runtime backend; "disk-lowram" falls
    // back to on-demand checkpoint reads when the model does not fit in RAM.
    std::string profile = "unknown";
};
std::mutex progress_lock;
ProgressState progress_state;

std::atomic<bool> cancelled{false};
std::atomic<bool> rendering{false};

constexpr long long FULL_TAESD_MIN_BYTES = 7LL * 1024LL * 1024LL;

// A sampler denominator is small and differs from the request by at most one
// step (img2img rounds floor(steps * strength) itself). A tensor-loader or VAE
// tile denominator is not a sampler step.
bool samplerDenominator(int all, int rq) {
    if (rq <= 0 || all <= 0 || all > 64) return false;
    const int diff = all > rq ? all - rq : rq - all;
    return diff <= 1;
}

void set_last_error(const std::string &message) {
    std::lock_guard<std::mutex> guard(error_lock);
    last_error = message;
}

std::string error_text() {
    std::lock_guard<std::mutex> guard(error_lock);
    return last_error;
}

void log_callback(sd_log_level_t level, const char *text, void *) {
    if (level != SD_LOG_ERROR || !text) return;
    set_last_error(text);
}

int percent(int done, int all) {
    if (all <= 0) return 0;
    long long value = static_cast<long long>(done) * 100 / all;
    if (value < 0) return 0;
    if (value > 100) return 100;
    return static_cast<int>(value);
}

std::string retry_prefix(int attempt) {
    return attempt > 0 ? "Retrying on CPU — " : "";
}

ProgressState snapshot_progress() {
    std::lock_guard<std::mutex> guard(progress_lock);
    return progress_state;
}

void reset_progress(int requested) {
    std::lock_guard<std::mutex> guard(progress_lock);
    ProgressState fresh;
    fresh.phase = PHASE_LOADING;
    fresh.attempt_phase = PHASE_LOADING;
    fresh.total = requested;
    fresh.requested = requested;
    fresh.backend = progress_state.backend;
    progress_state = fresh;
}

// Starts a new native attempt. Loading may legitimately be shown again on the
// CPU fallback; the attempt index is what tells the UI it is a retry.
void begin_attempt(int attempt, const std::string &backend, int effective_steps) {
    std::lock_guard<std::mutex> guard(progress_lock);
    ProgressState &state = progress_state;
    state.attempt = attempt;
    state.attempt_phase = PHASE_LOADING;
    state.phase = PHASE_LOADING;
    state.step = 0;
    state.total = effective_steps;
    state.requested = effective_steps;
    state.max_step = 0;
    state.sampling_started = false;
    state.weights_done = false;
    state.backend = backend;
}

void finish_progress(int phase) {
    std::lock_guard<std::mutex> guard(progress_lock);
    progress_state.phase = phase;
    progress_state.attempt_phase = phase;
}

std::string label() {
    const ProgressState state = snapshot_progress();
    switch (state.phase) {
        case PHASE_LOADING:
            if (state.weights_done) return "Encoding prompt…";
            return retry_prefix(state.attempt) +
                   (state.total > 0
                        ? "Loading weights… " + std::to_string(percent(state.step, state.total)) + "%"
                        : std::string("Loading weights…"));
        case PHASE_SAMPLING: {
            const int denom = state.requested > 0 ? state.requested : state.total;
            if (denom <= 0) return retry_prefix(state.attempt) + "Sampling…";
            const int shown = state.step < 1 ? 1 : (state.step > denom ? denom : state.step);
            return retry_prefix(state.attempt) + "Step " + std::to_string(shown) + " / " +
                   std::to_string(denom);
        }
        case PHASE_VAE: {
            // Only decode callbacks from the current attempt are tiles. The
            // sampler's final counters are not a tile count.
            if (state.attempt_phase == PHASE_VAE && state.total > 0 && state.total <= 256 &&
                !(state.step == state.total && state.total == state.requested)) {
                const int shown = state.step < 0 ? 0 : (state.step > state.total ? state.total : state.step);
                return "Decoding VAE… " + std::to_string(shown) + "/" + std::to_string(state.total);
            }
            return "Decoding VAE…";
        }
        case PHASE_DONE:
            return "Done";
        default:
            return "Ready";
    }
}

void progress(int n, int all, float, void *) {
    // IMG-00: re-arm the native cancel request on every step/tile hook. The
    // cancel flag inside stable-diffusion.cpp is consumed by the step that
    // observes it, so a cancel issued while a step was running could be missed
    // until the render finished. Only re-arm once this attempt has reached
    // sampling: a loader callback can fire before set_active(), and `active`
    // may still name the previous context until then.
    if (cancelled.load()) {
        std::lock_guard<std::mutex> guard(active_lock);
        if (active) sd_cancel_generation(active, SD_CANCEL_ALL);
    }

    std::lock_guard<std::mutex> guard(progress_lock);
    ProgressState &state = progress_state;
    if (state.attempt_phase == PHASE_VAE) {
        // VAE tiling has its own denominator. Keep the decode phase and expose
        // its tile count, but never treat the loader's 686-tensor denominator
        // as tile progress.
        if (all > 0 && all <= 256 && !(n == all && all == state.requested)) {
            state.step = n;
            state.total = all;
        }
        state.phase = PHASE_VAE;
        return;
    }
    if (state.sampling_started && samplerDenominator(all, state.requested)) {
        // Keep the highest sampling step across repeated callbacks. A retry
        // starts a new attempt, which resets this explicitly.
        if (n > state.max_step) state.max_step = n;
        state.step = state.max_step;
        state.total = all;
        state.weights_done = true;
        const bool decode = n >= all;
        state.attempt_phase = decode ? PHASE_VAE : PHASE_SAMPLING;
        state.phase = decode ? PHASE_VAE : PHASE_SAMPLING;
        return;
    }
    // A lazy tensor load can run during the first diffusion pass. Once this
    // attempt reached sampling, a lazy load must not rewind its label.
    if (state.attempt_phase >= PHASE_SAMPLING) return;
    state.step = n;
    state.total = all;
    state.attempt_phase = PHASE_LOADING;
    state.phase = PHASE_LOADING;
    state.weights_done = all > 0 && n >= all;
}

std::string str(JNIEnv *env, jstring s) {
    auto p = env->GetStringUTFChars(s, nullptr);
    if (!p) throw std::runtime_error("Could not read image request");
    std::string value(p);
    env->ReleaseStringUTFChars(s, p);
    return value;
}

std::string file_name(const std::string &path) {
    const auto slash = path.find_last_of("/\\");
    return slash == std::string::npos ? path : path.substr(slash + 1);
}

bool file_name_contains(const std::string &path, const std::string &needle) {
    std::string name = file_name(path);
    std::transform(name.begin(), name.end(), name.begin(),
                   [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
    std::string lower_needle = needle;
    std::transform(lower_needle.begin(), lower_needle.end(), lower_needle.begin(),
                   [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
    return name.find(lower_needle) != std::string::npos;
}

bool isInpaintingModel(const std::string &path) {
    return file_name_contains(path, "inpaint");
}

bool isEncoderOnlyTaesd(const std::string &path) {
    return file_name_contains(path, "encoder");
}

std::vector<uint8_t> bytes(JNIEnv *env, jbyteArray array, int count) {
    if (!array) return {};
    if (env->GetArrayLength(array) != count) throw std::runtime_error("Unexpected image dimensions");
    std::vector<uint8_t> v(count);
    env->GetByteArrayRegion(array, 0, count, reinterpret_cast<jbyte *>(v.data()));
    return v;
}

/**
 * IMG-00-G: a staged model is identified by size *and* modification time, so
 * replacing a file with a different checkpoint of exactly the same byte count
 * cannot reuse the previous native weights.
 */
long long file_size(const std::string &path) {
    struct stat info {};
    if (path.empty() || stat(path.c_str(), &info) != 0) return -1;
    return static_cast<long long>(info.st_size);
}

std::string file_identity(const std::string &path) {
    struct stat info {};
    if (path.empty() || stat(path.c_str(), &info) != 0) return "missing";
    long long nanos = 0;
#if defined(__linux__)
    nanos = static_cast<long long>(info.st_mtim.tv_nsec);
#endif
    return std::to_string(static_cast<long long>(info.st_size)) + ":" +
           std::to_string(static_cast<long long>(info.st_mtime)) + "." + std::to_string(nanos);
}

std::string context_key(const std::vector<std::string> &paths,
                        const std::string &taesd,
                        int width,
                        int height,
                        const std::string &backend) {
    std::string key = backend;
    key.push_back('\x1f');
    key += std::to_string(width);
    key.push_back('x');
    key += std::to_string(height);
    for (const auto &path : paths) {
        key.push_back('\x1f');
        key += path;
        key.push_back(':');
        key += file_identity(path);
    }
    key.push_back('\x1f');
    key += taesd;
    key.push_back(':');
    key += file_identity(taesd);
    return key;
}

void clear_cached_context() {
    sd_ctx_t *old = nullptr;
    {
        std::lock_guard<std::mutex> guard(cache_lock);
        old = cached;
        cached = nullptr;
        cached_key.clear();
    }
    if (old) free_sd_ctx(old);
}

// Taking the context out of the cache makes ownership explicit: exactly one
// render owns it, and a success puts it back for the next render.
bool take_cached_context(const std::string &key, sd_ctx_t **context) {
    std::lock_guard<std::mutex> guard(cache_lock);
    if (!cached || cached_key != key) return false;
    *context = cached;
    cached = nullptr;
    cached_key.clear();
    return true;
}

void cache_context(const std::string &key, sd_ctx_t *context) {
    sd_ctx_t *old = nullptr;
    {
        std::lock_guard<std::mutex> guard(cache_lock);
        old = cached;
        cached = context;
        cached_key = key;
    }
    if (old && old != context) free_sd_ctx(old);
}

void set_active(sd_ctx_t *context) {
    std::lock_guard<std::mutex> guard(active_lock);
    active = context;
}

void clear_active(sd_ctx_t *context) {
    std::lock_guard<std::mutex> guard(active_lock);
    if (active == context) active = nullptr;
}

void cancel_active() {
    std::lock_guard<std::mutex> guard(active_lock);
    if (active) sd_cancel_generation(active, SD_CANCEL_ALL);
}

// Names reported by the compiled ggml backends ("CPU", "Vulkan0", ...).
std::string device_names() {
    std::vector<char> devs(sd_list_devices(nullptr, 0) + 1);
    sd_list_devices(devs.data(), devs.size());
    std::string devices(devs.data());
    std::transform(devices.begin(), devices.end(), devices.begin(),
                   [](unsigned char ch) { return static_cast<char>(std::tolower(ch)); });
    return devices;
}

// A Vulkan attempt on Mali/Immortalis can terminate the process inside the
// driver before the GPU->CPU retry runs (same failure the chat guard covers).
bool mali_vulkan_unsafe() {
    const std::string devices = device_names();
    return devices.find("mali") != std::string::npos ||
           devices.find("immortalis") != std::string::npos;
}

std::string backend_plan() {
    if (mali_vulkan_unsafe()) return "CPU (Mali Vulkan guard)";
    if (device_names().find("vulkan") == std::string::npos) return "CPU (no Vulkan device)";
    return "Auto (Vulkan then CPU)";
}

// MemAvailable is the kernel's own estimate after reclaimable page cache, which
// is exactly what a large mmap + sampler working set needs to stay out of swap.
long long available_ram_bytes() {
    FILE *info = fopen("/proc/meminfo", "r");
    if (!info) return -1;
    char line[256]{};
    long long value = 0;
    long long available = -1;
    while (fgets(line, sizeof(line), info)) {
        if (sscanf(line, "MemAvailable: %lld", &value) == 1) {
            available = value * 1024;
            break;
        }
    }
    fclose(info);
    return available;
}

long long model_bytes(const std::vector<std::string> &paths, const std::string &taesd) {
    long long total = 0;
    for (const auto &path : paths) {
        if (path.empty()) continue;
        const long long size = file_size(path);
        if (size > 0) total += size;
    }
    if (!taesd.empty()) {
        const long long size = file_size(taesd);
        if (size > 0) total += size;
    }
    return total;
}
}  // namespace

extern "C" JNIEXPORT void JNICALL Java_com_littlebit_chat_studio_SdNative_nativePrepare(JNIEnv *, jobject) {
    cancelled.store(false);
    set_last_error("");
    reset_progress(0);
}

extern "C" JNIEXPORT void JNICALL Java_com_littlebit_chat_studio_SdNative_nativeCancel(JNIEnv *, jobject) {
    cancelled.store(true);
    // The lock is held only around the pointer check + cancellation flag write
    // inside stable-diffusion.cpp. It never waits for a sampling step.
    cancel_active();
}

extern "C" JNIEXPORT jstring JNICALL Java_com_littlebit_chat_studio_SdNative_nativeLastError(JNIEnv *env, jobject) {
    return env->NewStringUTF(error_text().c_str());
}

extern "C" JNIEXPORT void JNICALL Java_com_littlebit_chat_studio_SdNative_nativeUnload(JNIEnv *, jobject) {
    cancelled.store(true);
    bool running = false;
    {
        std::lock_guard<std::mutex> guard(active_lock);
        running = rendering.load() || active != nullptr;
        if (active) sd_cancel_generation(active, SD_CANCEL_ALL);
    }
    // If a render is active it observes the cancel flag and releases the cache
    // on its own path. Otherwise this is immediate and cannot strand the UI.
    if (!running) {
        clear_cached_context();
        finish_progress(PHASE_IDLE);
    }
}

extern "C" JNIEXPORT jboolean JNICALL Java_com_littlebit_chat_studio_SdNative_nativeRendering(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> guard(active_lock);
    return rendering.load() || active != nullptr ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jstring JNICALL Java_com_littlebit_chat_studio_SdNative_nativeBackend(JNIEnv *env, jobject) {
    return env->NewStringUTF(snapshot_progress().backend.c_str());
}

// Truthful plan before a context exists: the Mali guard means this device never
// starts a Vulkan attempt, so the UI must not say "GPU then CPU" for it.
extern "C" JNIEXPORT jstring JNICALL Java_com_littlebit_chat_studio_SdNative_nativeBackendPlan(JNIEnv *env, jobject) {
    return env->NewStringUTF(backend_plan().c_str());
}

// "resident" or "disk-lowram": where this render's parameters actually live.
extern "C" JNIEXPORT jstring JNICALL Java_com_littlebit_chat_studio_SdNative_nativeProfile(JNIEnv *env, jobject) {
    std::lock_guard<std::mutex> guard(progress_lock);
    return env->NewStringUTF(progress_state.profile.c_str());
}

extern "C" JNIEXPORT jstring JNICALL Java_com_littlebit_chat_studio_SdNative_nativeStatus(JNIEnv *env, jobject) {
    return env->NewStringUTF(label().c_str());
}

// phase, step, total, requested, attempt, samplingStarted — one coherent
// snapshot read under the same mutex the callbacks write.
extern "C" JNIEXPORT jintArray JNICALL Java_com_littlebit_chat_studio_SdNative_nativeProgress(JNIEnv *env, jobject) {
    const ProgressState state = snapshot_progress();
    const jint values[6] = {
        state.phase,
        state.step,
        state.total,
        state.requested,
        state.attempt,
        state.sampling_started ? 1 : 0,
    };
    jintArray out = env->NewIntArray(6);
    if (out) env->SetIntArrayRegion(out, 0, 6, values);
    return out;
}

extern "C" JNIEXPORT jbyteArray JNICALL Java_com_littlebit_chat_studio_SdNative_nativeRender(
    JNIEnv *env, jobject, jobjectArray files, jstring prompt, jstring negative, jint w, jint h,
    jint steps, jfloat strength, jlong seed, jboolean turbo, jbyteArray photo, jbyteArray mask,
    jstring taesdPath) {
    std::lock_guard<std::mutex> render_guard(render_lock);
    rendering.store(true);
    struct RenderReset {
        ~RenderReset() { rendering.store(false); }
    } render_reset;
    set_last_error("");
    try {
        if (w < 64 || h < 64 || w > 1024 || h > 1024 || w % 64 || h % 64 ||
            !files || env->GetArrayLength(files) != 4)
            throw std::runtime_error("Invalid image request");
        std::vector<std::string> paths;
        for (int i = 0; i < 4; i++) {
            auto s = static_cast<jstring>(env->GetObjectArrayElement(files, i));
            paths.push_back(str(env, s));
            env->DeleteLocalRef(s);
        }
        const auto text = str(env, prompt), neg = str(env, negative);
        auto taesd = taesdPath ? str(env, taesdPath) : std::string();
        auto rgb = bytes(env, photo, w * h * 3), gray = bytes(env, mask, w * h);
        const bool has_init_image = !rgb.empty();

        // Encoder-only TAESD cannot decode at all. Kotlin rejects it while
        // staging; this native guard protects against a stale UI or direct JNI.
        if (!taesd.empty() && isEncoderOnlyTaesd(taesd)) {
            throw std::runtime_error("Encoder-only TAESD cannot decode images. Choose the full encoder+decoder model.");
        }
        // Decoder-only TAESD cannot encode an img2img source image. Kotlin makes
        // the same decision for the notice; this native guard protects against
        // a stale UI or a direct JNI caller.
        if (has_init_image && !taesd.empty()) {
            if (file_size(taesd) < FULL_TAESD_MIN_BYTES) taesd.clear();
        }

        sd_ctx_params_t c;
        sd_ctx_params_init(&c);
        const bool qwen = !paths[1].empty();
        // An -inpainting checkpoint has no unconditional path. It needs both
        // the source image and the one-channel mask; with either missing it
        // loads and then stalls in the encoder. Fail fast and say why.
        if (!qwen && isInpaintingModel(paths[0]) && (rgb.empty() || gray.empty()))
            throw std::runtime_error("Inpainting checkpoints need a photo and a painted mask.");
        // A mask without a photo is meaningless for a normal img2img model;
        // drop it instead of hanging.
        if (!gray.empty() && rgb.empty()) gray.clear();
        if (qwen) {
            c.diffusion_model_path = paths[0].c_str();
            c.llm_path = paths[1].c_str();
            c.vae_path = paths[2].c_str();
            c.llm_vision_path = paths[3].c_str();
        } else {
            c.model_path = paths[0].c_str();
        }
        // REG-07-03: the pinned header (include/stable-diffusion.h@2988060)
        // documents params_backend="disk" as "reload parameters from the model
        // file on demand … can be slower because evicted weights must be read
        // again", and disk is never chosen implicitly. Combined with
        // disable_prefetch=true, eager_load=false, conditioning_cache_size=0 and
        // four threads, that made the first CPU unet pass stream the 1.88 GB
        // checkpoint instead of sampling it. Keep the supported baseline:
        // weights stay resident on the runtime backend, async prefetch and the
        // 4-entry conditioning cache are on, and mmap keeps the checkpoint
        // file-backed so 12 GB devices do not pay for a second copy.
        c.n_threads = std::clamp(sd_get_num_physical_cores(), 2, 8);
        c.enable_mmap = true;
        c.disable_prefetch = false;
        c.conditioning_cache_size = 4;
        c.params_backend = nullptr;
        // Validate the memory-backed baseline against *current* free RAM. The
        // checkpoint plus ~1.5 GB of sampler/VAE working set must fit without
        // swapping; otherwise fall back to upstream's disk params (slow, low
        // residency) instead of OOM-ing a phone. The profile is exposed so the
        // diagnostics and Studio caption never claim a resident run that was not.
        constexpr long long kImageWorkingSetBytes = 1536LL * 1024 * 1024;
        const long long available = available_ram_bytes();
        const long long model_total = model_bytes(paths, taesd);
        const bool memory_fit = available <= 0 || model_total + kImageWorkingSetBytes <= available;
        if (!memory_fit) c.params_backend = "disk";
        if (!taesd.empty()) c.taesd_path = taesd.c_str();
        // Match every Mali-capable device spelling, not only "Mali". A first
        // Vulkan attempt can terminate the process before the normal GPU->CPU
        // retry runs, so choose the stable CPU path up front.
        const bool prefer_cpu = mali_vulkan_unsafe();

        sd_img_gen_params_t g;
        sd_img_gen_params_init(&g);
        // Clamp: a 0-step request makes the sampler divide by zero and a 100-step
        // request on a phone just thermal-throttles.
        int want = steps < 1 ? 1 : (steps > 40 ? 40 : static_cast<int>(steps));
        g.prompt = text.c_str();
        g.negative_prompt = neg.c_str();
        g.width = w;
        g.height = h;
        g.seed = seed;
        g.strength = strength;
        std::vector<float> turbo_sigmas;
        if (turbo) {
            want = 4;
            g.sample_params.sample_steps = 4;
            g.sample_params.guidance.txt_cfg = 1.5f;
            if (file_name_contains(paths[0], "lcm")) {
                g.sample_params.sample_method = LCM_SAMPLE_METHOD;
            } else {
                g.sample_params.sample_method = EULER_SAMPLE_METHOD;
                turbo_sigmas = {1.f, .978453f, .95418f, .926626f, 0.f};
                g.sample_params.custom_sigmas = turbo_sigmas.data();
                g.sample_params.custom_sigmas_count = static_cast<int>(turbo_sigmas.size());
            }
        } else {
            g.sample_params.sample_steps = want;
            g.sample_params.guidance.txt_cfg = 7.0f;
        }
        // Tiled VAE decode: the full 512x512 decode was the `Decoding VAE...`
        // stall on 12 GB phones; tiling caps the decoder's working set.
        g.vae_tiling_params.enabled = true;
        sd_image_t input{(uint32_t) w, (uint32_t) h, 3, rgb.data()};
        if (!rgb.empty()) {
            if (qwen) {
                g.ref_images = &input;
                g.ref_images_count = 1;
            } else {
                g.init_image = input;
            }
        }
        if (!gray.empty()) g.mask_image = {(uint32_t) w, (uint32_t) h, 1, gray.data()};

        // stable-diffusion.cpp reduces img2img to floor(steps * strength)
        // sampler steps. Track that effective denominator explicitly so the
        // loader cannot relabel the whole edit as "Loading weights…".
        const float bounded_strength = std::max(0.f, std::min(1.f, strength));
        // Qwen image edits pass the photo as ref_images, not init_image, so the
        // sampler does not apply its img2img reduction for that path.
        const int effective_steps = (has_init_image && !qwen)
            ? std::max(1, static_cast<int>(static_cast<float>(want) * bounded_strength))
            : want;
        reset_progress(effective_steps);
        {
            std::lock_guard<std::mutex> guard(progress_lock);
            progress_state.profile = memory_fit ? "resident" : "disk-lowram";
        }
        cancelled.store(false);
        sd_set_log_callback(log_callback, nullptr);
        sd_set_progress_callback(progress, nullptr);

        // Pinned upstream exposes sd_set_backend_eval_callback(), but its
        // contract is a ggml graph-eval ask/evaluate hook, not an abort path:
        // returning false in ask mode lets the scheduler choose another graph.
        // It is therefore not used as a cancellation mechanism here.
        const int attempts = prefer_cpu ? 1 : 2;
        for (int attempt = 0; attempt < attempts && !cancelled.load(); ++attempt) {
            const std::string backend = (prefer_cpu || attempt) ? "CPU" : "GPU";
            begin_attempt(attempt, backend, effective_steps);
            c.backend = backend == "CPU" ? "CPU" : nullptr;
            // Upstream defaults flash attention off. Keep it off for the CPU
            // baseline (the path this device uses) and on for a real GPU try.
            c.diffusion_flash_attn = backend != "CPU";
            const std::string key = context_key(paths, taesd, w, h, backend);
            sd_ctx_t *ctx = nullptr;
            if (!take_cached_context(key, &ctx)) {
                // Model, TAESD or context settings changed: release the old
                // context before loading the replacement to avoid double RAM.
                clear_cached_context();
                ctx = new_sd_ctx(&c);
                if (!ctx) continue;
            }
            // Exactly one render owns `ctx` until it is re-cached on success.
            struct ContextOwner {
                sd_ctx_t *ctx;
                bool released = false;
                ~ContextOwner() { if (ctx && !released) free_sd_ctx(ctx); }
            } context_owner{ctx};

            if (cancelled.load()) break;
            set_active(ctx);
            if (cancelled.load()) {
                clear_active(ctx);
                break;
            }
            // Do not reset step/phase here: this loop can be the CPU fallback
            // after a GPU attempt, and begin_attempt() already published the
            // retry phase + attempt number coherently.
            {
                std::lock_guard<std::mutex> guard(progress_lock);
                progress_state.sampling_started = true;
            }
            sd_image_t *result = nullptr;
            int n = 0;
            const bool ok = generate_image(ctx, &g, &result, &n);
            clear_active(ctx);
            auto cleanup = [n](sd_image_t *p) { if (p) free_sd_images(p, n); };
            std::unique_ptr<sd_image_t, decltype(cleanup)> owned(result, cleanup);
            if (cancelled.load()) break;
            if (!ok || n != 1 || !result || !result->data) {
                // The next attempt loads a fresh context; this one is freed by
                // ContextOwner and never left in the cache.
                continue;
            }
            if (result->width != (uint32_t) w || result->height != (uint32_t) h || result->channel != 3)
                throw std::runtime_error("Unexpected output layout");
            auto out = env->NewByteArray(w * h * 3);
            if (!out) throw std::runtime_error("Could not allocate the generated image");
            env->SetByteArrayRegion(out, 0, w * h * 3, reinterpret_cast<jbyte *>(result->data));
            if (cancelled.load()) throw std::runtime_error("Cancelled");
            // Successful render: keep the loaded context warm for the next run.
            cache_context(key, ctx);
            context_owner.released = true;
            finish_progress(PHASE_DONE);
            return out;
        }
        finish_progress(PHASE_IDLE);
        std::string message;
        if (cancelled.load()) {
            message = "Cancelled";
        } else {
            message = error_text();
            if (message.empty())
                message = "Image generation failed. Check model slots or reduce resolution.";
        }
        throw std::runtime_error(message);
    } catch (const std::exception &e) {
        {
            std::lock_guard<std::mutex> guard(active_lock);
            active = nullptr;
        }
        clear_cached_context();
        finish_progress(PHASE_IDLE);
        std::string message = cancelled.load() ? "Cancelled" : e.what();
        if (!cancelled.load()) {
            const std::string logged = error_text();
            if (!logged.empty()) message = logged;
        }
        set_last_error(message);
        if (!env->ExceptionCheck())
            env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), message.c_str());
        return nullptr;
    }
}
