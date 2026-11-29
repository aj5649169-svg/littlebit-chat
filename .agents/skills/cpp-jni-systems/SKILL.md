---
name: cpp-jni-systems
description: C++ and Android JNI/NDK rules for LittleBit Chat's llama.cpp and stable-diffusion.cpp engines, covering llama_jni.cpp, sd_jni.cpp, LlamaJni.kt, SdNative.kt, CMakeLists.txt, exports.map, patches, GGUF or sd model loading, sampling, KV cache, Vulkan/GPU offload and packaged .so files.
---

# C++ & JNI systems

Two native engines in one APK. Breaking a rule below gives a green Kotlin build and a
crashing or unshippable release. CI is the compiler — no local builds.

## 1. Kotlin ↔ C++ signature parity

`Java_com_littlebit_chat_engine_LlamaJni_<name>` must match `external fun <name>` exactly.
The linker does not check this; a mismatch is `UnsatisfiedLinkError` at first call.

- Parameter changes land on **both sides in the same commit**. Never land a Kotlin
  signature first.
- Return codes are ABI: `0` finished, `1` stopped, `2` context full, `-1` error
  (`GenerateResult.STATUS_*`). Never renumber.
- Callback objects resolve by `GetMethodID`: method name and arity are frozen.
- `LlamaEngine` is the only caller of `LlamaJni`; UI never calls it directly.
- New native entry points must tolerate a concurrent `nativeUnload`/`stop()`.

## 2. Memory and ownership

- RAII for every resource; Rule of Zero by default, Rule of Five only when a resource
  must be managed. No naked `new`/`delete`, no owning raw pointer parameters.
- Bind lifetimes to the object, not to a code path — no manual `free` on early returns.
- Check every JNI allocation: `GetStringUTFChars`/`GetByteArrayElements` can return
  null; `GetByteArrayRegion` must be bounds-checked against `GetArrayLength`.
- Check `env->ExceptionCheck()` after each JNI call; never let a C++ exception cross a
  `JNIEXPORT` boundary — catch it and `env->ThrowNew`.
- Cache `JavaVM*`, promote cross-thread objects with `NewGlobalRef`, free with
  `DeleteGlobalRef` after stopping workers. Never store a raw local ref or `JNIEnv*`
  in a global.
- Never pass a file **path** across JNI. Pass a duplicated descriptor (`dup(fd)`) from
  a `ParcelFileDescriptor`; native code never `close()`s a descriptor it does not own.

## 3. Locks, cancellation and progress

- One lock owner per engine context. Document the order when two locks are needed and
  never invert it.
- **Never hold a blocking render/inference lock across a cancellation point.** A
  `stop()` that waits on the render lock while the render loop waits on cancellation
  deadlocks the app.
- Release locks and buffers in `finally`-equivalent (RAII guard) paths, including the
  path where `new_sd_ctx`/model load never completed.
- Progress phases are monotonic: `Loading weights` → `Encoding prompt` → `Step X / Y` →
  `Decoding VAE`. Account for `Steps * Denoise` in img2img/inpaint. Never emit a lower
  step than already reported.
- Cancellation is cooperative: check the stop flag between steps, not mid-kernel.

## 4. GPU / Vulkan / Mali safety

- Probe capability, then fall back to CPU. A missing/unsupported backend must degrade,
  never crash or produce a silently blank image.
- Treat driver OOM as a recoverable error: free the context, report it, allow retry.
- Never assume a layer count is accepted; read back the actual offloaded count.
- Keep flash-attention and mmap defaults conservative; a slower load beats a crash on
  Mali/Xclipse.

## 5. Engine isolation and packaging

- `stable-diffusion.cpp` links only into `libsd_jni.so`. It must never appear in
  `target_link_libraries(llama_jni …)`.
- `sd_jni` keeps `-fvisibility=hidden`, `-Wl,--exclude-libs,ALL`, `-Wl,-Bsymbolic` and
  the `exports.map` version script. Every new C export goes in `exports.map` or it is
  hidden and JNI lookup fails.
- Load `libsd_jni.so` lazily from `SdNative`; never at process start.
- NDK stays `28.2.13676358` in both `build.gradle.kts` and the workflow; keep
  `-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON`. Every packaged arm64 `.so` needs 16 KiB
  ELF `LOAD` alignment — never vendor a prebuilt `.so` or `jniLibs/` blob.
- Engines are separate `.so` files on purpose: merging them reintroduces duplicate
  ggml symbols and allocator conflicts.

## 6. Submodule and patches

- `third_party/llama.cpp` stays at `6aee508`. Never hand-edit it; never bump the pin to
  dodge a failing patch — rebase the patch instead.
- `patches/0001-littlebit.diff` and `patches/0002-android-saf-fd.diff` must apply and
  reverse-check cleanly, in filename order. Do not rename or renumber them.
- `KvCacheStore.LLAMA_COMMIT` must keep matching the pin or every saved KV cache
  silently invalidates.

## 7. Static pre-push checklist

1. `grep -n 'Java_com_littlebit_chat_engine_LlamaJni_' llama_jni.cpp` matches the
   `external fun` list in `LlamaJni.kt`, in order.
2. No new symbol crossed into the wrong CMake target.
3. `exports.map` covers every new `sd_jni` export.
4. Each patch in `patches/` passes `git apply --check` on the pristine submodule, or
   `git apply --reverse --check` when it is already applied, in filename order.
5. Kotlin callers compile against both flavors.
