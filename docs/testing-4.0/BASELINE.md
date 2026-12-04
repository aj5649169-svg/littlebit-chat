# Baseline (T40-BASE) — method and status

## Status: NOT RUN

No APK could be produced in this workspace (no JDK/SDK/NDK/Gradle, and AGENTS.md forbids installing
them). The signed release artifacts only exist when the `full-build` path runs on CI. Nothing in
this file is a measurement; it is the reproducible procedure and the questions to answer.

## What exists in the build today (read from source, not measured)

| Fact | Source |
|---|---|
| Release: R8 + resource shrinking enabled | `app/build.gradle.kts` `buildTypes.release` |
| Debug: no shrinking | same |
| Native libraries are extracted on install | `packaging.jniLibs.useLegacyPackaging = true` |
| One ABI: `arm64-v8a` | `defaultConfig.ndk.abiFilters` |
| 16 KiB ELF alignment required | `-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON` + `verifyOfflineSpeechPackaging` |
| Offline refuses network permissions | merged-manifest task `verifyOffline*Manifest` |
| Version: `versionCode 400`, `versionName "4.0.0"` | `defaultConfig` |

## Procedure (run on CI or an authorized host)

```bash
# 1. Build the four artefacts at the same commit
cd android-app
./gradlew :app:assembleOfflineRelease :app:assembleStandardRelease \
          :app:assembleOfflineDebug   :app:assembleStandardDebug \
          :app:testOfflineReleaseUnitTest :app:testStandardReleaseUnitTest

# 2. Record identity
sha256sum app/build/outputs/apk/*/*/*.apk

# 3. Breakdown by category (not one opaque size)
for apk in app/build/outputs/apk/*/*/*.apk; do
  echo "== $apk"
  unzip -l "$apk" | awk '/lib\//{n+=$1} END{print "native bytes:", n}'
  unzip -l "$apk" | awk '/classes.*\.dex/{n+=$1} END{print "dex bytes:", n}'
  unzip -l "$apk" | awk '/res\//{n+=$1} END{print "res bytes:", n}'
  unzip -l "$apk" | awk '/assets\//{n+=$1} END{print "assets bytes:", n}'
  unzip -l "$apk" | sort -k1 -n -r | head -20
done

# 4. Per-ABI library identity and alignment
unzip -p "$apk" lib/arm64-v8a/libllama_jni.so | sha256sum
$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-readelf -lW libllama_jni.so | grep LOAD

# 5. Permissions and installed size
$ANDROID_HOME/build-tools/35.0.0/aapt2 dump permissions "$apk"
adb shell dumpsys package com.littlebit.chat | grep -E 'versionName|codePath'
```

## Questions the numbers must answer

1. How much of the APK is the two native engines versus DEX, resources, fonts and assets? The
   "178 MB is animation" claim in the contract is explicitly unverified and must not be repeated
   without this table.
2. What does `useLegacyPackaging = true` cost in installed size versus `false`? It exists for load
   speed; measure both, keep 16 KiB alignment and every JNI export.
3. Does `material-icons-extended` contribute a measurable share of DEX? If yes, narrow the import
   set (it is used only for a handful of icons in `ui/components.kt`).
4. Is the Rust archive's contribution (expected a few hundred KiB, LTO'd, stripped) acceptable?
   `cargo build --release --target aarch64-linux-android && ls -l target/.../liblittlebit_core.a`
   reports the archive; the linked delta is measured from the APK diff.
5. Are symbols stripped in release while `SourceFile`/`LineNumberTable` survive for `last_crash.txt`?

## Proposed APK-workflow change (owner approval required)

AGENTS.md forbids editing `.github/workflows/` without scoped approval. The exact three-step
addition to `build-android-apk.yml`, before the Gradle step, is:

```yaml
      - name: Install Rust toolchain for the policy core
        uses: dtolnay/rust-toolchain@b3b07ba8b418998c39fb20f9d8b27520de0a4799 # stable
        with:
          toolchain: "1.83.0"
          targets: aarch64-linux-android

      - name: Build Rust policy core (arm64)
        working-directory: rust/littlebit-core
        run: cargo build --release --target aarch64-linux-android
```

After that, `CMakeLists.txt` links
`rust/littlebit-core/target/aarch64-linux-android/release/liblittlebit_core.a` automatically and
`verifyOfflineSpeechPackaging` re-checks alignment and the arm64-only rule across both `.so` files.
Nothing else in the workflow changes; the APK then contains the Rust core and
`RustCore.isAvailable` becomes true on device.
