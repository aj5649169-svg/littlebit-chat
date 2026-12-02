# Repair branch takeover ledger

Branch: `repair/offline-speech-image-save`
Verified starting HEAD: `686a0d7` (`Match Vision regression test to publisher repository IDs`)
Task: continue Codex's completed work, update the README, audit dependencies/assets,
prepare the licensing transition for approval, and re-run all three workflows.

## 1. Verification of existing work

- [x] Branch fetched and checked out at `686a0d7`; working tree clean before edits.
- [x] Static Analysis #70 (`46922282469`) — `success` on `686a0d7`.
- [x] Qodana #75 (`46922282984`) — `success` on `686a0d7`.
- [x] Android APK #187 (`46922282380`) — `success` on `686a0d7`.
- [x] Image save fix: `StudioImageSave.kt` writes MediaStore with `IS_PENDING`, deletes
      the pending row on failure, and `ImageStudio.kt:676-685` branches to SAF below
      API 29. Covered by `StudioImageSaveTest`.
- [x] Speech fixes: `SpeechTaskStartup`, MediaPipe ASR/TTS lifecycle and R8 Protobuf
      Lite keep rules (`app/proguard-rules.pro`); unit coverage in
      `SpeechTaskStartupTest`.
- [x] Dictation: `appendDictationToDraft` appends a final transcript without requiring
      a loaded model; `SendGuard` still blocks sending. Covered by
      `DictationDraftTest`.
- [x] Search: Standard-only provider parsing, HTTPS validation, result caps and
      grounded-prompt hardening in `SearchPrompts.kt` / `Search.kt`; covered by
      `SearchTest` and `SearchProviderHtmlTest`.
- [x] Model Hub: separate Chat / Vision / Image sections, quantization and parameter
      filters, Quick Setup disclosures, HTTPS-only catalogue links, publisher byte
      counts, and no Gemma entries. Covered by `ModelCatalogueTest` and
      `ImageHubTest`.
- [x] No implementation change was required for the verified Codex work.

## 2. README and repository cleanup

- [x] `README.md` rewritten for the 3.2.0 implementation: editions, feature-status
      table, Vulkan/CPU ladder, quantization categories, Vision, MNN Image Studio,
      speech, Model Hub, search, build steps, compatibility limits and licensing.
- [x] Removed the missing `docs/screenshots/v2.0.0-interface.png` reference, the stale
      v1.4.0 badge, the v1.0 benchmark table and the removed `stable-diffusion.cpp`
      references.
- [x] `android-app/README.md`: replaced the stale v1.0 release text and the wrong
      `littlebit-gguf` download link with a pointer to the canonical README.
- [x] Removed `ROADMAP_PROGRESS.md`: unreferenced, still described a removed
      `stable-diffusion.cpp` submodule and an old v1.4.0 review state. History remains
      in git.

## 3. Dependency, native-library and asset audit

| Item | Evidence | Decision |
| :--- | :--- | :--- |
| `androidx.compose.*`, activity, core | Imports in 4–20 source files per artifact | Keep |
| `lifecycle-runtime-ktx` | No `lifecycleScope`, `repeatOnLifecycle`, `flowWithLifecycle` or `LifecycleEventObserver` reference; `viewModel()` comes from `lifecycle-viewmodel-compose` and `viewModelScope`/`AndroidViewModel` from the viewmodel artifacts | Removed |
| `material-icons-extended` | 34 distinct icon references, including BugReport, MenuBook, PushPin, VolumeUp | Keep; R8 shrinks unused icons |
| `jsoup` | Standard-only search parser (`Search.kt`) | Keep, flavor-scoped |
| MediaPipe `tasks-audio` | Kokoro/Parakeet JNI and audio tasks | Keep |
| JUnit / Mockito | `GenerationTest` uses Mockito; both test-only | Keep |
| `:image-runtime` | `SdNative` and `sd_jni` image engine | Keep |
| `libandroid` native link | No `AAsset`, `ANativeWindow` or `<android/...>` symbol in either JNI source; only `__android_log_print`, provided by `log` | Removed from `target_link_libraries` |
| Catalogue links | All 71 chat/vision/image file and tree URLs returned HTTP 200 and matched the stored byte count on 2 Dec 2026 | Keep; static byte-count tests remain in CI |
| Native assets | Only `assets/models.json` (36 KB), used by Model Hub | Keep |
| Resources | 8 KB total, all referenced by manifest/theme/launcher | Keep |
| Prebuilt `.so` / `jniLibs` | None present | Nothing to remove |

Baseline release artifact `app-release-apk` from APK #187: **69,454,243 bytes**.
The removed native link is a platform stub and is not packaged, and R8 already
removed the unused lifecycle KTX classes, so the expected APK size change is **0
bytes**. No asset or engine was removed because none could be proven unused without
changing behavior. APK size after the change is recorded in section 5.

## 4. Licensing transition

- [x] Current `LICENSE` remains MIT; it was not edited.
- [x] `LICENSE-PROPOSED.md` — draft source-available license: free personal use, study,
      modification and community contributions; written permission required for
      commercial use, monetized clones, rebranded store APKs; prior MIT releases stay
      MIT. Clearly marked **not effective** and pending owner/legal review.
- [x] `docs/licensing/THIRD_PARTY_NOTICES.md` — component/model license audit,
      redistribution obligations, contributor ownership audit and limitations.
- [x] README licensing section links both documents and does not claim adoption.
- [ ] Final license adoption requires the owner: governing law/venue, legal review,
      ownership confirmation for agent-authored commits, and a CLA/DCO decision for
      future external contributors. This is intentionally not finalized.

## 5. Verification after changes

- [ ] `git diff --check`, protected-path review and JNI parity re-check.
- [ ] Static Analysis, Qodana and Android APK dispatched concurrently on the new SHA.
- [ ] Record final run IDs, conclusions and post-change APK artifact size.

## 6. Limitations

- No Android device or emulator is available in this workspace. Runtime speech,
  Vision, image generation, Vulkan fallback and gallery save remain device-unverified
  here; CI proves compilation, unit tests and packaging contracts only.
- The MNN and llama.cpp submodules are not checked out locally, so the native license
  audit relies on pinned upstream metadata rather than a file-by-file scan.
- The license draft is an engineering proposal, not a reviewed legal agreement.
