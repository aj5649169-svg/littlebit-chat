#!/usr/bin/env python3
"""Render every narration line with piper and measure it against its subtitle window.

Each line is written to audio/lines/NN.wav at 22.05 kHz mono. The slot comes from
the caption track (deliverables/littlebit_chat_captions.srt), so a line that runs
past its window is reported instead of silently overlapping the next one.
"""
import json
import os
import subprocess
import sys
import wave

HERE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
PIPER = "/tmp/tts/piper/piper"
MODEL = "/tmp/tts/en_US-ryan-high.onnx"
OUT = os.path.join(HERE, "audio", "lines")
REPORT = os.path.join(HERE, "audio", "voice_report.json")

# start, end (seconds on the timeline, from the SRT), spoken text
LINES = [
    (0.0, 3.2, "No data centre. Made on the phone."),
    (3.2, 4.8, "Photo. Read offline."),
    (4.8, 6.2, "LittleBit Chat."),
    (6.2, 10.6, "One exception: web answers. It cites CBS News and Bloomberg."),
    (10.6, 14.0, "Budget: 4.6 of 12 GB spoken for."),
    (14.0, 19.6, "Safe headroom and memory pressure are shown before any model load."),
    (19.6, 24.0, "A 3-billion-parameter vision model, 1.9 GB."),
    (24.0, 28.6, "Mapped straight from storage. Zero bytes copied."),
    (28.6, 33.6, "Vulkan offload was on, with 99 GPU layers."),
    (33.6, 37.0, "This load could not use it."),
    (37.0, 40.6, "It says so, and falls back to CPU with KleidiAI."),
    (40.6, 46.6, "Attach a photo and the model gets pixels, not a file."),
    (46.6, 52.6, "512 pixels, 102 vision tokens. Logged, not guessed."),
    (52.6, 56.6, "Answer: Black and gray cat. 7.6 tokens a second."),
    (56.6, 64.6, "Prompt Inspector: what was assembled. 4.72 TOK/W, a 51-token system block."),
    (64.6, 72.6, "And its own trace marks the speed Slow. Local only, redacted."),
    (72.6, 80.6, "Image Studio needs the RAM the chat model is holding."),
    (80.6, 86.6, "So it frees it, the status line says so, then renders."),
    (86.6, 91.6, "30 steps on OpenCL, then 146 seconds to decode."),
    (91.6, 94.6, "Accelerated. Timings are the app's."),
    (94.6, 104.6, "Pocket Station: pair a second phone over local Wi-Fi. Experimental."),
    (104.6, 110.6, "A six-digit code both screens must agree on. No distributed run is claimed."),
    (110.6, 116.0, "Benchmark: 3.8 prompt, 2.5 generation tokens a second."),
    (116.0, 120.6, "55.2 seconds to first token. It reports slow."),
    (120.6, 126.6, "V4.0.0: no telemetry, no analytics, no remote fonts."),
    (126.6, 132.0, "Your device. Your intelligence."),
]


def dur(path):
    with wave.open(path) as w:
        return w.getnframes() / w.getframerate()


def main():
    os.makedirs(OUT, exist_ok=True)
    rows, bad = [], 0
    for i, (start, end, text) in enumerate(LINES, 1):
        path = os.path.join(OUT, f"{i:02d}.wav")
        subprocess.run(
            [PIPER, "-m", MODEL, "-f", path, "--length_scale", "0.98"],
            input=text.encode(), check=True, capture_output=True,
        )
        d = dur(path)
        slot = end - start
        over = round(max(0.0, d - slot), 2)
        if over > 0:
            bad += 1
        rows.append({
            "n": i, "start": start, "end": end, "slot": round(slot, 2),
            "dur": round(d, 2), "over": over, "words": len(text.split()),
            "wps": round(len(text.split()) / d, 2), "text": text, "file": path,
        })
        print(f"{i:02d} slot {slot:5.2f}  voice {d:5.2f}  over {over:5.2f}  "
              f"{rows[-1]['wps']:4.2f} w/s  {text}")

    with open(REPORT, "w") as f:
        json.dump(rows, f, indent=2)
    print(f"\n{len(rows)} lines, {bad} overrun their slot. Report: {REPORT}")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
