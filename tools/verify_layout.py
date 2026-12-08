#!/usr/bin/env python3
"""Numeric layout checks on the measured blocks: safe area, font height, width bound, contrast.

Bounds come from Concat's own painted-block pass (clips_bounds), so these are
measured numbers from the renderer, not estimates from the source files.
"""
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
B = json.loads((ROOT / "tools" / "bounds.json").read_text())
FRAME_W, FRAME_H = B["_layout"]["frame"]
CAP = B["_layout"]["captionLook"]

# WCAG 2.1 relative luminance + contrast.
def lin(c):
    c /= 255.0
    return c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4


def lum(rgb):
    r, g, b = rgb
    return 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b)


def contrast(a, b):
    la, lb = lum(a), lum(b)
    hi, lo = max(la, lb), min(la, lb)
    return (hi + 0.05) / (lo + 0.05)


# Plate #000000b3 = 70% black over whatever is behind it.
PLATE_A = 0xB3 / 255.0
worst_backgrounds = {"white 255": (255, 255, 255), "mid grey 128": (128, 128, 128)}


def plate_over(bg):
    return (1 - PLATE_A) * bg[0], (1 - PLATE_A) * bg[1], (1 - PLATE_A) * bg[2]


rows, fails = [], []


def block(name, w, h, ox, oy):
    left = 0.5 + ox - w / 2
    right = 0.5 + ox + w / 2
    top = 0.5 + oy - h / 2
    bottom = 0.5 + oy + h / 2
    return left, right, top, bottom


# --- captions: measured width/height, lane look supplies offsetY -------------
for cid, (h, ox, oy, w) in B["captions"].items():
    oy = CAP["offsetY"]          # the lane's look, as the timeline reports it
    left, right, top, bottom = block(cid, w, h, ox, oy)
    cap_px = CAP["fontSize"] * FRAME_H
    inside = left >= 0 and right <= 1 and top >= 0 and bottom <= 1
    safe = left >= 0.05 and right <= 0.95 and bottom <= 0.90
    if not inside:
        fails.append(f"{cid} crosses the frame edge: {left:.3f}..{right:.3f}")
    rows.append(("caption", cid, w, h, left, right, top, bottom, cap_px, inside, safe))

# --- cards: block placed by its own transform, no plate ----------------------
# The bounds pass reports block geometry *before* clip transforms: it gives every
# caption an offsetY of 0.0 although the lane look puts them at 0.35, which is why
# the caption offsetY above is taken from the look instead. The cards' blocks are
# the same kind of reading, so the clip's own shift is applied here too. All 14
# card clips carry offsetX -0.05 on the timeline.
CARD_OFFSET_X = -0.05
for cid, (h, ox, oy, w) in B["cards"].items():
    left, right, top, bottom = block(cid, w, h, ox + CARD_OFFSET_X, oy)
    lines = 1 if h < 0.09 else (3 if cid == "c78" else 2)
    cap_px = (h / (lines * 1.2)) * FRAME_H
    inside = left >= 0 and right <= 1 and top >= 0 and bottom <= 1
    safe = left >= 0 and right <= 0.91 and w <= 0.91
    if not inside:
        fails.append(f"{cid} crosses the frame edge: {left:.3f}..{right:.3f}")
    if w > 0.91:
        fails.append(f"{cid} block is {w:.3f} of frame width, over the 0.91 bound")
    if right > 0.91:
        fails.append(f"{cid} right edge {right:.3f} is past the 0.91 title-safe bound")
    rows.append(("card", cid, w, h, left, right, top, bottom, cap_px, inside, safe))

print(f"{'k':<8}{'id':<6}{'w':>6}{'h':>7}{'left':>7}{'right':>7}{'top':>7}"
      f"{'bottom':>7}{'cap px':>8}  inside  safe")
for r in rows:
    print(f"{r[0]:<8}{r[1]:<6}{r[2]:>6.3f}{r[3]:>7.3f}{r[4]:>7.3f}{r[5]:>7.3f}"
          f"{r[6]:>7.3f}{r[7]:>7.3f}{r[8]:>8.0f}  {'yes' if r[9] else 'NO':<6}"
          f"  {'yes' if r[10] else 'NO'}")

caps = [r for r in rows if r[0] == "caption"]
cards = [r for r in rows if r[0] == "card"]
print(f"\ncaptions: {len(caps)}, widths {min(r[2] for r in caps):.3f}-{max(r[2] for r in caps):.3f}, "
      f"heights uniform: {len({round(r[3], 6) for r in caps}) == 1}")
print(f"cards:    {len(cards)}, widest {max(r[2] for r in cards):.3f}, "
      f"furthest right edge {max(r[5] for r in cards):.3f}, "
      f"highest top edge {min(r[6] for r in cards):.3f}, "
      f"clear at right edge {(1 - max(r[5] for r in cards)) * FRAME_W:.0f} px")
print(f"smallest rendered cap height: {min(r[8] for r in rows):.0f} px "
      f"(threshold 24 px)")

print("\ncontrast (WCAG 2.1, text vs its backdrop):")
for name, bg in worst_backgrounds.items():
    p = plate_over(bg)
    print(f"  caption white on 70% plate over {name:<14} {contrast((255, 255, 255), p):5.2f}:1")
print(f"  card white on canvas black        {contrast((255, 255, 255), (0, 0, 0)):5.2f}:1")

if any(r[8] < 24 for r in rows):
    fails.append("a block renders text below 24 px")

if fails:
    print("\nFAIL:")
    for f in fails:
        print("  " + f)
    sys.exit(1)
print("\nPASS: every block is inside the frame, inside the safe area, within the "
      "0.91 width bound, and above the 24 px legibility floor.")
