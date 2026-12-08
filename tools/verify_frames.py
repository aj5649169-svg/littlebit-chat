#!/usr/bin/env python3
"""Verify composited card frames with tesseract, and build a contact sheet.

Frames are pulled from the render machine through Concat's preview_frame tool
(inline PNG, base64) and written to frames/<clip>.png by frames/save.py.
This script OCRs each one, asserts the card's intended tokens are present,
and tiles them into deliverables/contact_sheet.png.
"""
import json
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
FRAMES = ROOT / "frames"
CARDS = json.loads((ROOT / "tools" / "cards.json").read_text())


def norm(s: str) -> str:
    return re.sub(r"[^A-Z0-9]+", " ", s.upper()).strip()


def ocr(png: Path) -> str:
    # 3x upscale: tesseract wants ~30 px cap height, the capture is 320x180.
    up = png.with_name(png.stem + "_x3.png")
    subprocess.run(
        ["ffmpeg", "-v", "error", "-y", "-i", str(png),
         "-vf", "scale=iw*3:ih*3:flags=lanczos", str(up)],
        check=True,
    )
    out = subprocess.run(
        ["tesseract", str(up), "stdout", "--psm", "11"],
        capture_output=True, text=True, check=True,
    ).stdout
    return out


def main() -> int:
    rows, failed = [], 0
    for card in CARDS["cards"]:
        png = FRAMES / f"{card['id']}.png"
        if not png.exists():
            rows.append((card["id"], card["t"], "MISSING", "-", "-", "-"))
            failed += 1
            continue
        raw = ocr(png)
        seen = norm(raw)
        seen_set = set(seen.split())
        missing = [t for t in card["must"] if t not in seen_set]
        ok = not missing
        failed += 0 if ok else 1
        rows.append((card["id"], card["t"], "PASS" if ok else "FAIL",
                     " ".join(missing) if missing else "-",
                     len(card["must"]), norm(raw)[:60]))

    w = max(len(r[0]) for r in rows)
    print(f"{'clip'.ljust(w)}  {'t':>5}  {'result':<6}  {'missing':<28}  ocr")
    for r in rows:
        print(f"{r[0].ljust(w)}  {r[1]:>5}  {r[2]:<6}  {r[3]:<28}  {r[5]}")

    # Contact sheet: 4 columns, tiles from every frame we actually have.
    have = [f for f in sorted(FRAMES.glob("c*.png")) if not f.stem.endswith("_x3")]
    if have:
        cols = 4
        out = ROOT / "deliverables" / "contact_sheet.png"
        args = ["ffmpeg", "-v", "error", "-y"]
        for f in have:
            args += ["-i", str(f)]
        args += ["-filter_complex",
                 f"{''.join(f'[{i}:v]' for i in range(len(have)))}"
                 f"xstack=inputs={len(have)}:layout="
                 + "|".join(f"{(i % cols) * 320}_{(i // cols) * 180}"
                             for i in range(len(have)))
                 + "[out]", "-map", "[out]", str(out)]
        subprocess.run(args, check=True)
        print(f"\ncontact sheet: {out} ({len(have)} frames)")

    print(f"\n{len(rows) - failed}/{len(rows)} cards passed OCR")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
