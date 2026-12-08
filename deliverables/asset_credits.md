# Asset Credits — LittleBit Chat, Beyond the Cloud

## Footage

Five Android screen recordings made by the project owner on a Samsung SM-M315F (720×1584, H.264, no audio track content — digital silence at −91 dBFS):

| Label | File | Used for |
|---|---|---|
| A | `Record_2026-12-08-19-09-47_1f5289a93827197b30f68a0fd6e83199.mp4` | Image Studio / MNN Diffusion render, steps, VAE decode, result |
| B | `Record_2026-12-08-21-49-05_b783bf344239542886fee7b48fa4b892.mp4` | Home screen, Pocket Station pairing, benchmark |
| C | `Record_2026-12-08-19-18-58_1f5289a93827197b30f68a0fd6e83199.mp4` | Answer, theme/diagnostics, Prompt Inspector, V4.0.0 footer |
| D | `Record_2026-12-08-19-15-20_1f5289a93827197b30f68a0fd6e83199.mp4` | Model Hub, Vulkan fallback, attachment, vision encoding |
| E | `Record_2026-12-08-19-05-40_b783bf344239542886fee7b48fa4b892.mp4` | Device budget, model load sheet, web answer |

All footage is the owner's own capture of their own app. No third-party footage, stock, or screen capture from another product is used.

## Application and marks

- **LittleBit Chat V4.0.0, Standard Edition** — the app shown throughout; its name and the line "Your device. Your intelligence." are used with the owner's authority as the project's author.
- No third-party logos are reproduced deliberately. Browser source cards visible inside the recordings (cbsnews.com, bloomberg.com) are part of the app's own UI as captured; they are not endorsements and no third-party page content is reproduced.

## Type

- **Hanken Grotesk** — titles and subtitles, the default family available inside Concat. Hanken Grotesk is licensed under the SIL Open Font License 1.1.
- No remote fonts are loaded by the app in any shot; the V4.0.0 footer states "no remote fonts", and that claim is visible on screen rather than asserted by the edit.

## Music and sound

- **None.** The five recordings contain no audio content and no music bed has been licensed or placed. Adding music requires a licence entry here before publication; see `narration_script.md` for the mix notes.

## Voice

- **Not recorded.** The narration script is delivered as text. When recorded, credit the speaker here.

## Editorial tooling

- Edited in **Concat** (agent project `LittleBit_Hackathon_BeyondTheCloud`). Transitions used are Concat's own packages (`concat.dissolve`, `concat.fade-black`, `concat.flash-transition`); typography and captions are Concat titles. No generative imagery, no synthetic voices, no upscaling, no frame interpolation.

## Privacy

Excluded from the cut by inspection at full resolution: the system file picker in A 0:00–0:12 (account-like filenames), both Google Photos grids (D 2:40–3:02, E 2:40–3:03), and the Pocket Station panel's LAN address and device model. No API key, SSID, account name or token appears in any used frame. The diagnostics trace is redacted inside the app itself.

## Narration and music (added in this pass)

- **Voice:** synthesised on the editing workstation with Piper (MIT), voice `en_US-ryan-high`
  from the Piper voices collection (CC0 model files). 26 lines, one WAV per line, each
  normalised to −16 LUFS. Text is the caption text, word for word.
- **Music bed:** synthesised from first principles by `tools/build_mix.py` (sine partials
  over an Am–F–C–G progression, a sub line, an opening lift and a resolve chord under the
  end card). No samples, no third-party track, nothing to license: it ships with the project.
- **SFX:** synthesised in the same script — whooshes at section changes, soft impacts at
  card entries, three UI clicks on the punch-ins. All generated, no library.
