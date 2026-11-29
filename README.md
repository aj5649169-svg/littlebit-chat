# LittleBit Chat

Private, on-device AI chat and image generation/editing for Android ARM64. Bring your own GGUF model; inference, chats, lorebooks, character cards, and generated photos stay on your phone with zero telemetry. The **Offline** edition declares no `INTERNET` or `ACCESS_NETWORK_STATE` permission, and **Settings → Privacy & Diagnostics** verifies the installed APK's real manifest permissions. The **Standard** edition is a separate install adding optional per-message web search and OpenAI-compatible cloud providers.

![Android ARM64](https://img.shields.io/badge/Android_9%2B-ARM64-326149) ![Engines](https://img.shields.io/badge/llama.cpp_%2B_stable--diffusion.cpp-on--device-344861) ![Privacy](https://img.shields.io/badge/Offline-zero_network_permissions-2e7d32) ![Version](https://img.shields.io/badge/v1.4.0-Obsidian--Amber-F59E0B)

## Interface Preview (v1.4.0)

<!-- Add your v1.4.0 phone screenshot at docs/screenshots/v1.4.0-interface.png -->
![LittleBit Chat v1.4.0 Interface](docs/screenshots/v1.4.0-interface.png)
> *Screenshot slot reserved for the `v1.4.0` Obsidian-Amber app interface (`docs/screenshots/v1.4.0-interface.png`).*

## Editions and Quick Start

| Edition | Network Access | Features |
| --- | --- | --- |
| **Offline** (`com.littlebit.chat`) | Zero network permissions (`verifyOfflineReleaseManifest` enforced in CI). | Local GGUF chat, Model Hub, Image Studio, offline TTS, Characters & Lorebooks, Prompt Inspector, and local tools. |
| **Standard** (`com.littlebit.chat.standard`) | Network permission for explicitly enabled features. | Everything in Offline, plus opt-in per-message DuckDuckGo/SearXNG search and OpenAI-compatible Cloud APIs. |

Both editions are signed ARM64 APKs with Android 15/16 16 KiB ELF page alignment. Install from [Releases](https://github.com/aj5649169-svg/littlebit-chat/releases/latest), open **Model Hub → Load Local .gguf**, and choose a model. Seekable SAF documents map directly with 0 B copied; non-seekable providers offer a confirmed private copy. Open **☰ → Image Studio** to generate or inpaint images on-device.

## Features (`v1.4.0`)

### Flagship Obsidian-Amber Experience
- **Obsidian-Amber Design System:** Default Warm Amber accent (`#F59E0B` dark / WCAG-compliant `#B45309` light), layered dark/AMOLED/warm-light surfaces, serif editorial headlines, tabular numerals (`tnum`) on live counters, pure-Compose `LittleBitEmblem`, and an adaptive launcher icon.
- **Edge-to-Edge & Adaptive Layout:** Full `enableEdgeToEdge()` with live status/navigation bar polarity sync and `760.dp` centered reading columns on tablets and landscape viewports.
- **Accessibility & Motion Restraint:** `LocalReduceMotion` toggle in **Appearance & Motion** synced live with system `ANIMATOR_DURATION_SCALE`, `>= 48.dp` touch targets, `SnackbarHost` visual confirmation on copy/save actions, and zero per-token typewriter jitter.
- **Latency-Masking Chat & Quick Switcher:** Top-bar `ModelSelectorPill` with luminous prefill sweep opening `QuickModelSwitcherSheet` (Quant, Size, RAM fit, Vulkan/CPU badges, 1-tap Switch, Unload RAM), background Image Studio status chip, prefill skeleton wave, `"Thinking…"` / `"Thought for X.Xs"` accordion, directional `< 1 / N >` swipe variant transitions, and `onTrimMemory` RAM unload banners.

### Private Local Inference & Storage
- **Vulkan GPU Offload & Arm KleidiAI CPU Fallback:** Switch backends, tune GPU layers, Vulkan Flash Attention, batch size, and threads, or run on-device Quick/Stress benchmarks.
- **SQLite WAL Storage & Ghost-Draft Policy:** Indexed `chats`, `messages`, `variants`, `sources`, and `lorebooks` tables with 50-message pagination, pinning, fork, Markdown export, and `DraftChatPolicy` so unsent `"New chat"` drafts never leave ghost rows after deletion.
- **Unified Importers & Rolling Summaries:** Import LittleBit JSON, SillyTavern JSONL logs (preserving speaker roles and swipes), and OpenAI `conversations.json` trees. Auto-summarization folds older turns at 80% context with `"Summarize now"` support.
- **Automatic KV-Cache Resume:** Prefix-aware KV reuse across multi-turn chats plus disk persistence (`>= 1,024` tokens) keyed by assembled prompt hashes.

### Characters, Lorebooks, Prompt Inspector & Image Studio
- **Characters & Notes:** SillyTavern V1/V2 JSON & PNG (`tEXt`/`chara`) card import, macro expansion (`{{char}}`/`{{user}}`), per-assistant template/sampler-preset/model auto-apply, and global/per-chat pinned notes.
- **Lorebooks & Author's Note:** Dedicated editor with SillyTavern `character_book` import, keyword + recursive scanning, live matched-entry preview, and `1–99` depth Author's Note injection.
- **Prompt Inspector:** Read-only inspection of the exact `PromptAssembler` output (system block, matched lore, Author's Note, turns, per-section `TokenEstimator` counts, and KV SHA-256 `promptHash`).
- **Image Studio (`stable-diffusion.cpp`):** Segmented **SD 1.5 / Turbo** and **Qwen Image** modes, single-line TAESD preview toggle, lag-free mask canvas, persistent `StudioState` across navigation, monotonic progress tracking, and `ImageModelGuard`.

---

## Version History & Known Error Logs

> [!IMPORTANT]
> Previous releases with **Critical** build, startup, or data-integrity bugs are marked below so users know which versions to avoid and which release fixed each issue.

### v1.4.0 — Obsidian-Amber Flagship Overhaul & Stability Polish *(Current — PR #18)*
- **What changed:** Complete Material 3 Obsidian-Amber UI/UX overhaul across all 8 screens (Chat, History Drawer, Model Hub, Image Studio, Characters & Notes, Lorebooks, Prompt Inspector, Plugins, and 5-subpage parallax Settings Hub), `QuickModelSwitcherSheet`, `DraftChatPolicy` ghost-chat fix, `LocalReduceMotion`, `enableEdgeToEdge()`, `760.dp` adaptive layout, `SnackbarHost` confirmations, `onTrimMemory` RAM unload banners, unified `ChatImporter`, and pure-JVM regression tests.
- **Resolved from prior versions:** Fixed `v1.3.9` startup/init ordering issues, `PromptAssembler` `settings.clock` summary-drop precedence bug, `ChatDao.listChats()` missing `PINNED DESC, UPDATED_AT DESC` sort, `ImageStudio` destructive `DisposableEffect` cancellation on back-navigation, `regenerate` overwriting Variant 0, and SillyTavern `is_user`/`is_system` role parsing.

### v1.3.9 — Markdown, Token Estimator & Contracts *(Internal / Core Wave PR #17)*
- **What changed:** Single-pass `MarkdownParser` with memoized lines, task lists, tables, and strikethrough; `TokenEstimator` + debounced composer counter; `SharedIntents` (`ACTION_PROCESS_TEXT` + `onNewIntent`/`setIntent`); `ChatUiState`/`ChatAction` contracts; Lorebooks & Author's Note core engines.
- **Known Errors / Broken in this version (upgraded in `v1.4.0`):**
  - **UI & Wiring Gaps:** Missing dedicated UI screens for Lorebooks and Prompt Inspector; `ChatImporter` only wired LittleBit JSON in Settings; `Assistant` `templateId`/`samplerPresetId`/`modelUri` were not auto-applied on switch.
  - **Prompt & Variant Bugs:** `settings.clock` precedence dropped `summaryBlock` from system prompt assembly; `regenerate` / `continueReply` / `editMessage` had variant/UI desyncs.
  - **Early v1.3.9 commits (before `8689c7f`/`e865b04`/`f30b25d`):** Cold-launch NPE in `ChatViewModel` `uiState` initialization, keyed lorebooks importing empty, and Image Studio stuck progress on hand-off.

### v1.3.5 — SQLite Storage with WAL
- **What changed:** Replaced `chats.json` with `SQLiteOpenHelper` + WAL (`chats`, `messages`, `sources` tables), one-time atomic migration from `chats.json` to `chats.json.bak`, and 50-message page loading.
- **Known Errors / Broken in this version (upgraded in `v1.4.0`):**
  - **Pinned Chat Ordering Missing:** `ChatDao.listChats()` lacked `PINNED DESC, UPDATED_AT DESC` ordering on reload.
  - **Image Studio Back-Navigation Cancel:** Leaving `ImageStudio` triggered a `DisposableEffect` that cancelled and unloaded the active diffusion render instead of keeping `StudioState` alive.
  - **Missing Features:** Swipe variants, rolling summaries, Character Cards V2, Lorebooks, Author's Note, and Prompt Inspector were not yet shipped in `v1.3.5`.

### v1.3.4 — Full Sampler Suite
- **What changed:** Full 22-slot Kotlin/JNI `llama.cpp` sampler chain (DRY, XTC, Top-N-Sigma, Typical-p, DynaTemp, Mirostat v2, penalties), `0xFFFFFFFF` seed locking, and `LittleBitSlider` accessibility improvements.
- **Known Errors / Broken in this version (use `v1.3.5`+ / `v1.4.0`):**
  - **JSON History Scaling Limit:** Relied on `chats.json` monolithic writes (capped at 16 MB / 300 messages; large histories risk slow saves or OOM without SQLite WAL pagination).

### v1.3.3 — Image Studio Correctness & Prompt Controls
- **What changed:** Phase-aware diffusion progress, safe initialization cancellation, `-inpainting` photo+mask guard, `StudioState` persistence, built-in/custom chat templates, stop strings, and Gemma 4/Qwen3 thinking normalization.
- **Known Errors / Broken in this version:**
  - **Missing Samplers & Seed Edge Case:** Lacked DRY, XTC, Top-N-Sigma, Typical-p, DynaTemp, Mirostat v2, and deterministic `0xFFFFFFFF` seed handling (fixed in `v1.3.4`).
  - **JSON History Scaling Limit:** Still used monolithic `chats.json` storage (fixed in `v1.3.5`).

### v1.3.2 — Trust, History Safety & Cache Resume
- **What changed:** Fixed `v1.3.1` cold-start crash and model-load lockup; recalibrated `RamBudgetEstimator` against `totalMem`; added `ChatBudget`/`ChatJson` guards, JSON import, crash-log Copy/Report, default KV-cache saving, and `Privacy & permissions`.
- **Known Errors / Broken in this version (DO NOT USE for Image Studio — fixed in `v1.3.3`):**
  - **Broken Image Progress (`Step 1 / 686`):** `stable-diffusion.cpp` tensor loading callbacks formatted as `"Step n / 686"` even when Steps = 1; hung on `"Decoding VAE…"` and `"Cancelling…"` did nothing before context creation.
  - **Inpainting Freeze:** Running an `-inpainting` checkpoint without a photo and mask froze generation.
  - **Lost Studio State:** Navigating back cancelled the render and cleared prompt/seed/mask inputs.

### v1.3.1 — Stability & Device-Aware Controls
- **What changed:** Pre-load RAM estimator, backend/preset benchmark setup, idle auto-unload, thermal warnings, chat forks, and Markdown export.
- **Known Errors / Broken in this version (DO NOT USE — critical bugs fixed in `v1.3.2`):**
  - **Cold-Start Crash:** App could crash on cold start on affected paths.
  - **Model-Load Lockup:** Loading could hang or fail recovery on affected providers.
  - **False RAM Blocks:** `RamBudgetEstimator` checked raw `availMem` (excluding reclaimable page cache), falsely blocking valid loads on 12 GB phones.

### v1.3.0 — Image, Chat & Connectivity Expansion
- **What changed:** Added Image Studio model staging, diffusion guard, offline TTS, assistants, pinned notes, saved KV cache, Standard cloud APIs/web search, and 16 KiB ELF page alignment.
- **Known Errors / Broken in this version (fixed in `v1.3.1`–`v1.3.3`):**
  - **No Pre-Load RAM Guard:** Could trigger kernel `kswapd0` thrashing or system freezes on 6 GB phones when loading oversized models or contexts.
  - **No Thermal Throttling Notice** and inherited the pre-`v1.3.3` Image Studio progress/cancellation/inpainting bugs.

### v1.2.1 — Real-Device Loading & Image Fixes
- **What changed:** Fixed direct Android SAF document-provider loading and descriptor lifetimes, foreground-service stop behavior, Model Hub RAM-fit estimates, and SD 1.5 inpainting entry.
- **Known Errors / Broken in this version:**
  - Lacked 16 KiB Android 15/16 ELF alignment, safe Image Studio staging, diffusion-model chat guard, KV-cache persistence, TTS, and assistants (added in `v1.3.0`).

### v1.2.0 — Two Editions & Expanded Model/Image Support
- **What changed:** Split Offline and Standard editions, per-message web search in Standard, direct GGUF loading, RAM-aware filters, and initial Image Studio inpainting/editing.
- **Known Errors / Broken in this version (DO NOT USE — fixed in `v1.2.1`):**
  - **Broken Release Build & SAF Descriptor Lifetimes:** Release artifact was broken and document-provider file descriptors could close prematurely during native mapping; upgrade to `v1.2.1` or later.

### v1.1.0 — Initial ARM64 Release
- **What changed:** First release with ARM64 `llama.cpp` Vulkan + Arm KleidiAI CPU inference, local GGUF loading, reusable context, Quick Benchmark, and Material 3 chat UI.
- **Known Errors / Broken in this version:**
  - Lacked separate Offline/Standard editions, direct SAF zero-copy loading, Image Studio, KV-cache persistence, sampler suite, and RAM/history safeguards.

## Build and Credits

Clone with `git clone --recurse-submodules https://github.com/aj5649169-svg/littlebit-chat.git`, then run `bash scripts/apply-patches.sh` from the repository root. GitHub Actions CI builds the signed **Offline** and **Standard** ARM64 APKs, runs pure-JVM unit tests, and verifies 16 KiB ELF page alignment. Built on [llama.cpp](https://github.com/ggml-org/llama.cpp), [stable-diffusion.cpp](https://github.com/leejet/stable-diffusion.cpp), and [Arm KleidiAI](https://github.com/ARM-software/kleidiai).
