# LittleBit Chat — Shot Log

**Sources.** Five Android screen recordings (Samsung SM-M315F), 720×1584 portrait, H.264, ~10–27 fps variable, **audio is digital silence** (mean and peak −91 dBFS) in all five. Durations from `media_probe`; everything else below was read from frames extracted from the files at the stated timecodes.

**Method.** Frames sampled every 8–20 s for coverage, then re-extracted at full 720 px width with the timecode burned into the image for every fact quoted. Ranges are accurate to roughly ±2 s; they are derived from sample frames plus scene-change detection, not from frame-accurate scrubbing of every second.

**Labels.** A–E map to the five files:

| Label | File | Duration | Device id |
|---|---|---|---|
| A | `Record_2026-12-08-19-09-47_1f5289…mp4` | 3:48.5 | A |
| B | `Record_2026-12-08-21-49-05_b783bf…mp4` | 9:47.5 | B |
| C | `Record_2026-12-08-19-18-58_1f5289…mp4` | 2:15.2 | A |
| D | `Record_2026-12-08-19-15-20_1f5289…mp4` | 3:02.9 | A |
| E | `Record_2026-12-08-19-05-40_b783bf…mp4` | 3:27.9 | B |

---

## A — Image Studio / MNN Diffusion (3:48.5)

| In | Out | On screen (verified) | Use |
|---|---|---|---|
| 0:00 | 0:12 | Android system file/folder picker; left pane shows a list of account-like filenames | **Excluded** (privacy: account-like names visible) |
| 0:12 | 0:30 | `IMAGE STUDIO / MNN DIFFUSION`. ENGINE: AUTO / CPU / OPENCL GPU with caption "Auto tries the OpenCL backend and retries on CPU if it fails. Weights are staged sequentially so only one module is resident." INPUT: CHOOSE PHOTO. Prompt box typed: "make me an cat that d…". NEGATIVE PROMPT (optional). | **Pick** — the staging claim is written by the app itself |
| 0:30 | 1:20 | `RENDER ACTIVE`. CREATIVE / ADVANCED. STANDARD SD 1.5 (vs SD-TURBO / LCM): "Standard · 30 steps · CFG 7.0 · PNDM". Status line: **"Freed chat model RAM — generating…"**. Progress: Loading weights 0% · 1s → Encoding prompt · 6s → Step 1/30 · 31s → Step 3/30 · 41s. Footer "…elapsed · OpenCL GPU · staged". CANCEL RENDER. | **Pick** (the RAM-hand-off line is the beat) |
| 1:20 | 2:30 | Steps continue: 6/30 · 51s → 10/30 · 66s → 14/30 · 86s … 28/30 · 131s. Footer stays "OpenCL GPU · staged". | **Pick** short segment; accelerate honestly |
| 2:30 | 3:25 | `Decoding VAE… 0 / 1 · 141s → 146s`, "no progress" counter rising, then completion | **Pick** — shows decode as the tail cost |
| 3:25 | 3:48 | `RESULT` panel: tabby-cat image, banner "IMAGE ENGINE — Saved to Photos", SAVE / SHARE | **Pick** ending beat |

## B — Pocket Station + benchmark (9:47.5)

