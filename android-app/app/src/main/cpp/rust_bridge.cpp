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
#include <cstring>
#include <limits>
#include <new>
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

// T44: full structural + compatibility report. Returns 15 longs, or null when
// the core is absent so Kotlin never rejects a model on a check that did not
// run. Layout is documented in RustCore.kt.
extern "C" JNIEXPORT jlongArray JNICALL
Java_com_littlebit_chat_engine_RustCore_nativeGgufInspect(
    JNIEnv * env, jobject, jbyteArray bytes, jlong fileSize, jboolean projector) {
    if (bytes == nullptr) return nullptr;
    const jsize length = env->GetArrayLength(bytes);
    if (length <= 0) return nullptr;
#if LB_HAS_CORE
    jboolean copied = JNI_FALSE;
    jbyte * raw = env->GetByteArrayElements(bytes, &copied);
    if (raw == nullptr) return nullptr;
    LbGgufReport report{};
    const int32_t rc = lb_gguf_inspect(
        reinterpret_cast<const uint8_t *>(raw), static_cast<size_t>(length),
        static_cast<uint64_t>(fileSize < 0 ? 0 : fileSize),
        projector == JNI_TRUE ? 1u : 0u, &report);
    env->ReleaseByteArrayElements(bytes, raw, JNI_ABORT);
    const jlong values[15] = {
        static_cast<jlong>(rc),
        static_cast<jlong>(report.flags),
        static_cast<jlong>(report.compat),
        static_cast<jlong>(report.version),
        static_cast<jlong>(report.tensor_count),
        static_cast<jlong>(report.kv_count),
        static_cast<jlong>(report.tensor_bytes),
        static_cast<jlong>(report.alignment),
        static_cast<jlong>(report.block_count),
        static_cast<jlong>(report.context_length),
        static_cast<jlong>(report.head_count),
        static_cast<jlong>(report.head_count_kv),
        static_cast<jlong>(report.embedding_length),
        static_cast<jlong>(report.file_type),
        static_cast<jlong>(report.tensor_type_count),
    };
    return to_long_array(env, values, 15);
#else
    (void)env; (void)fileSize; (void)projector;
    return nullptr;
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
    JNIEnv * env, jobject, jlong handle, jbyteArray input, jboolean streaming) try {
#if LB_HAS_CORE
    if (handle == 0) return nullptr;
    const jsize inputLength = input == nullptr ? 0 : env->GetArrayLength(input);
    constexpr size_t kFastCap = 1024;
    constexpr size_t kHeaderSize = 12;
    // A guess for the common case. A held Markdown fence line can be longer
    // than any tag, so the retry below uses the actual output lengths.
    const size_t neededCap = static_cast<size_t>(inputLength) + 512;
    uint8_t answerStack[kFastCap];
    uint8_t reasoningStack[kFastCap];
    std::vector<uint8_t> answerHeap;
    std::vector<uint8_t> reasoningHeap;
    auto resize = [](std::vector<uint8_t> & heap, uint8_t * stack, size_t cap) {
        if (cap <= kFastCap) return stack;
        heap.resize(cap);
        return heap.data();
    };
    size_t answerCap = neededCap > kFastCap ? neededCap : kFastCap;
    size_t reasoningCap = answerCap;
    uint8_t * answerPtr = resize(answerHeap, answerStack, answerCap);
    uint8_t * reasoningPtr = resize(reasoningHeap, reasoningStack, reasoningCap);

    LbChunk chunk{};
    auto feed = [&]() {
        jbyte * raw = inputLength > 0 ? env->GetByteArrayElements(input, nullptr) : nullptr;
        if (inputLength > 0 && raw == nullptr) return false;
        const int32_t rc = lb_stream_feed(
            reinterpret_cast<LbStream *>(handle),
            reinterpret_cast<const uint8_t *>(raw), static_cast<size_t>(inputLength),
            streaming == JNI_TRUE ? 1u : 0u,
            answerPtr, answerCap, reasoningPtr, reasoningCap, &chunk);
        if (raw != nullptr) env->ReleaseByteArrayElements(input, raw, JNI_ABORT);
        return rc == 0;
    };
    auto packedSize = [&]() -> uint64_t {
        return kHeaderSize + static_cast<uint64_t>(chunk.answer_len) + chunk.reasoning_len;
    };
    constexpr auto kMaxArraySize = static_cast<uint64_t>(std::numeric_limits<jsize>::max());
    if (!feed() || packedSize() > kMaxArraySize) return nullptr;
    if (chunk.answer_len >= answerCap || chunk.reasoning_len >= reasoningCap) {
        if (chunk.answer_len >= answerCap) {
            answerCap = static_cast<size_t>(chunk.answer_len) + 1;
            answerPtr = resize(answerHeap, answerStack, answerCap);
        }
        if (chunk.reasoning_len >= reasoningCap) {
            reasoningCap = static_cast<size_t>(chunk.reasoning_len) + 1;
            reasoningPtr = resize(reasoningHeap, reasoningStack, reasoningCap);
        }
        if (!feed() || chunk.answer_len >= answerCap || chunk.reasoning_len >= reasoningCap ||
            packedSize() > kMaxArraySize) return nullptr;
    }

    const auto total = static_cast<jsize>(packedSize());
    jbyte packedStack[kHeaderSize + 2 * kFastCap];
    std::vector<jbyte> packedHeap;
    jbyte * packed = packedStack;
    if (static_cast<size_t>(total) > sizeof(packedStack)) {
        packedHeap.resize(static_cast<size_t>(total));
        packed = packedHeap.data();
    }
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
    if (chunk.answer_len > 0) {
        std::memcpy(packed + kHeaderSize, answerPtr, chunk.answer_len);
    }
    if (chunk.reasoning_len > 0) {
        std::memcpy(packed + kHeaderSize + chunk.answer_len, reasoningPtr, chunk.reasoning_len);
    }
    jbyteArray result = env->NewByteArray(total);
    if (result == nullptr) return nullptr;
    env->SetByteArrayRegion(result, 0, total, packed);
    return result;
#else
    (void)env; (void)handle; (void)input; (void)streaming;
    return nullptr;
#endif
} catch (const std::bad_alloc &) {
    return nullptr;
}

