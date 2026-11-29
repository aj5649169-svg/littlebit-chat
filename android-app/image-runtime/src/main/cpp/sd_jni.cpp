#include <jni.h>
#include <stable-diffusion.h>
#include <algorithm>
#include <atomic>
#include <cctype>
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
// SD1.5 checkpoint) and for sampling (step / effective steps).
enum Phase { PHASE_IDLE = 0, PHASE_LOADING = 1, PHASE_SAMPLING = 2, PHASE_VAE = 3, PHASE_DONE = 4 };
std::atomic<int> phase{PHASE_IDLE};
// Highest phase reached by this render. A GPU -> CPU retry reloads weights and
// emits loading callbacks again; those must never rewind a run that already
// sampled or decoded.
std::atomic<int> phase_floor{PHASE_IDLE};
// Phase of the current attempt, separate from the monotonic display phase.
// A CPU retry starts at LOADING even when the failed GPU attempt reached VAE.
std::atomic<int> attempt_phase{PHASE_IDLE};
std::atomic<int> sampling_step{0};
std::atomic<int> tile_step{0};
std::atomic<int> tile_total{0};
std::atomic<int> step{0};
std::atomic<int> total{0};
std::atomic<int> requested{0};
std::atomic<bool> cancelled{false};
std::atomic<bool> rendering{false};
std::atomic<bool> sampling_started{false};

constexpr long long FULL_TAESD_MIN_BYTES = 7LL * 1024LL * 1024LL;

// A sampler denominator is small and differs from the request by at most one
// step (img2img rounds floor(steps * strength) itself). A tensor-loader or VAE
// tile denominator is not a sampler step.
bool samplerDenominator(int all, int rq) {
    if (rq <= 0 || all <= 0 || all > 64) return false;
    const int diff = all > rq ? all - rq : rq - all;
    return diff <= 1;
}

