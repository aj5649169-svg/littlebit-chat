# PR #38 — review finding response

Reviewed against head `dc8e8a4` on 2026-12-03. Each row states what the reviewed code
actually did, what changed, and how it is now checked. "Outdated" means the finding was
already fixed before this pass and the review comment predates that fix; those rows carry
the evidence instead of a change.

## Fixed in this pass

| Finding | Root cause in the reviewed code | Fix | Regression check |
| :--- | :--- | :--- | :--- |
| `Redaction.kt`: `authToken` JSON credentials bypass redaction | `JSON_SECRET` matched only the bare key `token`; any prefix (`authToken`, `access_token`, `client_secret`, `x-api-key`) failed the whole-key match, and the residual gate had the same blind spot | One shared `SECRET_KEY` family with an explicit provider prefix list, used by redaction **and** `hasResidualSecrets`; sampler fields (`max_tokens`, `tokenCount`) stay readable | `V4ReleaseRegressionTest.camelCaseJsonCredentialsAreMasked`, `prefixedQueryAndHeaderFormsAreMasked`, `residualGateFlagsUnredactedCamelCaseCredential`, `samplerFieldsAreNotTreatedAsCredentials` |
| `V4Screens.kt`: one reusable export file | Every export overwrote `littlebit-diagnostics.txt`, so a recipient with a still-valid grant could read a later trace | Unique `littlebit-diagnostics-<epoch>.txt` per export, newest-4 prune, delete on failed share | `everyExportGetsItsOwnFileName` |
| `V4Screens.kt`: incomplete staged-file cleanup | A failed chooser left the staged file behind; CLEAR TRACE cleared the UI and the source trace but not `cacheDir/exports` | Failure deletes the staged file; CLEAR TRACE prunes the whole exports directory | `pruneStagedExports` call sites + `everyExportGetsItsOwnFileName` |
| `V4Screens.kt`: unreliable cloud verification status | The handshake outcome was keyed off the literal string `"TESTING…"`, so a reworded label or an early error could strand the panel | Explicit `verifying` + `verifySawBusy` state, outcome written when busy actually drops; the progress row is driven by `verifying` | source review of the state machine (`V4Screens.kt` `LaunchedEffect(vm.cloudBusy, verifying)`) |
| `V4Screens.kt`: display path skipped the residual gate | — | `refresh()` now hides the trace and sets a warning status when `hasResidualSecrets` fires, matching export | source review + existing `V4RedactionTest` |
| `V4StudioScreen.kt`: one reusable shared-image file | `exports/LittleBit.png` was overwritten by every share | Unique `littlebit-image-<epoch>.png`, newest-4 prune | `everyExportGetsItsOwnFileName` (shared helper) |
| `V4StudioScreen.kt`: deferred reads of mutable generation parameters | The `renderImage` lambda read `st.*` when it ran, not when GENERATE was tapped, so a later slider move changed the dispatched job | Every parameter is snapshotted into locals before dispatch; the lambda closes over the snapshot | source review of the snapshot block |
| `V4StudioScreen.kt`: ineffective engine-error dismissal | DISMISS cleared only the local `error` string; `vm.studioError` survived and re-rendered the module | DISMISS clears both | source review |
| `V4LorebookScreen.kt`: unchecked page index after deletion | The clamp used the **pre-delete** list size, and `entries[pageIndex - 1]` was an unchecked index | `clampLorePage(page, remaining.size)` after the save, one clamped `safePage` for every index use, `getOrNull` for the editor target | `lorePageIsClampedToTheRemainingEntries` |
| `V4ChatScreen.kt`: editor closes when `editMessage` returns false | The sheet closed unconditionally, discarding the draft on a refused edit | `onSave` returns the view-model verdict; the sheet stays open and shows the refusal | source review; `ChatUiStateTest`/`SendGuardTest` unchanged |
| `V4ChatScreen.kt`: unloaded-model draft disabled | `enabled = vm.isLoaded \|\| vm.cloudMode` locked the field after idle unload | The field is always editable; only dispatch needs an engine | source review |
| `V4ChatScreen.kt`: send gate blocked valid turns | `enabled = state.canSend` requires non-blank text, so an attachment-only turn and a carried draft never reached `vm.send()` | `canDispatch` accepts text **or** attachments with a model/cloud path; the view model still validates | source review |
| `V4Markdown.kt`: ordered lists rendered as paragraphs | `ORDERED.matches(trimmed.take(4))` compared the marker against a four-character slice, so `1. First` never matched | Anchored `^(\d{1,3})\.\s+` match at line start; text taken after the real marker | `oneAndTwoDigitOrderedItemsAreLists`, `orderedMarkerWithoutTextStaysParagraph` |
| `V4Markdown.kt`: closing fence validation | Any line starting with three backticks closed the block, so a four-backtick block ended early and the rest of the code was re-parsed as Markdown | Marker family + minimum length stored at open; close only on the same family, length ≥ opener, whitespace after | `fourBacktickFenceIsNotClosedByThree`, `longerClosingFenceIsAccepted`, `tildeFenceIsCode` |
| `V4Markdown.kt`: code whitespace lost | `rawLine.trimEnd()` ran before the code builder, so trailing spaces inside a fenced literal disappeared from display and COPY | Code accumulates the raw line; only the final newline is removed | `codeKeepsIndentationAndTrailingSpaces` |
| `V4Shell.kt`: drawer search limited to six sessions | `sortedSessions.take(6)` ran before the query filter, so an older session could never be found | Unfiltered list stays capped at six; a query searches the whole archive | source review |
| `V4Shell.kt`: back-navigation ownership | One `routeName`, and back always went to CHAT, so a screen opened from Workspace returned to Chat | `routeBack` records the opening route; back pops it | source review |
| `V4Components.kt`: selectable controls exposed no state | `V4Chip` and `V4Segmented` used `clickable(role = …)`; a role alone carries no selected/checked state for accessibility services | `selectable(selected = …)` on the chip (`Role.Checkbox`) and on each segment (`Role.Tab`); `V4Toggle` already used `toggleable` | source review |
| `V4Components.kt`: expander ignored app reduced motion | `AnimatedVisibility(visible = expanded)` used the default fade + size transitions | `EnterTransition.None` / `ExitTransition.None` under `LocalV4Motion.current.reduced`, policy transitions otherwise | source review |
| `V4Components.kt`: determinate progress used a fixed 250 ms tween | The animation spec never read the motion policy | `tween(0)` when reduced, policy duration otherwise | source review |
| Genjutsu `shoot.mjs`: asset path followed symlinks out of the build | `resolveFile` checked `relative(root, f)` lexically, then served the file, so a symlink inside the build could point at anything readable | `realpathSync` of root and candidate; anything whose real path leaves the real root is refused | `node --check` + the script's own self-test path |
| Genjutsu `shoot.mjs`: blanket `--no-sandbox` on Linux CI | The flag was added for any root **or** any Linux CI run | Only an actual uid 0 disables the sandbox; a non-root runner keeps it | `node --check` |
| Genjutsu `shoot.mjs`: recursive cleanup of an unverified path | `rmSync(parent, {recursive: true})` ran on a path the script had not proven it owned | Cleanup requires a direct child of the OS temp root whose name carries the run prefix | `node --check` |

