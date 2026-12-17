import com.android.build.api.artifact.SingleArtifact
import java.io.File
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory
import org.gradle.api.file.Directory
import org.gradle.api.file.RegularFile
import org.gradle.api.provider.Provider

// CI exports GITHUB_SHA for every workflow run; PR runs set it to the temporary
// merge commit, so GITHUB_HEAD_SHA (the branch revision actually built) wins
// when present. Local builds fall back to a literal so BuildConfig always has a
// value.
val sourceCommit = providers.environmentVariable("GITHUB_HEAD_SHA")
    .orElse(providers.environmentVariable("GITHUB_SHA"))
    .map { it.take(12) }
    .orElse("local")

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Only hand CMake a compiler launcher when ccache is actually installed, so
// local builds without ccache keep compiling with the NDK compiler directly.
val ccacheOnPath = System.getenv("PATH").orEmpty()
    .split(File.pathSeparatorChar)
    .filter { it.isNotBlank() }
    .any { dir ->
        listOf("ccache", "ccache.exe").any { name ->
            File(dir, name).let { it.isFile && it.canExecute() }
        }
    }

android {
    namespace = "com.littlebit.chat"
    compileSdk = 35

    val releaseStore = System.getenv("ANDROID_RELEASE_STORE_FILE")
    if (!releaseStore.isNullOrBlank()) {
        signingConfigs.create("distribution") {
            storeFile = file(releaseStore)
            storePassword = System.getenv("ANDROID_RELEASE_STORE_PASSWORD")
            keyAlias = System.getenv("ANDROID_RELEASE_KEY_ALIAS")
            keyPassword = System.getenv("ANDROID_RELEASE_KEY_PASSWORD")
        }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("distribution")
        }
    }

    flavorDimensions += "network"
    productFlavors {
        create("offline") {
            dimension = "network"
            buildConfigField("boolean", "WEB_SEARCH", "false")
            buildConfigField("boolean", "OFFLINE", "true")
        }
        create("standard") {
            dimension = "network"
            applicationIdSuffix = ".standard"
            buildConfigField("boolean", "WEB_SEARCH", "true")
            buildConfigField("boolean", "OFFLINE", "false")
        }
    }

    defaultConfig {
        applicationId = "com.littlebit.chat"
        minSdk = 28          // matches -DANDROID_PLATFORM=android-28 in scripts/build-android.sh
        targetSdk = 35
        // Keep the version code higher than the previous build (320).
        versionCode = 400
        versionName = "4.0.0"
        buildConfigField("String", "SOURCE_COMMIT", "\"${sourceCommit.get()}\"")

        ndk {
            // Native engine is arm64-only: KleidiAI kernels + LittleBit path are built for arm64-v8a.
            abiFilters += listOf("arm64-v8a")
        }

        externalNativeBuild {
            cmake {
                cppFlags += listOf("-O3", "-fvisibility=hidden")
                arguments += listOf(
                    "-DANDROID_STL=c++_shared",
                    "-DCMAKE_BUILD_TYPE=Release",
                    "-DGGML_VULKAN=ON",
                    // 16 KiB ELF LOAD alignment for Android 15/16 16 KiB-page devices.
                    // NDK r28 defaults this on; keep it explicit so the requirement
                    // survives an NDK downgrade.
                    "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON",
                )
                if (ccacheOnPath) {
                    arguments += listOf(
                        "-DCMAKE_C_COMPILER_LAUNCHER=ccache",
                        "-DCMAKE_CXX_COMPILER_LAUNCHER=ccache",
                    )
                }
                val vulkanSdk = System.getenv("VULKAN_SDK")
                val vulkanInclude = System.getenv("VULKAN_INCLUDE_DIR")
                    ?: vulkanSdk?.let { "$it/include" }
                val glslc = System.getenv("VULKAN_GLSLC_EXECUTABLE")
                    ?: vulkanSdk?.let { "$it/bin/glslc" }
                val ndkRoot = System.getenv("ANDROID_NDK_HOME")
                    ?: System.getenv("ANDROID_NDK_ROOT")
                val ndkHost = when {
                    System.getProperty("os.name").lowercase().contains("win") -> "windows-x86_64"
                    System.getProperty("os.name").lowercase().contains("mac") -> "darwin-x86_64"
                    else -> "linux-x86_64"
                }
                val ndkSysroot = ndkRoot?.let {
                    "$it/toolchains/llvm/prebuilt/$ndkHost/sysroot"
                }
                if (vulkanInclude != null) {
                    arguments += "-DVulkan_INCLUDE_DIR=$vulkanInclude"
                }
                if (glslc != null) {
                    arguments += "-DVulkan_GLSLC_EXECUTABLE=$glslc"
                }
                if (ndkSysroot != null) {
                    arguments += "-DVulkan_LIBRARY=$ndkSysroot/usr/lib/aarch64-linux-android/28/libvulkan.so"
                }
            }
        }
    }

    // Keep in sync with .github/workflows/build-android-apk.yml (sdkmanager ndk;28.2.13676358).
    // NDK r28+ produces 16 KiB-aligned arm64 .so files by default.
    ndkVersion = "28.2.13676358"

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        jniLibs {
            // Extract native libs on install: faster System.loadLibrary for the multi-MB engine.
            useLegacyPackaging = true
            pickFirsts += "**/libc++_shared.so"
        }
    }
}

