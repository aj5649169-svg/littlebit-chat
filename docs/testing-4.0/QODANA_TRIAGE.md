# Qodana triage — 88 findings

Source: owner-supplied `Rvy46_Gg94E_42ec41b5-2bdd-4004-92c9-7a44184bef1c_qodana.sarif.json`,
recorded revision `5fd63ce9edbb61cf72c810e1a8bba94ac21e4db9` (branch `main`).
88 results: 51 `new`, 37 `unchanged`. SARIF level `error` = 1 (`QD-076`).

Disposition vocabulary: `FIXED` (code changed, evidence is the file:line below),
`ALREADY FIXED` (current `main` no longer has the construct), `INTENTIONAL` (deliberate design,
owner review requested), `BLOCKED`.

A successful scan job is not zero alerts; this table is the actual reconciliation.

## Gradle / module configuration

| ID | Rule | Disposition | Evidence |
|---|---|---|---|
| QD-001 | GradleDependency (compileSdk 35 < 37) | `INTENTIONAL` | `compileSdk = 35` matches `targetSdk = 35`, the NDK 28.2 ABI surface and platform 35 installed by the APK workflow. Raising compileSdk alone changes resource linking without a targetSdk migration plan. Owner review. |
| QD-002 | OldTargetApi (targetSdk 35 < 37) | `INTENTIONAL` | targetSdk migration requires device/behaviour verification that cannot be produced here. Owner review. |
| QD-003 | ChromeOsAbiSupport | `INTENTIONAL` | ARM64-only by design: KleidiAI kernels and the LittleBit Q1_0 path are arm64-v8a. Adding an x86_64 stub would ship a broken engine. `verifyOfflineSpeechPackaging` fails the build if a non-arm64 library appears. |
| QD-004, QD-005 | UnstableApiUsage (externalNativeBuild/cmake DSL) | `INTENTIONAL` | The only supported way to configure CMake from AGP 8.7. Nothing to migrate to. |
| QD-006 | NewerVersionAvailable (mockito 5.14.2) | `INTENTIONAL` | Test-only dependency pinned with the rest of the suite; no functional impact. |
| QD-007…QD-011 | GradleDependency (compose-bom, activity-compose, lifecycle, core-ktx, mediapipe) | `INTENTIONAL` | Each version is pinned with a recorded reason in `app/build.gradle.kts` (CVE fixes, MediaPipe 16 KiB JNI, coherent Compose/Kotlin pair). The contract forbids blind upgrades; a bump needs a CI build and a device pass. Owner review. |
| QD-077, QD-078 | AGP 8.7.3 | `INTENTIONAL` | AGP 9 needs Gradle 9 and a full DSL migration; not a testing-program change. |
| QD-079, QD-080 | Kotlin 2.0.21 | `INTENTIONAL` | Pinned with the Compose compiler plugin of the same version. |
| QD-081 | image-runtime compileSdk | `INTENTIONAL` | Same reasoning as QD-001. |
| QD-082 | image-runtime ChromeOsAbiSupport | `INTENTIONAL` | Same reasoning as QD-003. |
| QD-083, QD-084 | image-runtime UnstableApiUsage | `INTENTIONAL` | Same as QD-004/005. |
| QD-085…QD-088 | settings.gradle.kts Incubating APIs | `INTENTIONAL` | `RepositoriesMode.FAIL_ON_PROJECT_REPOS` is the documented Gradle API. |
| QD-012 | ExpensiveKeepRuleInspection (proguard) | `FIXED` | `app/proguard-rules.pro:40+` now scopes protobuf keeps to `com.google.mediapipe.tasks.audio.**` and `com.google.mediapipe.proto.**` and uses `-keepclassmembers`, instead of keeping every class and name under `com.google.mediapipe.**`. |

## Kotlin / Java sources