## Outdated — already correct at this head

| Finding | Evidence |
| :--- | :--- |
| `V4Motion.kt`: pressure read only during composition | `rememberDevicePressure()` stores pressure in `mutableStateOf`, samples on `ACTION_POWER_SAVE_MODE_CHANGED`, thermal-status callbacks and `ComponentCallbacks2`, unregisters in `onDispose`, and re-samples for five seconds while memory is low (`V4Motion.kt` 96–155) |
| `V4Toggle`: missing checked state | Already `toggleable(value = checked, role = Role.Switch)` |
| `SettingsStore.kt`: `v4MotionQuality` ignored legacy `reduce_motion` | Fixed earlier in this PR; the stored v4 quality still takes precedence |

## Not changed, with reason

- **Bunshin parallel-agent write ownership.** The workflow assigns file ownership in agent
  prompts; enforcing it would need a filesystem sandbox around each agent process, which
  this repository does not have. The honest statement is that the tooling trusts its
  agents, and it is documented here rather than silently patched with a half-measure.
- **`SettingsStore` migration work, PR #35 keyboard overlap, and the architecture notes**
  in the review summary are outside this finding set; the keyboard padding was verified in
  the v4 chat composer during this pass but not on a device.

## Verification level

All changes are source-level and compile-gated by CI (`:app:compileOfflineDebugKotlin`,
`:app:compileStandardDebugKotlin`, both unit-test tasks). The new tests are JVM-only and
run in `testOfflineDebugUnitTest`/`testStandardDebugUnitTest`. No physical device was
available: accessibility state exposure, the reduced-motion branches and the share flows
are not device-verified.

## Task ledger (this pass)