val verifyDistributionSigning by tasks.registering {
    doLast {
        val required = listOf("ANDROID_RELEASE_STORE_FILE", "ANDROID_RELEASE_STORE_PASSWORD",
            "ANDROID_RELEASE_KEY_ALIAS", "ANDROID_RELEASE_KEY_PASSWORD")
        val missing = required.filter { System.getenv(it).isNullOrBlank() }
        check(missing.isEmpty()) { "Release signing requires: ${missing.joinToString()}" }
        check(file(System.getenv("ANDROID_RELEASE_STORE_FILE")).isFile) { "Distribution keystore file is missing" }
    }
}
// AGP schedules release pre-build tasks in debug-only builds too, so gate the
// release artifact tasks instead: only signed builds need the distribution secrets.
tasks.matching { it.name.endsWith("Release") && (it.name.startsWith("assemble") || it.name.startsWith("bundle")) }
    .configureEach { dependsOn(verifyDistributionSigning) }

// The signed APK workflow invokes assembleRelease. Run the JVM regression suite
// on that entry point so a failed test cannot produce a distribution artifact.
tasks.matching { it.name.endsWith("Release") && it.name.startsWith("assemble") }.configureEach { dependsOn("testOfflineDebugUnitTest", "testStandardDebugUnitTest") }

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.mockito:mockito-core:5.14.2")
    implementation(project(":image-runtime"))
    // Pocket Station distributed inference (optional, off by default).
    // The AAR is the v0.2.0 artifact built and tested by the Pocket Station CI
    // run 47690922090 (Kotlin 2.0.21, NDK 28.2, arm64-v8a, 16 KiB-aligned).
    // It is a standardImplementation on purpose: the Offline edition never sees
    // its manifest permissions, service or native library. Its lib exports the
    // llama/ggml symbols of a different llama.cpp pin, so libllama_jni.so is
    // restricted to its JNI entry points (see llama_jni.map) and
    // verifyStandardPocketStationPackaging fails the build if the two dynamic
    // symbol tables ever collide again.
    // Flavor configurations only exist after productFlavors is evaluated, so
    // the Kotlin DSL has no generated `standardImplementation` accessor here.
    add("standardImplementation", files("libs/pocketstation-sdk-0.2.0.aar"))
    // 1.23.2 is the first release patched for CVE-2026-75140 (XmlTreeBuilder
    // namespace-map memory exhaustion) and includes the CVE-2026-71497 Cleaner
    // fix from 1.23.1. The standard flavor only parses search-result HTML.
    add("standardImplementation", "org.jsoup:jsoup:1.23.2")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.3")
    // MainActivity uses viewModel() from lifecycle-viewmodel-compose; no
    // lifecycle-runtime-ktx extension (lifecycleScope/repeatOnLifecycle) is
    // referenced anywhere in the app, so the direct artifact is unnecessary.
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")
    // Vision preprocessing reads EXIF orientation through the support library:
    // android.media.ExifInterface misreads rotated JPEGs on API 28 and is not
    // the supported API surface. Apache-2.0, ~40 KiB, no native code.
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    // Neural read-aloud (Kokoro) and dictation (Parakeet) through MediaPipe's
    // audio tasks, approved under AGENTS.md section 4. Models are imported by
    // the user as local .litertlm files; nothing is downloaded at runtime.
    // The AAR ships arm64-v8a JNI built for 16 KiB pages, and its
    // datatransport transitive merges network permissions that the offline
    // flavor manifest removes (see src/offline/AndroidManifest.xml).
    implementation("com.google.mediapipe:tasks-audio:1.2.0")
    constraints {
        implementation("com.google.guava:guava:33.7.2-android") {
            because("MediaPipe uses the Android variant; this version fixes GHSA-xxph-c9ww-hj94 and earlier Guava advisories")
        }
        implementation("com.google.protobuf:protobuf-javalite:4.27.5") {
            because("The 4.x Lite runtime fixes GHSA-735f-pc8j-v9w8 and supports MediaPipe's 4.26-generated code")
        }
    }
}

