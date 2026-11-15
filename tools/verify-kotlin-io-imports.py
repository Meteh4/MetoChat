#!/usr/bin/env python3
"""Catch a kotlinx-io extension used without its import.

Why this exists: `.buffered()` on a `RawSource` is `kotlinx.io.buffered`. Without that import the compiler does not report a missing
import — it reports a *candidate mismatch* against `InputStream.buffered()`, `Reader.buffered()`, and so on, followed by a cascade of
"cannot infer type" errors that point at the wrong thing. That is exactly how it arrived: the same mistake in two files, discovered by a
build on a machine that can compile.

The check is deliberately narrow: it only knows extensions whose name also exists in the Kotlin standard library (the ambiguous
ones), because those are the ones that fail confusingly instead of failing clearly.

Usage: python3 tools/verify-kotlin-io-imports.py
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

# extension -> the import that must be present in the same file
EXTENSIONS = {
    "buffered": "kotlinx.io.buffered",
    "readByteArray": "kotlinx.io.readByteArray",
    "readString": "kotlinx.io.readString",
    "writeString": "kotlinx.io.writeString",
}


def kotlin_files(root: Path) -> list[Path]:
    return sorted(
        path
        for path in root.rglob("*.kt")
        if "/build/" not in path.as_posix() and ".gradle/" not in path.as_posix()
    )


def strip_noise(source: str) -> str:
    """Remove comments and string literals so a mention in prose or a message is not a call."""
    source = re.sub(r"/\*.*?\*/", "", source, flags=re.DOTALL)
    source = re.sub(r"//[^\n]*", "", source)
    source = re.sub(r'"(?:[^"\\]|\\.)*"', '""', source)
    return source


def check(root: Path) -> tuple[list[str], int]:
    """Findings and the number of files scanned. A file is only judged when it already uses kotlinx.io.

    `java.io.OutputStream.buffered()` is a legitimate standard-library call, and desktop-only code makes it (JvmVoiceRecorder). The
    ambiguity this check is about only exists where a kotlinx-io type is in play, so a file with no kotlinx.io import is out of scope
    rather than a false positive.
    """
    findings: list[str] = []
    scanned = 0
    for path in kotlin_files(root):
        source = path.read_text(encoding="utf-8")
        code = strip_noise(source)
        imports = set(re.findall(r"^\s*import\s+([\w.]+)", source, re.MULTILINE))
        # A star import of the package covers every extension in it.
        stars = {name.rsplit(".", 1)[0] for name in imports if name.endswith(".*")}
        scanned += 1
        if not any(name.startswith("kotlinx.io.") for name in imports) and "kotlinx.io" not in stars:
            continue
        for extension, required in EXTENSIONS.items():
            if not re.search(rf"\.\s*{extension}\s*\(", code):
                continue
            if required in imports or required.rsplit(".", 1)[0] in stars:
                continue
            findings.append(f"{path.relative_to(root)}: uses .{extension}() without `import {required}`")
    return findings, scanned


def main() -> int:
    findings, scanned = check(ROOT)
    if findings:
        print("Kotlin io imports: FAILED")
        for finding in findings:
            print(f"  - {finding}")
        return 1
    print(f"Kotlin io imports: OK ({scanned} files scanned; every ambiguous extension call has its import)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
