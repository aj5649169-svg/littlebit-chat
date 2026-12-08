# Editing Report — Beyond the Cloud

**Project:** `C:\Users\LENOVO\OneDrive\Desktop\Concat\LittleBit_Hackathon_BeyondTheCloud` (Concat, timeline "Beyond the Cloud")
**Sequence:** 1920×1080, 24 fps, SDR, **132.0 s** (3 168 frames).
**Preview:** `C:\Users\LENOVO\OneDrive\Desktop\Concat\LittleBit_Chat_Hackathon_preview.mp4` — 1280×720, 24 fps, H.264, CRF 23, no audio (the sources are silent).

## The argument the cut makes

Memory, not features, is the spine. The film opens on an image that already exists — proof before explanation — then asks what it costs to do that on a phone: a device budget, a model mapped with zero bytes copied, a GPU path that refuses, a CPU path that works, a vision encode reduced to 102 tokens, a prompt that can be itemised, a trace that calls itself slow, and finally the moment the image engine frees the chat model's RAM to take it for itself. That last beat is the thesis: one device, one memory budget, models taking turns.

Every claim is carried by the app's own UI, at full resolution, in a shot that shows the number being claimed.

## Structure (23 shots, 14 cards, 26 cues)

| TC | Beat | Card |
|---|---|---|
| 0:00.0 | Generated result, "Saved to Photos" | IT RUNS / ON THE PHONE |
| 0:01.6 | Web answer citing CBS News and Bloomberg | — |
| 0:03.2 | Vision encode at 512 × 512 | — |
| 0:04.8 | App on the home screen | — |
| 0:06.2 | The web answer, held | THIS ONE / NEEDS A NETWORK |
| 0:10.6 | Device budget 4.6 / 12.0 GB, headroom | DEVICE BUDGET / 4.6 / 12.0 GB |
| 0:19.6 | Qwen2.5-VL 3B, Direct SAF, 0 B copied | 0 BYTES / COPIED |
| 0:28.6 | Vulkan offload enabled, 99 GPU layers | — |
| 0:33.6 | "Vulkan unavailable for this load. Using CPU · KleidiAI." | VULKAN UNAVAILABLE / CPU · KLEIDIAI |
| 0:40.6 | Attachment flow | — |
| 0:46.6 | Encoding 102 tokens | 512 PX → 102 TOKENS |
| 0:52.6 | "Black and gray cat", 7.6 t/s | — |
| 0:56.6 | Prompt Inspector, 4.72 TOK/W | PROMPT, ITEMISED / 4.72 TOK/W |
| 1:04.6 | Diagnostics trace, "class=Slow" | 7.60 TOK/S / MARKED "SLOW" |
| 1:12.6 | Image Studio: "Freed chat model RAM — generating…" | CHAT MODEL / ↓ frees RAM / MNN DIFFUSION |
| 1:20.6 | Steps running | — |
| 1:26.6 | VAE decode 146 s | 30 STEPS / + 146 S DECODE |
| 1:31.6 | Finished image | — |
| 1:34.6 | Pocket Station pairing | EXPERIMENTAL · UNDER DEVELOPMENT (persistent, 3:16) |
| 1:44.6 | Six-digit code | — |
| 1:50.6 | Quick benchmark numbers | 3.8 P/S · 2.5 T/S / 55.2 S TO FIRST TOKEN |
| 2:00.6 | V4.0.0 footer, no telemetry | V4.0.0 / NO TELEMETRY · NO ANALYTICS |
| 2:06.6 | Back to the home screen | LITTLEBIT CHAT / Your device. Your intelligence. |

## Craft decisions

- **Layout.** Portrait capture is fitted to 1080 height (491 px wide) and offset left by 0.26 of frame width, leaving a right-hand text column that starts at x = 0.45. Detail shots are punched in 1.5–1.6× and, where the evidence sits high in the phone UI (the fallback banner), offset +0.10 vertically so the banner survives the crop.
- **Opening.** The first five seconds contain three proofs — a generated image, an answer with sources, a vision encode — before any title explains anything.
- **Honesty inside the picture.** The only network-dependent feature (web search) is flagged in orange with its own card and subtitle. Accelerated progress is disclosed on screen at 1:31.6. The fault is shown, not hidden: the Vulkan refusal is a beat with a punch-in and a flash transition, not a cutaway.
- **Pocket Station.** The `EXPERIMENTAL · UNDER DEVELOPMENT` badge is on screen for the entire 16 s of Pocket Station material, and the narration explicitly says no distributed run is claimed. No frame of a distributed run exists in the source, so none is implied.
- **Motion.** Each card fades up over 0.4 s and out over 0.4 s; the end card holds longer at 0.6 s. Seven cuts carry transitions (dissolve into the budget, Image Studio and benchmark; fades to black into Image Studio, Pocket Station and the close; a low-strength flash on the fallback). Cuts inside a section stay hard, so the pace comes from the shots.
- **Captions.** One lane, 26 cues, exactly the narration lines, timed to the shot that proves them. They are the subtitle track for the recorded voice, not a summary.

## Verification actually performed

- **Timeline read back after every batch:** 132.0 s total, clips contiguous with no gaps or overlaps, `sourceStart` on each clip equal to the verified in-point in `shot_log.md`.
- **Per-clip framing checked** on the nine punched-in shots; the fallback shot carries an explicit vertical offset so the banner is inside the crop.
- **Composited geometry measured** with the renderer's own bounds pass rather than guessed: every title's painted block and every caption's width, checked against the phone's footprint (x 0.112–0.368). This caught two real defects before delivery — the Pocket Station badge was 0.85 of frame width and ran off the right edge (now 0.43), and the title column was anchored at 0.70, which pushed the widest card past frame (column moved to a 0.45 left edge, widest card now ends at 0.91).
- **Export** confirmed frame-complete: 3 168 / 3 168 frames rendered, muxed, 1280×720.

## What is not verified, and why

- **No frame was viewed.** Concat's `preview_frame` returns base64 image data that this environment cannot render, and this agent has no access to the owner's machine. Layout is therefore verified by the renderer's measured bounds and by the source frames inspected earlier, not by looking at the composited output. Typography, motion and transition feel should be checked by eye in Concat or by playing the preview.
- **No audio exists.** All five recordings are digital silence, no music bed is licensed, and no voice was recorded. The preview is deliberately a silent, fully captioned cut; `narration_script.md` is the record sheet for the voice session.
- **1080p master not rendered.** Per the brief, the full-resolution export comes only after the preview is approved.

## Suggested next pass (not done)

1. Record the voice to `narration_script.md` and drop it on a new lane; the caption timings already match line for line.
2. Licence a music bed, place it at −24 LUFS, duck 6 dB under the voice.
3. Watch the preview once for rhythm: the only sections that could still be shortened are the benchmark hold (1:50.6–2:00.6) and the pairing hold (1:44.6–1:50.6).
4. On approval, export 1920×1080 / 24 fps with the same project — no relinking or re-cutting needed.
