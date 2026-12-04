---
name: rust-policy-core
description: Write and review the LittleBit Rust policy core and its C ABI/JNI boundary — bounded parsing of untrusted model bytes, integer-safety, panic-free FFI, NDK static linking, and the optional-fallback contract. Use when editing rust/littlebit-core, rust_bridge.cpp, or any Kotlin bridge that calls native policy code.
---

# Rust policy core and its C ABI

Repository-local skill. Written because no vetted Android-Rust skill was available in this
workspace; every rule below comes from primary documentation (Rust Nomicon, Cargo Book, Android NDK
JNI tips, `std` docs). It is guidance, never proof of correctness.

## 1. Scope discipline

* Rust owns **decisions**, never inference. Numerical work stays in llama.cpp/mtmd and MNN.
* One crate (`rust/littlebit-core`), logical modules, one `ffi` module. Do not add a module that
  nothing calls; delete it or wire it.
* No third-party crates without, in the same change: licence review, `cargo audit` in CI, and a
  recorded reason. The current crate has none — keep it that way unless there is no alternative.

## 2. Untrusted input

Model files, projectors and imported archives are attacker-controlled.

* Every read goes through a cursor with `checked_add` bounds checks (`model.rs` is the reference).
* Never size an allocation from an untrusted field. Cap counts (`MAX_TENSORS`, `MAX_METADATA`) and
  reject beyond the cap with a specific error.
* Prefer `saturating_*` for byte arithmetic; a wrapped size is a memory-safety bug.
* Return `Result<_, Error>`; never `unwrap`, `expect`, slice-index or `panic!` on parsed data.
* Fuzz or property-test new parsers (`cargo test` at minimum; `cargo fuzz` when a parser grows).

## 3. FFI rules

* `#[repr(C)]` structs of plain integers only. No `String`, `Vec`, `Result` or trait object crosses
  the boundary. Outputs go through caller-owned out-parameters.
* Every entry point: validate pointers, return `0`/negative codes, and document `# Safety` for
  `unsafe extern "C" fn` (clippy `not_unsafe_ptr_arg_deref` will otherwise fire).
* `panic = "abort"` in the release profile. An unwind through a C frame is undefined behaviour.
* `unsafe` lives only in `ffi`; `#![deny(unsafe_op_in_unsafe_fn)]` and
  `#![deny(clippy::undocumented_unsafe_blocks)]` are enabled in `lib.rs`.
* Add a C header next to the Rust source and keep both in sync; the CI job greps the JNI shim for
  every symbol name.

## 4. Android integration

* Target `aarch64-linux-android` only, matching `abiFilters`; minSdk 28 (API 28). A 32-bit or
  x86_64 artifact is a regression, not a portability win.
* Link as a `staticlib` into the existing `libllama_jni.so`. Keep 16 KiB ELF alignment
  (`-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON`); re-verify with the packaging task.
* The JNI shim must compile **without** the archive: `#ifdef LITTLEBIT_RUST_CORE` around every call,
  and a defined fallback return. A missing symbol is a runtime `UnsatisfiedLinkError`.
* `System.loadLibrary` is called once; the bridge must tolerate being used before/after the engine
  loads it and must never throw from a static initializer.

## 5. Optionality and parity

* The Kotlin side must have a complete fallback and must behave identically when the core is
  absent. Mirror constants exactly and pin them with tests on both sides.
* Never let "Rust unavailable" mean "reject the model": a check that did not run returns success.
* Record in the ledger which path actually executed (CI without Rust, or a device with it).

## 6. Review checklist

- [ ] `cargo fmt --check`, `cargo clippy --all-targets -- -D warnings`, `cargo test` clean.
- [ ] No `unwrap`/`expect`/`panic!` on parsed input; no unchecked arithmetic on sizes.
- [ ] Every `unsafe` block has a `// SAFETY:` note and a `# Safety` doc on the function.
- [ ] C header and `ffi.rs` agree; JNI names match `Java_<package>_<Class>_<method>`.
- [ ] Kotlin bridge returns `null`/`0` when unavailable; no `UnsatisfiedLinkError` path.
- [ ] ProGuard keeps the bridge class and its native methods.
- [ ] `rust-core.yml` covers the crate; the APK workflow only links an archive it built.
