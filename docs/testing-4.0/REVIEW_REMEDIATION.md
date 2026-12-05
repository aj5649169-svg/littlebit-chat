# Review remediation — PR #39 (CodeRabbit, Qodana, CodeQL)

Scope: every review finding still attached to draft PR #39 on `feat/testing-4.0`,
audited against the tree at `e939338`. Audit window 2026-12-05 07:28–07:56 UTC.

Sources actually read (not workflow summaries):

| Source | How it was obtained | Size |
|---|---|---|
| CodeRabbit inline threads | `GET /repos/…/pulls/39/comments` (2 pages, 25 comments total) | 9 CodeRabbit threads |
| CodeQL PR alerts | `GET /repos/…/code-scanning/alerts?pr=39&state=open` | 4 open |
| CodeQL main-branch alerts | same endpoint, default ref, `state=open` | 7 open (vendor/generated) |
| Qodana | workflow artifact `qodana-report` (id 15920862958, run 47492503962) → `qodana.sarif.json` (6.4 MB, **59 results**) and `report/results/result-allProblems.json` (59 entries) | 59 |

`qodana-short.sarif.json` (the baseline-diff upload) contains 0 results, so the
6.4 MB SARIF is the authoritative current set. All 59 results point into
`android-app/`; the 1257 problems quoted by the CI comment are Qodana Cloud's
aggregate counter, not this repository's project findings.

## 1. CodeRabbit — 9 threads, 9 verified

None required a new code change: every one had already been fixed by later
commits (`3eaa7264`, `a7349fd`, `e939338`). Each verdict below cites the code
that makes the finding obsolete, so the fix is reproducible rather than assumed.

| Comment | File | Severity | Verdict | Evidence in current tree |
|---|---|---|---|---|
| 4798124028 | `android-app/app/src/main/cpp/rust_bridge.cpp` | Major | Stale — already fixed | `nativeStreamFeed` now allocates a guess (`inputLength + 512`), and when either segment does not fit it retries with exactly `chunk.answer_len + 1` / `chunk.reasoning_len + 1` before packing; it never reads past the reported length. The Rust side is transactional: `*state = stream` only when `fits(...)` holds (`ffi.rs` 140–150). |
| 4798124060 | `data/GgufHeader.kt` | Minor | Stale — already fixed | `val perElement = if (q8) 2.125 else 4.0` matches `memory::kv_bytes` (`GgufHeader.kt` 23). |
| 4798124070 | `engine/RustCore.kt` | Minor | Stale — already fixed | Guard is `if (handle == 0L \|\| (delta.isEmpty() && streaming)) return null`, so a final `streaming = false` empty feed still reaches the native splitter (`RustCore.kt` 184). |
| 4798124078 | `ui/ChatViewModel.kt` | Minor | Stale — already fixed | `try` opens immediately after `StreamSegmenter.openResilient` (`ChatViewModel.kt` 4332–4334) and `finally { segmenter.close() }` covers every early return (4541–4543). |
| 4798124086 | `ui/ChatViewModel.kt` | Minor | Stale — already fixed | At end of generation the open block is closed with `blockStartMs?.let { accumulatedThinkingMs += (nativeReturnedAt - start)… }` and `liveThinkingSeconds` is set before commit (4537–4540). |
| 4798124092 | `ui/ChatViewModel.kt` | Minor | Stale — already fixed | Timing starts only on meaningful content: `if (blockStartMs == null && seg.reasoning.any { !it.isWhitespace() })` (4341–4345). |
| 4798124097 | `ui/ModelApproval.kt` | Minor | Stale — already fixed | `PREFIX_BYTES = 4 shl 20`, the real file size is passed, and `ERR_INCOMPLETE (-7)` returns `Verdict(true)` (inconclusive) instead of the truncated message (`ModelValidation.kt` 26, 71–75, 100–106; `HeaderSummary` passes `fileSize`). |
| 4798124105 | `rust/littlebit-core/src/ffi.rs` | Minor | Stale — already fixed | A short-buffer call never commits: output is copied from a clone and `*state = stream` happens only when both segments fit, so a retry is lossless (`ffi.rs` 140–150). |
| 4798124108 | `rust/littlebit-core/src/ffi.rs` | Minor | Stale — already fixed | `TagSplitter::feed` records `out.opened` / `out.closed` as events (`stream.rs` 226–268) and the FFI maps them into `LbChunk` (`ffi.rs` 130–138). |

## 2. CodeQL — 4 open alerts, all fixed

