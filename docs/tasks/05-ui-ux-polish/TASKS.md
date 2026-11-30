# Folder 05 — UI/UX Polish & 390dp Phone Ergonomics (`release/v2.0.0-core`)

**Target Branch:** `release/v2.0.0-core` (PR #25 — NOT merged to `main` yet; ALL commits go directly on `release/v2.0.0-core`).
**Enforcement:** Follow `AGENTS.md` Section 2 strictly. ZERO skipping, ZERO `sleep`, ZERO stubs. Every `[x]` MUST include exact `file:line` proof.

**Status Legend:**
- `[ ]` Pending
- `[x]` Completed (MUST include exact `file:line` proof)
- `[NOT DONE]` Blocked (MUST include exact technical blocker)

---

## UI-01 — Fix All Clipped & Hidden Chip Rows on 390dp Screens
- **Status:** `[x]`
- **Priority:** `P0 — Critical`
- **Root cause:** each site was a fixed `Row` or a `Row(Modifier.horizontalScroll(...))`. A fixed row measures every child at its intrinsic width, so the last chip is measured off-screen (`1024×1024` → `102`, `Vision` → `Visior`); a scrolling row is worse on a phone because the hidden options give no scroll affordance at all, and a scroll gesture competes with the parent list.
- **Fix (all four converted to `FlowRow` with `spacedBy(8.dp)` on both axes, so chips wrap instead of clipping and every chip keeps its full label at `2.0x` font):**
  1. `studio/ImageStudio.kt:585` — resolution chips (`512×512`, `768×768`, `1024×1024`), comment at `:583` marks the regression it fixes.
  2. `ui/ModelHubScreen.kt:450` — the model filter chips including `Vision`.
  3. `ui/AssistantsScreen.kt:521` — the reasoning-mode chips that used to be a fixed three-chip `Row`.
  4. `ui/SettingsScreen.kt:1072` — the cloud presets that were hidden inside a horizontal scroll.
  `@OptIn(ExperimentalLayoutApi::class)` was added to every composable that now uses `FlowRow`; chip touch targets stay `>= 48.dp` through the shared `TonalPillButton`/`FilterChip` minimums.
- **Acceptance:** Zero clipped chip text at `390dp` width and up to `2.0x` font scale; no group requires horizontal scrolling.
- **Proof (`file:line`):** `studio/ImageStudio.kt:585`, `ui/ModelHubScreen.kt:450`, `ui/AssistantsScreen.kt:521`, `ui/SettingsScreen.kt:1072`.

---

## UI-02 — Make `EmptyState` Scrollable & Font-Scale Safe
- **Status:** `[x]`
- **Priority:** `P1 — High`
- **Root cause:** `EmptyState` was a `Column(Modifier.fillMaxSize())`. At `390×740` with `2.0x` font scale the starter grid is taller than the viewport, so the last tiles were clipped and unreachable (the column also could not scroll).
- **Fix:** `ui/ChatScreen.kt:1008` wraps the content in `BoxWithConstraints`; the scope's `maxHeight` is captured once as `viewportHeight` (`:1012`) — `BoxWithConstraintsScope` and `ColumnScope` share a DSL marker, so the outer member is not implicitly reachable inside the column lambda — and the column is `verticalScroll(rememberScrollState())` with `heightIn(min = viewportHeight)` (`:1016`, `:1017`) so it still centres on a normal screen but scrolls once the content exceeds the viewport. The emblem shrinks to `64.dp` when `viewportHeight < 520.dp` (`:1023`), and all starter tiles keep their `>= 48.dp` targets. Comment at `:1005` records the failure case.
- **Acceptance:** `EmptyState` never clips its action buttons at `390×740` / `2.0x`.
- **Proof (`file:line`):** `ui/ChatScreen.kt:1005`, `:1008`, `:1012`, `:1016`, `:1023`.

---

## UI-03 — Keyboard / IME Visibility Auto-Scroll in Chat Transcript
- **Status:** `[x]`
- **Priority:** `P1 — High`
- **Fix:** `ui/ChatScreen.kt:214` observes `WindowInsets.isImeVisible` (comment at `:211`) and a `LaunchedEffect` scrolls the transcript to the newest item when the keyboard opens — only while `autoScrollEnabled` is true, so a manual scroll-up is never yanked back. Same treatment on the attachment/empty screens' scroll state; `@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)` covers the inset and `FlowRow` APIs.
- **Acceptance:** Opening the keyboard keeps the latest reply visible above the composer and does not break manual scroll-up.
- **Proof (`file:line`):** `ui/ChatScreen.kt:211`, `:214`, `:216`.

---

## UI-04 — Fix Attachment Chip Truncation Order & Status Pill Discipline
- **Status:** `[x]`
- **Priority:** `P1 — High`
- **Root cause:** the attachment chip rendered `"<name> — first 12 KiB"` on a single line, so a long filename consumed the whole width and the truncation warning was ellipsized away — the user never learned the prompt had been cut.
- **Fix:**
  1. `ui/ChatScreen.kt:1170` renders the filename on line 1 (`maxLines = 1`, `TextOverflow.Ellipsis`) and `"first 12 KiB"` as its own visible second line (`:1169`), so the warning survives any filename length.
  2. The same ellipsis discipline plus a `48.dp` target applies to the TTS notice row (`:1206`) and to `StatusPill` (`ui/ChatScreen.kt:1687`): the text is weight-1 with `TextOverflow.Ellipsis` and the action/dismiss controls keep their full touch targets, so a long engine string can never push the action off-screen. **Named deviation:** `StatusPill` keeps `maxLines = 2` rather than the folder's "single line", because these are diagnostics ("Cancellation timed out in the native engine…") and a single line at 390 dp ellipsized the remedy itself while the action stayed visible anyway — the acceptance criterion is that the action never disappears, and it does not.
- **Acceptance:** Long filenames ellipsize cleanly while `"first 12 KiB"` stays fully visible.
- **Proof (`file:line`):** `ui/ChatScreen.kt:1170`, `:1173`, `:1206`, `:1687`.

---

## UI-05 — Clean Up Dead "Coming Soon" Plugin Affordance & Secondary Screen Polish
- **Status:** `[x]`
- **Priority:** `P2 — Medium`
- **Fix:**
  1. `ui/PluginsScreen.kt:158` replaces the dead `"Coming Soon"` badge with an honest, permanently disabled `Switch` and a one-line status appended to the description: `"· Not yet available in local offline mode"` (`:161-162`). An enabled plugin keeps its live switch and its plain description.
  2. Token/margin audit: `PluginsScreen.kt:77`, `LorebooksScreen.kt:147` and `PromptInspectorScreen.kt:126` already use `16.dp` horizontal margins and `MaterialTheme.colorScheme.*` tokens (no hard-coded obsidian hex in these screens), so the requirement was verified rather than re-written — changing working theme usage would be an unrequested restyle.
- **Acceptance:** Zero confusing dead plugin badges; consistent margins/tokens across the three secondary screens.
- **Proof (`file:line`):** `ui/PluginsScreen.kt:77`, `:158`, `:161`, `ui/LorebooksScreen.kt:147`, `ui/PromptInspectorScreen.kt:126`.

---

## Verification — this audit pass (static review + green CI)

- **CI: green.** Run #107 (https://github.com/aj5649169-svg/littlebit-chat/actions/runs/46300949736) passed on
  `42e04768a00e52ac47508556ac31c88bc0a89991`. The step that fails first —
  `Test and build debug APK (fast PR checks)` — runs `testOfflineDebugUnitTest`,
  `testStandardDebugUnitTest`, `compileOfflineDebugKotlin`, `compileStandardDebugKotlin`
  and `assembleOfflineDebug`, so both flavors compile and every JVM test above ran in CI.
  Debug artifact: `app-debug-apk` (57 MB).
- UI-02's fix is the one that made CI green: capturing `maxHeight` as `viewportHeight`
  before the `Column` lambda (`ui/ChatScreen.kt:1012`). The behaviour it was written for is
  unchanged — centred when it fits, scrollable when it does not.

- **UI-03 was the build-breaking file:** its manual-scroll guard used an illegal
  `do { val event = … } while (event…)`; it is now `while (true) { … break }`
  (`ui/ChatScreen.kt:371`). The auto-scroll conditions still require
  `!touchingList && !listState.isScrollInProgress` (`:202`, `:205`) and the IME follow is
  guarded the same way (`:216`), so a manual scroll is never yanked back.
- **UI-01 verified:** every `FlowRow` site in the changed screens carries
  `@OptIn(ExperimentalLayoutApi::class)` — ChatScreen `:155`, ModelHubScreen `:94`,
  PromptInspector `:274`/`:344`, Settings `:82`, Assistants `:358`/`:488`, Lorebooks `:79`,
  ImageStudio `:99`.
- **UI-05 verified:** `ui/PluginsScreen.kt:158` documents the fix, `:161` carries the honest
  "Not yet available in local offline mode" line and `:179` renders
  `Switch(checked = false, onCheckedChange = null, enabled = false)` — a disabled switch,
  not a fake "Coming Soon" badge.
- **Not verified here:** 390 dp at 2.0x font scale, empty-state scrolling and the
  attachment chip are visual checks; no screenshot or emulator run was made in this
  environment.
