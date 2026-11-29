---
name: kotlin-android-mastery
description: Kotlin, Android, Jetpack Compose and Material 3 Expressive rules for LittleBit Chat. Use for any Kotlin source change, ViewModel/UiState/Flow work, Compose screen or recomposition bug, edge-to-edge or IME inset problem, LazyColumn jank, theme wiring, or pure-JVM unit test.
---

# Kotlin & Android mastery

## 0. Build reality

CI is the compiler (see `AGENTS.md`). Never run Gradle locally. Before pushing, read
the touched files and check: imports resolve, signatures match callers, both flavor
source sets still satisfy the API, XML/manifest references exist, JNI names unchanged.

## 1. Language

- `val` by default; `data class` plus `copy()` for state, never in-place mutation of
  a shared model.
- `sealed interface` for state/result hierarchies so `when` is exhaustive; no boolean
  flag clusters.
- No `!!`. Use `requireNotNull(x) { "why" }` with a real message, or handle null.
- No `lateinit` where a safe default exists; no side-effecting getters.
- Value classes for ids (`@JvmInline value class`) instead of bare `String`.
- Expression bodies for one-liners; no `Pair`/`Triple` in hot paths.
- Errors: exceptions for programmer error, `Result`/sealed type for expected failure.

## 2. Coroutines and Flow

- Structured concurrency only: `viewModelScope`, `lifecycleScope`, or a passed-in
  scope. Never `GlobalScope`, never a detached thread.
- `Dispatchers.IO` for SQLite, files, SAF and binder calls. Never block Main.
- No `runBlocking` in app code; no `.get()` on a `Deferred` off the owning scope.
- UI state is a single `StateFlow<ChatUiState>`; collect with
  `collectAsStateWithLifecycle()`. `SharedFlow` only for one-shot events.
- `flowOn` moves the upstream producer, not the collector; do not `.flowOn` after a
  terminal operator and expect it to apply.
- Cancellation: `ensureActive()` in long loops, release native/handles in `finally`,
  never swallow `CancellationException`, never hold a lock across a suspension point
  that can be cancelled.
- Debounce expensive derivations (token estimate, prompt assembly) instead of
  recomputing per keystroke or per token.

## 3. Compose state and recomposition

- **Never read a plain `@Volatile`/non-snapshot field in a composable.** Snapshot does
  not observe it, so the UI silently never updates. Cross-thread values must live in
  `mutableStateOf`, written on Main (or inside a snapshot).
- **Never mutate `SnapshotStateList`/`SnapshotStateMap` off the main thread.** Build a
  new immutable list and assign it in one write.
- Composables read `ChatUiState` only. No composable touches `ChatViewModel` fields,
  and no screen keeps its own copy of model/lore/summary state.
- Complete `remember` keys; `remember { derivedStateOf { … } }` only for genuinely
  derived values, plain getters for trivial ones.
- Defer fast-changing reads into lambdas or `graphicsLayer` so they land in layout/draw
  instead of composition. Never read-then-write the same state in one composition pass.
- Hoist `CompositionLocal` reads out of lazy items; pass resolved values down.
- `LazyColumn`: primitive `key` **and** `contentType` on every item; `itemsIndexed`
  instead of `indexOf`; never `collectAsState*` per item; no analytics side effects in
  items.
- Effects: side effects never in the composable body; `LaunchedEffect` only for
  suspend work; `rememberUpdatedState` for callbacks captured in long-lived effects;
  `remember` heavy allocations (formatters, paths).
- Small bounded lists (≤10) use `Row`/`Column`, not a lazy layout.

## 4. Edge-to-edge and insets

- `enableEdgeToEdge()` before `setContent`; `adjustResize` in the manifest.
- Exactly one inset mechanism per screen: `Scaffold` `innerPadding` → `contentPadding`
  plus `consumeWindowInsets(innerPadding)`. Do not also apply `safeDrawingPadding()`.
- `imePadding()` only when the parent does not already consume IME insets, and place
  it before `verticalScroll`.
- Lists take insets in `contentPadding`, never as parent `padding` (that clips scroll).

## 5. Persistence and lifecycle

- `ChatUiState` starts from a safe default snapshot; never read uninitialized state in
  `init {}`.
- No SQLite on the composition path; page and persist off the UI thread.
- Fresh `onCreate` and every `onUpgrade` step must produce identical schema (tables,
  FKs, `ON DELETE CASCADE`, indexes).
- Deleted chats must never be resurrected by an in-flight summary or background job.

## 6. Pure-JVM tests

- `test/` only, no `android.*` imports, no Robolectric needed. Fakes over mocks.
- Test behavior of ViewModels/parsers/mappers, not composables.
- Every new test must pass in both `testOfflineReleaseUnitTest` and
  `testStandardReleaseUnitTest`; shared code must not reference `src/standard`.
