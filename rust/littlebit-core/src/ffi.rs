//! C ABI for the Android JNI shim.
//!
//! Kept deliberately small and `#[repr(C)]`: plain integers and out-parameters,
//! no Rust types crossing the boundary, no allocation handed to the caller, and
//! no callback. The C++ shim (`android-app/app/src/main/cpp/rust_bridge.cpp`)
//! owns the JNI signatures; it is compiled even when this library is absent, so
//! Kotlin always has a symbol to call and can fall back.
//!
//! Every entry point returns `0` on success or a negative error code, and every
//! pointer is validated before use.

use crate::context;
use crate::device::{self, DeviceFacts, Requested};
use crate::memory::{self, KvGeometry};
use crate::model;
use crate::scheduler::{Denial, Ownership};
use crate::stream::{TagSplitter, Utf8Decoder};

/// Opaque streaming splitter owned by the caller through [`lb_stream_new`] and
/// [`lb_stream_free`]. Never dereferenced by Kotlin; it only holds a token.
#[derive(Clone, Debug, Default)]
pub struct LbStream {
    decoder: Utf8Decoder,
    splitter: TagSplitter,
}

/// One feed result, copied into caller-provided buffers.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
#[repr(C)]
pub struct LbChunk {
    pub answer_len: u32,
    pub reasoning_len: u32,
    /// 1 when the splitter is inside a reasoning block after this chunk.
    pub in_reasoning: u32,
    /// 1 when a reasoning block ended during this chunk.
    pub reasoning_closed: u32,
    /// 1 when a reasoning block started during this chunk.
    pub reasoning_opened: u32,
}

/// Allocate a streaming splitter. Returns null only when allocation fails.
#[no_mangle]
pub extern "C" fn lb_stream_new() -> *mut LbStream {
    Box::into_raw(Box::new(LbStream::default()))
}

/// Free a splitter created by [`lb_stream_new`]. Null is a no-op.
///
/// # Safety
/// `handle` must be null or a pointer returned by [`lb_stream_new`] that has not
/// already been freed.
#[no_mangle]
pub unsafe extern "C" fn lb_stream_free(handle: *mut LbStream) {
    if handle.is_null() {
        return;
    }
    // SAFETY: the caller guarantees the pointer came from `lb_stream_new` and is
    // freed exactly once.
    drop(unsafe { Box::from_raw(handle) });
}

/// Feed UTF-8 bytes and copy the resulting segments into the caller's buffers.
///
/// Returns 0 or a negative error code. The output lengths exclude the NUL.
/// Short buffers receive as much text as fits with a terminator, and the call
/// returns 0 with the full lengths, leaving the stream unchanged. If either
/// nonempty segment does not fit, discard both partial results and retry with
/// the same input and streaming flag, using the reported lengths plus one.
///
/// # Safety
/// `handle` must come from [`lb_stream_new`]. `input` must be readable for
/// `input_len` bytes. Non-null `answer`/`reasoning` buffers must be writable for
/// their capacities, and `out` must be writable.
#[no_mangle]
pub unsafe extern "C" fn lb_stream_feed(
    handle: *mut LbStream,
    input: *const u8,
    input_len: usize,
    streaming: u32,
    answer: *mut u8,
    answer_cap: usize,
    reasoning: *mut u8,
    reasoning_cap: usize,
    out: *mut LbChunk,
) -> i32 {
    if handle.is_null() || out.is_null() {
        return ERR_NULL_POINTER;
    }
    // SAFETY: the caller guarantees `handle` points to a live LbStream.
    let state = unsafe { &mut *handle };
    let mut stream = state.clone();
    // SAFETY: the caller guarantees `out` is writable.
    let out = unsafe { &mut *out };
    *out = LbChunk::default();

    let streaming_flag = streaming != 0;
    let delta = if input.is_null() || input_len == 0 {
        if !streaming_flag && stream.decoder.pending_len() > 0 {
            let mut flushed = String::new();
            stream.decoder.finish(&mut flushed);
            stream.splitter.feed(&flushed, false)
        } else {
            stream.splitter.feed("", streaming_flag)
        }
    } else {
        // SAFETY: the caller guarantees `input` is readable for `input_len`.
        let bytes = unsafe { std::slice::from_raw_parts(input, input_len) };
        if stream.decoder.pending_len() == 0 {
            if let Ok(text) = std::str::from_utf8(bytes) {
                stream.splitter.feed(text, streaming_flag)
            } else {
                let mut scratch = String::with_capacity(bytes.len());
                stream.decoder.push(bytes, &mut scratch);
                if !streaming_flag {
                    stream.decoder.finish(&mut scratch);
                }
                stream.splitter.feed(&scratch, streaming_flag)
            }
        } else {
            let mut scratch = String::with_capacity(bytes.len() + stream.decoder.pending_len());
            stream.decoder.push(bytes, &mut scratch);
            if !streaming_flag {
                stream.decoder.finish(&mut scratch);
            }
            stream.splitter.feed(&scratch, streaming_flag)
        }
    };

    let (Ok(answer_len), Ok(reasoning_len)) = (
        u32::try_from(delta.answer.len()),
        u32::try_from(delta.reasoning.len()),
    ) else {
        return ERR_OVERFLOW;
    };
    out.answer_len = answer_len;
    out.reasoning_len = reasoning_len;
    out.in_reasoning = u32::from(stream.splitter.in_reasoning());
    out.reasoning_opened = u32::from(delta.opened);
    out.reasoning_closed = u32::from(delta.closed);

    copy_out(delta.answer.as_bytes(), answer, answer_cap);
    copy_out(delta.reasoning.as_bytes(), reasoning, reasoning_cap);
    let fits =
        |len: u32, ptr: *mut u8, cap: usize| len == 0 || (!ptr.is_null() && (len as usize) < cap);
    if fits(answer_len, answer, answer_cap) && fits(reasoning_len, reasoning, reasoning_cap) {
        *state = stream;
    }
    0
}