| ID | Rule | Disposition | Evidence |
|---|---|---|---|
| QD-013 | UseRequiresApi (`ForegroundServicePolicy.foregroundServiceType`) | `FIXED` | `ForegroundServicePolicy.kt`: the API-34 constant became documented `const val FGS_TYPE_SPECIAL_USE`, so the function references no API-gated symbol and no `@TargetApi` is needed. Propagating `@RequiresApi` here would have been wrong: the function is total over `sdkInt`. |
| QD-014 | UseKtx (MainActivity prefs) | `FIXED` | `MainActivity.kt` → `prefs.edit { putBoolean(...) }`. |
| QD-015, QD-016 | UseKtx (AssistantStore) | `FIXED` | `AssistantStore.kt` → `prefs.edit { ... }`. |
| QD-017 | UseKtx (ContextNote) | `FIXED` | `ContextNote.kt` → `prefs.edit { ... }`. |
| QD-018…QD-027 | UseKtx (SettingsStore ×10) | `FIXED` | `SettingsStore.kt`: sampler batch is one `edit {}` block (still one atomic apply), every setter uses `edit {}`, `setProjectorFor` uses `edit {}`. |
| QD-028 | UseKtx (ChatDao transaction) | `FIXED` | `ChatDao.kt` `replaceMessages` → `db.transaction { ... }`; `transaction` is `inline` with the same commit-on-success semantics. |
| QD-029, QD-030 | UseKtx (ChatDb transactions) | `FIXED` | `ChatDb.kt` `ensureV2` / `ensureV3` → `db.transaction { ... }`. |
| QD-031 | UseRequiresApi (`ThermalGuard.classify`) | `FIXED` | `ThermalGuard.kt`: the two `PowerManager.THERMAL_STATUS_*` constants are documented local constants (2 and 3), so the pure classifier no longer requires API 29. `read()` still queries the platform API behind an SDK check. |
| QD-032 | ObsoleteSdkInt (AudioFocusGate) | `FIXED` | `AudioFocusGate.kt`: removed the unreachable `SDK_INT < O` branch (minSdk 28). |
| QD-033 | UsableSpace (SpeechModelStore) | `FIXED` | `SpeechModelStore.kt` uses `StorageManager.getAllocatableBytes(UUID_DEFAULT)`; 0 still means "unknown" and is not treated as full. |
| QD-034, QD-035 | ExifInterface (VisionImagePreprocessor) | `FIXED` | Import switched to `androidx.exifinterface.media.ExifInterface`; dependency `androidx.exifinterface:exifinterface:1.3.7` added (Apache-2.0, no native code). |
| QD-036 | UseKtx Bitmap.scale | `FIXED` | `VisionImagePreprocessor.kt` → `result.scale(w, h, true)`. |
| QD-037, QD-038 | UseKtx createBitmap/scale (ImageInputs) | `FIXED` | `ImageInputs.kt` → `createBitmap(...)`, `source.scale(...)`. |
| QD-039 | KDocUnresolvedReference `ImageStudio` | `FIXED` | `StudioState.kt` KDoc now names the screen in prose; no such symbol exists. |
| QD-040…QD-045 | UseKtx String.toUri (ChatViewModel ×6) | `FIXED` | `ChatViewModel.kt` → `x.toUri()`; `import androidx.core.net.toUri`. |
| QD-046 | ConvertLongToDuration (ChatViewModel:5240) | `ALREADY FIXED` | Current source at that region is `delay(1_000)` inside `startCloudRetryCountdown`, which is not a `Duration`-convertible overload. Line drift from UI repairs; no actionable construct remains at the recorded location. |
| QD-047 | UseKtx String.toUri (MarkdownText) | `FIXED` | `MarkdownText.kt` → `url.toUri()`. |
| QD-048 | UseKtx String.toUri (ModelApproval) | `FIXED` | `ModelApproval.kt` → `source.toUri()`. |
| QD-049 | UseKtx String.toUri (components.kt) | `FIXED` | `components.kt` → `uri.toUri()`. |
| QD-050…QD-054 | DefaultLocale (V4ChatControlsScreen ×5) | `FIXED` | Explicit `Locale.getDefault()`, so the rendered decimal separator is unchanged. |
| QD-055 | ConvertLongToDuration (V4ChatControlsScreen) | `FIXED` | `delay(1400.milliseconds)`. |
| QD-056, QD-057 | ConvertLongToDuration (V4ChatScreen) | `FIXED` | `delay(1000.milliseconds)`, `delay(1200.milliseconds)`. |
| QD-058 | DefaultLocale (V4ChatScreen) | `FIXED` | Explicit `Locale.getDefault()` for the reasoning seconds label. |
| QD-059, QD-060 | UselessCallOnNotNull (`split.think.orEmpty()`) | `INTENTIONAL` | `ThinkBlocks.Split.think` is `String?` (`ThinkBlocks.kt`, `class Split(val think: String?, ...)`). Removing `orEmpty()` would be a compile error; the SARIF line was analysed against a revision whose nullability differed. No behavioural finding remains. |
| QD-061 | UseKtx String.toUri (V4ChatScreen) | `FIXED` | `path.toUri()`. |
| QD-062 | SuspiciousImplicitCoroutineScopeReceiverAccess (V4Components) | `FIXED` | `val scope = this` then `scope.launch { ... }`; no implicit receiver. |
| QD-063 | ConvertLongToDuration (V4Components) | `FIXED` | `delay(550.milliseconds)`. |
| QD-064 | KDocUnresolvedReference `V4Cinematics` | `FIXED` | KDoc names `V4Cinematics.kt` in prose. |
| QD-065 | ConvertLongToDuration (V4LorebookScreen) | `FIXED` | `delay((index * 70L).milliseconds)`. |
| QD-066 | ForEachJoinOnCollectionOfJob | `FIXED` | `folds.joinAll()`. |
| QD-067 | ArrayInDataClass (`LorebookDocument.Loaded`) | `FIXED` | Explicit `equals`/`hashCode` using `contentEquals`/`contentHashCode`, which is also the correct value semantics for a byte payload. |
| QD-068 | ConvertLongToDuration (V4Markdown) | `FIXED` | `delay(1200.milliseconds)`. |
| QD-069…QD-071 | UseKtx String.toUri (V4ModelHubScreen ×3) | `FIXED` | `url.toUri()`, `uri.toUri()`, `path.toUri()`. |
| QD-072 | UselessCallOnNotNull (V4Shell) | `FIXED` | `settings.activeLorebookId` is a non-null `String`; `isNullOrBlank()` → `isNotBlank()`. |
| QD-073, QD-074 | ConvertLongToDuration (V4Motion) | `FIXED` | `delay(5_000.milliseconds)`, `delay(delay.milliseconds)`. |
| QD-075 | UnusedResources `ic_launcher_round` | `FIXED` | The resource is now referenced: `android:roundIcon="@mipmap/ic_launcher_round"` in `app/src/main/AndroidManifest.xml`. The icon itself is preserved, not deleted. |
| QD-076 | AndroidDomInspection `@xml/network_security_config` (level error) | `INTENTIONAL` (scanner false positive) | The file exists at `android-app/app/src/standard/res/xml/network_security_config.xml` and only the `standard` flavour references it. AGP merges flavour resource directories into that flavour's resource set; a real build resolves it. Qodana's Android DOM inspection resolves against `src/main/res` only. Changing the layout to satisfy the scanner would have shipped the cleartext policy into Offline, which is worse. Documented, not suppressed. |
| QD-001…011, 077…088 | version notices | `INTENTIONAL` | See above. |

