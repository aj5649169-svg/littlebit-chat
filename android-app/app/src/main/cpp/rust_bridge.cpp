// JNI bridge to the optional Rust policy core (Testing 4.0).
//
// The Kotlin side (com.littlebit.chat.engine.RustCore) always finds these
// symbols: this file is compiled into libllama_jni.so whether or not the Rust
// static library was built. When it is absent, every entry point reports
// "unavailable" (null/zero) and Kotlin uses its own policy implementation, so a
// build without a Rust toolchain keeps every existing behaviour.
//
// The ABI mirrored here is rust/littlebit-core/include/littlebit_core.h.

#include <jni.h>

#include <cstdint>

#ifdef LITTLEBIT_RUST_CORE
#include "littlebit_core.h"
#define LB_HAS_CORE 1
#else
#define LB_HAS_CORE 0
#endif

namespace {

jintArray to_int_array(JNIEnv * env, const jint * values, jsize count) {
    jintArray array = env->NewIntArray(count);
    if (array == nullptr) return nullptr;
    env->SetIntArrayRegion(array, 0, count, values);
    return array;
}

jlongArray to_long_array(JNIEnv * env, const jlong * values, jsize count) {
    jlongArray array = env->NewLongArray(count);
    if (array == nullptr) return nullptr;
    env->SetLongArrayRegion(array, 0, count, values);
    return array;
}

}  // namespace

extern "C" JNIEXPORT jint JNICALL
Java_com_littlebit_chat_engine_RustCore_nativeAbiVersion(JNIEnv *, jobject) {
#if LB_HAS_CORE
    return static_cast<jint>(lb_core_version());
#else
    return 0;
#endif
}

// Returns {threads, prefillThreads, batch, microBatch, gpuLayers, notes, flags}
// or null when the core is unavailable or the call failed.
extern "C" JNIEXPORT jintArray JNICALL
Java_com_littlebit_chat_engine_RustCore_nativePlan(
    JNIEnv * env, jobject,
    jint bigCores, jint littleCores, jlong totalRamMib, jlong availableRamMib,
    jboolean vulkan, jint thermal,
    jint requestedThreads, jint requestedBatch, jint requestedGpuLayers,
    jboolean flashAttention, jboolean kvQ8, jlong modelMib) {
#if LB_HAS_CORE
    LbPlan plan{};
    const int32_t rc = lb_plan(
        static_cast<uint32_t>(bigCores), static_cast<uint32_t>(littleCores),
        static_cast<uint64_t>(totalRamMib), static_cast<uint64_t>(availableRamMib),
        vulkan == JNI_TRUE ? 1u : 0u, static_cast<uint32_t>(thermal),
        static_cast<uint32_t>(requestedThreads), static_cast<uint32_t>(requestedBatch),
        static_cast<int32_t>(requestedGpuLayers),
        flashAttention == JNI_TRUE ? 1u : 0u, kvQ8 == JNI_TRUE ? 1u : 0u,
        static_cast<uint64_t>(modelMib), &plan);
    if (rc != 0) return nullptr;
    const jint values[7] = {
        static_cast<jint>(plan.threads),
        static_cast<jint>(plan.prefill_threads),
        static_cast<jint>(plan.batch),
        static_cast<jint>(plan.micro_batch),
        static_cast<jint>(plan.gpu_layers),
        static_cast<jint>(plan.notes),
        static_cast<jint>(plan.flags),
    };
    return to_int_array(env, values, 7);
#else
    (void)env; (void)bigCores; (void)littleCores; (void)totalRamMib; (void)availableRamMib;
    (void)vulkan; (void)thermal; (void)requestedThreads; (void)requestedBatch;
    (void)requestedGpuLayers; (void)flashAttention; (void)kvQ8; (void)modelMib;
    return nullptr;
#endif
}