/// Copy as much of `source` as fits, always NUL-terminating when capacity > 0.
fn copy_out(source: &[u8], destination: *mut u8, capacity: usize) {
    if destination.is_null() || capacity == 0 {
        return;
    }
    let copy_len = source.len().min(capacity - 1);
    // SAFETY: `destination` is writable for `capacity` bytes by the caller's
    // contract, and `copy_len < capacity` leaves room for the terminator.
    unsafe {
        std::ptr::copy_nonoverlapping(source.as_ptr(), destination, copy_len);
        *destination.add(copy_len) = 0;
    }
}

/// Result of [`lb_plan`].
#[derive(Clone, Copy, Debug, Default)]
#[repr(C)]
pub struct LbPlan {
    pub threads: u32,
    pub prefill_threads: u32,
    pub batch: u32,
    pub micro_batch: u32,
    pub gpu_layers: i32,
    pub notes: u32,
    pub flags: u32,
}

pub const FLAG_FLASH_ATTENTION: u32 = 1 << 0;
pub const FLAG_MMAP: u32 = 1 << 1;
pub const FLAG_KV_Q8: u32 = 1 << 2;

/// Result of [`lb_memory_estimate`].
#[derive(Clone, Copy, Debug, Default)]
#[repr(C)]
pub struct LbBudget {
    pub weights_bytes: u64,
    pub kv_bytes: u64,
    pub scratch_bytes: u64,
    pub total_bytes: u64,
}

/// Result of [`lb_window_plan`].
#[derive(Clone, Copy, Debug, Default)]
#[repr(C)]
pub struct LbWindow {
    pub prompt: u32,
    pub notes: u32,
    pub history: u32,
    pub output: u32,
    pub overflow: u32,
    pub used: u32,
}

/// Result of [`lb_gguf_validate`].
#[derive(Clone, Copy, Debug, Default)]
#[repr(C)]
pub struct LbGguf {
    pub version: u32,
    pub tensor_count: u64,
    pub kv_count: u64,
    /// 0 when the header is structurally valid; negative otherwise.
    pub status: i32,
}

/// Result of [`lb_gguf_inspect`] (workstream T44).
///
/// `flags` mirrors [`model::flags`] and `compat` mirrors
/// [`model::compatibility`]. `file_type` is `-1` when the header does not
/// declare one; every other field is 0 when it was not present.
#[derive(Clone, Copy, Debug, Default)]
#[repr(C)]
pub struct LbGgufReport {
    /// 0 when the header is structurally valid; negative otherwise.
    pub status: i32,
    pub flags: u32,
    pub compat: u32,
    pub version: u32,
    pub tensor_count: u64,
    pub kv_count: u64,
    pub tensor_bytes: u64,
    pub alignment: u32,
    pub block_count: u32,
    pub context_length: u32,
    pub head_count: u32,
    pub head_count_kv: u32,
    pub embedding_length: u32,
    /// `general.file_type`, or `-1` when absent.
    pub file_type: i32,
    pub tensor_type_count: u32,
}

pub const ERR_NULL_POINTER: i32 = -1;
pub const ERR_TRUNCATED: i32 = -2;
pub const ERR_BAD_MAGIC: i32 = -3;
pub const ERR_VERSION: i32 = -4;
pub const ERR_COUNTS: i32 = -5;
pub const ERR_METADATA: i32 = -6;
/// The inspected window ended first; the real file continues (inconclusive).
pub const ERR_INCOMPLETE: i32 = -7;
/// Duplicate metadata key or tensor name.
pub const ERR_DUPLICATE: i32 = -8;
/// A tensor entry or its payload is structurally invalid.
pub const ERR_TENSOR: i32 = -9;
/// A tensor offset is not aligned to `general.alignment`.
pub const ERR_ALIGNMENT: i32 = -10;
/// Checked size arithmetic overflowed.
pub const ERR_OVERFLOW: i32 = -11;
/// A tensor type ordinal is beyond what this build can reason about.
pub const ERR_TENSOR_TYPE: i32 = -12;

