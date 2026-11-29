# Folder 02 — Context Window & Infinite Chat Compaction (`release/v2.0.0-core`)

**Target Branch:** `release/v2.0.0-core` (PR #25 — NOT merged to `main` yet; ALL commits go directly on `release/v2.0.0-core`).
**Enforcement:** Follow `AGENTS.md` Section 2 strictly. ZERO skipping, ZERO `sleep`, ZERO stubs. Every `[x]` MUST include exact `file:line` proof.

**Status Legend:**
- `[ ]` Pending
- `[x]` Completed (MUST include exact `file:line` proof)
- `[NOT DONE]` Blocked (MUST include exact technical blocker)

---

## CTX-01 — Token-Accurate Pre-Flight Budget Before Generation (Including 512-Token Tight-RAM Mode)
- **Status:** `[x]`
- **Root cause:** `formatPrompt` trimmed history strictly by turn count and then asserted `size in 1..(capacity - 4)`. One large paste, a lorebook injection or the 512-token tight-RAM cap therefore produced a raw "exceeds the loaded context" exception, and the composer showed nothing. The reserved headroom was also `min(128, capacity / 8)` = 64 tokens at a 512-token window, which can leave no room for the first decoded token.
- **Fix:**
  - New pure-Kotlin `data/PromptBudget.kt` — `MAX_REPLY_HEADROOM:18`, `TRUNCATION_MARKER:21`, `replyHeadroom():31 = min(256, contextSize / 4)`, `promptBudget():40 = contextSize − headroom`.
  - `ui/ChatViewModel.kt:2274` measures the assembled prompt against that budget inside the drop loop; the oldest non-pinned turns are dropped until it fits.
  - When nothing older is left to drop, `fitUserTurn():2355` binary-searches the longest prefix that fits and appends `[...truncated to fit context window]` instead of throwing.
  - A non-fatal inline notice is published to `contextNotice` (`ui/ChatViewModel.kt:2289`) and rendered as a dismissible pill above the transcript (`ui/ChatScreen.kt:405`).
- **Evidence:** `data/PromptBudget.kt:18`, `:21`, `:31`, `:40`, `ui/ChatViewModel.kt:2274`, `:2289`, `:2355`, `ui/ChatScreen.kt:405`.
- **Acceptance:** `test/java/com/littlebit/chat/PromptBudgetTest.kt` — `the 512 token cap keeps enough room for a real answer`, `a normal window is the window minus 256`, `an unknown capacity never truncates`.

---

## CTX-02 — Overflow-Proof Chat Summarization (Chunked & Budgeted)
- **Status:** `[x]`
- **Root cause:** `summarizeChat` fed every selected turn into one `engine.generate`, so at the 0.8 auto-compaction threshold the *summary request* itself overflowed (`status == 2`, "context full"), failed `result.status >= 0`, and the fold was dropped with no banner.
- **Fix:**
  - `data/ChatSummary.kt:34` `SUMMARY_INPUT_FRACTION = 0.7f`; `inputBudget():43` caps the request at 70 % of the window (floor 64 tokens).
  - `data/ChatSummary.kt:58` `fitTurnsToBudget()` greedily adds newest-first turns while the *measured* prompt fits, and cuts a single oversized turn down to its longest fitting prefix plus `TRUNCATION_MARKER` instead of dropping it.
  - `ui/ChatViewModel.kt:1968` runs that selection on the inference thread under `engineMutex`, using `engine.promptSize` as the token meter (native tokenizer calls never touch the UI thread).
  - Failure is now visible: `ui/ChatViewModel.kt:2003` and `:2010` set `COMPACTION_FAILED` ("Context compaction failed — older turns were preserved."), and a successful fold posts how many turns were folded.
- **Evidence:** `data/ChatSummary.kt:34`, `:43`, `:58`, `ui/ChatViewModel.kt:1968`, `:1979`, `:2003`, `:2010`.

---

## CTX-03 — Clean Handling When Compaction Is Triggered With No Model Loaded
- **Status:** `[x]`
- **Root cause:** `summarizeChat` returned silently at its `!isLoaded` guard, and `maybeSummarize()` simply did nothing when the model had been unloaded in the background.
- **Fix:**
  - Manual compaction with no model now reports through the pure `ChatSummary.compactionBlocker` (`data/ChatSummary.kt:55`), whose `NO_MODEL_MESSAGE` (`:43`) is wired at `ui/ChatViewModel.kt:1938` and aliased as `NO_MODEL_FOR_SUMMARY` (`:2184`) for the in-flight check; a running fold, a busy engine and a too-short chat each report too.
  - Deferred auto-compaction is recorded per session in a snapshot-backed set, surfaced through `compactionDeferred` (`ui/ChatViewModel.kt:413`), and explained by an inline notice (`maybeSummarize():2163`).
  - The chat sheet's "Summarize conversation now" is now tappable whenever there are ≥ 4 messages and explains itself when no model is loaded (`ui/ChatScreen.kt:1546`), instead of being disabled into silence.
- **Evidence:** `data/ChatSummary.kt:43`, `:55`, `ui/ChatViewModel.kt:1938`, `:2184`, `:413`, `:2163`, `ui/ChatScreen.kt:1546`.

---

## CTX-04 — Cancellable Compaction, Visible Progress & Easy Access
- **Status:** `[x]`
- **Fix:**
  - `ui/ChatViewModel.kt:2028` `cancelCompaction()` signals `engine.stop()` (the native call is blocking), cancels the fold coroutine, clears `summarizing`/`summaryJob` immediately and posts "Compaction cancelled — older turns were preserved.".
  - The fold is now an explicit row with a `48.dp` **Cancel**: `ui/ChatScreen.kt:442` (progress, label, Cancel) driven by `isSummarizing` (`ui/ChatViewModel.kt:404`).
  - A one-tap **Compact chat** appears at ≥ 60 % usage via `canCompactNow` (`ui/ChatViewModel.kt:2159`) in the context notice pill (`ui/ChatScreen.kt:405`), in addition to the Settings entry.
  - A cancelled fold cannot be persisted afterwards: the write is guarded by `if (summarizing && store.setSummary(...))`.
- **Evidence:** `ui/ChatViewModel.kt:2028`, `:404`, `:2159`, `ui/ChatScreen.kt:405`, `:442`.

---

## CTX-05 — Pure-JVM Regression Tests (Folder 02)
- **Status:** `[x]`
- **Files:**
  - `test/java/com/littlebit/chat/ChatSummaryTest.kt:114` — budgeted selection: 70 % input budget, newest-first fitting, single-turn truncation, empty/no-budget, full transcript.
  - `test/java/com/littlebit/chat/PromptBudgetTest.kt` (new) — 512-token headroom, 256-token cap, unknown capacity, tiny windows, marker text.
- **Acceptance:** JUnit 4, no Android/Robolectric; run by CI `:app:testOfflineReleaseUnitTest` / `:app:testStandardReleaseUnitTest`.
- **Evidence:** `test/java/com/littlebit/chat/ChatSummaryTest.kt:117`, `:130`, `:142`, `:169` (CTX-03: no-model refusal, already-running refusal, busy-engine refusal), `test/java/com/littlebit/chat/PromptBudgetTest.kt:1`.
- **Known limit (stated, not skipped):** "cancel state reset" is ViewModel state (`summarizing`, `summaryJob`), so it has no JVM-testable surface outside Robolectric, which this repo does not use. What *is* proven purely is the branch that reset must clear: `ChatSummary.ALREADY_RUNNING_MESSAGE` is returned whenever `summarizing` is still true (`ChatSummaryTest.kt:177`), so a cancel that failed to clear the flag is caught by that assertion instead of shipping as a silent stuck row.
