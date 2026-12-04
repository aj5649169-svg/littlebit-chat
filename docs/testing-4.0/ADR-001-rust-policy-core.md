# ADR-001 — Rust as a policy core, not an inference engine

Status: accepted for Testing 4.0. Owner review requested before any release.

## Context

The application is Kotlin/Compose over a patched llama.cpp/mtmd (LittleBit Q1_0 + KleidiAI) and
MNN. Those engines are the numerical authority and are pinned by patches; replacing any of them
would be a multi-month regression. What is *not* well covered is deterministic policy: hardware
planning, memory accounting, token-window arithmetic, format validation, arbitration and benchmark
scoring. Those decisions are currently spread across Kotlin objects, are hard to test exhaustively,
and one of them (GGUF parsing) sits directly on untrusted input.

## Decision

Add one small Rust library, `rust/littlebit-core`, that owns policy only.

* **Crate layout:** logical modules `device`, `memory`, `context`, `stream`, `model`, `scheduler`,
  `bench`, plus a single `ffi` module. One library, not eight.
* **Linking:** `crate-type = ["staticlib", "rlib"]`, linked into the existing `libllama_jni.so`.
  No second `.so` (one more 500 KiB mapping and one more load path for no benefit), and no change
  to `useLegacyPackaging` or the 16 KiB alignment guarantees.
* **ABI:** a hand-written C ABI (`include/littlebit_core.h`, mirrored by the JNI shim). No `jni`
  crate, no `serde`, no async runtime — the entire policy surface is integers and fixed structs.
  This also means zero third-party crates, so no RustSec exposure and no extra licence notices.
* **Optionality:** `rust_bridge.cpp` is compiled unconditionally and every entry point returns
  "unavailable" when the archive is absent. Gradle does not invoke `cargo`; CMake links the archive
  if it exists. A checkout without a Rust toolchain therefore builds and behaves exactly as before,
  which is the contract's "keep a working fallback until proven" requirement.
* **CI:** `.github/workflows/rust-core.yml` installs the pinned 1.83.0 toolchain, runs
  `cargo fmt --check`, `cargo clippy -D warnings`, `cargo test`, builds the aarch64 static library
  and verifies both the exported C symbols and the JNI shim's symbol names.
* **Safety rules:** `panic = "abort"` in release so no unwinding crosses FFI; `unsafe` confined to
  `ffi`; `unsafe_op_in_unsafe_fn` and `undocumented_unsafe_blocks` denied; every untrusted parse is
  bounds-checked and returns `Result`.

## Consequences

Positive: one canonical, unit-tested policy implementation; identical results in tests and on
device; no dependency growth; no engine change; the Kotlin fallback keeps the app shippable at every
commit.

Negative / accepted risks:

* Two implementations exist while the archive is optional (`InferencePlanner.fallback` mirrors
  `device::plan`). Mitigated by pinning the same numbers in `InferencePlannerTest` and the Rust
  tests. When the Rust build is mandatory in every CI job, the fallback can be deleted.
* Cross-compiling Rust into the NDK build adds an artifact that must exist *before* Gradle runs.
  This is why the APK workflow change is proposed rather than assumed; until it lands the app runs
  the Kotlin policy.
* A future Rust dependency would need `cargo audit` and licence review in the same PR.

## Rejected alternatives

* **Rewrite inference in Rust** — would discard the patched Q1_0/KleidiAI work and violate the
  "preserve custom inference" requirement.
* **A separate `libpolicy.so`** — extra load path and alignment surface for no measurable gain.
* **Kotlin-only, no Rust** — leaves GGUF validation and budget arithmetic untestable at the level
  the contract requires, and gives no path to the T41/T45 policy work.
* **`jni` crate** — pulls a dependency tree for six functions whose signatures are already fixed by
  Kotlin.