// ---------------------------------------------------------------------------
// Ownership (T45). The Rust core is the single authority; these are pure
// forwards. Tokens cross as UTF-8 byte arrays because a lease token is opaque.
// ---------------------------------------------------------------------------

namespace {

struct TokenRef {
    jbyteArray array = nullptr;
    jbyte * bytes = nullptr;
    jsize length = 0;

    TokenRef(JNIEnv * env, jbyteArray value) : array(value) {
        if (array != nullptr) {
            length = env->GetArrayLength(array);
            if (length > 0) bytes = env->GetByteArrayElements(array, nullptr);
        }
    }
    ~TokenRef() = default;
    TokenRef(const TokenRef &) = delete;
    TokenRef & operator=(const TokenRef &) = delete;

    void release(JNIEnv * env) {
        if (bytes != nullptr) {
            env->ReleaseByteArrayElements(array, bytes, JNI_ABORT);
            bytes = nullptr;
        }
    }
    const uint8_t * data() const { return reinterpret_cast<const uint8_t *>(bytes); }
    size_t size() const { return static_cast<size_t>(length); }
    bool valid() const { return length == 0 || bytes != nullptr; }
};

}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_littlebit_chat_engine_RustCore_nativeOwnerNew(JNIEnv *, jobject) {
#if LB_HAS_CORE
    return reinterpret_cast<jlong>(lb_owner_new());
#else
    return 0;
#endif
}

extern "C" JNIEXPORT void JNICALL
Java_com_littlebit_chat_engine_RustCore_nativeOwnerFree(JNIEnv *, jobject, jlong handle) {
#if LB_HAS_CORE
    if (handle != 0) lb_owner_free(reinterpret_cast<LbOwner *>(handle));
#else
    (void)handle;
#endif
}

