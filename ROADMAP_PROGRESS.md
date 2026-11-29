# Roadmap Progress

Strict one-version-at-a-time delivery. Each version builds cleanly from synced `main`,
keeps native third-party pins intact (`llama.cpp@6aee508`, `stable-diffusion.cpp@2988060`),
and ships through a 100% green dual-flavor GitHub Actions CI run (`offline` + `standard`).

## Track split

- **Track A — `v1.3.3` … `v1.3.9`:** backend/engine/storage/core features, SQLite persistence,
  swipe variants & summaries, Character Cards V2, Lorebooks, Author's Note, single-pass Markdown,
  token estimation, `PromptAssembler`, and `ChatUiState`/`ChatAction` contracts with pure-JVM tests.
- **Track B — `v1.4.0` (Antigravity):** Obsidian-Amber flagship Material 3 UI/UX overhaul across all
  screens plus `v1.3.5`–`v1.3.9` end-to-end UI polish and lifecycle/memory hardening.

| Phase | Branch | Version | Code | Status |
| --- | --- | --- | --- | --- |
| 0 | `chore/skills-setup` | — | — | **merged** (#7, `9c1e9be`) |
| 1 | `release/v1.3.2-trust-patch` | 1.3.2 | 14 | **merged** (#8, `c0cae93`) |
| 2 | `release/v1.3.3-studio-templates` | 1.3.3 | 15 | **merged** (#11, `925d8d0`) |
| 3 | `release/v1.3.4-sampler-suite` | 1.3.4 | 16 | **merged** (#12, `550bfe5`) |
| 4 | `release/v1.3.5-sqlite-storage` | 1.3.5 | 17 | **merged** (`0e04f18`) |
| 5–8 | `v1.3.6` – `v1.3.9` (core + audit) | 1.3.6–1.3.9 | 18–21 | **completed & audited on `release/v1.4.0-flagship-ui`** |
| 9 | `release/v1.4.0-flagship-ui` | 1.4.0 | 22 | **in review** (PR #18) |

`versionCode` map: 14→1.3.2, 15→1.3.3, 16→1.3.4, 17→1.3.5, 18→1.3.6,
19→1.3.7, 20→1.3.8, 21→1.3.9, 22→1.4.0.

## Baseline & Pins

- `third_party/llama.cpp` pinned at `6aee508`; `third_party/stable-diffusion.cpp` pinned at `2988060`.
- `scripts/apply-patches.sh` and `.github/workflows/build-android-apk.yml` remain unmodified.
- Offline flavor stays 100% air-gapped (verified by `verifyOfflineReleaseManifest` in `build.gradle.kts`).

## Completed Foundations (`v1.3.5` – `v1.3.9`)

- **SQLite Storage (`v1.3.5`):** `SQLiteOpenHelper` + WAL (`chats`, `messages`, `variants`, `sources`, `lorebooks` tables), `pinned DESC, updated_at DESC` sorting in `ChatDao.listChats()`, and `ChatStore` pagination.
- **Variants, Edits & Summaries (`v1.3.6`):** `ChatMessage.withEditedContent`, `< 1 / N >` swipe variant persistence (`regenerate` appends variants while hiding the outgoing row during streaming, `continueReply` extends in-place), inline message editing, and `ChatSummary` rolling memory (`summarizedUntilOrdinal`, `"Summarize now"` action).
- **Character Cards V2, Presets & Importers (`v1.3.7`):** V2/V1 JSON + PNG `tEXt`/`chara` chunks, macro expansion, `Assistant` auto-apply (`templateId`, `samplerPresetId` via `SamplerPresets`, `modelUri`), and unified `ChatImporter.parse` supporting LittleBit JSON, SillyTavern JSONL (swipes → variants), and OpenAI `conversations.json`.
- **Lorebooks, Author's Note & Single Prompt Path (`v1.3.8`):** `LorebookStore`, `LoreScanner`, `PromptAssembler` as the single prompt & KV `promptHash` builder across local + cloud turns, and Settings-configurable Author's Note + depth.
- **Markdown, Token Estimator & Contracts (`v1.3.9`):** Memoized `MarkdownText` + `ThinkBlocks.split` in `StreamingRow`, debounced `TokenEstimator.estimate` in composer, `SharedIntents`, and `ChatUiState`/`ChatAction` bindings (`SelectLorebook`, `lorebooks`, `activeLorebookId`).

## Flagship Overhaul — `v1.4.0` (`release/v1.4.0-flagship-ui`, Code 22)

1. **Brand & Theme Defaults:** Default Warm Amber accent (`0xFFF59E0B`), Obsidian-Amber adaptive launcher icon & pure-Compose `LittleBitEmblem`, Newsreader serif / Plus Jakarta Sans typography, and `LocalReduceMotion` toggle (`Appearance & Motion` + `SettingsStore.reduceMotion`).
2. **Navigation Drawer & Ghost Draft Fix:** `DraftChatPolicy` keeps fresh `"New chat"` drafts in memory until message/rename/pin and cleans up deletion outcomes without ghost rows (`"No conversations yet"` empty state); drawer features `LittleBitEmblem`, glowing active row indicator, and workspace shortcuts (`Model Hub`, `Image Studio`, `Characters & Notes`, `Lorebooks`, `Prompt Inspector`, `Plugins & Tools`, `Settings`).
3. **Chat Screen & Latency-Masking UX:**
   - Top bar `ModelSelectorPill` with luminous prefill sweep opening `QuickModelSwitcherSheet` (Quant, Size, RAM fit, Vulkan/CPU chips, 1-tap `Switch`, `Unload RAM`) + background `Image Studio` status chip.
   - `EmptyState` with `LittleBitEmblem`, privacy shield badge, single primary Amber CTA (`Open Model Hub`) + secondary `QuietOutlinePill` (`Reload`), and 2×2 starter chips (`>= 48.dp`).
   - Latency masking: skeleton shimmer wave during prefill, live `"Thinking…"` / `"Thought for X.Xs"` accordion, directional swipe variant transitions, `16.dp` edge gutters, floating `26.dp` pill composer with debounced token badge, `+` Author's Note & Summarize tools, and Send ↔ `Stopping…` spinner morph.
   - Non-blocking RAM unload banner wired to `MainActivity.onTrimMemory` & `unloadModel`.
4. **Workspace Screens:** `ModelHubScreen` (RAM-fit overview card, collapsible `Q4_0` & `0.55-Bit` disclosures, tonal pill menus), `ImageStudio` (persistent ViewModel state + monotonic `ImageProgress.Tracker` + `ImageModelGuard`, segmented controls, single-line TAESD pills, lag-free mask canvas), `AssistantsScreen`, `LorebooksScreen`, `PromptInspectorScreen`, `PluginsScreen` (dual-flavor `BuildConfig.WEB_SEARCH` parity), and `SettingsScreen` (5 parallax-animated sub-pages, `BackHandler`, human-readable `PermissionLabels` chips).
5. **JVM Test Coverage:** `Phase1AuditRegressionTest`, `DraftChatDeletionTest`, and `SettingsSearchTest` verifying persistence/deletion contracts, default `"Amber"` accent, reduce-motion search, sampler presets, prompt assembly, and importers.

## Release — `v1.5.0` (`release/v1.5.0`, Code 23)

1. **Empty-state desync fixed:** `LlamaEngine` publishes `loadedFlow` from the same call that sets or clears its native `handle`, and `ChatViewModel.isLoaded` mirrors it into snapshot state, so `EmptyState`, the backend chip and the composer react the instant a GGUF model finishes loading, switching or unloading. Logic paths still read `LlamaEngine.isLoaded`, so a frame of lag can never gate a native call.
2. **Chat send is snapshot-safe:** `commitUser` and the post-persist list refresh now apply inside `Snapshot.withMutableSnapshot`, so the inference thread can no longer tear a composition that is iterating `currentMessages`.
3. **TAESD validation is content-based:** `TaesdModel` parses the SafeTensors length prefix and JSON header and requires real `decoder.*` tensors. Browser-renamed downloads (`diffusion_pytorch_model (1).safetensors`), the ~9.8 MB full model and the ~4.9 MB decoder-only file are accepted; encoder-only files and arbitrary checkpoints are rejected with an explanation.
4. **Image progress stays monotonic:** VAE decode reports `Decoding VAE (tile X / Y)…` when the native side supplies tile counts, and a loader callback during the GPU→CPU fallback can no longer rewind the label to `Step 1 / 5` or `Loading weights…`.
5. **Prompt Inspector is crash-safe:** assembly runs in `runCatching` with an empty-preview fallback plus an explicit "Model not loaded" section, so opening it from the drawer with no model or no messages renders instead of crashing.
6. **Cold start, inside 900 ms:** the emblem's specular sweep is clipped to the speech bubble (no floating grey bar), and the splash runs a Material 3 Expressive sequence — radial bloom, damped spring settle (`dampingRatio = 0.78`), 6.dp wordmark glide, expressive entrance/exit curves — while still honouring reduced motion.
7. **Skill stack reset:** `AGENTS.md` and `.agents/skills/` rebuilt as seven lean, non-looping skills from verified upstream sources; the stale `skills-lock.json` was removed along with the legacy skills it described.