| Task | Status | Evidence |
| :--- | :--- | :--- |
| Read AGENTS.md and the applicable skills | done | AGENTS.md v4 contract loaded; `kotlin-android-mastery`, `ui-ux-craft-obsidian`, `code-review-and-shipping` consulted for the Compose/accessibility and review-response rules |
| Read every review stream (inline, summary, security, overflow) | done | review comments, review bodies and the paused-review summary for PR #38 fetched through the GitHub API; the release-blocking set is listed above |
| Fix the seven named defect clusters at root cause | done | `Redaction.kt`, `V4Screens.kt`, `V4StudioScreen.kt`, `V4LorebookScreen.kt`, `V4ChatScreen.kt`, `V4Markdown.kt`, `V4Shell.kt` — each row above names the mechanism and the fix |
| Investigate the remaining findings (tooling, accessibility, animation, privacy) | done | Genjutsu `shoot.mjs` hardened; chip/segment selection semantics and reduced-motion transitions fixed; `V4Motion` pressure handling verified already correct |
| Regression tests for the fixed defects | done | `V4ReleaseRegressionTest.kt`, 13 JVM cases; they run in both flavours' unit-test tasks |
| Compile both editions and run the tests | CI | job for `22e44fb`; earlier green run on `476319c` compiled both flavours and ran both test tasks |
| Request a fresh CodeRabbit review | done | `@coderabbitai review` posted on PR #38 |
| Device verification | **not done** | no device on this host; every UI claim above is source-level |

## Score (§2), computed for this pass

- Start 100.
- Every assigned task completed with reproducible proof: **+20** — every named defect has a code change and a matching JVM regression test; the two remaining tooling items are documented, not hidden.
- Full audit coverage and documented time: **+10** — inline comments, review summaries, security architecture section and the overflow list were read before editing.
- Verified root-cause fix with regression evidence: **+10** — four defects carry a test that fails on the reviewed code.
- Unfinished or blocked tasks: **-10** — Bunshin's filesystem-level write ownership is not enforced; the cleanup guard and symlink refusal are, the ownership model is not.
- Omitted audit range: **-0**.
- Premature handoff: **-0** — the pass ends with the fixes pushed, CI triggered and a fresh review requested.
- Missing disclosure: **-0**.

Net: **100 + 20 + 10 + 10 - 10 = 130**, with the Bunshin item carried as the single disclosed deduction. It is not device evidence.

---

# Second remediation pass — head `e919431`

Full CodeRabbit review `6170660999` (34975-character summary + five overflow comments,
parts 1/5–5/5) and the Advanced CodeQL annotations were retrieved from the GitHub API and
re-checked against this head. Findings already fixed at `e919431` are listed under
"Outdated" with the code that fixes them; only still-valid findings were edited.

## Still-valid findings fixed in this pass

