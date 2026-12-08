#!/usr/bin/env python3
"""Build the finished 132 s soundtrack: narration, music bed, SFX, ducking.

Narration is normalised line by line, the bed is synthesised here (no third-party
music, nothing to license), the bed is ducked 6 dB under every spoken line, and the
whole mix is measured with ffmpeg's EBU R128 meter afterwards.
"""
import json
import math
import os
import re
import subprocess
import sys

import numpy as np

HERE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SR = 48000
DUR = 132.0
N = int(SR * DUR)
FF = "/tmp/ffmpeg-7.0.2-amd64-static/ffmpeg"
LINES = os.path.join(HERE, "audio", "lines")
OUT = os.path.join(HERE, "audio")
REPORT = os.path.join(OUT, "voice_report.json")


def run(args):
    return subprocess.run(args, capture_output=True, text=True)


def measure(path, extra=None):
    """Integrated loudness (LUFS) and true peak (dBTP) of a file."""
    a = [FF, "-hide_banner", "-nostats", "-i", path]
    if extra:
        a += extra
    a += ["-af", "ebur128=peak=true", "-f", "null", "-"]
    err = run(a).stderr
    i = re.findall(r"I:\s+(-?\d+\.\d+) LUFS", err)
    tp = re.findall(r"True peak:\s+Peak:\s+(-?\d+\.\d+) dBFS", err)
    return (float(i[-1]) if i else float("nan"), float(tp[-1]) if tp else float("nan"))


def load(path):
    """Decode any file to mono float32 at 48 kHz."""
    p = subprocess.run([FF, "-v", "error", "-i", path, "-ac", "1", "-ar", str(SR),
                        "-f", "f32le", "-"], capture_output=True)
    return np.frombuffer(p.stdout or b"", dtype=np.float32)


def norm_line(src, dst, target=-16.0):
    """One loudnorm pass per line, then a measured trim for accuracy."""
    run([FF, "-v", "error", "-y", "-i", src, "-ac", "1", "-ar", str(SR),
         "-af", f"loudnorm=I={target}:TP=-1.5:LRA=7", dst])
    lufs, _ = measure(dst)
    if lufs == lufs:
        gain = target - lufs
        if abs(gain) > 0.1:
            run([FF, "-v", "error", "-y", "-i", dst, "-af",
                 f"volume={gain:.2f}dB", "-ac", "1", "-ar", str(SR), dst + ".t.wav"])
            os.replace(dst + ".t.wav", dst)
    return measure(dst)


def env(n, attack, release, sr=SR):
    e = np.ones(n, dtype=np.float32)
    a, r = int(attack * sr), int(release * sr)
    if a > 0:
        e[:a] = np.linspace(0, 1, a) ** 1.5
    if r > 0:
        e[-r:] = np.linspace(1, 0, r) ** 1.5
    return e


def chord(freqs, dur, gain, sr=SR):
    n = int(dur * sr)
    t = np.arange(n) / sr
    out = np.zeros(n, dtype=np.float32)
    for f in freqs:
        for det, amp in ((1.0, 1.0), (1.0035, 0.7), (0.9965, 0.7)):
            out += amp * np.sin(2 * math.pi * f * det * t + f)
        out += 0.25 * np.sin(2 * math.pi * f * 2 * t)
    out /= (len(freqs) * 2.2)
    return (out * gain * env(n, 1.1, 1.6)).astype(np.float32)