| In | Out | On screen (verified) | Use |
|---|---|---|---|
| 0:00 | 0:06 | Android home screen, "Office" folder open: Gemini, ChatGPT, Reddit, EasyShare, **LittleBit Chat** | **Pick** as cold open |
| 0:06 | 0:25 | Chat with history: "Hi tell me your name" → "Hello there is no chat" (4.3 s TTFT · 8.4 t/s); "tell me the colour of this cat" → "Black and gray cat" (54.6 s TTFT · 7.6 t/s) | Not used (reply is a non-answer; would misrepresent quality) |
| 0:25 | 1:05 | `POCKET STATION`: MAIN PHONE / WORKER PHONE tabs. "Main Phone keeps the chat, pairs workers on local Wi-Fi, streams weights to them and shows the reply." WORKERS ON THIS WI-FI: **samsung SM-M315F / 192.168.31.103:33137** with PAIR. SECURE PAIRING: **452 387**, "Compare this with the Worker Phone. Confirm only when both screens show the same code", CODES MATCH / REJECT. DISTRIBUTED MODEL: "No app-stored GGUF yet… Pocket Station distributes an imported model, it never downloads weights." WORKER MEMORY & CPU: "explicit per-worker model memory allowance… a plan that does not fit is refused". | **Pick** — must carry `EXPERIMENTAL / UNDER DEVELOPMENT`; mask the LAN IP |
| 1:05 | 4:30 | Settings/chat navigation, memory-pressure dialog, MODEL & ENGINE scrolling | Not used |
| 4:30 | 5:10 | `QUICK BENCHMARK` result: "DeepSeek-R1-Distill-Qwen-3.8B-UD-Q2_K_XL.gguf · CPU · KleidiAI · 4 threads · 0 GPU layers — **3.8 p/s · 2.5 t/s · 55152 ms TTFT (256 tokens)**", RUNNING… / CANCEL | **Pick** — concrete measured numbers |
| 5:10 | 9:47 | Static MODEL & ENGINE screen, repeated identical frames | **Excluded** (idle; no information) |

## C — Chat, theme, inspector, diagnostics (2:15.2)

| In | Out | On screen (verified) | Use |
|---|---|---|---|
| 0:00 | 0:07 | Chat (light CONSTRUCTIVIST theme): "tell me the colour of this cat" → **"Black and gray cat"** (54.6 s TTFT · 7.6 t/s) | **Pick** — closes the vision beat |
| 0:07 | 0:18 | SETTINGS → EDITION: **MONOLITH VOLT** selected ("Matte obsidian, acid volt instrumentation, hairline structure"), CONSTRUCTIVIST alternative, C01/C02 5.0 s reconstruction note, Follow system off, AMOLED pure black on, SURFACE LADDER | Optional (identity beat) |
| 0:18 | 0:24 | Full-black transition card: **"C13 · AMOLED ACTIVE / POWER CASCADE / ENGINE WORK CONTINUES INDEPENDENTLY"** | Optional |
| 0:24 | 0:33 | CONSTRUCTIVIST GRID theme mid-transition, lime lightning overlay, "Drafting steel, technical ink, signal red structure" | Optional |
| 0:33 | 0:50 | `PROMPT INSPECTOR`: ASSEMBLY, model Fast · 5 turns, KV hash `7702f8af…`, **4.72 TOK/W**; SYSTEM BLOCK ~51 tok (system prompt text visible); MATCHED LORE (0); TURN 1 USER ~4 tok … TURN 4 ASSISTANT "Black and gray cat" ~3 tok | **Pick** — shows exactly what was assembled |
| 0:50 | 1:05 | `TOOLS`: CREATE (Image Studio, Characters), KNOWLEDGE (Lorebooks, Prompt Inspector), SYSTEM (Plugins, Cloud API, Diagnostics) | Optional |
| 1:05 | 1:22 | `DIAGNOSTICS` (REDACTED · LOCAL ONLY): **`chat_VISION_TURN tx=5 imageTokens=512 · 512x512`**, `chat_VISION_BUDGET decode=7ms conv=93ms px=512x512 ce=262144 ok`, `chat_PREFILL_STARTED tokens=102`, `chat_NATIVE_GENERATE_ENTER backend=CPU · KleidiAI`, `bench_TURN_PROFILE tps=7.60 tokens=4 score=7 class=Slow`, `ms=55573` | **Pick** — the strongest engineering evidence in the set |
| 1:22 | 1:32 | SETTINGS · DATA: PROMPT (77-char custom system prompt), ENGINE (thinking budget Unlimited), BACKUP, TRACES; footer **"LITTLEBIT CHAT V4.0.0 · STANDARD EDITION — No telemetry, no analytics, no remote fonts. All data stays in app storage unless you export it."** | **Pick** as end card |
| 1:32 | 1:48 | MODEL & ENGINE: QUICK CONTEXT 4K/8K/16K, Vulkan GPU Offload on, GPU Layers 99, QUICK OFFLOAD CPU 0 / HALF / ALL 99, "On Mali GPUs, compare 1/3 against CPU KleidiAI", Vulkan Flash Attention on, PREFILL BATCH 512 | **Pick** — pairs with the fallback beat |
| 1:48 | 2:15 | SETTINGS search index; STORAGE & BACKUPS (2 conversations, Kokoro-82M installed, Parakeet not installed, KV cache 0 B) | Optional |

