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

pub const ERR_NULL_POINTER: i32 = -1;
pub const ERR_TRUNCATED: i32 = -2;
pub const ERR_BAD_MAGIC: i32 = -3;
pub const ERR_VERSION: i32 = -4;
pub const ERR_COUNTS: i32 = -5;
pub const ERR_METADATA: i32 = -6;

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

/// Validate a GGUF header window.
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
            let code = match error {
                model::GgufError::Truncated => ERR_TRUNCATED,
                model::GgufError::BadMagic => ERR_BAD_MAGIC,
                model::GgufError::UnsupportedVersion(_) => ERR_VERSION,
                model::GgufError::TooManyTensors(_) | model::GgufError::TooManyMetadata(_) => {
                    ERR_COUNTS
                }
                _ => ERR_METADATA,
            };
            out.status = code;
            code
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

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

    #[test]
    fn kv_bytes_abi_matches_module() {
        assert_eq!(lb_kv_bytes(32, 8, 128, 4096, 0), 512 * 1024 * 1024);
        assert_eq!(lb_kv_bytes(0, 0, 0, 0, 0), 0);
    }
}
