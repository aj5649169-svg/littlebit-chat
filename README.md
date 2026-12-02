# LittleBit Chat

> **Private, on-device AI chat & image studio for Android ARM64.**  
> Bring your own `.gguf` models and generate text or images offline — zero accounts, zero tracking, zero cloud dependency.

![Android 9+ ARM64](https://img.shields.io/badge/Android_9%2B-ARM64-326149?style=for-the-badge)
![llama.cpp + MNN](https://img.shields.io/badge/llama.cpp_%2B_MNN-On--Device-344861?style=for-the-badge)
![Offline Zero Network](https://img.shields.io/badge/Offline-Zero_Network_Permissions-2E7D32?style=for-the-badge)
![Obsidian-Amber UI](https://img.shields.io/badge/v1.4.0-Obsidian--Amber-F59E0B?style=for-the-badge)

---

## Interface Showcase (`v2.0.0`)

<p align="center">
  <img src="docs/screenshots/v2.0.0-interface.png" alt="LittleBit Chat v1.4.0 Obsidian-Amber Interface" width="320" />
</p>

<!-- Replace docs/screenshots/v1.4.0-interface.png with your v1.4.0 phone screenshot. -->

---

## Editions at a Glance

| Edition | Package ID | Network Permissions | Capabilities |
| :--- | :--- | :--- | :--- |
| **Offline** | `com.littlebit.chat` | **None** (`INTERNET` & `ACCESS_NETWORK_STATE` absent — verified in CI & on-device) | On-device LLM inference, GGUF Model Hub, Image Studio, offline TTS, Characters & Lorebooks, Prompt Inspector, local tools |
| **Standard** | `com.littlebit.chat.standard` | Internet enabled strictly for opt-in features | Everything in **Offline**, plus opt-in per-message DuckDuckGo / SearXNG web search and Android-Keystore-encrypted OpenAI-compatible Cloud APIs |

Both APKs are **signed ARM64 builds** with **Android 15/16 16 KiB ELF page alignment**.  
All release APKs, per-version changelogs, and known error advisories live in **[GitHub Releases](https://github.com/aj5649169-svg/littlebit-chat/releases)**.

---

## Why LittleBit Chat?

### 1. Obsidian-Amber Flagship UI/UX
- **Obsidian-Amber Palette:** Dark-first layered surfaces (`#0B0C10` / Pure AMOLED `#000000` / Warm Light `#FAF9F6`), warm Amber accent (`#F59E0B` dark / WCAG AA `#B45309` light), serif editorial headlines, tabular numerals (`tnum`) on live throughput metrics, a custom pure-Compose `LittleBitEmblem`, and an adaptive launcher icon.
- **Edge-to-Edge & Adaptive Layout:** Full `enableEdgeToEdge()` with live status/navigation bar polarity sync, `SnackbarHost` visual confirmation on copy/save actions, `>= 48.dp` touch targets across screens, and `760.dp` centered reading columns on tablets and landscape screens.
- **Accessibility & Restrained Motion:** In-app **Reduce motion** switch in **Appearance & Motion** synced live with system `ANIMATOR_DURATION_SCALE`, smooth directional swipe transitions, and zero per-token typewriter jitter.
- **Latency-Masking Feedback:** Top-bar `ModelSelectorPill` with luminous prefill sweep opening **Quick Model Switcher** (Quant, Size, RAM fit, Vulkan/CPU badges, 1-tap Switch, Unload RAM), prefill shimmer skeleton wave, live `"Thinking…"` / `"Thought for X.Xs"` reasoning accordion, and background Image Studio progress pill.

### 2. Fast, Memory-Safe Local Inference (`llama.cpp`)
- **Vulkan GPU + Arm KleidiAI CPU Fallback:** Switch cleanly between Vulkan offload and CPU execution, adjust GPU layers, Vulkan Flash Attention, batch size, and threads, or benchmark backends side-by-side (`Quick` / `Stress`).
- **Zero-Copy Document Loading & RAM Guard:** Seekable Android SAF `.gguf` files map directly with **0 B copied**; non-seekable providers offer a confirmed private copy. `RamBudgetEstimator` evaluates model weight + KV-cache + Vulkan headroom before loading, paired with `onTrimMemory` handlers and non-blocking reload banners.
- **Prefix & Disk KV-Cache Resume:** Multi-turn conversations keep live KV prefix state intact while persisting disk caches (`>= 1,024` tokens) keyed by the assembled prompt SHA-256 hash.
- **Full 22-Slot Sampler Suite & Chat Templates:** Tune temperature, top-k, top-p, min-p, DRY, XTC, Top-N-Sigma, Typical-p, DynaTemp, Mirostat v2 (with mutual exclusions), full uint32 seeds (`0xFFFFFFFF` supported), built-in/custom chat templates, and configurable stop strings.

### 3. On-Device Image Studio (Alibaba MNN)
- **In-process MNN 3.6.2 engine:** CLIP text conditioning, UNet classifier-free guidance sampling and VAE decoding run on-device, with an OpenCL GPU path and an automatic CPU retry.
- **Bring your own bundle:** import an MNN Stable Diffusion 1.5 bundle as a ZIP or SAF folder. The copy is traversal-checked, size-limited and validated before use. Text-to-image works with the standard bundle; photo img2img/inpainting requires a bundle that also ships `vae_encoder.mnn`.
- **Background Continuity & Guards:** monotonic phase-aware progress (`Preparing…` → steps → `Decoding VAE…`), persistent `StudioState` across back-navigation, cancellation checked between sampler steps, sequential weight staging so only one module is resident, and PNDM (standard) or LCM (turbo) scheduling.

### 4. Rich Roleplay, Memory & Storage Architecture
- **SQLite WAL & Ghost-Draft Prevention:** Fast indexed `chats`, `messages`, `variants`, `sources`, and `lorebooks` tables with 50-message history pagination, swipe variants (`< 1 / N >`), inline message edit, resend, continue, fork, and `DraftChatPolicy` (empty `"New chat"` tabs stay transient and deleting chats never leaves ghost rows).
- **Characters, Lorebooks & Author's Note:** SillyTavern V1/V2 JSON and PNG (`tEXt`/`chara`) card import with macro expansion (`{{char}}` / `{{user}}`), per-assistant template/sampler-preset/model binding, recursive Lorebook keyword scanning, and `1–99` depth Author's Note steering.
- **Unified Importers & Prompt Inspector:** Import LittleBit Chat JSON, SillyTavern JSONL logs, or OpenAI `conversations.json` exports; inspect the exact assembled system prompt, matched lore, turns, token counts, and KV hash inside **Prompt Inspector**; fold long threads via rolling auto-summarization or manual **"Summarize now"**.

---

## Quick Start

1. Download the **Offline** or **Standard** signed ARM64 APK from **[Releases](https://github.com/aj5649169-svg/littlebit-chat/releases/latest)** and verify its matching `.sha256` checksum (`sha256sum -c <apk-file>.sha256`).
2. Open **Model Hub → Load Local .gguf** (or tap recommended models) to pick a `.gguf` checkpoint from storage.
3. Chat locally in **Chat**, quick-switch models from the top bar, customize templates/samplers/motion in **Settings**, or open **☰ → Image Studio** to generate and edit images on-device.

---

## Build from Source

```bash
git clone --recurse-submodules https://github.com/aj5649169-svg/littlebit-chat.git
cd littlebit-chat
bash scripts/apply-patches.sh
```

GitHub Actions CI (`.github/workflows/build-android-apk.yml`) compiles native `llama.cpp` and `MNN 3.6.2` ARM64 libraries, runs dual-flavor pure-JVM unit tests (`offline` + `standard`), checks zero-network manifest compliance on Offline builds, verifies 16 KiB ELF alignment, and produces signed release APKs.

## Credits

Built with [llama.cpp](https://github.com/ggml-org/llama.cpp), [Alibaba MNN](https://github.com/alibaba/MNN) (Apache-2.0), and [Arm KleidiAI](https://github.com/ARM-software/kleidiai).
