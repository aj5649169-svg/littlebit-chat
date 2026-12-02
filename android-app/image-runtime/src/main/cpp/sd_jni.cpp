//
// sd_jni.cpp
//
// JNI bridge for the in-process Alibaba MNN image engine. The public Kotlin
// surface (`com.littlebit.chat.studio.SdNative`) is unchanged, so Image Studio
// lifecycle, progress and cancellation behaviour stay the same while the
// native implementation moves from stable-diffusion.cpp to MNN 3.6.2.
//
#include <jni.h>
#include <android/log.h>

#include "mnn_engine.h"

#include <algorithm>
#include <atomic>
#include <cctype>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>
#include <sys/stat.h>
#include <unistd.h>
#include <vector>

namespace {

std::mutex render_lock;
std::mutex progress_lock;
std::mutex error_lock;
std::string last_error;
std::atomic<bool> cancelled{false};
std::atomic<bool> rendering{false};
enum BackendChoice { BACKEND_AUTO = 0, BACKEND_CPU = 1, BACKEND_GPU = 2 };
std::atomic<int> requested_backend{BACKEND_AUTO};

enum Phase { PHASE_IDLE = 0, PHASE_LOADING = 1, PHASE_SAMPLING = 2, PHASE_VAE = 3, PHASE_DONE = 4 };

struct ProgressState {
    int phase = PHASE_IDLE;
    int attempt_phase = PHASE_IDLE;
    int step = 0;
    int total = 0;
    int requested = 0;
    int attempt = 0;
    bool sampling_started = false;
    bool weights_done = false;
    std::string backend = "CPU";
    std::string profile = "staged";
};

ProgressState progress_state;

void set_last_error(const std::string& message) {
    std::lock_guard<std::mutex> guard(error_lock);
    last_error = message;
}

std::string error_text() {
    std::lock_guard<std::mutex> guard(error_lock);
    return last_error;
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

void begin_attempt(int attempt, const std::string& backend, int effective_steps) {
    std::lock_guard<std::mutex> guard(progress_lock);
    ProgressState& state = progress_state;
    state.attempt = attempt;
    state.attempt_phase = PHASE_LOADING;
    state.phase = PHASE_LOADING;
    state.step = 0;
    state.total = effective_steps;
    state.requested = effective_steps;
    state.sampling_started = false;
    state.weights_done = false;
    state.backend = backend;
}

void finish_progress(int phase) {
    std::lock_guard<std::mutex> guard(progress_lock);
    progress_state.phase = phase;
    progress_state.attempt_phase = phase;
}

int percent(int done, int all) {
    if (all <= 0) return 0;
    return std::clamp(static_cast<int>(static_cast<long long>(done) * 100 / all), 0, 100);
}

std::string retry_prefix(int attempt) {
    return attempt > 0 ? "Retrying on CPU — " : "";
}

std::string label() {
    const ProgressState state = snapshot_progress();
    switch (state.phase) {
        case PHASE_LOADING:
            if (state.weights_done) return "Encoding prompt…";
            return retry_prefix(state.attempt) + "Loading MNN weights…";
        case PHASE_SAMPLING: {
            const int denom = state.requested > 0 ? state.requested : state.total;
            if (denom <= 0) return retry_prefix(state.attempt) + "Sampling…";
            const int shown = std::clamp(state.step, 1, denom);
            return retry_prefix(state.attempt) + "Step " + std::to_string(shown) + " / " +
                   std::to_string(denom);
        }
        case PHASE_VAE:
            return "Decoding VAE…";
        case PHASE_DONE:
            return "Done";
        default:
            return "Ready";
    }
}

void progress_callback(int phase, int step, int total) {
    std::lock_guard<std::mutex> guard(progress_lock);
    ProgressState& state = progress_state;
    state.phase = phase;
    state.attempt_phase = phase;
    state.step = step;
    state.total = total;
    if (phase == PHASE_SAMPLING) {
        state.sampling_started = true;
        state.weights_done = true;
        if (state.requested <= 0) state.requested = total;
    } else if (phase == PHASE_LOADING) {
        state.weights_done = total > 0 && step >= total;
    }
}

std::string str(JNIEnv* env, jstring value) {
    if (!value) return {};
    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (!chars) throw std::runtime_error("Could not read the image request.");
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}

std::vector<uint8_t> bytes(JNIEnv* env, jbyteArray array, size_t count) {
    if (!array) return {};
    if (static_cast<size_t>(env->GetArrayLength(array)) != count) {
        throw std::runtime_error("Unexpected image dimensions.");
    }
    std::vector<uint8_t> result(count);
    env->GetByteArrayRegion(array, 0, static_cast<jsize>(count), reinterpret_cast<jbyte*>(result.data()));
    return result;
}

bool file_exists(const std::string& path) {
    struct stat info {};
    return !path.empty() && stat(path.c_str(), &info) == 0 && S_ISREG(info.st_mode);
}

bool directory_exists(const std::string& path) {
    struct stat info {};
    return !path.empty() && stat(path.c_str(), &info) == 0 && S_ISDIR(info.st_mode);
}

bool opencl_present() {
    return file_exists("/vendor/lib64/libOpenCL.so") ||
           file_exists("/system/lib64/libOpenCL.so") ||
           file_exists("/vendor/lib/libOpenCL.so") ||
           file_exists("/system/lib/libOpenCL.so");
}

std::string backend_plan() {
    const int choice = requested_backend.load();
    if (choice == BACKEND_CPU) return "CPU (selected)";
    if (choice == BACKEND_GPU) return "OpenCL GPU (selected)";
    return opencl_present() ? "Auto (OpenCL GPU, then CPU)" : "CPU (no OpenCL driver)";
}

int thread_count() {
    const long cores = sysconf(_SC_NPROCESSORS_ONLN);
    return std::clamp(static_cast<int>(cores), 2, 8);
}

std::string bundle_error(const std::string& dir) {
    std::string message;
    if (!directory_exists(dir)) return "The staged MNN bundle folder is missing.";
    if (!littlebit::MnnEngine::validateBundle(dir, &message)) return message;
    return {};
}

}  // namespace

extern "C" JNIEXPORT void JNICALL Java_com_littlebit_chat_studio_SdNative_nativePrepare(JNIEnv*, jobject) {
    cancelled.store(false);
    set_last_error("");
    reset_progress(0);
}

extern "C" JNIEXPORT void JNICALL Java_com_littlebit_chat_studio_SdNative_nativeCancel(JNIEnv*, jobject) {
    cancelled.store(true);
}

extern "C" JNIEXPORT jstring JNICALL Java_com_littlebit_chat_studio_SdNative_nativeLastError(JNIEnv* env, jobject) {
    return env->NewStringUTF(error_text().c_str());
}

extern "C" JNIEXPORT void JNICALL Java_com_littlebit_chat_studio_SdNative_nativeUnload(JNIEnv*, jobject) {
    cancelled.store(true);
    if (!rendering.load()) {
        finish_progress(PHASE_IDLE);
    }
}

extern "C" JNIEXPORT jboolean JNICALL Java_com_littlebit_chat_studio_SdNative_nativeRendering(JNIEnv*, jobject) {
    return rendering.load() ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jstring JNICALL Java_com_littlebit_chat_studio_SdNative_nativeBackend(JNIEnv* env, jobject) {
    return env->NewStringUTF(snapshot_progress().backend.c_str());
}

extern "C" JNIEXPORT jstring JNICALL Java_com_littlebit_chat_studio_SdNative_nativeBackendPlan(JNIEnv* env, jobject) {
    return env->NewStringUTF(backend_plan().c_str());
}

extern "C" JNIEXPORT jstring JNICALL Java_com_littlebit_chat_studio_SdNative_nativeProfile(JNIEnv* env, jobject) {
    return env->NewStringUTF(snapshot_progress().profile.c_str());
}

extern "C" JNIEXPORT jstring JNICALL Java_com_littlebit_chat_studio_SdNative_nativeStatus(JNIEnv* env, jobject) {
    return env->NewStringUTF(label().c_str());
}

extern "C" JNIEXPORT void JNICALL Java_com_littlebit_chat_studio_SdNative_nativeSetBackend(
    JNIEnv* env, jobject, jstring value) {
    std::string choice = str(env, value);
    std::transform(choice.begin(), choice.end(), choice.begin(),
                   [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
    if (choice == "cpu") requested_backend.store(BACKEND_CPU);
    else if (choice == "gpu") requested_backend.store(BACKEND_GPU);
    else requested_backend.store(BACKEND_AUTO);
}

extern "C" JNIEXPORT jintArray JNICALL Java_com_littlebit_chat_studio_SdNative_nativeProgress(JNIEnv* env, jobject) {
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
    JNIEnv* env, jobject, jobjectArray files, jstring prompt, jstring negative, jint width, jint height,
    jint steps, jfloat strength, jlong seed, jboolean turbo, jbyteArray photo, jbyteArray mask) {
    std::lock_guard<std::mutex> render_guard(render_lock);
    rendering.store(true);
    struct RenderReset {
        ~RenderReset() { rendering.store(false); }
    } render_reset;
    set_last_error("");
    try {
        if (width < 64 || height < 64 || width > 1024 || height > 1024 ||
            width % 64 != 0 || height % 64 != 0 || !files || env->GetArrayLength(files) < 1) {
            throw std::runtime_error("Invalid image request.");
        }
        auto folder = static_cast<jstring>(env->GetObjectArrayElement(files, 0));
        const std::string directory = str(env, folder);
        env->DeleteLocalRef(folder);
        if (directory.empty()) throw std::runtime_error("Stage an MNN image bundle first.");
        const std::string problem = bundle_error(directory);
        if (!problem.empty()) throw std::runtime_error(problem);

        littlebit::ImageRequest request;
        request.prompt = str(env, prompt);
        request.negative = str(env, negative);
        request.width = width;
        request.height = height;
        request.steps = steps;
        request.strength = std::clamp(static_cast<float>(strength), 0.f, 1.f);
        request.seed = seed;
        request.turbo = turbo == JNI_TRUE;
        request.photo = bytes(env, photo, static_cast<size_t>(width) * height * 3);
        request.mask = bytes(env, mask, static_cast<size_t>(width) * height);

        const int choice = requested_backend.load();
        const bool wantsGpu = choice != BACKEND_CPU && opencl_present();
        const int attempts = wantsGpu ? 2 : 1;
        const int effective = request.photo.empty()
            ? std::clamp(steps, 1, 40)
            : std::clamp(static_cast<int>(std::floor(std::clamp(static_cast<float>(strength), 0.f, 1.f) *
                                                     std::clamp(steps, 1, 40))), 1, 40);
        reset_progress(effective);
        {
            std::lock_guard<std::mutex> guard(progress_lock);
            progress_state.profile = "staged";
        }
        std::string finalError;
        std::string attemptErrors;
        for (int attempt = 0; attempt < attempts && !cancelled.load(); ++attempt) {
            const bool useGpu = wantsGpu && attempt == 0;
            request.useGpu = useGpu;
            const std::string backend = useGpu ? "OpenCL GPU" : "CPU";
            begin_attempt(attempt, backend, effective);
            std::vector<uint8_t> output;
            std::string engineError;
            std::string resolvedBackend = backend;
            const bool ok = littlebit::MnnEngine::generate(
                directory,
                request,
                thread_count(),
                &output,
                [](int phase, int step, int total) { progress_callback(phase, step, total); },
                []() { return cancelled.load(); },
                &resolvedBackend,
                &engineError);
            if (cancelled.load()) {
                finalError = "Cancelled";
                break;
            }
            if (!ok) {
                finalError = engineError.empty() ? "MNN image generation failed." : engineError;
                attemptErrors += "attempt=" + std::to_string(attempt) + " backend=" + backend + ": " + finalError + "\n";
                __android_log_print(ANDROID_LOG_ERROR, "LittleBitMNN", "attempt=%d backend=%s failed: %s", attempt, backend.c_str(), finalError.c_str());
                continue;
            }
            if (output.size() != static_cast<size_t>(width) * height * 3) {
                finalError = "MNN returned an unexpected image size.";
                continue;
            }
            {
                std::lock_guard<std::mutex> guard(progress_lock);
                progress_state.backend = resolvedBackend;
            }
            jbyteArray result = env->NewByteArray(static_cast<jsize>(output.size()));
            if (!result) throw std::runtime_error("Could not allocate the generated image.");
            env->SetByteArrayRegion(result, 0, static_cast<jsize>(output.size()),
                                    reinterpret_cast<const jbyte*>(output.data()));
            finish_progress(PHASE_DONE);
            return result;
        }
        finish_progress(PHASE_IDLE);
        if (cancelled.load()) finalError = "Cancelled";
        else if (!attemptErrors.empty()) finalError = attemptErrors;
        if (finalError.empty()) finalError = "Image generation failed. Check the MNN bundle or reduce resolution.";
        set_last_error(finalError);
        throw std::runtime_error(finalError);
    } catch (const std::exception& exception) {
        finish_progress(PHASE_IDLE);
        std::string message = cancelled.load() ? "Cancelled" : exception.what();
        set_last_error(message);
        if (!env->ExceptionCheck()) {
            env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), message.c_str());
        }
        return nullptr;
    }
}