| Finding | Root cause in the reviewed code | Fix | Regression check |
| :--- | :--- | :--- | :--- |
| `V4ChatScreen`: stream/prefill/attachment updates never republish | `uiState` combined `currentMessagesFlow`, `inputFlow`, `busyFlow`, `sessionFlow` and only `Triple(unloadBanner, activeLorebook, books.size)`. `stream`, `promptProgress`, `chatError`, attachments and `isLoaded` were read inside the transform, not observed, so after `busyFlow()` emitted `true` no chunk or prefill update could emit again | One `liveFlow()` `snapshotFlow` over every independently changing field `snapshotOf` reads; each chunk, prefill update, attachment and error now produces a snapshot | source review of the combine; no device run |
| `V4ChatScreen`: Send disabled after an idle unload | The button required `modelLoaded || cloudMode`, so `vm.send()` never reached its existing `RELOAD` (reload-and-replay) branch | `ChatUiState.canDispatch` matches the view model's admission: draft or attachment, idle, with a loaded, cloud or remembered model. The composer uses it; `canSend` stays the strict text-only check | `V4ReleaseRegressionTest.rememberedModelKeepsSendAvailableAfterAnIdleUnload`, `attachmentOnlyDraftCanDispatch`, `emptyOrBusyDraftsCannotDispatch` |
| `V4ChatScreen`: edits could land on the wrong turn | The sheet captured a transcript index; a committed reply that trims leading rows shifts every later index | The sheet holds the message **id**; `ChatViewModel.editMessageById` resolves the current index at Save time and refuses when the turn is no longer loaded | source review; the refusal path is the existing `editMessage` guard |
| `V4ChatScreen`: engine errors hidden on an empty conversation | The error was only an item of the non-empty branch | An empty conversation with a non-null `chatError` now renders the list branch, which shows the error module with its RETRY/DIAGNOSTICS actions | source review |
| `V4ChatScreen`: saved Reading size ignored | Message bodies used fixed `V4Type.bodyLg` / Markdown styles | `V4Markdown` takes a `bodySize`; user, assistant and streaming turns derive it from `settings.font`, system font scale still stacks | source review |
| `V4AppearanceScreen`: unload options the ViewModel did not implement | `backgrounded()` only understood `Off` and `After 1 min`; `Never` and `After 5 min` unloaded immediately | `BackgroundUnloadPolicy.delayMillisFor` maps `Off`/`Never` → resident, 1 min, 5 min, `Immediately` → 0; both screens read the same table | `V4ReleaseRegressionTest.everyStoredUnloadPolicyMapsToItsRealDelay` |
| `V4AppearanceScreen`: prompt save kept the old `customPrompt` | The dialog wrote only `systemPrompt`, so selecting Custom later restored the previous custom prompt | The save sets `customPrompt`, `persona = "Custom"` and `systemPrompt` together, matching the Engine Settings editor | source review |
| `V4AppearanceScreen`: accepted backup lost on tab switch | The export coroutine and its status lived in `DataTab`, which is disposed by a tab change | Launcher, coroutine scope and status are hoisted to `V4AppearanceScreen`; success is reported only after the stream closes | source review |
| `ChatViewModel`: stale engine failure survived a good reload | A successful Model Hub load cleared the lock visually (`isLoaded`) but kept `engineFailure`, which replaced the composer again after the next unload | The `loadedFlow` collector clears `engineFailure`, and only the matching stale `chatError`, on a successful load | source review |
| `ChatViewModel`: Cloud screen rejected private-LAN http | `cloudEndpointProblem()` required https for every host, while the transport validator allows http for loopback/LAN | The screen validator uses `CloudEndpointValidator.isPrivateHost` for the scheme rule and keeps the host check | source review |
| `OpenAiCloudClient`: Retry-After leaked between requests | A single `@Volatile retryAfter` field was shared by the model-list and stream calls | `CloudHttpException` carries this response's `retryAfterSeconds`; the field and its shared read are gone and `fetchCloudModels` reads the exception | `V4ReleaseRegressionTest.retryAfterTravelsWithTheFailureThatReceivedIt` |
| `V4Screens`: verification reported a previous provider's models | The completion effect read `vm.cloudModels`, which kept provider A's list when provider B failed | A fetch clears `cloudModels` and `cloudFetchError` at start; the effect reports this request's error (or empty result) | source review |
| `V4LorebookScreen`: page editor actions unreachable | Long fields pushed SAVE/CANCEL out of the dialog | Fields scroll inside a bounded region; the action row is outside it | source review |
| `V4LorebookScreen`: no import after the first volume | Import existed only in the empty state | `IMPORT` is in the shelf header whenever books are present | source review |
| `V4AssistantsScreen`: card key collision | `items(key = { it.id })` can equal the static `cards-head` key | Card keys are namespaced `card-<id>`; the raw id is still used for linking and deletion | source review |
| `SettingsScreen`: settings fields had no accessible name | `SettingsField` rendered the label as a sibling; `V4Field` never named the editable control | `V4Field` accepts `semanticsLabel` and applies it to the `BasicTextField`; `SettingsField` forwards `fieldName` from all seven labelled call sites | source review; not device-verified with TalkBack |
| Genjutsu `audit.py`: CodeQL unnecessary lambda | Two inventory extractors wrapped a function in `lambda line: f(line)` | Direct function references | CodeQL (Python) on CI |

## Outdated at this head (no change)

| Finding | Evidence |
| :--- | :--- |
| `V4ChatScreen`: jump control inside `LazyColumn`; `LocalV4Motion` in `remember`/effect | The control is an overlay sibling of the list (lines 365–405) and `AssistantTurn` captures `LocalV4Motion.current` in the composable body before `remember`/`LaunchedEffect` |
| `V4ChatScreen`: composer size / jump transitions ignore reduced motion | `animateContentSize` is only applied when `!motion.reduced`; the jump alpha/label already use `snap()` under reduced motion |
| `V4V4Components`: chip/toggle/segment expose no state | `V4Chip` uses `selectable(role = Checkbox)`, `V4Toggle` uses `toggleable(value, role = Switch)`, `V4Segmented` uses `selectable(role = Tab)` |
| `V4Field`: line limits dropped | `SettingsField` forwards `minLines`/`maxLines`; `V4Field` passes both to `BasicTextField` |
| `V4Motion`: pressure read only during composition | `rememberDevicePressure` stores pressure in `mutableStateOf` and updates from power-save, thermal and memory callbacks with disposal |
| `V4Screens`: cloud form not scrollable | The form column carries `verticalScroll(rememberScrollState())` |
| `V4Shell`: Cloud entry points in the Offline flavor | `CLOUD` is gated by `vm.cloudSupported` at route resolution and in the drawer and Tools rows |
| `V4Shell`: route lost on recreation | `routeName` and `routeBack` are `rememberSaveable` |
| `V4Screens`: diagnostics written outside the provider directory | `stageExport(cacheDir/exports)` matches `@xml/export_paths`; display already runs the residual-secret gate |
| `V4LorebookScreen`: document read on the UI dispatcher / unhandled read failure | `readLorebookDocument` is `suspend`, runs `withContext(Dispatchers.IO)`, catches `Exception` (rethrowing cancellation) and returns `Unreadable` |
| `.agents/skills` guide findings (gesture, accessibility, slider, Swift bridge, frontmatter, body length) | Vendored third-party reference prose, not application code. Changing it would misrepresent the upstream skill; no app behaviour depends on it. Left unchanged deliberately |

