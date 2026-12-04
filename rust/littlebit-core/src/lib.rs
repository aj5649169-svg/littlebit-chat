//! LittleBit Chat deterministic policy core (Testing 4.0).
//!
//! Scope, deliberately narrow: this crate owns *decisions*, not inference.
//! Numerical work stays in the patched C/C++ engines (llama.cpp/mtmd and MNN);
//! Kotlin/Compose keeps the UI, lifecycle and storage. What moves here is the
//! logic that must be identical on every run and cheap to test: hardware
//! planning, memory budgeting, token-window arithmetic, GGUF validation,
//! streaming/UTF-8 boundary handling, operation arbitration and benchmark
//! scoring.
//!
//! Rules for this crate:
//! * No third-party crates (no async runtime, no serde, no `jni` crate). The
//!   JNI surface is a thin C++ shim over the `ffi` C ABI in this crate.
//! * No panics on untrusted input: every parse is bounds-checked and returns a
//!   `Result`. `panic = "abort"` in release keeps unwinding away from FFI.
//! * `unsafe` is confined to `ffi` and documented there.
//! * Pure functions: no globals, no hidden state, no logging.

#![deny(unsafe_op_in_unsafe_fn)]
#![deny(clippy::undocumented_unsafe_blocks)]
#![warn(missing_debug_implementations)]

pub mod bench;
pub mod context;
pub mod device;
pub mod ffi;
pub mod memory;
pub mod model;
pub mod scheduler;
pub mod stream;

/// ABI version exposed to Kotlin via `RustCore.version`.
///
/// Encoded as major<<16 | minor<<8 | patch so a Kotlin build can refuse a
/// native core it does not understand instead of silently misbehaving.
pub const ABI_VERSION: u32 = 0x00_04_01_00;

/// Returns the ABI version. Kept as a free function so the test suite can pin
/// it and a caller cannot accidentally read a stale `static`.
pub const fn abi_version() -> u32 {
    ABI_VERSION
}

#[cfg(test)]
mod tests {
    #[test]
    fn abi_version_is_stable() {
        assert_eq!(super::abi_version(), 0x0004_0100);
    }
}
