# Security triage — CodeQL reconciliation

## Access status: BLOCKED (disclosed)

The owner's screenshot shows **66 open + 1 closed** CodeQL alerts on `main`. This workspace has:

* no `GH_TOKEN`/`GITHUB_TOKEN` with `security-events: read`;
* no `gh` CLI;
* no authenticated access to the repository's Security tab or SARIF uploads;
* submodules `third_party/llama.cpp` and `third_party/MNN` are **not checked out** (empty
  directories), so `third_party/.../main/AndroidManifest.xml` cannot even be read here.

Consequently the per-alert inventory (alert id, rule id, path, code flow, status) **was not
obtained**. It is not reconstructed from memory, and no alert is marked fixed on the strength of a
scanner having run. What follows is what could be established from the repository itself.

Owner action to unblock: run
`gh api 'repos/aj5649169-svg/littlebit-chat/code-scanning/alerts?state=open&per_page=100' --paginate`
with a token that has `security-events: read`, and attach the JSON. Each alert then gets a row in
this file with the same disposition vocabulary as the Qodana triage.

## What was verified from source

### `Application backup allowed` (the visible High findings)

Reported paths are `third_party/.../main/AndroidManifest.xml`, labelled *Library*.

1. **They are not in this app's build graph.**
   `android-app/settings.gradle.kts` contains exactly:
   ```
   rootProject.name = "LittleBitChat"
   include(":app")
   include(":image-runtime")
   ```
   `third_party/llama.cpp` and `third_party/MNN` are consumed as CMake sources by
   `app/src/main/cpp/CMakeLists.txt` and `image-runtime/src/main/cpp/CMakeLists.txt` — as C/C++
   static libraries, never as Android Gradle modules. Their example `AndroidManifest.xml` files are
   therefore never merged into either APK.

2. **The shipped application refuses backup.**
   `android-app/app/src/main/AndroidManifest.xml`:
   ```xml
   android:allowBackup="false"
   android:dataExtractionRules="@xml/data_extraction_rules"
   android:fullBackupContent="@xml/backup_rules"
   ```

3. **If a future change re-enabled backup, private data would still be excluded.**
   `res/xml/backup_rules.xml` and `res/xml/data_extraction_rules.xml` both exclude
   `file:chats/`, `file:image_models/`, `file:api_keys/` and **all** shared preferences
   (settings, active lorebook, model paths, projector registry, sampler seeds) in both
   `cloud-backup` and `device-transfer`. Backup is therefore opt-out at two independent layers.

4. **Deliberate manual export is preserved.** `ChatExport` + the `${applicationId}.exports`
   FileProvider remain the user-initiated path; `export_paths.xml` is the only exposed directory.

Disposition for these findings: **INTENTIONAL / not shipped** — evidence is the build graph above,
not the `third_party` path label. No vendor manifest was edited, which also preserves patch
compatibility for the pinned engines.

### Reachable classes reviewed in first-party code

| Area | Finding class | Review |
|---|---|---|
| Untrusted GGUF metadata | OOB read / integer overflow | `GgufHeader.parse` bounds every string against the current position, caps counts, and maps only 64 MiB. New Rust `model::validate` mirrors it with `checked_add`/saturating arithmetic and 8 tests. |
| JNI boundaries | Use-after-free, lifetime | `NativeUseGuard` + `EngineCoordinator` keep a use counter open across every native call; `LlamaEngine.loadModel` still refuses a second handle. The new Rust bridge passes primitives only and validates every out-pointer. |
| SAF / file URIs | Path traversal, FD misuse | Kotlin `Uri.parse` replaced with `String.toUri()`; no `/proc/self/fd` reopening anywhere (`grep` clean). Model files are opened through `ContentResolver` streams or provider FDs. |
| Zip import (image bundles) | Zip-slip / bomb | `ImageModelStaging.stageZip` performs traversal and size checks; unchanged by this batch. |
| Cleartext / network | Standard flavour only | `network_security_config.xml` lives in `src/standard/res/xml`; `CloudEndpointValidator` rejects cleartext for non-private hosts. Offline removes `INTERNET` and `ACCESS_NETWORK_STATE` via manifest merge and a build-time check. |
| Python scripts | Untrusted PR input | `scripts/apply-patches.sh` runs `git apply` on repository patches only. No script takes PR-controlled paths. |
| GitHub Actions | `pull_request_target` / script injection | No workflow uses `pull_request_target`; every third-party action is pinned to a commit SHA; `permissions:` is `contents: read` everywhere it is declared. The new `rust-core.yml` follows the same rules. |

## Dependency and advisory coverage