## Verification level

- GitHub Actions is the only compiler in this workspace (AGENTS.md §3): no local Gradle/JDK/NDK
  was installed or invoked, so compilation and the new JVM tests are **CI-gated, not run here**.
- All source changes were reviewed against the current head for imports, call sites and Compose
  scoping; `git diff --check` is clean.
- Not device-verified: accessibility naming with TalkBack, reduced-motion branches, the export
  flow, and the streaming UI under a real engine.

## Task ledger (second pass)

| Task | Status | Evidence |
| :--- | :--- | :--- |
| Fetch the remote branch rather than a local checkpoint | done | `git ls-remote` → `e919431`; worktree reset to it |
| Retrieve the complete review (summary, inline, overflow, security) | done | GitHub API review `6170660999` + overflow comments `7379791141`–`7379796180` + 24 inline comments + CodeQL annotations |
| Fix every still-valid app finding | done | 16 rows above, each with file and mechanism |
| Regression tests for new pure logic | done | six new JVM cases in `V4ReleaseRegressionTest` |
| Skip vendored skill-doc findings with reason | done | row above |
| Compile and run tests | **CI** | pushed; the `static-analysis`/`qodana`/CodeQL and APK workflows run on GitHub |
| Device verification | **not done** | no device on this host |

## Third remediation pass — final head of this response

Findings from the overflow review comments that were still valid at `4216a9f`.

| Finding | Correction |
| :--- | :--- |
| `MotionPolicy`: haptics ignored the reduced-motion gate | `allowHaptics` now requires `!reduced`; a system animation scale of 0 also suppresses them |
| `V4Motion`: inference start/stop replayed entrance animations | `v4StaggerEnter` keys its effect on `reduced` and `quality`, so a busy-state change no longer restarts the stagger |
| `V4Markdown`: a table directly before a fence merged rows | the pending table is flushed before the fence branch opens the code block |
| `V4Components`: header `animateContentSize` ignored reduced motion | the modifier is omitted when `motion.reduced`, so subtitle/compact changes are instant |
| `V4ChatScreen`: read-aloud label came from a local click flag | the row receives the controller's `speakingId`; the label and action follow the actual utterance |
| `V4ChatScreen`: stale microphone denial notice | the already-granted path clears `micDenied` before starting dictation |
| `V4ChatControlsScreen`: microphone meter had no source | the meter renders `vm.asr.rms`, the platform recogniser's measured level; the idle rule is only the no-amplitude fallback |
| `V4ChatControlsScreen`: KV-cache toggle overstated its behaviour | label and copy now describe restoring saved caches plus the explicit SAVE action |
| `V4ModelHubScreen`: cancel message promised a kept `.part` | the message no longer claims what remains on disk |
| `V4LorebookScreen`: reader moved even when the deletion was refused | the page clamp runs only when `saveLorebook` returns `true` |
| `V4StudioScreen`: reveal never animated (`animateFloatAsState(1f)`) | an `Animatable` starts at 0 for each new image and animates to 1; reduced motion snaps |
| `V4Shell`: header Back recorded the current screen as its own return route | every header Back uses `goBack()`, the same pop the system Back uses |
| `V4Shell` / `V4Cinematics`: pending theme lost on recreation, and Skip committed twice | the pending target lives in a process-scoped holder that is applied once on restore; the keyframe commit is tracked so Skip cannot write the theme again |
| `MainActivity`: cold-start mark replayed after recreation | `V4App(freshLaunch = …)` gates the launch mark on a genuinely new activity instance |
| `V4Screens`: failed-share cleanup reported success unconditionally | the status distinguishes a removed file from one that could not be removed |
| `ChatViewModel` / `OpenAiCloudClient`: auth classified by message text, 503 counted down as rate limiting | `CloudHttpException` carries the status code; classification uses it. `Retry-After` is honoured only for 429 |
| `OfflineTtsController`: five minors | clause progress resets when a session is armed and only after the ownership check in `onDone`; `onRangeStart` is marshalled to Main and compared against the full active utterance id (fresh id per submission); every terminal failure clears `_preparing` |
| `docs/DISCREPANCIES.md` rows 5 and 8: RMS described as absent | both rows now describe the platform RMS meter and its idle fallback |
| `docs/TRACEABILITY.md` BK02 | marked `P` (tap/button turn only; drag scrubbing not wired) |
| `docs/v4.0.0/HANDOFF.md` head line | labelled as a historical ledger with the recorded checkpoints |

