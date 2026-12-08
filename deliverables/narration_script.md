# LittleBit Chat — Narration Script

**Cut:** `LittleBit_Hackathon_BeyondTheCloud`, 1920×1080, 24 fps, 132.0 s (preview: 1280×720).
**Status of audio in the sources:** all five screen recordings are digital silence (−91 dBFS). Nothing below exists on the timeline yet; the subtitle track carries the same words so the cut is watchable silent, and this script is the record sheet for the voice session.

Record 48 kHz / 24-bit mono, one line per file, named by timecode. Keep the read dry and close — no room reverb, no music in the headphones.

## Delivery

Target 2.5–2.8 words a second. Land each line early in its slot and let the picture carry the rest; never let a sentence run past the next timecode. Words in **bold** are the stressed ones.

| TC | Line | Delivery |
|---|---|---|
| 0:00.0 | One phone, no data centre. This image was made on the device. | Flat, factual. Do not sell it. |
| 0:03.2 | The same phone now reads a photo — offline. | Slight lift on **offline**. |
| 0:04.8 | LittleBit Chat. Local first. | Two beats, name then claim. |
| 0:06.2 | One exception: web answers. This reply cites CBS News and Bloomberg. | Brisk, corrective. This is the honesty beat. |
| 0:10.6 | A device budget comes first: 4.6 of 12.0 GB already spoken for. | Slow on the numbers. |
| 0:14.0 | Safe headroom and memory pressure are shown before any model load. | Even. |
| 0:19.6 | A 1.9 GB vision model: Qwen2.5-VL 3B, Q4_K, 36 layers, 128k context. | List it plainly; no admiration. |
| 0:24.0 | Mapped straight from storage. Zero bytes copied. | Beat before **zero**. |
| 0:28.6 | Vulkan offload was on, with 99 GPU layers. | Neutral setup. |
| 0:33.6 | This load could not use it. | Short, dry, no apology. |
| 0:37.0 | The app says so plainly and falls back to CPU with KleidiAI. | The turn: **plainly**. |
| 0:40.6 | Attach a photo and the model gets pixels, not a file. | Warm. |
| 0:46.6 | 512 × 512 pixels become 102 vision tokens — logged, not guessed. | Crisp on the numbers. |
| 0:52.6 | Answer: “Black and gray cat.” 7.6 tokens a second. | Read the answer as a quote. |
| 0:56.6 | Prompt Inspector: what was assembled. 4.72 TOK/W, a ~51-token system block. | Technical, unhurried. |
| 1:04.6 | And its own trace marks the speed “Slow”. Local only, redacted. | Dry amusement on **Slow**. |
| 1:12.6 | Image Studio needs the RAM the chat model is holding. | This is the thesis line. Settle. |
| 1:20.6 | So it frees it — the status line says so — then renders. | Point at the screen with the voice. |
| 1:26.6 | 30 diffusion steps on OpenCL, then 146 seconds decoding the image. | Even; the 146 is the cost. |
| 1:31.6 | Progress here is accelerated. The timings are the app’s own. | Fast, parenthetical, moving on. |
| 1:34.6 | Pocket Station: pair a second phone over local Wi-Fi. Experimental. | Firm on **experimental**. |
| 1:44.6 | A six-digit code both screens must agree on. No distributed run is claimed. | Deliberate. Do not oversell pairing. |
| 1:50.6 | Benchmark on this phone: 3.8 prompt and 2.5 generation tokens a second. | Read numbers exactly. |
| 1:56.0 | 55.2 seconds to the first token of 256. It reports being slow. | No defensiveness. |
| 2:00.6 | V4.0.0 standard edition: no telemetry, no analytics, no remote fonts. | Clean list. |
| 2:06.6 | Your device. Your intelligence. | Quiet, final, let it breathe to 2:12. |

## Claims discipline

- **Local vs network.** Line 4 is the only place the film mentions a network-dependent feature. Everything else shown (vision, chat, image Studio, benchmark) ran in the app on the device. If the voice-over is changed, keep that separation.
- **Pocket Station.** The badge `EXPERIMENTAL · UNDER DEVELOPMENT` is on screen for the whole Pocket Station section (1:34.6–1:50.6). Line 22 already says "no distributed run is claimed" — do not add claims of distributed inference, because no such run appears in the footage.
- **Accelerated playback.** Line 20 is the disclosure. The render, VAE decode and benchmark waits are cut down; the on-screen timings are the app's, not the video's.
- **Numbers** are read off the UI at full resolution and are reproducible from `shot_log.md`.

## Music

Not yet placed: the project bin contains no licensed music bed, and nothing was fabricated. When a track is chosen, place it under the whole cut at roughly −24 LUFS with a 1.5 s fade in at 0:00 and a 3 s fade out from 2:09, and duck it 6 dB under the voice. Its licence must be added to `asset_credits.md` before the file is published.