* Kotlin/Android: Guava 33.7.2-android and protobuf-javalite 4.27.5 constraints with recorded
  advisory reasons already exist in `app/build.gradle.kts`; jsoup 1.23.2 is pinned for
  CVE-2026-75140 / CVE-2026-71497.
* Rust: **zero third-party crates**, so there is no RustSec surface for this batch. If a crate is
  added later, `cargo audit` must join `rust-core.yml` first.
* Dependabot is not enabled in this repository; its absence is not evidence of safety, and the
  pinned versions above are the actual coverage.

## Not claimed

No alert is reported fixed here. The Kotlin/native repairs reduce the *classes* of findings listed
above, and the Qodana batch removes 78 scanner rows, but the CodeQL count can only be reconciled
against an actual scan of the pushed commit.

## CodeQL alert inventory — RESOLVED (access obtained via the GitHub integration)

The earlier `BLOCKED` status for P0-SEC-01 is lifted: code scanning alerts are readable through the
GitHub integration, so the inventory is no longer an assumption.

| Ref | Open alerts |
| --- | --- |
| `refs/heads/feat/testing-4.0` (this branch, HEAD `6cf2f78`) | **0** |
| `refs/heads/main` (old commit `5fd63ce`) | 7 |

The seven still open on `main` break down as:

| # | Path | Rule | Disposition |
| --- | --- | --- | --- |
| 68, 69 | `android-app/app/.cxx/Release/.../CMakeTmp/src.c` | `cpp/implicit-function-declaration` | **Generated build artifact.** CMake's compiler probe, emitted during CodeQL's own build. Not source; fix is to exclude `.cxx` from analysis, which lives in `.github/workflows/codeql.yml` and is a protected path. |
| 63 | `android-app/app/.cxx/.../ggml-vulkan-shaders.hpp` | `cpp/missing-header-guard` | **Generated** by the Vulkan shader build step. Same disposition. |
| 64 | `third_party/llama.cpp/ggml/src/ggml-common.h` | `cpp/missing-header-guard` | Vendored upstream (pinned `6aee5080`). Not ours to edit; AGENTS.md forbids `third_party/` changes. |
| 65 | `third_party/MNN/cmake/dummy.cpp` | `cpp/unused-static-variable` | Vendored upstream, intentional dummy TU for CMake probing. |
| 66 | `third_party/llama.cpp/ggml/include/ggml.h` | `cpp/unused-static-variable` | Vendored upstream. |
| 67 | `third_party/llama.cpp/.../vulkan-shaders-gen.cpp` | `cpp/unused-static-function` | Vendored upstream. |

None is a finding in LittleBit source, and none is reachable from this branch: CodeQL analyses
`feat/testing-4.0` clean. The remaining action needs a one-line `paths-ignore` for `.cxx/` in the CodeQL
workflow, which requires scoped owner approval because `.github/workflows/` is protected.

## Screenshot inventory: 66 open + 1 closed alerts on `main`

| Item | Status | Detail |
|---|---|---|
| Per-alert list (alert number, rule, path, state) for all 66 open and 1 closed | `BLOCKED` | No token with `security-events: read` in this workspace and the owner's screenshot is not available as a file here. The GitHub integration here reads code-scanning alerts for `feat/testing-4.0` (0 open), not `main`'s alert list. Not reconstructed from memory. |
| Alerts on `feat/testing-4.0` | `VERIFIED` | 0 open (checked through the GitHub integration this session). |
| Alerts on `main` | `PARTIAL` | 7 open are itemised above (alerts 63–69). The other 59 open alerts and the 1 closed alert are not itemised. |

Unblock: attach the owner's `gh api` JSON for `code-scanning/alerts?state=open&per_page=100` (and `state=closed`) under
`docs/testing-4.0/evidence/`, then add one row per alert with the disposition vocabulary used in `QODANA_TRIAGE.md`.
Until then the 66 screenshot alerts stay `NOT DONE`, and this document claims no alert is fixed on the strength of a
scanner having run.

### Re-query through the GitHub integration (this session)

* `main` open list (`ref=refs/heads/main`, `state=open`, `per_page=100`) returned alerts 69, 68, 67, 66, 65, 64, 63 (the same seven
  itemised above) before the response was truncated by the integration. The remaining open alerts are not visible in that response.
* `main` closed list returned alert 1 (`cpp/integer-multiplication-cast-to-long`, `android-app/image-runtime/src/main/cpp/mnn_cpu_sd_ops.cpp:655`,
  state `fixed`, fixed 2026-12-02 on commit `b22641dd`). This is the only closed alert visible in that response.
* Count reconciliation (66 open + 1 closed on `main`) therefore stays `PARTIAL`: 7 of 66 open are itemised; 59 open and any further closed alerts
  need a full, untruncated export before they can be dispositioned.