def bed():
    """Am - F - C - G pad, 4 s a chord, plus a sub and a resolve at the end."""
    prog = [
        (110.00, 130.81, 164.81),   # Am
        (87.31, 110.00, 130.81),    # F
        (130.81, 164.81, 196.00),   # C
        (98.00, 123.47, 146.83),    # G
    ]
    buf = np.zeros(N, dtype=np.float32)
    step = 4.0
    i = 0
    while i * step < DUR:
        c = prog[i % 4]
        start = int(i * step * SR)
        seg = chord(c, step + 0.4, 0.55)
        end = min(N, start + len(seg))
        buf[start:end] += seg[: end - start]
        i += 1
    # sub line, root an octave down, slow fade
    t = np.arange(N) / SR
    sub = 0.22 * np.sin(2 * math.pi * 55.0 * t) * (0.6 + 0.4 * np.sin(2 * math.pi * t / 16))
    buf += sub.astype(np.float32) * env(N, 2.0, 3.0)
    # opening lift: a rising fifth over the first three seconds
    lift_n = int(3.0 * SR)
    lt = np.arange(lift_n) / SR
    lift = sum(0.10 * np.sin(2 * math.pi * f * lt) for f in (220, 277.18, 329.63, 440))
    buf[:lift_n] += (lift * np.linspace(0.0, 1.0, lift_n) ** 2).astype(np.float32)
    # resolve under the end card: Am add9, breathing out
    res_start = int(126.0 * SR)
    seg = chord((110.0, 130.81, 164.81, 246.94), DUR - 126.0, 0.75)
    buf[res_start:res_start + len(seg)] += seg[: N - res_start]
    buf *= np.linspace(1.0, 0.0, N).astype(np.float32) ** 0.06  # very slow decay
    return buf


def whoosh(dur=0.65):
    n = int(dur * SR)
    t = np.arange(n) / SR
    noise = np.random.default_rng(7).normal(0, 1, n)
    # one-pole high-pass to keep it airy, then a swell that opens and closes
    hp = np.empty(n, dtype=np.float32)
    prev_x = prev_y = 0.0
    for k in range(n):
        prev_y = 0.92 * (prev_y + noise[k] - prev_x)
        prev_x = noise[k]
        hp[k] = prev_y
    swell = np.sin(np.pi * (t / dur) ** 0.7) ** 2
    return (hp / (np.max(np.abs(hp)) + 1e-9) * swell * 0.10).astype(np.float32)


def impact(dur=0.5):
    n = int(dur * SR)
    t = np.arange(n) / SR
    body = np.sin(2 * math.pi * 58 * t) * np.exp(-t * 9)
    click = np.sin(2 * math.pi * 1800 * t) * np.exp(-t * 90) * 0.25
    return ((body + click) * 0.16).astype(np.float32)


def ui_click(dur=0.07):
    n = int(dur * SR)
    t = np.arange(n) / SR
    return (np.sin(2 * math.pi * 2400 * t) * np.exp(-t * 120) * 0.055).astype(np.float32)


def place(buf, sound, at):
    s = int(at * SR)
    if s >= N:
        return
    e = min(N, s + len(sound))
    buf[s:e] += sound[: e - s]