## D — Model Hub and the Vulkan fallback (3:02.9)

| In | Out | On screen (verified) | Use |
|---|---|---|---|
| 0:00 | 0:30 | MODELS → Download: "Files in downloads" — DeepSeek-R… 3.50 GB, gemma-4-E… 3.76 GB, kokoro_int8_f… 295 MB, mmproj-Qwe… 845 MB; Images/Audio/Videos tabs | Optional |
| 0:30 | 0:55 | `MODEL HUB · GPU · VULKAN`: **Qwen2.5 VL 3B Instruct · 1.9 GB · Q4_K · Medium**, UNLOAD, **MODEL READY**; "**Direct SAF or private copy** — A seekable .gguf maps with 0 B copied; non-seekable providers get a one-time private copy"; LOAD .GGUF / PAIR DRAFT MODEL; MY MODELS: Qwen2.5 VL 3B (Direct SAF · **0 B copied**, qwen2vl · Q4_K_M · 36 layers · 128000 context, Fits well, VISION) and Qwen3 0.6B (28 layers · 32768 context) | **Pick** |
| 0:55 | 1:20 | Chat error banner (red): **"INFERENCE ERROR — Vulkan unavailable for this load. Using CPU · KleidiAI."** RETRY / DIAGNOSTICS | **Pick** — the honest failure beat |
| 1:20 | 1:45 | Attachment flow: composer "tell me the colour of this cat", pending image chip `b7a8673c…`, 64/2048 | **Pick** |
| 1:45 | 2:40 | `STREAMING` then **`ENCODING IMAGE 0 / 102 tokens`** with STOP, model reply "Hello there is no chat" above | **Pick** the encoding bar only |
| 2:40 | 3:02 | Google Photos picker "6–8 Dec 2026" | **Excluded** (personal photos) |

## E — Catalogue, web answers, code (3:27.9)

| In | Out | On screen (verified) | Use |
|---|---|---|---|
| 0:00 | 0:15 | SETTINGS · WORKSPACE, TOOLS & MODELS: Workspace (0 saved conversations), Models (Qwen3 0.6B · GPU · Vulkan), Tools, Chat | Optional |
| 0:15 | 0:50 | `MODEL HUB` (no model loaded): **DEVICE BUDGET 4.6 / 12.0 GB**, **HIGH STUTTER RISK**, "6.9 GB / 5.3 GB safe headroom", MEMORY PRESSURE "0.9 GB / 5.3 GB safe headroom"; load sheet: **Qwen_Qwen3-0.6B-Q4_K_M.gguf · 0.484 GB (484,220,320 bytes) · Direct · 0 B copied · 28 layers · 32768 context · Fits well** | **Pick** — best budget visual |
| 0:50 | 1:35 | Catalogue filters (QUANTIZATION 4-bit, PARAMETERS 0.6B…); "No chat models match both filters" state | Optional |
| 1:35 | 2:05 | Chat with web search: "Hi, my name is LittleBit Chat. Here are some updates about Nvidia:" + bullets citing CBS News and Bloomberg; source cards cbsnews.com / bloomberg.com with OPEN; 4.1 s TTFT · 29.6 t/s | **Pick** (sources are on screen) |
| 2:05 | 2:40 | "can you show me the map of new york and give me it's link?" → `LITTLEBIT-RICH FENCE` block with `lat: -74.01685934, lon: 40.721264` and `link: https://www.bloomberg.com/…` | **Excluded** — coordinates are swapped and the "map link" is not a map; not a truthful demo of a map tool |
| 2:40 | 3:03 | Google Photos picker | **Excluded** (personal photos) |
| 3:03 | 3:28 | Coding: "You are a coder now… make me a calculator…" → "Sure! Here's a simple Python script…" with a full `python` code block (add / subtract / divide with zero guard, test cases) and "Let me know if there are additional features…", 546/2048, 4.1 s TTFT · 26.7 t/s | **Pick** |

