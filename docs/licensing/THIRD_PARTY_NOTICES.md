# Third-party licenses, model licenses and contributor ownership

Audit date: 2 December 2026. Repository revision: `686a0d7`
(`repair/offline-speech-image-save`).

This is an engineering audit, not legal advice. It records what the repository
actually builds, links or asks the user to download. License texts must be
included with any binary distribution.

## 1. Components compiled into the app

| Component | Version / pin | License | How it is used | Redistribution note |
| :--- | :--- | :--- | :--- | :--- |
| llama.cpp | `6aee50801d091f78b3baacd505f5e95d8e8f6838` | MIT | Statically linked into `libllama_jni.so`; chat, sampling and vision (`mtmd`) | Include the MIT copyright and permission notice. |
| Alibaba MNN | `7e3c6fb5225d3ccf22807ee641332669df34650d` (3.6.2) | Apache-2.0 | Statically linked into `libsd_jni.so`; Image Studio | Include the Apache-2.0 text and any upstream `NOTICE` file. |
| Arm KleidiAI | Bundled in the pinned llama.cpp (`GGML_CPU_KLEIDIAI=ON`) | Apache-2.0 | CPU quantized matmul kernels inside `libllama_jni.so` | Covered by the llama.cpp distribution; retain its license notices. |
| MediaPipe `tasks-audio` | `1.2.0` | Apache-2.0 | Kokoro TTS and Parakeet ASR AAR + JNI | Include the Apache-2.0 text and MediaPipe notices. |
| jsoup | `1.23.2` | MIT | Standard edition only; search-result HTML parsing | Include the MIT notice. |
| AndroidX / Jetpack Compose | Compose BOM `2024.12.01`; core-ktx `1.15.0`; activity-compose `1.9.3`; lifecycle `2.8.7` | Apache-2.0 | UI, lifecycle and activity integration | Include the Apache-2.0 text. |
| Kotlin standard library | `2.0.21` | Apache-2.0 | Kotlin runtime | Include the Apache-2.0 text. |
| Protobuf Lite | Transitive through MediaPipe | BSD-3-Clause | MediaPipe option/result messages | Retain the BSD notice and disclaimer. |
| Khronos SPIRV-Headers | Host Vulkan SDK | MIT | Build-time grammar/header dependency for `glslc` | Not shipped in the APK; retain notices in build tooling. |
| Vulkan headers / loader | NDK / host SDK | Apache-2.0 headers; platform loader | Vulkan backend and host compilation | The loader is an Android platform library, not bundled. |
| OpenCL headers | Bundled in MNN `3rd_party/OpenCLHeaders` | Apache-2.0 | MNN OpenCL backend compilation | Covered by the MNN distribution. |

## 1a. Bundled typefaces (v4.0.0)

All three families ship inside `app/src/main/res/font/` as variable TrueType
files. Nothing is fetched at runtime, and the full licence text is stored next to
this file under `docs/licensing/fonts/`.

| Font | Files | License | Redistribution |
| :--- | :--- | :--- | :--- |
| Syne | `syne_variable.ttf` (wght 700/800 instances selected via the variation axis) | SIL Open Font License 1.1 | Ship `docs/licensing/fonts/OFL-syne.txt` with the APK or source distribution; the font may not be sold on its own. |
| Space Grotesk | `space_grotesk_variable.ttf` (wght 400/500/700) | SIL Open Font License 1.1 | Ship `docs/licensing/fonts/OFL-spacegrotesk.txt`. |
| JetBrains Mono | `jetbrains_mono_variable.ttf` (wght 500/600/700) | SIL Open Font License 1.1 | Ship `docs/licensing/fonts/OFL-jetbrainsmono.txt`. |

The 26 architectural icons and the Cantilever Slice mark are original project
IP, drawn natively in `ui/v4/V4Icons.kt` and `ui/v4/V4Brand.kt`; no third-party
icon font or SVG set is bundled.

## 2. Test-only components (not packaged)

| Component | Version | License | Use |
| :--- | :--- | :--- | :--- |
| JUnit | `4.13.2` | Eclipse Public License 1.0 | Pure-JVM tests |
| Mockito | `5.14.2` | MIT | `GenerationTest` only |

Neither test dependency is present in the release APK under R8.

## 3. Model artifacts