#if LB_HAS_CORE
#define LB_OWNER_IMPL(fn, call)                                                        \
    extern "C" JNIEXPORT jint JNICALL                                                  \
        Java_com_littlebit_chat_engine_RustCore_##fn(                                   \
            JNIEnv * env, jobject, jlong handle, jint engine, jbyteArray token) {       \
        if (handle == 0) return -1;                                                    \
        TokenRef ref(env, token);                                                      \
        if (!ref.valid()) return -1;                                                   \
        const jint result = call(reinterpret_cast<LbOwner *>(handle),                   \
                                 static_cast<uint32_t>(engine), ref.data(), ref.size()); \
        ref.release(env);                                                              \
        return result;                                                                 \
    }
#else
#define LB_OWNER_IMPL(fn, call)                                                        \
    extern "C" JNIEXPORT jint JNICALL                                                  \
        Java_com_littlebit_chat_engine_RustCore_##fn(                                   \
            JNIEnv * env, jobject, jlong handle, jint engine, jbyteArray token) {       \
        (void)env; (void)handle; (void)engine; (void)token;                            \
        return 0;                                                                      \
    }
#endif

LB_OWNER_IMPL(nativeOwnerAcquire, lb_owner_acquire)
LB_OWNER_IMPL(nativeOwnerRelease, lb_owner_release)
LB_OWNER_IMPL(nativeOwnerBeginUse, lb_owner_begin_use)
LB_OWNER_IMPL(nativeOwnerEndUse, lb_owner_end_use)
LB_OWNER_IMPL(nativeOwnerOwns, lb_owner_owns)

// Returns {hasHolder, holderEngine, uses, lastDenied} or null.
extern "C" JNIEXPORT jintArray JNICALL
Java_com_littlebit_chat_engine_RustCore_nativeOwnerState(JNIEnv * env, jobject, jlong handle) {
#if LB_HAS_CORE
    if (handle == 0) return nullptr;
    LbOwnerState state{};
    if (lb_owner_state(reinterpret_cast<LbOwner *>(handle), &state) != 0) return nullptr;
    const jint values[4] = {
        static_cast<jint>(state.has_holder),
        static_cast<jint>(state.holder_engine),
        static_cast<jint>(state.uses),
        static_cast<jint>(state.last_denied),
    };
    return to_int_array(env, values, 4);
#else
    (void)env; (void)handle;
    return nullptr;
#endif
}

// Current lease token, or null when the engine is free / the core is absent.
extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_littlebit_chat_engine_RustCore_nativeOwnerToken(JNIEnv * env, jobject, jlong handle) {
#if LB_HAS_CORE
    if (handle == 0) return nullptr;
    size_t needed = 0;
    if (lb_owner_token(reinterpret_cast<LbOwner *>(handle), nullptr, 0, &needed) != 0) return nullptr;
    if (needed == 0) return nullptr;
    std::vector<jbyte> buffer(needed + 1);
    if (lb_owner_token(reinterpret_cast<LbOwner *>(handle), reinterpret_cast<uint8_t *>(buffer.data()),
                       buffer.size(), &needed) != 0) {
        return nullptr;
    }
    jbyteArray result = env->NewByteArray(static_cast<jsize>(needed));
    if (result == nullptr) return nullptr;
    env->SetByteArrayRegion(result, 0, static_cast<jsize>(needed), buffer.data());
    return result;
#else
    (void)env; (void)handle;
    return nullptr;
#endif
}

extern "C" JNIEXPORT void JNICALL
Java_com_littlebit_chat_engine_RustCore_nativeOwnerReset(JNIEnv *, jobject, jlong handle) {
#if LB_HAS_CORE
    if (handle != 0) lb_owner_reset(reinterpret_cast<LbOwner *>(handle));
#else
    (void)handle;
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
