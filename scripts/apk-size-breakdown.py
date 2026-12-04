#!/usr/bin/env python3
"""T40: reproducible APK size breakdown.

Reads a built APK and reports where its bytes actually go: DEX, native libraries
per ABI, resources, assets, fonts, signatures. Both the compressed contribution
and the uncompressed size are reported, because an APK's on-disk size and its
installed size are not the same number and the release build may keep the native
libraries compressed or extracted.

Usage:
    python3 scripts/apk-size-breakdown.py app-offline-release.apk [more.apk ...]

The numbers are measurements of an artifact. They are not a performance claim:
tokens/s, memory and thermal behaviour need a device.
"""

from __future__ import annotations

import sys
import zipfile
from collections import defaultdict
from pathlib import Path


def category(name: str) -> str:
    if name.startswith("lib/") and name.endswith(".so"):
        parts = name.split("/")
        abi = parts[1] if len(parts) > 2 else "?"
        return f"native ({abi})"
    if name.startswith("lib/"):
        return "native (other)"
    if name.startswith("classes") and name.endswith(".dex"):
        return "dex"
    if name == "resources.arsc":
        return "resources.arsc"
    if name.startswith("res/"):
        return "res/"
    if name.startswith("assets/fonts/") or name.endswith((".ttf", ".otf")):
        return "fonts"
    if name.startswith("assets/"):
        return "assets (other)"
    if name.startswith("META-INF/"):
        return "signature/metadata"
    if name == "AndroidManifest.xml":
        return "manifest"
    return "other"


def mebibytes(value: int) -> str:
    return f"{value / (1024 * 1024):.2f} MiB"


def report(path: Path) -> None:
    if not path.is_file():
        print(f"missing: {path}", file=sys.stderr)
        return
    compressed_by = defaultdict(int)
    uncompressed_by = defaultdict(int)
    entries = []
    with zipfile.ZipFile(path) as apk:
        infos = apk.infolist()
        for info in infos:
            group = category(info.filename)
            compressed_by[group] += info.compress_size
            uncompressed_by[group] += info.file_size
            entries.append((info.file_size, info.compress_size, info.filename))

    payload = sum(i.compress_size for i in infos)
    uncompressed = sum(i.file_size for i in infos)
    print(f"\n## {path.name}\n")
    print(f"- file on disk: {mebibytes(path.stat().st_size)} ({path.stat().st_size} bytes)")
    print(f"- entries: {len(infos)}")
    print(f"- compressed payload: {mebibytes(payload)}")
    print(f"- uncompressed payload: {mebibytes(uncompressed)}")
    ratio = (uncompressed / payload) if payload else 0.0
    print(f"- expansion factor: {ratio:.2f}x")
    print("\n| category | compressed | uncompressed | share of payload |")
    print("| --- | ---: | ---: | ---: |")
    for group in sorted(compressed_by, key=lambda g: compressed_by[g], reverse=True):
        share = 100.0 * compressed_by[group] / payload if payload else 0.0
        print(
            f"| {group} | {mebibytes(compressed_by[group])} | "
            f"{mebibytes(uncompressed_by[group])} | {share:.1f}% |"
        )
    print("\nLargest entries (uncompressed):\n")
    print("| entry | compressed | uncompressed |")
    print("| --- | ---: | ---: |")
    for size, compressed, name in sorted(entries, reverse=True)[:15]:
        print(f"| `{name}` | {mebibytes(compressed)} | {mebibytes(size)} |")


def main(argv: list[str]) -> int:
    if len(argv) < 2:
        print(__doc__, file=sys.stderr)
        return 2
    for arg in argv[1:]:
        report(Path(arg))
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