void advancePhase(int next) {
    int floor = phase_floor.load();
    while (next > floor && !phase_floor.compare_exchange_weak(floor, next)) {}
    phase.store(next < floor ? floor : next);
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

std::string label() {
    const int ph = phase.load();
    const int st = step.load();
    const int tt = total.load();
    const int rq = requested.load();
    switch (ph) {
        case PHASE_LOADING:
            return tt > 0 ? "Loading weights… " + std::to_string(percent(st, tt)) + "%" : "Loading weights…";
        case PHASE_SAMPLING: {
            const int denom = rq > 0 ? rq : tt;
            if (rq > 0 && !samplerDenominator(tt, rq)) return "Loading weights…";
            if (denom <= 0) return "Sampling…";
            const int shown = st < 1 ? 1 : (st > denom ? denom : st);
            return "Step " + std::to_string(shown) + " / " + std::to_string(denom);
        }
        case PHASE_VAE:
            // Only decode callbacks from the current attempt are tiles. A
            // retry's sampler callbacks keep the phase floor at VAE but must
            // not be labeled as tile progress.
            if (attempt_phase.load() == PHASE_VAE && tt > 0 && tt <= 256 && !(st == tt && tt == rq)) {
                const int shown = st < 0 ? 0 : (st > tt ? tt : st);
                return "Decoding VAE… " + std::to_string(shown) + "/" + std::to_string(tt);
            }
            return "Decoding VAE…";
        case PHASE_DONE:
            return "Done";
        default:
            return "Ready";
    }
}

void progress(int n, int all, float, void *) {
    const int current_attempt = attempt_phase.load();
    // IMG-00: re-arm the native cancel request on every step/tile hook. The
    // cancel flag inside stable-diffusion.cpp is consumed by the step that
    // observes it, so a cancel issued while a step was running could be missed
    // until the render finished. Only re-arm once this attempt has reached
    // sampling: a loader callback can fire before set_active(), and `active`
    // may still name the previous context until then.
    if (cancelled.load() && current_attempt >= PHASE_SAMPLING) {
        std::lock_guard<std::mutex> guard(active_lock);
        if (active) sd_cancel_generation(active, SD_CANCEL_ALL);
    }
    const int rq = requested.load();
    if (current_attempt == PHASE_VAE) {
        // VAE tiling has its own denominator. Keep the decode phase and expose
        // its tile count, but never treat the loader's 686-tensor denominator
        // as tile progress.
        if (all > 0 && all <= 256 && !(n == all && all == rq)) {
            tile_step.store(n);
            tile_total.store(all);
            step.store(tile_step.load());
            total.store(all);
        }
        phase.store(PHASE_VAE);
        return;
    }
    if (sampling_started.load() && samplerDenominator(all, rq)) {
        // Keep the highest sampling step across a GPU -> CPU retry. A retry
        // starts at step 1, but the UI must not rewind to it.
        int prior = sampling_step.load();
        while (n > prior && !sampling_step.compare_exchange_weak(prior, n)) {}
        step.store(std::max(sampling_step.load(), n));
        total.store(all);
        const bool decode = n >= all;
        attempt_phase.store(decode ? PHASE_VAE : PHASE_SAMPLING);
        advancePhase(decode ? PHASE_VAE : PHASE_SAMPLING);
        return;
    }
    // A lazy tensor load can run during the first diffusion pass. Once this
    // attempt reached sampling, a lazy load must not rewind its label.
    if (current_attempt >= PHASE_SAMPLING) return;
    step.store(n);
    total.store(all);
    attempt_phase.store(PHASE_LOADING);
    advancePhase(PHASE_LOADING);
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

long long file_size(const std::string &path) {
    struct stat info {};
    if (path.empty() || stat(path.c_str(), &info) != 0) return -1;
    return static_cast<long long>(info.st_size);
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
        key += std::to_string(file_size(path));
    }
    key.push_back('\x1f');
    key += taesd;
    key.push_back(':');
    key += std::to_string(file_size(taesd));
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

bool take_cached_context(const std::string &key, sd_ctx_t **context) {
    std::lock_guard<std::mutex> guard(cache_lock);
    if (!cached || cached_key != key) return false;
    *context = cached;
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
}

extern "C" JNIEXPORT void JNICALL Java_com_littlebit_chat_studio_SdNative_prepare(JNIEnv *, jobject) {
    cancelled.store(false);
    sampling_started.store(false);
    step.store(0);
    total.store(0);
    requested.store(0);
    phase.store(PHASE_LOADING);
    phase_floor.store(PHASE_LOADING);
    attempt_phase.store(PHASE_LOADING);
    sampling_step.store(0);
    tile_step.store(0);
    tile_total.store(0);
    set_last_error("");
}

extern "C" JNIEXPORT void JNICALL Java_com_littlebit_chat_studio_SdNative_cancel(JNIEnv *, jobject) {
    cancelled.store(true);
    // The lock is held only around the pointer check + cancellation flag write
    // inside stable-diffusion.cpp. It never waits for a sampling step.
    cancel_active();
}

extern "C" JNIEXPORT jstring JNICALL Java_com_littlebit_chat_studio_SdNative_lastError(JNIEnv *env, jobject) {
    return env->NewStringUTF(error_text().c_str());
}

extern "C" JNIEXPORT void JNICALL Java_com_littlebit_chat_studio_SdNative_unload(JNIEnv *, jobject) {
    cancelled.store(true);
    bool running = false;
    {
        std::lock_guard<std::mutex> guard(active_lock);
        running = rendering.load() || active != nullptr;
        if (active) sd_cancel_generation(active, SD_CANCEL_ALL);
    }
    // If a render is active it observes the cancel flag and releases the cache
    // on its own path. Otherwise this is immediate and cannot strand the UI.
    if (!running) clear_cached_context();
}

extern "C" JNIEXPORT jstring JNICALL Java_com_littlebit_chat_studio_SdNative_status(JNIEnv *env, jobject) {
    return env->NewStringUTF(label().c_str());
}

// phase, step, total, requested — read as one snapshot by the UI.
extern "C" JNIEXPORT jintArray JNICALL Java_com_littlebit_chat_studio_SdNative_progress(JNIEnv *env, jobject) {
    const jint values[4] = {phase.load(), step.load(), total.load(), requested.load()};
    jintArray out = env->NewIntArray(4);
    if (out) env->SetIntArrayRegion(out, 0, 4, values);
    return out;
}

extern "C" JNIEXPORT jbyteArray JNICALL Java_com_littlebit_chat_studio_SdNative_render(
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
        if (w < 64 || h < 64 || w > 1024 || h > 1024 || w%64 || h%64 || env->GetArrayLength(files)!=4)
            throw std::runtime_error("Invalid image request");
        std::vector<std::string> paths;
        for(int i=0;i<4;i++) {
            auto s = static_cast<jstring>(env->GetObjectArrayElement(files,i));
            paths.push_back(str(env,s)); env->DeleteLocalRef(s);
        }
        const auto text=str(env,prompt), neg=str(env,negative);
        auto taesd=taesdPath?str(env,taesdPath):std::string();
        auto rgb=bytes(env,photo,w*h*3), gray=bytes(env,mask,w*h);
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
            const long long staged_size = file_size(taesd);
            if (staged_size < FULL_TAESD_MIN_BYTES) taesd.clear();
        }

        sd_ctx_params_t c; sd_ctx_params_init(&c);
        const bool qwen=!paths[1].empty();
        // An -inpainting checkpoint has no unconditional path. It needs both
        // the source image and the one-channel mask; with either missing it
        // loads and then stalls in the encoder. Fail fast and say why.
        if(!qwen && isInpaintingModel(paths[0]) && (rgb.empty() || gray.empty()))
            throw std::runtime_error("Inpainting checkpoints need a photo and a painted mask.");
        // A mask without a photo is meaningless for a normal img2img model;
        // drop it instead of hanging.
        if(!gray.empty() && rgb.empty()) gray.clear();
        if(qwen) {
            c.diffusion_model_path=paths[0].c_str(); c.llm_path=paths[1].c_str();
            c.vae_path=paths[2].c_str(); c.llm_vision_path=paths[3].c_str();
        } else c.model_path=paths[0].c_str();
        // Pinned include/stable-diffusion.h@2988060: enable_mmap keeps weights
        // file-backed, diffusion_flash_attn is the low-RAM attention path, and
        // taesd_path swaps in the 1-3 s decoder when a staged file is supplied.
        c.n_threads=4; c.enable_mmap=true; c.diffusion_flash_attn=true;
        if(!taesd.empty()) c.taesd_path=taesd.c_str();
        c.eager_load=false; c.disable_prefetch=true; c.conditioning_cache_size=0;
        c.params_backend="disk";
        std::vector<char> devs(sd_list_devices(nullptr,0)+1);
        sd_list_devices(devs.data(),devs.size());
        std::string devices(devs.data());
        std::transform(devices.begin(), devices.end(), devices.begin(),
                       [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
        // Match every Mali-capable device spelling, not only "Mali". A
        // first Vulkan attempt can terminate the process before the normal
        // GPU->CPU retry runs, so choose the stable CPU path up front.
        bool preferCpu=devices.find("mali")!=std::string::npos || devices.find("immortalis")!=std::string::npos;

        sd_img_gen_params_t g; sd_img_gen_params_init(&g);
        // Clamp: a 0-step request makes the sampler divide by zero and a 100-step
        // request on a phone just thermal-throttles.
        int want = steps < 1 ? 1 : (steps > 40 ? 40 : static_cast<int>(steps));
        g.prompt=text.c_str(); g.negative_prompt=neg.c_str(); g.width=w; g.height=h;
        g.seed=seed; g.strength=strength;
        std::vector<float> turbo_sigmas;
        if(turbo) {
            want = 4;
            g.sample_params.sample_steps=4;
            g.sample_params.guidance.txt_cfg=1.5f;
            if (file_name_contains(paths[0], "lcm")) {
                g.sample_params.sample_method=LCM_SAMPLE_METHOD;
            } else {
                g.sample_params.sample_method=EULER_SAMPLE_METHOD;
                turbo_sigmas={1.f,.978453f,.95418f,.926626f,0.f};
                g.sample_params.custom_sigmas=turbo_sigmas.data();
                g.sample_params.custom_sigmas_count=static_cast<int>(turbo_sigmas.size());
            }
        } else {
            g.sample_params.sample_steps=want;
            g.sample_params.guidance.txt_cfg=7.0f;
        }
        // Tiled VAE decode: the full 512x512 decode was the `Decoding VAE...`
        // stall on 12 GB phones; tiling caps the decoder's working set.
        g.vae_tiling_params.enabled=true;
        sd_image_t input{(uint32_t)w,(uint32_t)h,3,rgb.data()};
        if(!rgb.empty()) {
            if(qwen) { g.ref_images=&input; g.ref_images_count=1; }
            else g.init_image=input;
        }
        if(!gray.empty()) g.mask_image={(uint32_t)w,(uint32_t)h,1,gray.data()};

        // stable-diffusion.cpp reduces img2img to floor(steps * strength)
        // sampler steps. Track that effective denominator explicitly so the
        // loader cannot relabel the whole edit as "Loading weights…".
        const float bounded_strength = std::max(0.f, std::min(1.f, strength));
        // Qwen image edits pass the photo as ref_images, not init_image, so the
        // sampler does not apply its img2img reduction for that path.
        const int effective_steps = (has_init_image && !qwen)
            ? std::max(1, static_cast<int>(static_cast<float>(want) * bounded_strength))
            : want;
        requested.store(effective_steps);
        step.store(0); total.store(effective_steps);
        phase.store(PHASE_LOADING);
        phase_floor.store(PHASE_LOADING);
        attempt_phase.store(PHASE_LOADING);
        sampling_step.store(0);
        tile_step.store(0);
        tile_total.store(0);
        sampling_started.store(false);
        sd_set_log_callback(log_callback, nullptr);
        sd_set_progress_callback(progress, nullptr);

        const int attempts = preferCpu ? 1 : 2;
        for(int attempt=0; attempt<attempts && !cancelled.load(); ++attempt) {
            // Each attempt classifies loader/sampler callbacks independently,
            // while phase_floor keeps the displayed phase monotonic.
            attempt_phase.store(PHASE_LOADING);
            sampling_started.store(false);
            const std::string backend = (preferCpu || attempt) ? "CPU" : "GPU";
            if(backend == "CPU") c.backend="CPU";
            const std::string key = context_key(paths, taesd, w, h, backend);
            sd_ctx_t *ctx = nullptr;
            if (!take_cached_context(key, &ctx)) {
                // Model, TAESD or context settings changed: release the old
                // context before loading the replacement to avoid double RAM.
                clear_cached_context();
                // phase_floor keeps a fallback load from rewinding progress.
                ctx = new_sd_ctx(&c);
                if (!ctx) continue;
                cache_context(key, ctx);
            }

            if(cancelled.load()) {
                clear_cached_context();
                break;
            }
            set_active(ctx);
            if(cancelled.load()) {
                clear_active(ctx);
                clear_cached_context();
                break;
            }
            // Do not reset step/phase here: this loop can be the CPU fallback
            // after a GPU attempt, and a rewind to "Step 1 / N" is the bug we
            // are fixing. phase_floor already prevents loader callbacks from
            // moving the label backwards.
            sampling_started.store(true);
            sd_image_t *result=nullptr;
            int n=0;
            const bool ok=generate_image(ctx,&g,&result,&n);
            clear_active(ctx);
            auto cleanup=[n](sd_image_t *p){ if(p) free_sd_images(p,n); };
            std::unique_ptr<sd_image_t,decltype(cleanup)> owned(result,cleanup);
            if(cancelled.load()) {
                clear_cached_context();
                break;
            }
            if(!ok || n!=1 || !result || !result->data) {
                clear_cached_context();
                continue;
            }
            if(result->width!=(uint32_t)w || result->height!=(uint32_t)h || result->channel!=3)
                throw std::runtime_error("Unexpected output layout");
            auto out=env->NewByteArray(w*h*3);
            if(!out) throw std::runtime_error("Could not allocate the generated image");
            env->SetByteArrayRegion(out,0,w*h*3,reinterpret_cast<jbyte*>(result->data));
            if(cancelled.load()) {
                clear_cached_context();
                throw std::runtime_error("Cancelled");
            }
            advancePhase(PHASE_DONE);
            return out;
        }
        phase.store(PHASE_IDLE);
        phase_floor.store(PHASE_IDLE);
        std::string message;
        if (cancelled.load()) {
            message = "Cancelled";
        } else {
            message = error_text();
            if (message.empty())
                message = "Image generation failed. Check model slots or reduce resolution.";
        }
        throw std::runtime_error(message);
    } catch(const std::exception &e) {
        {
            std::lock_guard<std::mutex> guard(active_lock);
            active = nullptr;
        }
        clear_cached_context();
        phase.store(PHASE_IDLE);
        phase_floor.store(PHASE_IDLE);
        std::string message = cancelled.load() ? "Cancelled" : e.what();
        if (!cancelled.load()) {
            const std::string logged = error_text();
            if(!logged.empty()) message = logged;
        }
        set_last_error(message);
        if(!env->ExceptionCheck()) env->ThrowNew(env->FindClass("java/lang/IllegalStateException"),message.c_str());
        return nullptr;
    }
}