---

## Observations that constrain the edit

1. **Every recording is silent.** No narration, no UI sounds. All voiceover must be recorded; on-screen text is the only evidence channel.
2. **Only one device is ever shown per recording.** Two device-id groups exist (`1f5289…` = A/C/D, `b783…` = B/E), but no frame shows both phones at once and **no distributed inference run is ever captured** — Pocket Station only ever reaches the pairing screen. The video must say that plainly and carry the `EXPERIMENTAL` label.
3. **The repeated chat reply "Hello there is no chat"** appears in B, C and D. It is a real local-model non-answer. It is not used to represent the app's quality, and the video does not claim a correct answer to "tell me your name".
4. **The image-studio result** is saved to Photos by the app ("Saved to Photos"). The same tabby photo later appears in the attachment picker; the cut does not claim one caused the other.
5. **Privacy exclusions:** A 0:00–0:12 (account-like filenames in the system picker), the LAN address and device model in B's pairing panel (mask), and both Google Photos grids in D/E (personal photos).
6. **No API key, SSID, account name or token is visible anywhere.** The API-key field is empty in every shot that shows it; the diagnostics trace is redacted in-app.
7. **Numbers quoted above are read off the UI**, not inferred: 4.6/12.0 GB budget, 0.484 GB model, 0 B copied, 512 px → 102 prefill tokens, 7.60 t/s, 55.2 s TTFT for the 3.8B benchmark, 30 diffusion steps, 146 s VAE decode.

## Proposed select list (target 130 s)

| # | Beat | Source / in–out | ~s |
|---|---|---|---|
| 1 | Cold open: the app on a real home screen | B 0:00–0:05 | 5 |
| 2 | It answers with sources on device | E 1:35–1:52 | 17 |
| 3 | What it costs: device budget | E 0:15–0:32 | 17 |
| 4 | A 484 MB model, 0 bytes copied | E 0:32–0:45 | 13 |
| 5 | Vision model ready, 4-bit, 128k context | D 0:30–0:42 | 12 |
| 6 | It tried Vulkan and fell back | D 0:58–1:06 + C 1:32–1:40 | 16 |
| 7 | Attach an image | D 1:20–1:33 | 13 |
| 8 | 512 px → 102 tokens, then the answer | D 1:58–2:08 + C 0:00–0:06 | 16 |
| 9 | The prompt, itemised | C 0:33–0:45 | 12 |
| 10 | The trace: KleidiAI, 7.6 t/s, "Slow" | C 1:05–1:15 | 10 |
| 11 | Image Studio frees the chat model, then renders | A 0:31–0:50 | 19 |
| 12 | 30 steps on OpenCL, 146 s VAE decode | A 1:40–1:50 + 3:00–3:10 | 20 |
| 13 | The result | A 3:25–3:35 | 10 |
| 14 | Pocket Station pairing (EXPERIMENTAL) | B 0:28–0:48 | 20 |
| 15 | Benchmark: 3.8 p/s, 2.5 t/s, 55.2 s TTFT | B 4:38–4:52 | 14 |
| 16 | Close: V4.0.0, standard edition, no telemetry | C 1:26–1:34 | 8 |

Sum ≈ 225 s of raw selects → trimmed to ~130 s at the assembly stage by shortening holds and accelerating the render/progress shots (labelled as accelerated).