| Alert | Rule | Severity | Location (before) | Root cause | Resolution |
|---|---|---|---|---|---|
| 70 | `java/whitespace-contradicts-precedence` (CWE-783) | warning | `engine/RustCore.kt:199` | `flags and 1 != 0` reads as `flags and (1 != 0)` although Kotlin's infix precedence makes it `(flags and 1) != 0`; behaviour was correct, the grouping was not visible. | `(flags and 1) != 0` |
| 71 | same | warning | `engine/RustCore.kt:200` | same | `(flags and 2) != 0` |
| 72 | same | warning | `engine/RustCore.kt:201` | same | `(flags and 4) != 0` |
| 73 | same | warning | `data/prompt/ContextRetriever.kt:114` | `ln((a - b + 0.5) / (c + 0.5) + 1.0)` mixed `/` and `+` with equal spacing. | `ln(((a - b + 0.5) / (c + 0.5)) + 1.0)` |

No behaviour change in any of the four; the code already had the intended
grouping, so this is a clarity/verifiability fix, not a functional one.

### Alerts that are no longer open on PR #39

Inline comments for alerts **74** (`ui/ChatViewModel.kt`) and **75–85**
(`data/ModelValidation.kt`, 11 instances) remain on the PR, but none of them is
in the open set. They were resolved by the T44/T46 commits after the review
run; no further action is possible or needed.

### Alerts open on `main` that this PR did not introduce

| Alerts | Path kind | Why not changed |
|---|---|---|
| 68, 69 | `android-app/app/.cxx/…/CMakeTmp/src.c` | Generated CMake probe file, not source. |
| 63 | `android-app/app/.cxx/…/ggml-vulkan-shaders.hpp` | Generated by the Vulkan shader build. |
| 64, 66, 67 | `third_party/llama.cpp/…` | Vendored upstream, `classifications: ["library"]`; `third_party/` is protected and patch-compatible upstream code must not be edited. |
| 65 | `third_party/MNN/cmake/dummy.cpp` | Vendored upstream. |

Excluding generated paths would require editing `.github/workflows/codeql.yml`,
which is protected and not covered by the current authorization. Recorded here
as a follow-up for the owner.

## 3. Qodana — 59 results, 6 fixed, 53 documented

| Rule | Count | Verdict | Detail |
|---|---|---|---|
| `KDocUnresolvedReference` | 3 | **Fixed** | `ChatSummary.kt:152` linked a parameter of another function; `ToolOrchestrator.kt:23` linked `ToolTrace` (the type is `Trace`); `ToolOrchestrator.kt:89` linked `result` from the sealed interface instead of `Step.Ran.result`. |
| `ConvertLongToDuration` | 2 | **Fixed** | `ToolOrchestrator.kt:171` `withTimeoutOrNull(TURN_TIMEOUT_MS.milliseconds)`; `ChatViewModel.kt:5933` `delay(1_000.milliseconds)`. |
| `AssignedValueIsNeverRead` | 1 | **Fixed** | `ContextPlanner.kt:165` stored `usedRecent` in the restore branch where it is never read again; now only `keepStart` is taken from `selectRecentWindow(...).first`. Behaviour identical. |
| `AndroidUnknownAttribute` | 42 | Not a defect | `android:width/height/viewportWidth/viewportHeight/pathData/…` are valid `VectorDrawable` attributes (`ic_launcher_background`, `_foreground`, `_monochrome`). Qodana's Android XML inspection does not load the vector schema, so every attribute in the file is reported. Changing or suppressing them would damage the launcher icons. |
| `UnstableApiUsage` | 8 | Not actionable | `externalNativeBuild`/`cmake` (AGP) and `RepositoriesMode` (Gradle) are annotated `@Incubating`; they are the only API for native builds and repository mode. Replacing them is impossible; suppressing needs a `@Suppress` that Gradle scripts do not honour. |
| `UselessCallOnNotNull` | 2 | **False positive** | `V4ChatScreen.kt:855, 998` call `split.think.orEmpty()`, and `ThinkBlocks.Split.think` is declared `String?` (`ThinkBlocks.kt:115`), so the call is required. Removing it would not compile. |
| `AndroidDomInspection` (Critical) | 1 | **False positive** | `src/standard/AndroidManifest.xml:4` references `@xml/network_security_config`; the resource exists at `src/standard/res/xml/network_security_config.xml`. Qodana does not resolve flavor source sets, so the symbol is reported missing while AGP resolves it (the standard flavor builds and its lint job passes). |

## 4. Verification

- Source-level: every one of the 10 edits reviewed against the surrounding code;
  no behavioural change in `RustCore`, `ContextRetriever`, `ContextPlanner`,
  `ChatSummary` (KDoc only) — `ToolOrchestrator` and `ChatViewModel` switch to the
  `Duration` overloads that the same files already use elsewhere.
- Compilation and regression: CI is the compiler on this host (no JDK/Gradle/NDK).
  Runs are recorded in `IMPLEMENTATION_LEDGER.md` after the push.
- Not verified on hardware: nothing in this audit needs a device; no device claim
  is made.