/**
 * Fails the build when a dependency merges a network permission into the
 * Offline edition. MediaPipe's tasks-core pulls
 * com.google.android.datatransport:transport-backend-cct, which declares
 * INTERNET and ACCESS_NETWORK_STATE; the offline flavor manifest removes both.
 */
fun registerOfflineNetworkPermissionCheck(taskName: String, manifest: Provider<RegularFile>) =
    tasks.register(taskName) {
        inputs.file(manifest)
        doLast {
            val document = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
                .newDocumentBuilder().parse(manifest.get().asFile)
            val nodes = document.getElementsByTagName("*")
            for (i in 0 until nodes.length) {
                val node = nodes.item(i)
                if (node.nodeName.startsWith("uses-permission")) {
                    val name = node.attributes.getNamedItemNS("http://schemas.android.com/apk/res/android", "name")?.nodeValue
                    check(name !in setOf("android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE")) {
                        "Forbidden network permission in merged manifest: $name"
                    }
                    check(name != "android.permission.NEARBY_WIFI_DEVICES") {
                        "Pocket Station discovery permission leaked into the Offline manifest"
                    }
                }
                if (node.nodeName == "service") {
                    val name = node.attributes.getNamedItemNS("http://schemas.android.com/apk/res/android", "name")?.nodeValue
                    check(name != "org.pocketstation.sdk.PocketStationService") {
                        "Pocket Station service leaked into the Offline manifest"
                    }
                }
            }
        }
    }

/** Defined global symbols of an ELF64 little-endian shared object. */
fun elfDefinedGlobalSymbols(so: File): Set<String> {
    val bytes = so.readBytes()
    check(bytes.size >= 64 && bytes[0] == 0x7f.toByte() && bytes[1] == 'E'.code.toByte() &&
        bytes[2] == 'L'.code.toByte() && bytes[3] == 'F'.code.toByte() && bytes[4] == 2.toByte()) {
        "${so.name} is not an ELF64 shared object"
    }
    fun u16(offset: Int): Int = (bytes[offset].toInt() and 0xff) or ((bytes[offset + 1].toInt() and 0xff) shl 8)
    fun u32(offset: Int): Long = u16(offset).toLong() or (u16(offset + 2).toLong() shl 16)
    fun u64(offset: Int): Long = u32(offset) or (u32(offset + 4) shl 32)
    fun cString(offset: Long): String {
        val start = offset.toInt()
        var end = start
        while (end < bytes.size && bytes[end] != 0.toByte()) end++
        return String(bytes, start, end - start, Charsets.UTF_8)
    }
    val shoff = u64(0x28)
    val shentsize = u16(0x3a)
    val shnum = u16(0x3c)
    data class Section(val type: Long, val offset: Long, val size: Long, val link: Int, val entsize: Long)
    val sections = (0 until shnum).map { index ->
        val base = (shoff + index.toLong() * shentsize).toInt()
        check(base >= 0 && base + 64 <= bytes.size) { "${so.name} has a truncated section table" }
        Section(u32(base + 4), u64(base + 0x18), u64(base + 0x20), u32(base + 0x28).toInt(), u64(base + 0x38))
    }
    val result = linkedSetOf<String>()
    sections.filter { it.type == 11L }.forEach { dynsym ->
        val strtab = sections.getOrNull(dynsym.link)
            ?: error("${so.name} dynamic symbol table has no string table")
        val entrySize = dynsym.entsize.takeIf { it > 0 } ?: 24L
        var offset = dynsym.offset
        val end = dynsym.offset + dynsym.size
        while (offset + entrySize <= end) {
            val base = offset.toInt()
            val name = cString(strtab.offset + u32(base))
            val info = bytes[base + 4].toInt() and 0xff
            val shndx = u16(base + 6)
            // STB_GLOBAL (1) and defined (not SHN_UNDEF) can preempt another
            // library's own definition in Android's shared local group.
            if (shndx != 0 && (info shr 4) == 1 && name.isNotEmpty()) result += name
            offset += entrySize
        }
    }
    return result
}

/**
 * Fails a Standard APK build when LittleBit's and Pocket Station's native
 * libraries define the same global symbol. Two llama.cpp revisions in one APK
 * produce duplicate, ABI-incompatible definitions of the same ggml/llama names;
 * an undefined reference would bind to whichever copy the linker reaches first,
 * silently, so this compares the dynamic symbol tables of the packaged .so
 * files. The JNI loader hooks are excluded: every JNI library defines them and
 * the JVM resolves them per library handle.
 */