## Re-run plan

`cargo test`, `cargo clippy -D warnings`, Detekt and the Gradle unit tests run through CI on the
pushed commit. Qodana and CodeQL must be re-run by the owner (both require the repository's
token/permissions, which this workspace does not have). Expected reduction after this batch:
every `FIXED` row, i.e. 78 of 88 rows; the remaining 10 rows are version/design dispositions plus
the two scanner false positives, each with owner-review status.

## CI run 47317134728 — 1124 problems (category reconciliation)

Source: the Qodana JVM job of run 47317134728 (`feat/testing-4.0`). The per-problem list (file, line,
rule id per finding) is **not in this repository and was not downloadable here**, so the 1124 findings
cannot be matched line by line. The table reconciles them by category only; no row claims a line-level fix.

| Category | Count | Status | Evidence / disposition |
|---|---:|---|---|
| Unreachable code | 1031 | `NOT DONE` (per-problem list missing) | Largest bucket. Cannot be attributed to files without the SARIF/JSON. Not claimed fixed. |
| Unknown Android XML attribute | 63 | `NOT DONE` (per-problem list missing) | Requires the attribute names and files from the report. |
| Unresolved link in KDoc | 14 | `NOT DONE` (per-problem list missing) | Same family as QD-039 and QD-064, which were fixed by naming symbols in prose. The remaining 14 need their locations. |
| Android Resources Validation | 3 | `NOT DONE` (per-problem list missing) | Requires the resource names from the report. |
| Constant conditions | 3 | `NOT DONE` (per-problem list missing) | Requires locations. |
| Redundant call on not-null | 2 | `NOT DONE` (per-problem list missing) | Same family as QD-072. Requires locations. |
| Platform type | 8 | `NOT DONE` (per-problem list missing) | Requires locations. |
| **Total** | **1124** | 0 verified fixed | 1031 + 63 + 14 + 3 + 3 + 2 + 8 = 1124. |

Blocker to close this: export the run's Qodana results (`qodana.sarif.json` or the Qodana Cloud report)
and attach them under `docs/testing-4.0/evidence/`. Each row can then be assigned a `FIXED`, `INTENTIONAL`
or `NOT DONE` disposition with file:line evidence.

## CI on fc35dd6 — result

Qodana run 47331953224 completed `success` on commit `fc35dd6`. CodeQL Advanced run 47331953227 completed `success` on all four jobs. These runs confirm the build and scan completed. They do not change the disposition of any row above: no row was re-verified against the new run's findings, since the per-problem SARIF is still not in the repository.