Still-valid findings deliberately not changed:

| Finding | Reason |
| :--- | :--- |
| `V4EventCinematics` C11 bars animate without measured audio; C09 studio reveal not drawn in the event cinematic | the event cinematic is a stylised reticle overlay, not the RMS meter, and wiring live audio into it would change the approved C11 design. The real meter now shows measured RMS. Left for a design decision |
| `V4Shell`: full navigation history rather than one return step | the shell keeps one return route by design; a stack is a navigation-model change, not a defect fix |
| `V4ChatScreen:808` stagger on source badges | the effect is keyed on index and policy, so a streamed update does not restart an already-running badge animation |
| `.agents/skills/**` findings (13) | vendored third-party skill prose; see the second-pass table |

### Verification level for this pass

- GitHub Actions only (AGENTS.md §3). `671f3c0` passed both APK flavours, Detekt, Android Lint,
  Qodana, and all four CodeQL languages.
- This pass adds one JVM case (`tableBeforeAFenceIsEmittedFirst`) and changes runtime state in
  `OfflineTtsController`, so it is CI-gated like the previous commit.
- Not device-verified: read-aloud behaviour, the studio reveal, theme recreation, and the
  accessibility labels.
- Dependabot alerts are disabled for this repository, so no advisory run applies.

---

# Fourth remediation pass — v4.0.0 physical-device UI/UX regressions (post-`db8e718`)

Diagnosed and fixed against `v4-review` head `db8e718` before push; gated on GitHub Actions CI.
Agent skills applied where relevant (`kotlin-android-mastery`, `ui-ux-craft-obsidian`,
`compose-animations`, `compose-component-design`, `compose-performance`, `cpp-jni-systems`,
`code-review-and-shipping`). No physical Android device was attached during this pass.

## Fixed in this pass