/// Map a validator error onto the stable C error code.
fn gguf_error_code(error: model::GgufError) -> i32 {
    match error {
        model::GgufError::Truncated => ERR_TRUNCATED,
        model::GgufError::Incomplete => ERR_INCOMPLETE,
        model::GgufError::BadMagic => ERR_BAD_MAGIC,
        model::GgufError::UnsupportedVersion(_) => ERR_VERSION,
        model::GgufError::TooManyTensors(_) | model::GgufError::TooManyMetadata(_) => ERR_COUNTS,
        model::GgufError::BadString(_)
        | model::GgufError::UnsupportedValueType(_)
        | model::GgufError::MetadataOverrun => ERR_METADATA,
        model::GgufError::DuplicateKey | model::GgufError::DuplicateTensor => ERR_DUPLICATE,
        model::GgufError::BadTensor(_) | model::GgufError::TensorOutOfBounds => ERR_TENSOR,
        model::GgufError::UnsupportedTensorType(_) => ERR_TENSOR_TYPE,
        model::GgufError::BadAlignment(_) => ERR_ALIGNMENT,
        model::GgufError::Overflow => ERR_OVERFLOW,
    }
}

#[no_mangle]
pub extern "C" fn lb_core_version() -> u32 {
    crate::abi_version()
}

/// Derive an inference plan. Returns 0 or [`ERR_NULL_POINTER`].
///
/// # Safety
/// `out` must point to a writable [`LbPlan`] for the duration of the call.
#[no_mangle]
pub unsafe extern "C" fn lb_plan(
    big_cores: u32,
    little_cores: u32,
    total_ram_mib: u64,
    available_ram_mib: u64,
    vulkan: u32,
    thermal: u32,
    requested_threads: u32,
    requested_batch: u32,
    requested_gpu_layers: i32,
    flash_attention: u32,
    kv_q8: u32,
    model_mib: u64,
    out: *mut LbPlan,
) -> i32 {
    // SAFETY: the caller guarantees `out` is a valid writable LbPlan.
    // SAFETY: the caller guarantees `out` is writable.
    let Some(out) = (unsafe { out.as_mut() }) else {
        return ERR_NULL_POINTER;
    };
    let facts = DeviceFacts {
        big_cores,
        little_cores,
        total_ram_mib,
        available_ram_mib,
        vulkan: vulkan != 0,
        thermal: thermal.min(u32::from(u8::MAX)) as u8,
    };
    let requested = Requested {
        threads: requested_threads,
        batch: requested_batch,
        gpu_layers: requested_gpu_layers,
        flash_attention: flash_attention != 0,
        kv_q8: kv_q8 != 0,
    };
    let plan = device::plan(facts, requested, model_mib);
    let mut flags = 0;
    if plan.flash_attention {
        flags |= FLAG_FLASH_ATTENTION;
    }
    if plan.use_mmap {
        flags |= FLAG_MMAP;
    }
    if plan.kv_q8 {
        flags |= FLAG_KV_Q8;
    }
    *out = LbPlan {
        threads: plan.threads,
        prefill_threads: plan.prefill_threads,
        batch: plan.batch,
        micro_batch: plan.micro_batch,
        gpu_layers: plan.gpu_layers,
        notes: plan.notes.0,
        flags,
    };
    0
}

/// Estimate the memory a load needs. Returns 0 or [`ERR_NULL_POINTER`].
///
/// # Safety
/// `out` must point to a writable [`LbBudget`] for the duration of the call.
#[no_mangle]
pub unsafe extern "C" fn lb_memory_estimate(
    model_bytes: u64,
    layers: u32,
    kv_heads: u32,
    head_dim: u32,
    context: u32,
    q8: u32,
    vulkan: u32,
    out: *mut LbBudget,
) -> i32 {
    // SAFETY: the caller guarantees `out` is a valid writable LbBudget.
    // SAFETY: the caller guarantees `out` is writable.
    let Some(out) = (unsafe { out.as_mut() }) else {
        return ERR_NULL_POINTER;
    };
    let geometry = KvGeometry {
        layers,
        kv_heads,
        head_dim,
        context,
        q8: q8 != 0,
    };
    let budget = memory::estimate(model_bytes, geometry, vulkan != 0);
    *out = LbBudget {
        weights_bytes: budget.weights_bytes,
        kv_bytes: budget.kv_bytes,
        scratch_bytes: budget.scratch_bytes,
        total_bytes: budget.total_bytes,
    };
    0
}