def main():
    rows = json.load(open(REPORT))
    over = [r for r in rows if r["over"] > 0.05]
    if over:
        for r in over:
            print(f"OVERRUN {r['n']:02d} by {r['over']}s: {r['text']}")
        print("Fix wording before mixing.")
        return 1

    voice = np.zeros(N, dtype=np.float32)
    print("line  target  measured  tp")
    for r in rows:
        src = os.path.join(LINES, f"{r['n']:02d}.wav")
        dst = os.path.join(OUT, "norm", f"{r['n']:02d}.wav")
        os.makedirs(os.path.dirname(dst), exist_ok=True)
        lufs, tp = norm_line(src, dst)
        print(f"{r['n']:02d}  -16.0  {lufs:7.2f}  {tp:6.2f}")
        place(voice, load(dst), r["start"])

    # bed, ducked 6 dB wherever a line is speaking
    b = bed()
    duck = np.ones(N, dtype=np.float32)
    for r in rows:
        a = max(0, int((r["start"] - 0.12) * SR))
        z = min(N, int((r["start"] + r["dur"] + 0.25) * SR))
        duck[a:z] = 0.5  # -6 dB
    k = int(0.12 * SR)
    duck = np.convolve(duck, np.ones(k, dtype=np.float32) / k, mode="same").astype(np.float32)
    b = b * duck
    fade = np.ones(N, dtype=np.float32)
    fade[: int(1.5 * SR)] = np.linspace(0.0, 1.0, int(1.5 * SR)) ** 1.2
    b *= fade  # 1.5 s fade in

    sfx = np.zeros(N, dtype=np.float32)
    w = whoosh()
    for at in (4.6, 10.4, 33.4, 40.4, 56.4, 72.4, 94.4, 110.4, 120.4):
        place(sfx, w, at)
    imp = impact()
    for at in (0.2, 6.2, 19.6, 46.6, 64.6, 86.6, 94.7, 110.6, 120.6):
        place(sfx, imp, at)
    c = ui_click()
    for at in (33.6, 46.6, 80.6):
        place(sfx, c, at)

    # bed to about -24 LUFS on its own
    tmp = os.path.join(OUT, "_bed.wav")
    write_wav(tmp, b)
    lufs, _ = measure(tmp)
    if lufs == lufs and lufs > -70:
        b *= 10 ** ((-30.0 - lufs) / 20)
    tmp2 = os.path.join(OUT, "_bed2.wav")
    write_wav(tmp2, b)
    bed_lufs, bed_tp = measure(tmp2)

    vb = os.path.join(OUT, "_voice_bus.wav")
    write_wav(vb, voice)
    voice_lufs, voice_tp = measure(vb)

    mix = voice + b + sfx
    raw = os.path.join(OUT, "_mix_pre.wav")
    write_wav(raw, mix, stereo=True)
    pre_lufs, pre_tp = measure(raw)

    # bring the whole mix to -16 LUFS with a -1.5 dBFS limiter as the last stage
    gain = -16.0 - pre_lufs if pre_lufs == pre_lufs else 0.0
    final = os.path.join(OUT, "littlebit_chat_mix.wav")
    run([FF, "-v", "error", "-y", "-i", raw, "-af",
         f"volume={gain:.2f}dB,alimiter=limit=0.985:level=disabled",
         "-ar", str(SR), "-ac", "2", "-c:a", "pcm_s16le", final])
    fin_lufs, fin_tp = measure(final)

    print(f"\nvoice bus: {voice_lufs:.2f} LUFS, {voice_tp:.2f} dBTP")
    print(f"bed alone: {bed_lufs:.2f} LUFS, {bed_tp:.2f} dBTP (solo, before ducking)")
    print(f"pre-master: {pre_lufs:.2f} LUFS, {pre_tp:.2f} dBTP, gain applied {gain:+.2f} dB")
    print(f"FINAL: {fin_lufs:.2f} LUFS integrated, {fin_tp:.2f} dBTP -> {final}")

    # per-segment levels
    marks = [0.0, 12.0, 30.0, 50.0, 66.0, 76.0, 90.0, 98.0, 114.0, 124.0, 128.0]
    print("\nsegment      peak dBFS   rms dBFS")
    for i, t0 in enumerate(marks):
        t1 = marks[i + 1] if i + 1 < len(marks) else DUR
        p = run([FF, "-hide_banner", "-nostats", "-i", final, "-ss", str(t0),
                 "-t", str(round(t1 - t0, 2)), "-af", "volumedetect", "-f", "null", "-"]).stderr
        peak = re.findall(r"max_volume:\s+(-?\d+\.\d+) dB", p)
        rms = re.findall(r"mean_volume:\s+(-?\d+\.\d+) dB", p)
        print(f"{t0:5.1f}-{t1:5.1f}   {peak[-1] if peak else '?':>8}   {rms[-1] if rms else '?':>8}")
    return 0


def write_wav(path, buf, stereo=False):
    import wave
    x = np.clip(buf, -1.0, 1.0)
    pcm = (x * 32767).astype("<i2")
    if stereo:
        pcm = np.repeat(pcm, 2)
    with wave.open(path, "wb") as w:
        w.setnchannels(2 if stereo else 1)
        w.setsampwidth(2)
        w.setframerate(SR)
        w.writeframes(pcm.tobytes())


if __name__ == "__main__":
    sys.exit(main())