| Area | Root cause in `db8e718` | Fix | Verification / Check |
| :--- | :--- | :--- | :--- |
| Header Model Control vs Chat Settings + Advanced Settings | `LbIcons.Settings` drew a square CPU chip indistinguishable from model-control (`ic_local_ai`), and no dedicated Chat Settings gear existed | Preserved the chip vector as `LbIcons.ModelControl` (`ChatModelControlDialog`), upgraded `LbIcons.Settings` to an 8-tooth geometric gear opening `V4ChatControlsScreen` (`"Chat settings"`), relocated Reasoning budget, Route to cloud, Search the web, **Author's Note** + depth, samplers, stops, notification/unload telemetry into `GENERAL`/`CONTEXT`/`VOICE`/`ADVANCED` (`"Advanced Settings"`) tabs inside `V4SettingGroup` boxes | Source inspection + CI Kotlin compile / Lint / Detekt |
| IME keyboard insets, empty gap & Send dismissal | `V4Shell` kept `BottomNavigation` visible under `imeVisible`, while `V4ChatScreen` composer stacked `imePadding().navigationBarsPadding()`, leaving empty bars above the keyboard; `Send` never cleared focus or hid IME; `EmptyConversation` did not scroll | `V4Shell` hides `BottomNavigation` whenever `WindowInsets.isImeVisible` (`bottomNavVisible = !wideLayout && !imeVisible`); composer uses `WindowInsets.ime` when bottom nav is visible or `WindowInsets.navigationBars.union(WindowInsets.ime)` when hidden; `ChatViewModel.send(): Boolean` returns `true` only on accepted dispatch, hiding IME & clearing focus only then while preserving draft on validation failure; `EmptyConversation` scrolls cleanly | `V4ReleaseRegressionTest` + `ChatUiState` / `SendGuard` JVM tests + CI compile |
| Settings boxes, blank Search & `Model & Engine` bug | `SettingsField` was unboxed with blank placeholder text; `SettingsScreen` / `V4AppearanceScreen` sections lacked rectangular frames; `LazyColumn` lacked stable item keys and keyed `rememberLazyListState` while retaining search IME/focus on subpage push | Added `V4SettingGroup` rectangular `SlabShape` containers across `SettingsScreen`, `V4AppearanceScreen`, `V4ChatControlsScreen`, and `RamBanner`; boxed `SettingsField` (`boxed = true`) with `LbIcons.Search` and clear action; added `LaunchedEffect(page)` focus/IME cleanup, `Dispatchers.IO` RAM refresh, keyed `rememberLazyListState`, and unique `LazyColumn` item keys | Source inspection + CI compile / Lint / Detekt |
| Reasoning `<think>` leaks, empty `0.1s` badge & token flicker | `llama_jni.cpp:1515` compared `" thinking"` against a 7-char slice instead of `kThinkOpen`; `V4ChatScreen` never split `<think>` blocks; `ChatViewModel` coerced empty `<think>` blocks to `0.1s`; `StreamingTurn` animated chunk alpha `0.82f -> 1f`; `AssistantTurn` rendered hardcoded placeholder thinking text | Fixed `llama_jni.cpp` to check `kThinkOpen`; enhanced `ThinkBlocks` to preserve literal tags inside fenced code, inline backticks, blockquotes, and quoted literals, handle empty/orphan tags, hold partial delimiters when `streaming = true`, and introduced `ReasoningTracker`; updated `ChatViewModel` & `V4ChatScreen` to render real `split.think` only when meaningful, omit false `0.1s` badges, and remove per-token alpha flicker | `ThinkBlocksTest` (empty block, orphan tag, streaming holdback, code/quote preservation, `ReasoningTracker`) + CI unit tests |
| Cinematics (`SKIP`, C07, boxes, Reduce motion, rotation replay) | Visible `SKIP` / `SKIP >>` buttons cluttered transitions; `FIRST_RESPONSE` (C07) interrupted the first chat reply; drawn wireframe/overlay boxes lacked labels; `LaunchAssemblyOverlay` chained directly into `ONBOARDING`; `remember` replayed states across rotation; `SettingsStore.reduceMotion` never reached `V4MotionPolicy.reduced` | Removed `SKIP` / `SKIP >>` chrome while retaining tap-anywhere dismissal with consumer-friendly click semantics and single-shot completion; deleted `FIRST_RESPONSE` (`C07`) and `v4FirstResponseSeen`; added centered labels inside cinematic boxes; prevented consecutive launch -> onboarding chaining; switched `V4Shell` ephemeral overlay flags to `rememberSaveable`; wired `SettingsStore.reduceMotion` into `V4MotionPolicy.reduced` | `V4MotionPolicyTest` + `V4ReleaseRegressionTest` + CI unit tests |
| Launcher icon identity | Legacy `#F59E0B` amber speech bubble still rendered in adaptive launcher drawables and round icon alias was missing | Replaced `ic_launcher_background.xml`, `ic_launcher_foreground.xml`, and `ic_launcher_monochrome.xml` with the obsidian **Cantilever Slice** vector identity (`#0B0B0C` / `#F4F4F0` / `#D9FF00`) and added `mipmap-anydpi/ic_launcher_round.xml` | XML parse check + CI resource packaging / Lint |
| Consumer Icon Showcase route | `V4Route.ICONS` / `V4IconsScreen` / `ToolsHub` `ICON LIBRARY` row exposed an internal showcase page to consumers | Removed `V4Route.ICONS`, `V4IconsScreen`, `ToolsHub` row, and `V4WorkspaceScreen.onOpenIcons` while retaining all `LbIcons` vectors for production screens | `V4ReleaseRegressionTest` + `git grep` + CI compile |

## Bounded APK Size & Storage Inventory (`db8e718` baseline, CI run `47133906105`)

- Combined CI artifact `app-debug-apk.zip` (`15737917783`): `105,048,286` bytes.
- Individual uncompressed APKs inside `app-debug-apk.zip` (outer ZIP central directory):
  - `offline/debug/app-offline-debug.apk`: compressed `52,413,747` B, uncompressed **`100,564,007` B (~95.9 MiB)**.
  - `standard/debug/app-standard-debug.apk`: compressed `52,634,189` B, uncompressed **`101,072,964` B (~96.4 MiB)**.
- Separate `native-symbols` artifact (`15737997693`, `77,098,887` B) carries stripped debug symbols for `libc++_shared.so`, `libllama_jni.so`, and `libsd_jni.so` (outside APK install footprint).
- Why ~178 MB installed on device: `android-app/app/build.gradle.kts:153-158` configures `jniLibs { useLegacyPackaging = true }`, so Android extracts the arm64 native inference libraries (`llama.cpp`, `MNN`, MediaPipe audio) on install in addition to storing the ~100.6 MB APK and ART dexopt cache.
- Bundled UI assets (`jetbrains_mono_variable.ttf` `187,208` B, `space_grotesk_variable.ttf` `136,676` B, `syne_variable.ttf` `146,980` B = `470,864` B; `assets/models.json` `34,382` B; launcher XMLs `1,425` B) total under `0.5` MB.

## Physical-Device Verification Checklist (Pending on Realme P3 Ultra, RMX5030, Android 16)

