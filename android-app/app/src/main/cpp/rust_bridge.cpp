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
#include <vector>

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

// Streaming splitter handle, or 0 when the core is absent.
extern "C" JNIEXPORT jlong JNICALL
Java_com_littlebit_chat_engine_RustCore_nativeStreamNew(JNIEnv *, jobject) {
#if LB_HAS_CORE
    return reinterpret_cast<jlong>(lb_stream_new());
#else
    return 0;
#endif
}

extern "C" JNIEXPORT void JNICALL
Java_com_littlebit_chat_engine_RustCore_nativeStreamFree(JNIEnv *, jobject, jlong handle) {
#if LB_HAS_CORE
    if (handle != 0) lb_stream_free(reinterpret_cast<LbStream *>(handle));
#else
    (void)handle;
#endif
}

// Feeds one delta and returns a single byte array so no text can be lost to a
// small caller buffer:
//   [0..3]   answer byte length, big endian
//   [4..7]   reasoning byte length, big endian
//   [8]      flags: bit 0 = in reasoning, bit 1 = reasoning closed, bit 2 = opened
//   [12..]   answer bytes, then reasoning bytes, both UTF-8
// Returns null when the core is absent or the handle is invalid; the caller then
// keeps its own parser.
extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_littlebit_chat_engine_RustCore_nativeStreamFeed(
    JNIEnv * env, jobject, jlong handle, jbyteArray input, jboolean streaming) {
#if LB_HAS_CORE
    if (handle == 0) return nullptr;
    const jsize inputLength = input == nullptr ? 0 : env->GetArrayLength(input);
    jbyte * raw = nullptr;
    if (inputLength > 0) {
        raw = env->GetByteArrayElements(input, nullptr);
        if (raw == nullptr) return nullptr;
    }
    // One segment can emit more than the current delta: the splitter holds back
    // a trailing fragment that could still become a tag and releases it later.
    // The hold-back is bounded by the longest delimiter (well under 64 bytes),
    // so input + 256 can never truncate a segment.
    std::vector<jbyte> answer(static_cast<size_t>(inputLength) + 256);
    std::vector<jbyte> reasoning(static_cast<size_t>(inputLength) + 256);
    LbChunk chunk{};
    const int32_t rc = lb_stream_feed(
        reinterpret_cast<LbStream *>(handle),
        reinterpret_cast<const uint8_t *>(raw), static_cast<size_t>(inputLength),
        streaming == JNI_TRUE ? 1u : 0u,
        reinterpret_cast<uint8_t *>(answer.data()), answer.size(),
        reinterpret_cast<uint8_t *>(reasoning.data()), reasoning.size(), &chunk);
    if (raw != nullptr) env->ReleaseByteArrayElements(input, raw, JNI_ABORT);
    if (rc != 0) return nullptr;
    // Defensive: never read past what the core reported as written. A caller
    // that somehow gets a longer segment than its buffer loses no memory
    // safety, only that segment.
    if (static_cast<jsize>(chunk.answer_len) > static_cast<jsize>(answer.size()) ||
        static_cast<jsize>(chunk.reasoning_len) > static_cast<jsize>(reasoning.size())) {
        return nullptr;
    }

    const jsize total = 12 + static_cast<jsize>(chunk.answer_len) + static_cast<jsize>(chunk.reasoning_len);
    std::vector<jbyte> packed(static_cast<size_t>(total));
    packed[0] = static_cast<jbyte>((chunk.answer_len >> 24) & 0xFF);
    packed[1] = static_cast<jbyte>((chunk.answer_len >> 16) & 0xFF);
    packed[2] = static_cast<jbyte>((chunk.answer_len >> 8) & 0xFF);
    packed[3] = static_cast<jbyte>(chunk.answer_len & 0xFF);
    packed[4] = static_cast<jbyte>((chunk.reasoning_len >> 24) & 0xFF);
    packed[5] = static_cast<jbyte>((chunk.reasoning_len >> 16) & 0xFF);
    packed[6] = static_cast<jbyte>((chunk.reasoning_len >> 8) & 0xFF);
    packed[7] = static_cast<jbyte>(chunk.reasoning_len & 0xFF);
    packed[8] = static_cast<jbyte>(
        (chunk.in_reasoning != 0 ? 1 : 0) |
        (chunk.reasoning_closed != 0 ? 2 : 0) |
        (chunk.reasoning_opened != 0 ? 4 : 0));
    packed[9] = 0;
    packed[10] = 0;
    packed[11] = 0;
    for (jsize i = 0; i < static_cast<jsize>(chunk.answer_len); ++i) {
        packed[12 + i] = answer[static_cast<size_t>(i)];
    }
    for (jsize i = 0; i < static_cast<jsize>(chunk.reasoning_len); ++i) {
        packed[12 + static_cast<jsize>(chunk.answer_len) + i] = reasoning[static_cast<size_t>(i)];
    }
    jbyteArray result = env->NewByteArray(total);
    if (result == nullptr) return nullptr;
    env->SetByteArrayRegion(result, 0, total, packed.data());
    return result;
#else
    (void)env; (void)handle; (void)input; (void)streaming;
    return nullptr;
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