/// KV cache bytes for a geometry (0 when the geometry is empty).
#[no_mangle]
pub extern "C" fn lb_kv_bytes(
    layers: u32,
    kv_heads: u32,
    head_dim: u32,
    context: u32,
    q8: u32,
) -> u64 {
    memory::kv_bytes(KvGeometry {
        layers,
        kv_heads,
        head_dim,
        context,
        q8: q8 != 0,
    })
}

/// Divide a context window. Returns 0 or [`ERR_NULL_POINTER`].
///
/// # Safety
/// `out` must point to a writable [`LbWindow`] for the duration of the call.
#[no_mangle]
pub unsafe extern "C" fn lb_window_plan(
    window: u32,
    prompt: u32,
    notes: u32,
    reserve: u32,
    history: u32,
    out: *mut LbWindow,
) -> i32 {
    // SAFETY: the caller guarantees `out` is a valid writable LbWindow.
    // SAFETY: the caller guarantees `out` is writable.
    let Some(out) = (unsafe { out.as_mut() }) else {
        return ERR_NULL_POINTER;
    };
    let plan = context::plan(window, prompt, notes, reserve, history);
    *out = LbWindow {
        prompt: plan.prompt,
        notes: plan.notes,
        history: plan.history,
        output: plan.output,
        overflow: plan.overflow,
        used: plan.used,
    };
    0
}

/// Validate a GGUF buffer that is the whole file.
///
/// Use [`lb_gguf_inspect`] when `bytes` is only a prefix and the real file size
/// is known: that variant distinguishes an incomplete window from a truncated
/// file.
///
/// # Safety
/// `bytes` must be readable for `len` bytes, and `out` must point to a writable
/// [`LbGguf`] for the duration of the call. `bytes` may be null only when
/// `len == 0`.
#[no_mangle]
pub unsafe extern "C" fn lb_gguf_validate(bytes: *const u8, len: usize, out: *mut LbGguf) -> i32 {
    // SAFETY: the caller guarantees `out` is a valid writable LbGguf.
    let Some(out) = (unsafe { out.as_mut() }) else {
        return ERR_NULL_POINTER;
    };
    *out = LbGguf::default();
    if bytes.is_null() {
        return if len == 0 {
            out.status = ERR_TRUNCATED;
            ERR_TRUNCATED
        } else {
            ERR_NULL_POINTER
        };
    }
    // SAFETY: the caller guarantees `bytes` is readable for `len` bytes.
    let slice = unsafe { std::slice::from_raw_parts(bytes, len) };
    match model::validate(slice) {
        Ok(info) => {
            out.version = info.version;
            out.tensor_count = info.tensor_count;
            out.kv_count = info.kv_count;
            out.status = 0;
            0
        }
        Err(error) => {
            let code = gguf_error_code(error);
            out.status = code;
            code
        }
    }
}

