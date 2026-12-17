# Pocket Station Android SDK 0.2.0

Vendored AAR: `pocketstation-sdk-0.2.0.aar` (3,516,451 bytes,
sha256 `86c739554e7929c86384d4dbee8ab266f5f6f2d9a11cbe38be51d62f5f39980f`).

- Upstream: <https://github.com/aj5649169-svg/poKet-station>, branch
  `feat/android-sdk-v0.2.0`, commit `0f34891`.
- Built by Pocket Station CI run
  [47690922090](https://github.com/aj5649169-svg/poKet-station/actions/runs/47690922090)
  (all four jobs green; artifacts `pocketstation-android-sdk`,
  `pocketstation-android-arm64`).
- License: MIT, see `licenses/pocket-station-MIT.txt`.
- Contents: Kotlin API (`org.pocketstation.sdk`), the pairing/discovery/relay
  networking layer, and `lib/arm64-v8a/libpocketstation_android.so` (8,632,040
  bytes) which embeds its own llama.cpp pin, ggml and HTTP server.
- Why a prebuilt artifact: the native library can only be produced by the
  Pocket Station NDK build, which is not part of this repository. The owning
  team authorized vendoring the CI-verified artifact; the repository's usual
  rule is to build native code from source.
- Verified before use: arm64-v8a only, every `PT_LOAD` segment 16 KiB aligned,
  and direct dependencies limited to liblog/libdl/libm/libc. It statically
  links its own libc++ (1,528 exported names) although this app ships
  `libc++_shared.so`, so the client loads the shared runtime before the SDK.
- It exports 8,043 global symbols, 614 of which `libllama_jni.so` also defined
  under a different llama.cpp pin. Duplicate ABI-incompatible definitions in
  one APK are a latent cross-binding hazard, so `libllama_jni.so` now hides
  everything except its JNI and `lb_*` entry points (`llama_jni.map`), and
  `verifyStandard*PocketStationPackaging` fails the build on any remaining
  overlap.

The dependency is `standardImplementation`, so the Offline edition never
packages the AAR, its permissions or its native code.
