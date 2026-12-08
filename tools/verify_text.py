#!/usr/bin/env python3
"""Cross-check the three records of what the film says.

  timeline (what Concat will paint)  ==  SRT (what a player will show)
                                     ==  voice_report.json (what Piper spoke)

Any mismatch is a real defect: a subtitle that does not match the voice, or a
cue that fires outside its audio slot. Exits non-zero on any disagreement.
"""
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
tl = json.loads((ROOT / "tools" / "timeline_text.json").read_text())
voice = json.loads((ROOT / "audio" / "voice_report.json").read_text())

# --- SRT ------------------------------------------------------------------
srt_raw = (ROOT / "deliverables" / "littlebit_chat_captions.srt").read_text().strip()
srt = []
for block in re.split(r"\n\s*\n", srt_raw):
    lines = block.strip().splitlines()
    if len(lines) < 3:
        continue
    h1, m1, s1, ms1 = re.match(r"(\d+):(\d+):(\d+),(\d+)", lines[1]).groups()
    h2, m2, s2, ms2 = re.match(r"(\d+):(\d+):(\d+),(\d+)", lines[1].split(" --> ")[1]).groups()
    start = int(h1) * 3600 + int(m1) * 60 + int(s1) + int(ms1) / 1000
    end = int(h2) * 3600 + int(m2) * 60 + int(s2) + int(ms2) / 1000
    srt.append({"start": round(start, 3), "end": round(end, 3),
                "text": " ".join(lines[2:]).strip()})

fails = []


def check(label, a, b, tol=0.001):
    if isinstance(a, str):
        ok = a == b
    else:
        ok = abs(a - b) <= tol
    if not ok:
        fails.append(f"{label}: {a!r} != {b!r}")
    return ok


# --- 1. caption text: timeline vs SRT vs spoken ---------------------------
caps, srt_c, voice_c = tl["captions"], srt, voice
check("caption count: timeline", len(caps), len(srt_c))
check("caption count: voice", len(caps), len(voice_c))
for i, (c, s, v) in enumerate(zip(caps, srt_c, voice_c), 1):
    check(f"cue {i:02d} text (timeline vs srt)", c["text"], s["text"])
    check(f"cue {i:02d} text (timeline vs voice)", c["text"], v["text"])
    check(f"cue {i:02d} start (timeline vs srt)", c["start"], s["start"])
    check(f"cue {i:02d} start (timeline vs voice)", c["start"], float(v["start"]))
    check(f"cue {i:02d} end (timeline vs srt)", c["end"], s["end"])
    check(f"cue {i:02d} end (timeline vs voice)", c["end"], float(v["end"]))

# --- 2. every spoken line fits inside its caption window ------------------
for i, v in enumerate(voice_c, 1):
    slot = float(v["end"]) - float(v["start"])
    dur = float(v["dur"])
    if dur > slot + 0.05:
        fails.append(f"cue {i:02d} overruns its slot: {dur:.2f}s of {slot:.2f}s")

# --- 3. no two captions overlap, no gaps --------------------------------
for a, b in zip(caps, caps[1:]):
    if b["start"] < a["end"] - 0.001:
        fails.append(f"caption overlap {a['id']}->{b['id']}: {a['end']} > {b['start']}")
    if b["start"] > a["end"] + 0.001:
        fails.append(f"caption gap {a['id']}->{b['id']}: {a['end']} -> {b['start']}")

check("first cue starts at 0", caps[0]["start"], 0.0)
check("last cue ends at 132.0", caps[-1]["end"], 132.0)

# --- 4. card text matches the card manifest ------------------------------
manifest = {c["id"]: c for c in json.loads((ROOT / "tools" / "cards.json").read_text())["cards"]}
for card in tl["cards"]:
    exp = manifest.get(card["id"])
    if not exp:
        continue
    # manifest text uses " / " between lines; compare line sets
    tl_lines = [l.strip() for l in card["text"].splitlines() if l.strip()]
    mf_lines = [l.strip() for l in exp["text"].splitlines() if l.strip()]
    if len(tl_lines) != len(mf_lines):
        fails.append(f"{card['id']} line count {len(tl_lines)} != {len(mf_lines)}: {tl_lines}")
    for a, b in zip(tl_lines, mf_lines):
        if a.lower() != b.lower():
            fails.append(f"{card['id']} line {a!r} != {b!r}")

# --- report -------------------------------------------------------------
print(f"captions:  {len(caps)}")
print(f"cards:     {len(tl['cards'])} matched against {len(manifest)} in the manifest")
print(f"spoken:    {len(voice_c)} lines, max overrun "
      f"{max(float(v['dur']) - (float(v['end']) - float(v['start'])) for v in voice_c):+.2f}s")
if fails:
    print(f"\nFAIL ({len(fails)}):")
    for f in fails:
        print("  " + f)
    sys.exit(1)
print("\nPASS: timeline == SRT == spoken text, all timings equal, no gaps or overlaps.")