fun registerStandardPocketStationPackagingCheck(taskName: String, apkDirectory: Provider<Directory>) =
    tasks.register(taskName) {
        inputs.dir(apkDirectory)
        doLast {
            val apk = apkDirectory.get().asFile.listFiles()
                ?.singleOrNull { it.isFile && it.name.endsWith(".apk") }
                ?: error("Expected exactly one APK in ${apkDirectory.get().asFile}")
            ZipFile(apk).use { zip ->
                val names = zip.entries().asSequence().map { it.name }.toSet()
                val pocketEntry = "lib/arm64-v8a/libpocketstation_android.so"
                val llamaEntry = "lib/arm64-v8a/libllama_jni.so"
                check(pocketEntry in names) { "${apk.name} is missing $pocketEntry" }
                check(llamaEntry in names) { "${apk.name} is missing $llamaEntry" }
                fun extract(entry: String): File {
                    val copy = File.createTempFile("verify", ".so")
                    zip.getInputStream(zip.getEntry(entry)).use { input ->
                        copy.outputStream().use(input::copyTo)
                    }
                    return copy
                }
                val pocket = extract(pocketEntry)
                val llama = extract(llamaEntry)
                try {
                    val aligns = elfLoadAlignments(pocket)
                    check(aligns.isNotEmpty()) { "$pocketEntry has no PT_LOAD segment" }
                    check(aligns.all { it >= 0x4000 }) {
                        "$pocketEntry is not 16 KiB aligned (p_align=$aligns)"
                    }
                    // Every JNI library defines the loader hooks, and the JVM
                    // resolves them per handle, so they are not interposable
                    // engine symbols. Everything else must be disjoint.
                    val jniLifecycle = setOf("JNI_OnLoad", "JNI_OnUnload")
                    val overlap = (elfDefinedGlobalSymbols(pocket) intersect elfDefinedGlobalSymbols(llama)) -
                        jniLifecycle
                    check(overlap.isEmpty()) {
                        "${apk.name}: ${overlap.size} global symbol(s) are defined by both " +
                            "libpocketstation_android.so and libllama_jni.so, so one engine can " +
                            "silently call the other's kernels: ${overlap.take(20)}"
                    }
                } finally {
                    pocket.delete()
                    llama.delete()
                }
            }
        }
    }

fun registerOfflinePocketStationAbsenceCheck(taskName: String, apkDirectory: Provider<Directory>) =
    tasks.register(taskName) {
        inputs.dir(apkDirectory)
        doLast {
            val apk = apkDirectory.get().asFile.listFiles()
                ?.singleOrNull { it.isFile && it.name.endsWith(".apk") }
                ?: error("Expected exactly one APK in ${apkDirectory.get().asFile}")
            ZipFile(apk).use { zip ->
                val entries = zip.entries().asSequence().map { it.name }.toList()
                check(entries.none { it.contains("pocketstation", ignoreCase = true) }) {
                    "${apk.name} contains Pocket Station content: " +
                        entries.filter { it.contains("pocketstation", ignoreCase = true) }
                }
            }
        }
    }

/** Returns the p_align of every PT_LOAD segment in an ELF64 shared object. */
fun elfLoadAlignments(so: File): List<Long> {
    val bytes = so.readBytes()
    check(bytes.size >= 64 && bytes[0] == 0x7f.toByte() && bytes[1] == 'E'.code.toByte() &&
        bytes[2] == 'L'.code.toByte() && bytes[3] == 'F'.code.toByte() && bytes[4] == 2.toByte()) {
        "${so.name} is not an ELF64 shared object"
    }
    fun u16(offset: Int): Int = (bytes[offset].toInt() and 0xff) or ((bytes[offset + 1].toInt() and 0xff) shl 8)
    fun u32(offset: Int): Long = u16(offset).toLong() or (u16(offset + 2).toLong() shl 16)
    fun u64(offset: Int): Long = u32(offset) or (u32(offset + 4) shl 32)
    val phoff = u64(0x20)
    val phentsize = u16(0x36)
    val phnum = u16(0x38)
    return (0 until phnum).mapNotNull { index ->
        val base = (phoff + index.toLong() * phentsize).toInt()
        check(base >= 0 && base + 56 <= bytes.size) { "${so.name} has a truncated program header table" }
        if (u32(base) == 1L) u64(base + 48) else null
    }
}

