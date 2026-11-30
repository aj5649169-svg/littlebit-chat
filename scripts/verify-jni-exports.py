#!/usr/bin/env python3
"""Verify that every Kotlin `external fun` has a matching C++ JNI export.

The JVM resolves JNI methods by the exact `Java_<package>_<Class>_<method>`
symbol; a renamed or forgotten native function only fails at runtime, on the
first user tap. This script compares the declarations in Kotlin with the
`Java_*` definitions in the first-party C++ sources, and can additionally check
a built shared library with `llvm-nm` output.

Usage:
    scripts/verify-jni-exports.py                    # repository defaults
    scripts/verify-jni-exports.py --root . --symbols nm.txt

Exit status is 0 only when every declared external has an export. Extra C++
exports are reported as warnings: some are legacy entry points that must stay
even when no Kotlin caller currently references them.
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

KOTLIN_FILES = (
    "android-app/app/src/main/java/com/littlebit/chat/engine/LlamaJni.kt",
    "android-app/app/src/main/java/com/littlebit/chat/studio/SdNative.kt",
)
CPP_FILES = (
    "android-app/app/src/main/cpp/llama_jni.cpp",
    "android-app/image-runtime/src/main/cpp/sd_jni.cpp",
)

PACKAGE_RE = re.compile(r"^package\s+([\w.]+)", re.MULTILINE)
# Anchored at line start: prose such as "an object initializer" must not be
# mistaken for the declaring object.
CLASS_RE = re.compile(r"^\s*(?:internal\s+|public\s+|private\s+)?object\s+(\w+)", re.MULTILINE)
EXTERNAL_RE = re.compile(
    r"^\s*(?:(?:private|internal|public|protected)\s+)?external\s+fun\s+(\w+)\s*\(",
    re.MULTILINE,
)
JNI_SYMBOL_RE = re.compile(r"\bJava_[A-Za-z0-9_]+")


def _strip_comments(text: str) -> str:
    """Remove block and line comments so prose cannot match code patterns."""
    text = re.sub(r"/\*.*?\*/", "", text, flags=re.DOTALL)
    return re.sub(r"//[^\n]*", "", text)


def _kotlin_expectations(root: Path) -> dict[str, Path]:
    """Map expected JNI symbols to the Kotlin file that declares them."""
    expected: dict[str, Path] = {}
    for relative in KOTLIN_FILES:
        path = root / relative
        if not path.is_file():
            continue
        text = _strip_comments(path.read_text(encoding="utf-8"))
        package = PACKAGE_RE.search(text)
        owner = CLASS_RE.search(text)
        if package is None or owner is None:
            print(f"error: cannot resolve package/class in {relative}", file=sys.stderr)
            raise SystemExit(2)
        prefix = "Java_" + package.group(1).replace(".", "_") + "_" + owner.group(1) + "_"
        for name in EXTERNAL_RE.findall(text):
            expected[prefix + name] = path
    return expected


def _cpp_exports(root: Path) -> dict[str, Path]:
    exports: dict[str, Path] = {}
    for relative in CPP_FILES:
        path = root / relative
        if not path.is_file():
            continue
        text = _strip_comments(path.read_text(encoding="utf-8"))
        for symbol in JNI_SYMBOL_RE.findall(text):
            exports[symbol] = path
    return exports


def _library_symbols(symbols_file: Path) -> set[str]:
    return {
        line.split()[-1]
        for line in symbols_file.read_text(encoding="utf-8").splitlines()
        if "Java_" in line
    }


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=Path(__file__).resolve().parents[1])
    parser.add_argument(
        "--symbols",
        type=Path,
        help="Output of `llvm-nm -D --defined-only libllama_jni.so` to check as well.",
    )
    args = parser.parse_args()

    expected = _kotlin_expectations(args.root)
    if not expected:
        print("error: no Kotlin external declarations found", file=sys.stderr)
        return 2

    defined = _cpp_exports(args.root)
    missing = sorted(symbol for symbol in expected if symbol not in defined)
    if missing:
        print("Missing JNI exports (Kotlin declares them, C++ does not):")
        for symbol in missing:
            print(f"  {symbol}  <- {expected[symbol].name}")
        return 1

    if args.symbols is not None:
        built = _library_symbols(args.symbols)
        absent = sorted(symbol for symbol in expected if symbol not in built)
        if absent:
            print("Missing JNI exports in the built library:")
            for symbol in absent:
                print(f"  {symbol}")
            return 1

    extras = sorted(symbol for symbol in defined if symbol not in expected)
    for symbol in extras:
        print(f"warning: C++ export without a Kotlin declaration: {symbol}")

    print(f"JNI parity OK: {len(expected)} declared externals have exports")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
