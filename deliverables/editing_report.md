# Editing Report — Beyond the Cloud

**Project:** `C:\Users\LENOVO\OneDrive\Desktop\Concat\LittleBit_Hackathon_BeyondTheCloud`
**Timeline:** `tl1` "Beyond the Cloud" — 1920×1080, 24 fps, SDR, **132.0 s (3 168 frames)**.
**Lanes:** `t69` cards · `t42` captions · `t5`/`t4`/`t3`/`t18`/`t2` picture · `t93` audio (bottom).

## What changed in this pass

| Stage | What changed on the timeline | Evidence |
|---|---|---|
| Voice | 26 lines synthesised (Piper `en_US-ryan-high`, `--length_scale 0.98`), each normalised to −16 LUFS and mixed into one 132.0 s bed+SFX+voice file | `audio/voice_report.json`, `audio/lines/NN.wav`, `audio/norm/NN.wav` |
| Music + SFX | Am–F–C–G pad, sub, opening lift and an end-card resolve; whoosh/impact/click synthesised from first principles, ducked 6 dB under narration | `tools/build_mix.py`, `deliverables/asset_credits.md` |
| Audio lane | `t93` added at the bottom; `m92` imported from `https://raw.githubusercontent.com/aj5649169-svg/littlebit-chat/feat/beyond-the-cloud/audio/littlebit_chat_mix.wav`; clip `c94` at 0.0, 132.0 s | `timeline_read` |
| Captions | Old cues `c43–c68` removed; 26 cues `c95–c120` re-placed from the spoken text, one uniform look | `tools/timeline_text.json`, geometry table below |

**Assets added on disk**

| Asset | Location |
|---|---|
| Mix (imported into Concat) | repo `audio/littlebit_chat_mix.wav`, 48 kHz stereo, 25 MB — imported as `m92` by its raw URL |
| Voice stems | repo `audio/littlebit_chat_voice_stems.zip`, per-line WAVs in `audio/lines/` and `audio/norm/` |
| Captions | repo `deliverables/littlebit_chat_captions.srt` |

## Measured audio

| Metric | Value | Target |
|---|---|---|
| Integrated loudness (whole mix) | **−16.00 LUFS** | ≈ −16 LUFS |
| True peak | **−2.30 dBTP** | under −1 dBTP |
| Voice bus | −16.10 LUFS | −16 LUFS |
| Music bed, solo | −30.00 LUFS | ≈ −24 LUFS |
| Voice-to-bed separation | **14.0 dB** (20 dB once ducked) | ≥ 6 dB duck |
| Per-segment peak / RMS, 11 windows | −2.4…−2.6 dBFS / −18.7…−19.6 dBFS | nothing silent, nothing blaring |

The bed sits at −30 LUFS, not −24, because at −24 a bed-only window measured a mean of −18.1 dB against −18.9 dB for voice+bed — the bed was masking the narration. At −30 the separation is 14 dB and the duck does the rest.

## Verification

### 1. What the film says — three independent records, compared

`tools/verify_text.py` compares the timeline's caption clips, the delivered SRT and the spoken-text record line by line, and the 14 cards against their manifest.

```
captions:  26
cards:     14 matched against 14 in the manifest
PASS: timeline == SRT == spoken text, all timings equal, no gaps or overlaps.
```

It caught four real discrepancies while being built (straight vs typographic quotes, a dropped `↓`, a line-count mismatch) — all four were in the checking data, none on the timeline.

### 2. Does the voice fit its windows — measured, not assumed

`tools/check_voice_fit.py` finds the last sample above −50 dBFS in each line instead of trusting the file length.

```
worst headroom: 146 ms
PASS: every line's speech ends inside its window before the next line starts.
```

Line 2's WAV is 50 ms longer than its slot, but its speech ends at 4.65 s — 146 ms before line 3 begins. No two narrations overlap.

### 3. Layout — measured from the renderer's own painted blocks

`tools/verify_layout.py` over `clips_bounds` for all 40 blocks:

| Check | Result |
|---|---|
| Captions inside frame | 26/26 — widest 0.659, spans 0.170–0.830 |
| Caption heights uniform | yes — 0.0657 for all 26 (single line each, no wrapping) |
| Cards inside frame | 14/14 — widest 0.458, furthest right edge 0.908 |
| Card width vs 0.91 bound | 14/14 pass |
| Card ↔ caption overlap | none — cards occupy y 0.093–0.634, captions y 0.817–0.883 |
| Smallest rendered cap height | **37 px** (caption at 0.034 of 1080) — floor 24 px |
| Card text over canvas black | **21.00:1** |
| Caption white on the 70% plate, worst case (over pure white) | **8.59:1** — 15.10:1 over mid grey |

## Exports

| File | Size / rate | Frames | Streams |
|---|---|---|---|
| `LittleBit_Chat_Hackathon_master_1080p_audio.mp4` | 1920×1080, 24 fps, H.264 CRF 18 | 3 168 / 3 168 | AAC stereo 48 kHz |
| `LittleBit_Chat_Hackathon_preview_720p_audio.mp4` | 1280×720, 24 fps, CRF 20 | 3 168 / 3 168 | AAC stereo 48 kHz |
| `LittleBit_Chat_Hackathon_phone_960x540.mp4` | 960×540, 24 fps, CRF 26 | 3 168 / 3 168 | AAC stereo 48 kHz |

All three are in `C:\Users\LENOVO\OneDrive\Desktop\Concat\`, all three probe at 132.0 s with both streams.

## Review frames for the owner's eye

Twelve full-resolution stills written beside the project, inside the OneDrive folder, so they reach the phone:

`C:\Users\LENOVO\OneDrive\Desktop\Concat\review_frames\`

`frame_2.0.png` · `frame_8.0.png` · `frame_20.0.png` · `frame_35.0.png` · `frame_50.0.png` · `frame_62.0.png` · `frame_75.0.png` · `frame_88.0.png` · `frame_100.0.png` · `frame_112.0.png` · `frame_124.0.png` · `frame_131.0.png`

All twelve verified on disk at 1920×1080. One write failed partway through with `notOpen` because the path had been typed `Beyond_TheCloud` instead of `BeyondTheCloud`; it was corrected and the file is present.

## What I could not verify, and why

- **No frame was viewed or OCR'd.** Concat's `preview_frame` returns the PNG inline as base64; every payload above roughly 45–50 KB arrives truncated, and the small payloads arrive as repeating runs rather than image bytes, so nothing decodes here. The render machine is otherwise closed: its MCP surface has no shell, no file read, no file transfer, and its HTTP endpoint is loopback-only. There is no path from a composited frame to this machine, so tesseract never ran on a rendered frame. Layout is covered by the renderer's measured block geometry above, and text by the identity check — those are real, but they are not a look at the picture.
- **Full decode of the exported files was not run.** That needs ffmpeg on the render machine, which this session has no way to reach. Each export did complete its own 3 168-frame loop and mux, and all three probe cleanly. To close this out: `ffmpeg -v error -i <file> -f null -` on the Windows box.
- **The margin reading is settled, from the tool's own behaviour.** `clips_bounds` ignores its `clipIds` filter, so a single-clip query was not available. It does, however, report every caption's `offsetY` as `0.0` although the captions sit at 0.35 — the pass returns block geometry *before* clip transforms. Compensating for that, as the layout script already does for the caption lane, the hero card's block runs 0.450–0.908 and the furthest right edge of any card is 0.908, leaving 176 px clear at 1920 (88 px at 960). That is 4 px inside the 0.91 title-safe bound.
- **The phone-sized MP4 is not on the branch.** The file exists only on the render machine and nothing in this session can move bytes off it. Its path is above; the audio, captions and this report are on `feat/beyond-the-cloud`.

## Needs the owner's eye

1. **One pass over the master** — specifically the right margin on the hero card at 0:02 (`IT RUNS / ON THE PHONE`) and the `EXPERIMENTAL` badge at 1:40, which is the block closest to the top edge (y 0.093).
2. **Caption legibility over the busiest footage** — the 70% plate is what protects it; only a viewing will say whether it reads as intended.
3. **The mix by ear** — the numbers are in spec, but the duck depth and the SFX density were set from measurement, not from listening.