/**
 * Checks the packaged Offline APK for the native speech payload: arm64-only
 * libraries, both MediaPipe JNI libraries and 16 KiB page alignment on every
 * PT_LOAD segment. The APK workflow runs this for the debug build as well, so a
 * pull request catches packaging regressions before a signed build exists.
 */
fun registerOfflineSpeechPackagingCheck(apkDirectory: Provider<Directory>) =
    tasks.register("verifyOfflineSpeechPackaging") {
        inputs.dir(apkDirectory)
        doLast {
            val apk = apkDirectory.get().asFile.listFiles()
                ?.singleOrNull { it.isFile && it.name.endsWith(".apk") }
                ?: error("Expected exactly one APK in ${apkDirectory.get().asFile}")
            ZipFile(apk).use { zip ->
                val names = zip.entries().asSequence().map { it.name }.toList()
                val libs = names.filter { it.startsWith("lib/") }
                check(libs.isNotEmpty()) { "${apk.name} contains no native libraries" }
                val foreign = libs.filterNot { it.startsWith("lib/arm64-v8a/") }
                check(foreign.isEmpty()) { "${apk.name} ships non-arm64 libraries: $foreign" }
                listOf("libmediapipe_tasks_audio_jni.so", "libmediapipe_tasks_jni.so").forEach { lib ->
                    check("lib/arm64-v8a/$lib" in names) { "${apk.name} is missing lib/arm64-v8a/$lib" }
                }
                libs.filter { it.endsWith(".so") }.forEach { entry ->
                    val copy = File.createTempFile("elf", ".so")
                    try {
                        zip.getInputStream(zip.getEntry(entry)).use { input -> copy.outputStream().use(input::copyTo) }
                        val aligns = elfLoadAlignments(copy)
                        check(aligns.isNotEmpty()) { "$entry has no PT_LOAD segment" }
                        check(aligns.all { it >= 0x4000 }) { "$entry is not 16 KiB aligned (p_align=$aligns)" }
                    } finally {
                        copy.delete()
                    }
                }
            }
        }
    }

androidComponents.onVariants(androidComponents.selector().withBuildType("release").withFlavor("network" to "offline")) { variant ->
    val offlineCheck = registerOfflineNetworkPermissionCheck(
        "verifyOfflineReleaseManifest",
        variant.artifacts.get(SingleArtifact.MERGED_MANIFEST),
    )
    tasks.matching { it.name.endsWith("Release") && it.name.startsWith("assemble") }.configureEach { dependsOn(offlineCheck) }
}

// The pull-request workflow assembles the debug APK only, so the permission and
// packaging guarantees are enforced there too: debug output is what reviewers
// install, and it must match the release contract.
androidComponents.onVariants(androidComponents.selector().withBuildType("debug").withFlavor("network" to "offline")) { variant ->
    val manifestCheck = registerOfflineNetworkPermissionCheck(
        "verifyOfflineDebugManifest",
        variant.artifacts.get(SingleArtifact.MERGED_MANIFEST),
    )
    val packagingCheck = registerOfflineSpeechPackagingCheck(variant.artifacts.get(SingleArtifact.APK))
    val absenceCheck = registerOfflinePocketStationAbsenceCheck(
        "verifyOfflineDebugHasNoPocketStation",
        variant.artifacts.get(SingleArtifact.APK),
    )
    tasks.matching { it.name == "assembleOfflineDebug" }.configureEach {
        dependsOn(manifestCheck, packagingCheck, absenceCheck)
    }
}

// Pocket Station is Standard-only. Its packaging gate runs before either
// Standard APK is considered built, so a symbol collision or a classpath leak
// can never reach a downloadable artifact.
androidComponents.onVariants(androidComponents.selector().withFlavor("network" to "standard")) { variant ->
    // Variant.buildType is nullable (test components have none), so go through
    // orEmpty() before capitalising it for the task name.
    val suffix = variant.buildType.orEmpty().replaceFirstChar { it.uppercase() }
    val packagingCheck = registerStandardPocketStationPackagingCheck(
        "verifyStandard${suffix}PocketStationPackaging",
        variant.artifacts.get(SingleArtifact.APK),
    )
    tasks.matching { it.name == "assembleStandard$suffix" }.configureEach {
        dependsOn(packagingCheck)
    }
}

androidComponents.onVariants(
    androidComponents.selector().withBuildType("release").withFlavor("network" to "offline"),
) { variant ->
    val absenceCheck = registerOfflinePocketStationAbsenceCheck(
        "verifyOfflineReleaseHasNoPocketStation",
        variant.artifacts.get(SingleArtifact.APK),
    )
    tasks.matching { it.name == "assembleOfflineRelease" }.configureEach {
        dependsOn(absenceCheck)
    }
}
