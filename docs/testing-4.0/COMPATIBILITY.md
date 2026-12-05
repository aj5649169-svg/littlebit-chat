# Compatibility matrix

Everything marked **unverified** was not executed in this session; the source-level reason is given
so the next session can reproduce it.

## Toolchain

| Component | Version | State |
|---|---|---|
| compileSdk / targetSdk | 35 / 35 | unchanged |
| minSdk | 28 | unchanged; new `StorageManager.UUID_DEFAULT` use is API 26+ |
| AGP / Kotlin / Gradle | 8.7.3 / 2.0.21 / 8.10 (CI) | unchanged |
| NDK | 28.2.13676358 | unchanged; Rust target `aarch64-linux-android` matches `abiFilters` |
| Rust | 1.83.0 pinned (`rust/littlebit-core/rust-toolchain.toml`), MSRV 1.82 | new; unverified until `rust-core.yml` runs |
| ABI | `arm64-v8a` only | unchanged, intentional |

## New/changed dependencies

| Dependency | Version | Licence | Size | Reason |
|---|---|---|---|---|
| `androidx.exifinterface:exifinterface` | 1.3.7 | Apache-2.0 | ~40 KiB, no native code | `android.media.ExifInterface` misreads rotated JPEGs on API 28 (QD-034/035) |
| Rust crate `littlebit-core` | 4.1.0 (in-repo `Cargo.toml`; ABI `0x0004_0200`) | MIT (repo licence) | static archive, LTO+strip | policy core, no third-party crates |

## Format support

| Format / path | State | Note |
|---|---|---|
| GGUF v2/v3 ordinary quants | unverified | Kotlin `GgufHeader` unchanged; Rust validator is additive and mirrors its limits |
| LittleBit Q1_0 | unverified | untouched engine + patches |
| Vision `mmproj` | unverified | projector selection untouched; EXIF handling now uses the support library |
| MNN image bundles | unverified | untouched |
| MediaPipe TTS/ASR `.litertlm` | unverified | untouched |
| SAF model import | unverified | `Uri.parse` → `toUri()` is type-identical (`android.net.Uri`) |

## Behavioural compatibility of the P0 edits

| Edit | Behaviour preserved? |
|---|---|
| `prefs.edit { }` instead of `edit().apply()` | Yes — KTX `edit` always calls `apply()` (async commit), identical to before. The sampler batch remains one editor, so it is still a single atomic write. |
| `db.transaction { }` | Yes — `transaction` commits on normal completion and rolls back on throw, the same as the `try/finally` blocks it replaced, including the non-local `return`. |
| `isNullOrBlank()` → `isNotBlank()` | Yes — the property is a non-null `String`. |
| `Bitmap.scale` / `createBitmap` KTX | Yes — same `BitmapFactory`-backed implementation with `filter = true`. |
| `androidx.exifinterface` | Yes for API 28+; the support library is a superset of the platform parser and reads the same tags. |
| `getAllocatableBytes` | Yes, and stricter: it counts reclaimable cache, so a device that would have failed mid-copy now refuses earlier with a readable message. 0 still means unknown. |
| Thermal/foreground-service constants | Yes — `THERMAL_STATUS_MODERATE = 2`, `_SEVERE = 3`, `FOREGROUND_SERVICE_TYPE_SPECIAL_USE = 0x40000000` are stable platform values; the annotated functions were already total over `sdkInt`. |
| `proguard` protobuf keep scoping | **Risk noted.** Narrowed from all of `com.google.mediapipe.**` to members of `tasks.audio.**` and `proto.**`. Protobuf-lite generated code does not reflect over field names, so members-only keeping is sufficient; this must be confirmed by a release build + a TTS/ASR smoke test on device. If speech fails in release only, restore the broad rule and record why. |

## T44 GGUF structural check

The Rust validator (`model.rs`, `lb_gguf_inspect`) checks the parts that can be decided from a
bounded prefix without loading the model:

| Check | Enforced | Notes |
|---|---|---|
| Magic, GGUF v2/v3 | Yes | anything else is refused with a specific code |
| Tensor/metadata counts | Yes | capped at 1,000,000 tensors / 200,000 metadata entries |
| Metadata value types and string lengths | Yes | unknown types are refused, strings capped at 1 MiB |
| Duplicate metadata keys and tensor names | Yes | `-8` |
| Tensor dimensions (0, > 8 dims, > 2^40) | Yes | `-9` |
| Tensor type ordinal | Yes | `-12` above the stable range; unknown-but-plausible types are a warning |
| Tensor table offsets vs `general.alignment` | Yes | `-10` |
| Tensor payload inside the real file | Yes for known GGML types | custom types (Q1_0, TQ, MXFP4/NVFP4) report `tensor_bounds_checked=false` instead of guessing |
| Checked size arithmetic | Yes | `-11` on overflow |
| Prefix window vs real file | Yes | window ended first = `-7` (inconclusive); real file ended = `-2` (broken download) |
| Architecture / tokenizer / chat template / projector role | Yes | missing architecture is blocking for text; projector-as-text, text-as-projector and diffusion-as-text are blocking |
| `general.file_type` support | Yes | ordinary quants plus LittleBit Q1_0; retired/absent slots are refused |
| Runtime loadability (tensor values, KV layout, Vulkan/Mali kernels) | No | the pinned llama.cpp loader remains the authority; the pre-flight is additive |

Residual limits: a file can pass this check and still be rejected by llama.cpp, and a custom
quantization cannot have its payload bounds proven from the header alone. The check never runs the
model and never changes CPU/Vulkan selection; the existing Vulkan fallback in `ChatViewModel` is
unchanged.

## Not verified

No emulator, no physical device (Realme P3 Ultra / Mali or otherwise), no Vulkan run, no MNN run,
no speech run, no signed release APK. Those remain `NOT RUN` and must not be reported as working.
