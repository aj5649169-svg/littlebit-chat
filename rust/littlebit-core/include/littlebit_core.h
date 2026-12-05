/*
 * LittleBit Chat Rust core — C ABI (Testing 4.0).
 *
 * Hand-mirrored from rust/littlebit-core/src/ffi.rs. Keep the two in sync; the
 * Rust side owns the layout, this header only declares it. Every function
 * returns 0 on success or a negative error code.
 */
#ifndef LITTLEBIT_CORE_H
#define LITTLEBIT_CORE_H

#include <stdint.h>
#include <stddef.h>

#ifdef __cplusplus
extern "C" {
#endif

#define LB_ABI_VERSION 0x00040200u

#define LB_ERR_NULL_POINTER (-1)
#define LB_ERR_TRUNCATED (-2)
#define LB_ERR_BAD_MAGIC (-3)
#define LB_ERR_VERSION (-4)
#define LB_ERR_COUNTS (-5)
#define LB_ERR_METADATA (-6)
#define LB_ERR_INCOMPLETE (-7)
#define LB_ERR_DUPLICATE (-8)
#define LB_ERR_TENSOR (-9)
#define LB_ERR_ALIGNMENT (-10)
#define LB_ERR_OVERFLOW (-11)
#define LB_ERR_TENSOR_TYPE (-12)

#define LB_FLAG_FLASH_ATTENTION (1u << 0)
#define LB_FLAG_MMAP (1u << 1)
#define LB_FLAG_KV_Q8 (1u << 2)

typedef struct LbPlan {
    uint32_t threads;
    uint32_t prefill_threads;
    uint32_t batch;
    uint32_t micro_batch;
    int32_t gpu_layers;
    uint32_t notes;
    uint32_t flags;
} LbPlan;

typedef struct LbBudget {
    uint64_t weights_bytes;
    uint64_t kv_bytes;
    uint64_t scratch_bytes;
    uint64_t total_bytes;
} LbBudget;

typedef struct LbWindow {
    uint32_t prompt;
    uint32_t notes;
    uint32_t history;
    uint32_t output;
    uint32_t overflow;
    uint32_t used;
} LbWindow;

typedef struct LbGguf {
    uint32_t version;
    uint64_t tensor_count;
    uint64_t kv_count;
    int32_t status;
} LbGguf;

typedef struct LbGgufReport {
    int32_t status;
    uint32_t flags;
    uint32_t compat;
    uint32_t version;
    uint64_t tensor_count;
    uint64_t kv_count;
    uint64_t tensor_bytes;
    uint32_t alignment;
    uint32_t block_count;
    uint32_t context_length;
    uint32_t head_count;
    uint32_t head_count_kv;
    uint32_t embedding_length;
    int32_t file_type;
    uint32_t tensor_type_count;
} LbGgufReport;

typedef struct LbStream LbStream;

typedef struct LbChunk {
    uint32_t answer_len;
    uint32_t reasoning_len;
    uint32_t in_reasoning;
    uint32_t reasoning_closed;
    uint32_t reasoning_opened;
} LbChunk;

uint32_t lb_core_version(void);

LbStream *lb_stream_new(void);
void lb_stream_free(LbStream *handle);
typedef struct LbOwner LbOwner;

typedef struct LbOwnerState {
    uint32_t has_holder;
    uint32_t holder_engine;
    uint32_t uses;
    uint32_t last_denied;
} LbOwnerState;

LbOwner *lb_owner_new(void);
void lb_owner_free(LbOwner *handle);
int32_t lb_owner_acquire(LbOwner *handle, uint32_t engine, const uint8_t *token, size_t token_len);
int32_t lb_owner_release(LbOwner *handle, uint32_t engine, const uint8_t *token, size_t token_len);
int32_t lb_owner_begin_use(LbOwner *handle, uint32_t engine, const uint8_t *token, size_t token_len);
int32_t lb_owner_end_use(LbOwner *handle, uint32_t engine, const uint8_t *token, size_t token_len);
int32_t lb_owner_owns(LbOwner *handle, uint32_t engine, const uint8_t *token, size_t token_len);
int32_t lb_owner_state(LbOwner *handle, LbOwnerState *out);
int32_t lb_owner_token(LbOwner *handle, uint8_t *buf, size_t cap, size_t *out_len);
int32_t lb_owner_reset(LbOwner *handle);

/* Output lengths exclude the NUL. If either nonempty output does not fit,
 * returns 0 with full lengths and leaves the stream unchanged. Discard both
 * partial outputs and retry the same feed with capacities of length + 1. */
int32_t lb_stream_feed(LbStream *handle, const uint8_t *input, size_t input_len,
                       uint32_t streaming, uint8_t *answer, size_t answer_cap,
                       uint8_t *reasoning, size_t reasoning_cap, LbChunk *out);

int32_t lb_plan(uint32_t big_cores, uint32_t little_cores,
                uint64_t total_ram_mib, uint64_t available_ram_mib,
                uint32_t vulkan, uint32_t thermal,
                uint32_t requested_threads, uint32_t requested_batch,
                int32_t requested_gpu_layers,
                uint32_t flash_attention, uint32_t kv_q8,
                uint64_t model_mib, LbPlan *out);

int32_t lb_memory_estimate(uint64_t model_bytes, uint32_t layers,
                           uint32_t kv_heads, uint32_t head_dim,
                           uint32_t context, uint32_t q8, uint32_t vulkan,
                           LbBudget *out);

uint64_t lb_kv_bytes(uint32_t layers, uint32_t kv_heads, uint32_t head_dim,
                     uint32_t context, uint32_t q8);

int32_t lb_window_plan(uint32_t window, uint32_t prompt, uint32_t notes,
                       uint32_t reserve, uint32_t history, LbWindow *out);

int32_t lb_gguf_validate(const uint8_t *bytes, size_t len, LbGguf *out);

int32_t lb_gguf_inspect(const uint8_t *bytes, size_t len, uint64_t file_size,
                        uint32_t projector, LbGgufReport *out);

#ifdef __cplusplus
}
#endif

#endif /* LITTLEBIT_CORE_H */