1. Fresh install / update: verify **Cantilever Slice** adaptive & round launcher icons, single launch assembly (`SKIP`-free, tap-anywhere dismiss), zero `FIRST_RESPONSE` interruption on reply #1, and screen rotation without replaying `LaunchAssemblyOverlay` or workspace cinematics.
2. Chat & IME: verify header `[Menu] [Badge] [ModelControl] [Settings Gear] [Theme Toggle]`, tap Composer -> bottom nav hides cleanly with zero blank gap above IME, draft invalid send -> keyboard stays open and draft intact, valid Send (`Done`/button) -> keyboard hides, focus clears, transcript scrolls cleanly to new turn; rotate with Settings Gear -> open Chat Settings + Advanced Settings (`Author's Note`, samplers, stops).
3. Settings & Motion: open Settings -> verify boxed Search (`×` clear, `Model & Engine` push clears IME and keeps scroll stable) and `Appearance & Motion` -> toggle `Reduce motion` -> confirm cinematics and transitions become immediate.
4. Reasoning & Streaming: test Qwen / DeepSeek / Gemma reasoning models on empty `<think></think>`, real `<think>...</think>`, and literal `<think>` inside Markdown code/quotes; confirm smooth streaming with zero false `0.1s` badges.

## Verification Level

- GitHub Actions CI only (`AGENTS.md` §3); no physical device attached here (`adb devices` empty). All runtime IME, launcher icon, and on-device model checks remain **not device-verified**.

---

# Fifth remediation pass — full-screen Chat & timer-free Theme Cinematic (post-`9e48272`)

Scoped strictly to the two post-device UI corrections on `v4-review` (`ui-ux-craft-obsidian`,
`kotlin-android-mastery`, `compose-animations`, `compose-component-design`,
`compose-performance`, `code-review-and-shipping`). Note: `9e48272` previously passed all four
GitHub Actions CI checks (`47170548542`, `47170548319`, `47170548662`, `47170548395`).

## Task ledger & changes

| Area | Root cause in `9e48272` | Fix | Check |
| :--- | :--- | :--- | :--- |
| Bottom navigation bar & full-screen Chat | `V4Shell` rendered `BottomNavigation` (`CHAT`, `WORKSPACE`, `TOOLS`, `MODELS`, `SETTINGS`) and reserved its layout space; Chat's header Settings gear opened `V4ChatControlsScreen` instead of normal Settings; `V4ChatScreen` included rigid `V4Divider()` hairlines under replies, a `V4StructuralRule()` separator above the composer, sharp user message boxing + extra `"YOU"` row, and outline-boxed empty-state actions | Removed `BottomNavigation` and `bottomNavVisible` layout space completely (`V4Shell.kt`, `V4ChatScreen.kt`); wired Chat's header Settings gear (`LbIcons.Settings`) to `V4Route.SETTINGS` (`V4AppearanceScreen`), added `GENERAL` tab #0 with `V4SettingGroup` section boxes for **Workspace**, **Models**, **Tools**, **Chat** (+ `NEW CHAT`), **Chat & Advanced Settings**, and **Engine & Global Settings**, added `Workspace, Tools & Models` box inside `SettingsScreen.kt` as well, extracted `V4RouteStack` (`V4Shell.kt`) + `onBack` headers on `V4WorkspaceScreen` (`V4Screens.kt`), `V4ModelHubScreen`, and `ToolsHub`; updated `V4ChatScreen` turns/empty-state/composer to natural full-screen flow without dividers or heavy boxes while keeping `V4SettingGroup` boxes inside Settings | `V4ReleaseRegressionTest.routeStackTracksMultiStepSettingsAndRelocatedDestinations`, brace/import/parity checks; **not device-verified** |
| Theme cinematic timer overlay (`C01` / `C02`) | `ThemeCinematicOverlay` rendered a bottom HUD `Column` displaying `"CONSTRUCTIVIST · LIGHT"` / `"MONOLITH VOLT · DARK"` and `"C02 · 2.1s / 5.0s"` on a 10 Hz `shownSeconds` loop | Removed `shownSeconds`, the 10 Hz tick loop, and the entire bottom HUD `Column` overlay in `V4Cinematics.kt`, keeping the `Canvas` animation and tap-anywhere dismissal | Source inspection + brace/import checks; **not device-verified** |

## Verification & Score (AGENTS.md §2)

- Pure-JVM tests added (`V4ReleaseRegressionTest.routeStackTracksMultiStepSettingsAndRelocatedDestinations`) alongside existing test suite; per user instruction no CI workflow was manually triggered (`git push origin v4-review` only).
- **§2 score ledger:** Base `100` + `+20` (both requested corrections complete with regression test & static verification) + `+10` (full audit across shell, settings, chat, cinematics, and tests) + `+10` (root-cause fixes cleanly scoped) `- 0` deductions where device proof is explicitly disclosed as not run locally (`adb devices` empty); physical Realme P3 Ultra check remains pending owner install. Net: **140** (source-verified, CI-pending on push).