// Returns {weights, kv, scratch, total} bytes or null.
extern "C" JNIEXPORT jlongArray JNICALL
Java_com_littlebit_chat_engine_RustCore_nativeMemoryEstimate(
    JNIEnv * env, jobject,
    jlong modelBytes, jint layers, jint kvHeads, jint headDim, jint context,
    jboolean q8, jboolean vulkan) {
#if LB_HAS_CORE
    LbBudget budget{};
    const int32_t rc = lb_memory_estimate(
        static_cast<uint64_t>(modelBytes), static_cast<uint32_t>(layers),
        static_cast<uint32_t>(kvHeads), static_cast<uint32_t>(headDim),
        static_cast<uint32_t>(context), q8 == JNI_TRUE ? 1u : 0u,
        vulkan == JNI_TRUE ? 1u : 0u, &budget);
    if (rc != 0) return nullptr;
    const jlong values[4] = {
        static_cast<jlong>(budget.weights_bytes),
        static_cast<jlong>(budget.kv_bytes),
        static_cast<jlong>(budget.scratch_bytes),
        static_cast<jlong>(budget.total_bytes),
    };
    return to_long_array(env, values, 4);
#else
    (void)env; (void)modelBytes; (void)layers; (void)kvHeads; (void)headDim;
    (void)context; (void)q8; (void)vulkan;
    return nullptr;
#endif
}

// Returns 0 for a structurally valid GGUF v2/v3 header window, a negative error
// code otherwise. A byte array is always readable from JNI, so no length needs
// to be passed separately.
extern "C" JNIEXPORT jint JNICALL
Java_com_littlebit_chat_engine_RustCore_nativeGgufStatus(
    JNIEnv * env, jobject, jbyteArray bytes) {
    if (bytes == nullptr) return -1;
    const jsize length = env->GetArrayLength(bytes);
    if (length <= 0) return -2;
#if LB_HAS_CORE
    jboolean copied = JNI_FALSE;
    jbyte * raw = env->GetByteArrayElements(bytes, &copied);
    if (raw == nullptr) return -1;
    LbGguf info{};
    const int32_t rc = lb_gguf_validate(
        reinterpret_cast<const uint8_t *>(raw), static_cast<size_t>(length), &info);
    env->ReleaseByteArrayElements(bytes, raw, JNI_ABORT);
    return static_cast<jint>(rc);
#else
    (void)env;
    // Without the core, report "valid" so a caller never rejects a model on the
    // strength of a check that did not run.
    return 0;
#endif
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_littlebit_chat_engine_RustCore_nativeKvBytes(
    JNIEnv *, jobject, jint layers, jint kvHeads, jint headDim, jint context, jboolean q8) {
#if LB_HAS_CORE
    return static_cast<jlong>(lb_kv_bytes(
        static_cast<uint32_t>(layers), static_cast<uint32_t>(kvHeads),
        static_cast<uint32_t>(headDim), static_cast<uint32_t>(context),
        q8 == JNI_TRUE ? 1u : 0u));
#else
    (void)layers; (void)kvHeads; (void)headDim; (void)context; (void)q8;
    return 0;
#endif
}

// Returns {prompt, notes, history, output, overflow, used} or null.
extern "C" JNIEXPORT jintArray JNICALL
Java_com_littlebit_chat_engine_RustCore_nativeWindowPlan(
    JNIEnv * env, jobject,
    jint window, jint prompt, jint notes, jint reserve, jint history) {
#if LB_HAS_CORE
    LbWindow plan{};
    const int32_t rc = lb_window_plan(
        static_cast<uint32_t>(window), static_cast<uint32_t>(prompt),
        static_cast<uint32_t>(notes), static_cast<uint32_t>(reserve),
        static_cast<uint32_t>(history), &plan);
    if (rc != 0) return nullptr;
    const jint values[6] = {
        static_cast<jint>(plan.prompt),
        static_cast<jint>(plan.notes),
        static_cast<jint>(plan.history),
        static_cast<jint>(plan.output),
        static_cast<jint>(plan.overflow),
        static_cast<jint>(plan.used),
    };
    return to_int_array(env, values, 6);
#else
    (void)env; (void)window; (void)prompt; (void)notes; (void)reserve; (void)history;
    return nullptr;
#endif
}
