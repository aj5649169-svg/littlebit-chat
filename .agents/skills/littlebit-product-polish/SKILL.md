---
name: littlebit-product-polish
description: >-
  Non-negotiable product engineering standards for LittleBit Chat covering lifecycle safety,
  SQLite schema parity and persistence, LlamaEngine and Image Studio coexistence, dual-flavor
  offline/standard parity, and memoized streaming markdown performance. Use during product
  audits (Phase 1) and UI/ViewModel work (Phase 2).
---

# LittleBit Chat — Product Engineering & Stability Standards

These standards guard core stability across the Kotlin app layer, SQLite persistence, and native
engine orchestration (`libllama_jni.so` and lazily loaded `libsd_jni.so`).

## 1. Lifecycle & Startup Safety

- Never read uninitialized Compose `mutableStateOf` delegates, `lateinit` fields, or side-effecting
  getters during `ViewModel` construction or `init {}` blocks.
- Keep `ChatUiState` initialized with a safe default snapshot before any preferences, database, or
  engine callbacks fire.
- Consume one-shot Android intents (`ACTION_SEND`, `ACTION_PROCESS_TEXT`, `onNewIntent`) safely
  without clobbering an in-progress user draft.
- Avoid main-thread SQLite queries during Compose composition; perform DB paging and persistence
  off the UI thread.

## 2. SQLite Integrity & Deletion Safety

- Fresh `ChatDb.onCreate()` and incremental transactional `ChatDb.onUpgrade(1 -> 2)` (and any
  future migrations) must produce **identical** tables, columns, foreign keys, `ON DELETE CASCADE`
  rules, and indexes.
- Persist `summaryText`, `summarizedUntilOrdinal`, true UUID `ChatMessage.id` values, and reply
  `variants` + `activeVariant` so restarts restore exact state.
- Destructive and background operations (`ChatSummary`, delete chat, clear history) must mark
  in-flight work cleanly and **never resurrect a deleted chat**.
- Deleting a chat must leave zero ghost `"New chat"` rows in persisted history; persist/list a chat
  only once it has `>= 1` message or an explicit user rename.

## 3. Engine Coexistence (`LlamaEngine` <-> Image Studio `sd_ctx`)

- Enforce **symmetric auto-unload**:
  - Loading any GGUF model cancels/joins active Image Studio work and frees cached `sd_ctx`
    without deleting staged SD/TAESD/VAE files on disk.
  - Starting Image Studio unloads `LlamaEngine` cleanly when required by memory guardrails.
- Releasing locks on cancellation must happen unconditionally in `finally` blocks even if
  cancellation happens before `new_sd_ctx` completes.
- Image Studio progress must transition **monotonically** (`Loading weights` -> `Encoding prompt`
  -> `Step X / Y` -> `Decoding VAE`), with step scaling (`Steps * Denoise`) accounted for in
  `img2img` and inpaint runs.

## 4. Dual-Flavor Parity (`offline` vs `standard`)

- `offline` must remain 100% free of `android.permission.INTERNET` and
  `android.permission.ACCESS_NETWORK_STATE` (including transitive merged manifests), networking code,
  and cloud UI.
- Keep `CloudFactory` and `Search` (plus any shared interfaces) signature-identical across
  `src/offline/` and `src/standard/`.
- Every new Kotlin file, action, and pure JVM unit test must compile and pass in both
  `:app:testOfflineReleaseUnitTest` and `:app:testStandardReleaseUnitTest` and assemble cleanly in
  `:app:assembleRelease`.

## 5. Streaming Performance & Prompt Pipeline

- Keep `MarkdownParser` (`splitStablePrefix` + `parseStream`) actively wired into
  `StreamingMarkdown` so completed blocks are memoized and never reparsed per streamed token.
- Keep `PromptAssembler` as the single prompt-building path for both local (`LlamaEngine`) and
  cloud (`OpenAiCloudClient`), feeding `KvCacheStore` with the assembled prompt hash.
- Keep `TokenEstimator` debounced in the composer so typing or streaming never triggers per-token
  layout thrash.