The repository does **not** ship model weights. The Model Hub, speech importer and
Image Studio ask the user to download or import files directly from their publishers.

| Model family | License status | Bundled? |
| :--- | :--- | :--- |
| Qwen3 GGUF catalogue entries | Apache-2.0 (publisher) | No |
| Qwen2.5 3B Instruct | Qwen Research License (recorded in `models.json`) | No |
| Qwen2.5-VL 3B / 7B | Publisher license; consult the model card | No |
| Llama 3.1 / 3.2 Instruct | Llama Community License; consult the model card | No |
| DeepSeek-R1-0528-Qwen3-8B | Publisher license; consult the model card | No |
| DeepSeek-Coder-V2-Lite 16B MoE | DeepSeek model license; marked experimental | No |
| Ministral 3 8B, Phi-4 Mini, Qwen2.5 Coder | Publisher license; consult each model card | No |
| Stable Diffusion 1.5 MNN bundles | CreativeML Open RAIL-M (upstream model) | No |
| Kokoro-82M `.litertlm` | Apache-2.0 (recorded in `SpeechModelStore`) | No |
| Parakeet-TDT 0.6B v3 `.litertlm` | CC-BY-4.0, NVIDIA (recorded in `SpeechModelStore`) | No |

The catalogue stores a license label and link only where the publisher states one.
It does not relicense any model. Users are responsible for complying with the model
license they download.

## 4. Redistribution obligations for a binary release

1. Include the MIT notice for llama.cpp and jsoup.
2. Include the Apache-2.0 license and retain upstream `NOTICE` content for MNN,
   KleidiAI, MediaPipe, AndroidX, Kotlin and OpenCL headers.
3. Include the BSD-3-Clause notice for Protobuf Lite.
4. Do not remove copyright, attribution or license files from the APK or its
   accompanying distribution archive.
5. Keep the source-available license and this notice with source distributions.
6. Preserve `licenses/MIT-historical.txt`; it records the MIT terms that continue to
   apply to releases published before 2 December 2026.
7. Model files downloaded by the user are not redistributed by the project; if that
   ever changes, the model licenses must be audited separately.

## 5. Contributor ownership audit

Command used (available history):

```bash
git log --format='%aN <%aE>' | sort | uniq -c | sort -rn
```

Result at audit time:

| Commits | Identity | Classification |
| ---: | :--- | :--- |
| 79 | `Codebuff <noreply@codebuff.com>` | Agent/automation identity used for repository work |
| 62 | `Anuj <aj5649169@gmail.com>` | Project owner |
| 36 | `LittleBit Chat <littlebit-chat@users.noreply.github.com>` | Owner/automation identity |
| 16 | `aj5649169-svg <aj5649169@gmail.com>` | Project owner (GitHub identity) |
| 8 | `Anuj Jaiswal <aj5649169@gmail.com>` | Project owner |
| 2 | `Qodana Application <qodana-support@jetbrains.com>` | CI automation |
| 2 | `LittleBit CI <dev@littlebit.local>` | CI automation |
| 1 | `Buffy <noreply@codebuff.com>` | Agent identity used for repository work |

Findings:

- Every human-looking identity in the available history uses the owner's
  `aj5649169@gmail.com` address. No external human contributor was found.
- The agent and CI identities are automation acting on the owner's behalf. The owner
  should confirm that agent-authored commits are covered by the intended ownership and
  contribution terms.
- There is no `CLA`, `CONTRIBUTING`, `DCO` or `AUTHORS` file in the repository.
- Git history alone does not establish copyright ownership. The owner approved this
  noncommercial license on 2 December 2026 based on this audit. Before accepting
  external pull requests, use a signed CLA or a DCO plus the inbound contribution
  grant in `LICENSE` section 7.
- No commercial license, dual license or commercial application process is offered for
  this version.

## 6. Audit limitations

- The MNN and llama.cpp submodules are not checked out in this workspace; their
  licenses were verified from the pinned upstream projects and the known upstream
  license files, not by hashing every vendored file.
- Build-time tools (NDK, CMake, Gradle, JDK, Vulkan SDK, ccache) are not redistributed
  in the APK and are not listed as runtime components.
- This audit does not cover model weights, because none are committed.
- A final release should include the upstream license texts verbatim in the
  distribution archive; this document records obligations, not the full texts.