/// Inspect a GGUF header window for structure and compatibility (T44).
///
/// Unlike [`lb_gguf_validate`], the caller passes the real file size so a
/// prefix window that ends early is reported as [`ERR_INCOMPLETE`] instead of
/// [`ERR_TRUNCATED`]. `projector != 0` asks for the vision-projector role.
///
/// # Safety
/// `bytes` must be readable for `len` bytes, and `out` must point to a writable
/// [`LbGgufReport`] for the duration of the call. `bytes` may be null only when
/// `len == 0`.
#[no_mangle]
pub unsafe extern "C" fn lb_gguf_inspect(
    bytes: *const u8,
    len: usize,
    file_size: u64,
    projector: u32,
    out: *mut LbGgufReport,
) -> i32 {
    // SAFETY: the caller guarantees `out` is a valid writable LbGgufReport.
    let Some(out) = (unsafe { out.as_mut() }) else {
        return ERR_NULL_POINTER;
    };
    *out = LbGgufReport::default();
    if bytes.is_null() {
        if len == 0 {
            out.status = ERR_TRUNCATED;
            return ERR_TRUNCATED;
        }
        return ERR_NULL_POINTER;
    }
    // SAFETY: the caller guarantees `bytes` is readable for `len` bytes.
    let slice = unsafe { std::slice::from_raw_parts(bytes, len) };
    let file_size = if file_size == 0 {
        len as u64
    } else {
        file_size
    };
    match model::validate_window(slice, file_size) {
        Ok(info) => {
            out.status = 0;
            out.flags = model::flags(&info);
            out.compat = model::compatibility(&info, projector != 0);
            out.version = info.version;
            out.tensor_count = info.tensor_count;
            out.kv_count = info.kv_count;
            out.tensor_bytes = info.tensor_bytes;
            out.alignment = u32::try_from(info.alignment).unwrap_or(u32::MAX);
            out.block_count = info.block_count;
            out.context_length = info.context_length;
            out.head_count = info.head_count;
            out.head_count_kv = info.head_count_kv;
            out.embedding_length = info.embedding_length;
            out.file_type = info.file_type.map_or(-1, |value| value as i32);
            out.tensor_type_count = u32::try_from(info.tensor_types.len()).unwrap_or(u32::MAX);
            0
        }
        Err(error) => {
            let code = gguf_error_code(error);
            out.status = code;
            code
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn short_stream_buffers_allow_retrying_both_outputs_and_events() {
        let mut stream = LbStream::default();
        let mut feed = |input: &[u8], streaming, answer: &mut [u8], reasoning: &mut [u8]| {
            let mut chunk = LbChunk::default();
            // SAFETY: the stream and output struct are live, and the buffers
            // are valid for the exact lengths passed here.
            let rc = unsafe {
                lb_stream_feed(
                    &mut stream,
                    input.as_ptr(),
                    input.len(),
                    streaming,
                    answer.as_mut_ptr(),
                    answer.len(),
                    reasoning.as_mut_ptr(),
                    reasoning.len(),
                    &mut chunk,
                )
            };
            assert_eq!(rc, 0);
            chunk
        };

        let mut answer = [0; 4];
        let mut reasoning = [0; 3];
        assert_eq!(
            feed(b"<thi", 1, &mut answer, &mut reasoning),
            LbChunk::default()
        );
        let input = b"nk>deep</think>yes";
        let short = feed(input, 1, &mut answer, &mut reasoning);
        assert_eq!(
            short,
            LbChunk {
                answer_len: 3,
                reasoning_len: 4,
                in_reasoning: 0,
                reasoning_opened: 1,
                reasoning_closed: 1,
            }
        );
        assert_eq!(&answer, b"yes\0");
        assert_eq!(&reasoning, b"de\0");

        let mut reasoning = [0; 5];
        assert_eq!(feed(input, 1, &mut answer, &mut reasoning), short);
        assert_eq!(&answer, b"yes\0");
        assert_eq!(&reasoning, b"deep\0");
        assert_eq!(
            feed(b"", 0, &mut answer, &mut reasoning),
            LbChunk::default()
        );
    }

    #[test]
    fn version_is_reported() {
        assert_eq!(lb_core_version(), crate::abi_version());
    }

    #[test]
    fn plan_is_written_through_the_pointer() {
        let mut plan = LbPlan::default();
        // SAFETY: `plan` is a live local.
        let code = unsafe {
            lb_plan(
                8, 0, 12_288, 6_000, 1, 0, 6, 512, 99, 1, 0, 1_000, &mut plan,
            )
        };
        assert_eq!(code, 0);
        assert_eq!(plan.threads, 6);
        assert_eq!(plan.gpu_layers, 99);
        assert_ne!(plan.flags & FLAG_FLASH_ATTENTION, 0);
        assert_ne!(plan.flags & FLAG_MMAP, 0);
    }

    #[test]
    fn null_out_is_rejected() {
        // SAFETY: a null out pointer is explicitly handled.
        let code = unsafe { lb_plan(1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, std::ptr::null_mut()) };
        assert_eq!(code, ERR_NULL_POINTER);
    }

    #[test]
    fn budget_and_window_round_trip() {
        let mut budget = LbBudget::default();
        // SAFETY: `budget` is a live local.
        let code = unsafe { lb_memory_estimate(1 << 30, 32, 8, 128, 4096, 0, 1, &mut budget) };
        assert_eq!(code, 0);
        assert!(budget.total_bytes > budget.weights_bytes);

        let mut window = LbWindow::default();
        // SAFETY: `window` is a live local.
        let code = unsafe { lb_window_plan(4096, 500, 100, 256, 4_000, &mut window) };
        assert_eq!(code, 0);
        assert_eq!(window.prompt, 500);
        assert!(window.overflow > 0);
    }

    #[test]
    fn gguf_validation_maps_errors() {
        let mut info = LbGguf::default();
        // SAFETY: the buffer outlives the call.
        let code = unsafe { lb_gguf_validate(std::ptr::null(), 0, &mut info) };
        assert_eq!(code, ERR_TRUNCATED);

        let bad = [0u8; 16];
        let mut info = LbGguf::default();
        // SAFETY: `bad` is readable for 16 bytes.
        let code = unsafe { lb_gguf_validate(bad.as_ptr(), bad.len(), &mut info) };
        assert_eq!(code, ERR_BAD_MAGIC);
        assert_eq!(info.status, ERR_BAD_MAGIC);
    }

    fn minimal_gguf() -> Vec<u8> {
        let mut out = Vec::new();
        out.extend_from_slice(&model::MAGIC.to_le_bytes());
        out.extend_from_slice(&3u32.to_le_bytes());
        out.extend_from_slice(&0u64.to_le_bytes());
        out.extend_from_slice(&0u64.to_le_bytes());
        out
    }

    #[test]
    fn gguf_inspect_reports_fields_and_incomplete_window() {
        let bytes = minimal_gguf();
        let mut report = LbGgufReport::default();
        // SAFETY: `bytes` is readable for its length and `report` is live.
        let code = unsafe {
            lb_gguf_inspect(
                bytes.as_ptr(),
                bytes.len(),
                bytes.len() as u64,
                0,
                &mut report,
            )
        };
        assert_eq!(code, 0);
        assert_eq!(report.status, 0);
        assert_eq!(report.version, 3);
        assert_eq!(report.file_type, -1);
        assert_eq!(report.compat & model::COMPAT_ERROR_MASK, 0);

        // A header that declares metadata which does not fit in the supplied
        // window, while the real file continues: incomplete, not corrupt.
        let mut partial = minimal_gguf();
        partial[16..24].copy_from_slice(&1u64.to_le_bytes()); // kv_count = 1
        let key = b"general.architecture";
        partial.extend_from_slice(&(key.len() as u64).to_le_bytes());
        partial.extend_from_slice(key);
        let mut report = LbGgufReport::default();
        // SAFETY: `partial` is readable for its length and `report` is live.
        let code = unsafe {
            lb_gguf_inspect(
                partial.as_ptr(),
                partial.len(),
                partial.len() as u64 + 100,
                0,
                &mut report,
            )
        };
        assert_eq!(code, ERR_INCOMPLETE);
        assert_eq!(report.status, ERR_INCOMPLETE);
    }

    #[test]
    fn gguf_inspect_handles_null_and_bad_input() {
        // SAFETY: a null out pointer is explicitly handled.
        let code = unsafe { lb_gguf_inspect(std::ptr::null(), 0, 0, 0, std::ptr::null_mut()) };
        assert_eq!(code, ERR_NULL_POINTER);

        let mut report = LbGgufReport::default();
        // SAFETY: a null bytes pointer with len 0 is explicitly handled.
        let code = unsafe { lb_gguf_inspect(std::ptr::null(), 0, 0, 0, &mut report) };
        assert_eq!(code, ERR_TRUNCATED);

        let bad = [0u8; 16];
        let mut report = LbGgufReport::default();
        // SAFETY: `bad` is readable for 16 bytes and `report` is live.
        let code = unsafe { lb_gguf_inspect(bad.as_ptr(), bad.len(), 16, 0, &mut report) };
        assert_eq!(code, ERR_BAD_MAGIC);
    }

    #[test]
    fn kv_bytes_abi_matches_module() {
        assert_eq!(lb_kv_bytes(32, 8, 128, 4096, 0), 512 * 1024 * 1024);
        assert_eq!(lb_kv_bytes(0, 0, 0, 0, 0), 0);
    }
}

// ---------------------------------------------------------------------------
// Ownership (workstream T45): the single authority for who may touch native
// state. Kotlin holds no copy of these rules; it forwards and reads back.
// ---------------------------------------------------------------------------

/// Opaque owner state. The caller serializes access (Kotlin synchronizes), so no
/// lock is taken here.
#[derive(Debug, Default)]
pub struct LbOwner {
    inner: Ownership,
}

/// Snapshot of the owner state, in a shape the caller can decode.
#[repr(C)]
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct LbOwnerState {
    pub has_holder: u32,
    pub holder_engine: u32,
    pub uses: u32,
    pub last_denied: u32,
}

pub const OWNER_GRANTED: i32 = 0;
pub const OWNER_BUSY: i32 = 1;

#[no_mangle]
pub extern "C" fn lb_owner_new() -> *mut LbOwner {
    Box::into_raw(Box::new(LbOwner::default()))
}

/// # Safety
/// `handle` must be null or a pointer from [`lb_owner_new`], freed exactly once.
#[no_mangle]
pub unsafe extern "C" fn lb_owner_free(handle: *mut LbOwner) {
    if handle.is_null() {
        return;
    }
    // SAFETY: caller guarantees the pointer came from `lb_owner_new`.
    drop(unsafe { Box::from_raw(handle) });
}

/// Rebuilds a token slice from caller memory. Null with a non-zero length is an
/// error rather than a panic.
///
/// # Safety
/// `token` must be readable for `token_len` bytes when non-null.
unsafe fn token_slice<'a>(token: *const u8, token_len: usize) -> Option<&'a [u8]> {
    if token_len == 0 {
        return Some(&[]);
    }
    if token.is_null() {
        return None;
    }
    // SAFETY: guaranteed by this function's contract.
    Some(unsafe { std::slice::from_raw_parts(token, token_len) })
}

/// Returns [`OWNER_GRANTED`], [`OWNER_BUSY`] or [`ERR_NULL_POINTER`].
///
/// # Safety
/// `handle` must come from [`lb_owner_new`]; `token` must be readable.
#[no_mangle]
pub unsafe extern "C" fn lb_owner_acquire(
    handle: *mut LbOwner,
    engine: u32,
    token: *const u8,
    token_len: usize,
) -> i32 {
    // SAFETY: the caller guarantees a live handle, as documented on each
    // function below; a null pointer is checked by `as_mut` itself.
    let Some(owner) = (unsafe { handle.as_mut() }) else {
        return ERR_NULL_POINTER;
    };
    // SAFETY: the caller guarantees `token` is readable for `token_len` bytes.
    let Some(token) = (unsafe { token_slice(token, token_len) }) else {
        return ERR_NULL_POINTER;
    };
    match owner.inner.acquire(engine, token) {
        Ok(()) => OWNER_GRANTED,
        Err(Denial::Busy) | Err(Denial::InUse) => OWNER_BUSY,
    }
}

/// 1 when the lease was released, 0 when it was not (foreign lease or open use).
///
/// # Safety
/// Same as [`lb_owner_acquire`].
#[no_mangle]
pub unsafe extern "C" fn lb_owner_release(
    handle: *mut LbOwner,
    engine: u32,
    token: *const u8,
    token_len: usize,
) -> i32 {
    // SAFETY: the caller guarantees a live handle, as documented on each
    // function below; a null pointer is checked by `as_mut` itself.
    let Some(owner) = (unsafe { handle.as_mut() }) else {
        return 0;
    };
    // SAFETY: the caller guarantees `token` is readable for `token_len` bytes.
    let Some(token) = (unsafe { token_slice(token, token_len) }) else {
        return 0;
    };
    i32::from(owner.inner.release(engine, token))
}

/// # Safety
/// Same as [`lb_owner_acquire`].
#[no_mangle]
pub unsafe extern "C" fn lb_owner_begin_use(
    handle: *mut LbOwner,
    engine: u32,
    token: *const u8,
    token_len: usize,
) -> i32 {
    // SAFETY: the caller guarantees a live handle, as documented on each
    // function below; a null pointer is checked by `as_mut` itself.
    let Some(owner) = (unsafe { handle.as_mut() }) else {
        return 0;
    };
    // SAFETY: the caller guarantees `token` is readable for `token_len` bytes.
    let Some(token) = (unsafe { token_slice(token, token_len) }) else {
        return 0;
    };
    i32::from(owner.inner.begin_use(engine, token))
}

/// # Safety
/// Same as [`lb_owner_acquire`].
#[no_mangle]
pub unsafe extern "C" fn lb_owner_end_use(
    handle: *mut LbOwner,
    engine: u32,
    token: *const u8,
    token_len: usize,
) -> i32 {
    // SAFETY: the caller guarantees a live handle, as documented on each
    // function below; a null pointer is checked by `as_mut` itself.
    let Some(owner) = (unsafe { handle.as_mut() }) else {
        return 0;
    };
    // SAFETY: the caller guarantees `token` is readable for `token_len` bytes.
    let Some(token) = (unsafe { token_slice(token, token_len) }) else {
        return 0;
    };
    i32::from(owner.inner.end_use(engine, token))
}

/// # Safety
/// Same as [`lb_owner_acquire`].
#[no_mangle]
pub unsafe extern "C" fn lb_owner_owns(
    handle: *mut LbOwner,
    engine: u32,
    token: *const u8,
    token_len: usize,
) -> i32 {
    // SAFETY: the caller guarantees a live handle, as documented on each
    // function below; a null pointer is checked by `as_mut` itself.
    let Some(owner) = (unsafe { handle.as_mut() }) else {
        return 0;
    };
    // SAFETY: the caller guarantees `token` is readable for `token_len` bytes.
    let Some(token) = (unsafe { token_slice(token, token_len) }) else {
        return 0;
    };
    i32::from(owner.inner.owns(engine, token))
}

/// # Safety
/// `handle` must come from [`lb_owner_new`]; `out` must be writable.
#[no_mangle]
pub unsafe extern "C" fn lb_owner_state(handle: *mut LbOwner, out: *mut LbOwnerState) -> i32 {
    // SAFETY: the caller guarantees a live handle, as documented on each
    // function below; a null pointer is checked by `as_mut` itself.
    let Some(owner) = (unsafe { handle.as_mut() }) else {
        return ERR_NULL_POINTER;
    };
    // SAFETY: the caller guarantees `out` is writable.
    let Some(out) = (unsafe { out.as_mut() }) else {
        return ERR_NULL_POINTER;
    };
    let state = owner.inner.state();
    out.has_holder = u32::from(state.has_holder);
    out.holder_engine = state.holder_engine;
    out.uses = state.uses;
    out.last_denied = state.last_denied;
    0
}

/// Copies the current lease token into `buf`. Returns the full length, so a
/// caller can grow and retry without losing the value.
///
/// # Safety
/// `buf` must be writable for `cap` bytes when non-null.
#[no_mangle]
pub unsafe extern "C" fn lb_owner_token(
    handle: *mut LbOwner,
    buf: *mut u8,
    cap: usize,
    out_len: *mut usize,
) -> i32 {
    // SAFETY: the caller guarantees a live handle, as documented on each
    // function below; a null pointer is checked by `as_mut` itself.
    let Some(owner) = (unsafe { handle.as_mut() }) else {
        return ERR_NULL_POINTER;
    };
    // SAFETY: the caller guarantees `out_len` is writable.
    let Some(out_len) = (unsafe { out_len.as_mut() }) else {
        return ERR_NULL_POINTER;
    };
    let token = owner.inner.token();
    *out_len = token.len();
    if buf.is_null() || cap == 0 {
        return 0;
    }
    let copy_len = token.len().min(cap);
    // SAFETY: `buf` is writable for `cap` bytes by the caller's contract.
    unsafe { std::ptr::copy_nonoverlapping(token.as_ptr(), buf, copy_len) };
    0
}

/// # Safety
/// `handle` must come from [`lb_owner_new`].
#[no_mangle]
pub unsafe extern "C" fn lb_owner_reset(handle: *mut LbOwner) -> i32 {
    // SAFETY: the caller guarantees a live handle, as documented on each
    // function below; a null pointer is checked by `as_mut` itself.
    let Some(owner) = (unsafe { handle.as_mut() }) else {
        return ERR_NULL_POINTER;
    };
    owner.inner.reset();
    0
}

#[cfg(test)]
mod owner_ffi_tests {
    use super::*;

    #[test]
    fn the_c_abi_forwards_ownership_exactly() {
        let handle = lb_owner_new();
        assert!(!handle.is_null());
        let token = b"lease-1";
        // SAFETY: the handle is live and the token outlives every call.
        unsafe {
            assert_eq!(
                lb_owner_acquire(handle, 0, token.as_ptr(), token.len()),
                OWNER_GRANTED
            );
            assert_eq!(
                lb_owner_acquire(handle, 0, token.as_ptr(), token.len()),
                OWNER_GRANTED
            );
            assert_eq!(
                lb_owner_acquire(handle, 1, token.as_ptr(), token.len()),
                OWNER_BUSY
            );
            assert_eq!(
                lb_owner_begin_use(handle, 0, token.as_ptr(), token.len()),
                1
            );
            assert_eq!(lb_owner_release(handle, 0, token.as_ptr(), token.len()), 0);
            assert_eq!(lb_owner_end_use(handle, 0, token.as_ptr(), token.len()), 1);
            assert_eq!(lb_owner_owns(handle, 1, token.as_ptr(), token.len()), 0);
            let mut state = LbOwnerState::default();
            assert_eq!(lb_owner_state(handle, &mut state), 0);
            assert_eq!(state.has_holder, 1);
            assert_eq!(state.holder_engine, 0);
            assert_eq!(state.uses, 0);
            assert_eq!(state.last_denied, 1);
            let mut length = 0usize;
            assert_eq!(
                lb_owner_token(handle, std::ptr::null_mut(), 0, &mut length),
                0
            );
            assert_eq!(length, token.len());
            let mut buffer = vec![0u8; length];
            assert_eq!(
                lb_owner_token(handle, buffer.as_mut_ptr(), buffer.len(), &mut length),
                0
            );
            assert_eq!(&buffer[..], token);
            assert_eq!(lb_owner_release(handle, 0, token.as_ptr(), token.len()), 1);
            assert_eq!(lb_owner_state(handle, &mut state), 0);
            assert_eq!(state.has_holder, 0);
            lb_owner_free(handle);
        }
    }

    #[test]
    fn null_handles_are_rejected_instead_of_dereferenced() {
        let token = b"x";
        // SAFETY: null handles are documented to be rejected.
        unsafe {
            assert_eq!(
                lb_owner_acquire(std::ptr::null_mut(), 0, token.as_ptr(), token.len()),
                ERR_NULL_POINTER
            );
            assert_eq!(
                lb_owner_release(std::ptr::null_mut(), 0, token.as_ptr(), token.len()),
                0
            );
            assert_eq!(
                lb_owner_state(std::ptr::null_mut(), std::ptr::null_mut()),
                ERR_NULL_POINTER
            );
            lb_owner_free(std::ptr::null_mut());
        }
    }
}
