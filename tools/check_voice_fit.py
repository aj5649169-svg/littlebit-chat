#!/usr/bin/env python3
"""Does the *speech* fit its slot, not just the file?

A line WAV's length includes Piper's trailing silence, so a file that is 50 ms
longer than its window can still leave the window clean. This measures the last
sample above -50 dBFS (relative to the line's own peak) and compares that
against the slot end and against the next line's start.
"""
import json
import struct
import sys
import wave
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
voice = json.loads((ROOT / "audio" / "voice_report.json").read_text())
THRESH_DB = -50.0


def speech_end(path: Path):
    with wave.open(str(path), "rb") as w:
        n, sw, ch, rate = w.getnframes(), w.getsampwidth(), w.getnchannels(), w.getframerate()
        raw = w.readframes(n)
    if sw == 2:
        fmt, limit = "<h", 32768.0
    elif sw == 4:
        fmt, limit = "<i", 2147483648.0
    else:
        raise SystemExit(f"unexpected sample width {sw} in {path}")
    step = ch  # look at the first channel only
    samples = struct.unpack("<" + ("h" if sw == 2 else "i") * (len(raw) // sw), raw)
    peak = max(abs(s) for s in samples) or 1
    thresh = peak * (10 ** (THRESH_DB / 20.0))
    last = 0
    for i in range(len(samples) - 1, -1, -1):
        if abs(samples[i]) > thresh:
            last = i
            break
    frame = last // step
    return frame / rate, n / rate, peak / limit


rows, fails = [], []
for i, v in enumerate(voice):
    p = ROOT / "audio" / "lines" / f"{int(v['n']):02d}.wav"
    if not p.exists():
        fails.append(f"missing {p}")
        continue
    end_speech, file_len, peak = speech_end(p)
    start, slot_end = float(v["start"]), float(v["end"])
    next_start = float(voice[i + 1]["start"]) if i + 1 < len(voice) else 1e9
    abs_end = start + end_speech
    headroom = min(slot_end, next_start) - abs_end
    ok = headroom >= 0
    if not ok:
        fails.append(f"line {v['n']:02d}: speech ends {abs_end:.3f}s, window closes "
                     f"{min(slot_end, next_start):.3f}s ({headroom * 1000:+.0f} ms)")
    rows.append((v["n"], start, file_len, end_speech, file_len - end_speech, abs_end, headroom, ok))

print(f"{'#':>2}  {'start':>6}  {'file s':>6}  {'speech s':>8}  {'tail s':>6}  "
      f"{'ends at':>7}  {'headroom ms':>11}  ok")
for n, start, flen, sp, tail, aend, hr, ok in rows:
    print(f"{n:>2}  {start:>6.2f}  {flen:>6.2f}  {sp:>8.2f}  {tail:>6.2f}  "
          f"{aend:>7.2f}  {hr * 1000:>11.0f}  {'yes' if ok else 'NO'}")

worst = min(r[6] for r in rows)
print(f"\nworst headroom: {worst * 1000:.0f} ms")
if fails:
    print("FAIL:\n  " + "\n  ".join(fails))
    sys.exit(1)
print("PASS: every line's speech ends inside its window before the next line starts.")
