#!/usr/bin/env python3
"""Enforce R-LANG-3 (PROJECT_RULES.md): English is the only supported UI language.

Why this exists: the share surfaces had grown ad-hoc Turkish strings -- a whole
`values-tr` locale in :shared, one translated key in androidApp's `values-tr`,
and locale ternaries hand-written in the iOS share extension and the desktop
shell -- with no ADR and a duplicate `tr` definition in the same Swift file,
while the rulebook said English-only and every other surface obeyed it. The
exceptions were removed (a locale needs an ADR, and a Turkish share sheet over
an English app is worse than either pure choice); this gate keeps the drift
from coming back silently.

Checks:

1. **No locale resource directories.** A `values-tr`/`values-en`/… directory
   under any `res/` or `composeResources/` fails. English lives in plain
   `values/`; `values-night` and friends are not locales and pass. Adding a
   locale means landing an ADR first, then teaching this gate.
2. **No hardcoded user-facing literals in production Kotlin.** `Text("…")`
   with letters, `contentDescription = "…"`, and multi-word named-arg copy
   (`title = "Delete everything"`) fail; a val-assigned `label`/`text` with
   copy fails in the Compose UI modules. Single-token labels (animation
   labels such as `"requirementColor"`, template prefixes such as `"+…"`)
   are not copy and pass. Previews and test source sets are excluded.
3. **No locale branching in native code.** `language… == "tr"` style checks in
   Kotlin/Swift and Turkish characters inside Swift string literals fail.
   Native-only surfaces (WidgetKit, the iOS share extension) keep English
   Swift literals, which R-LANG-3 explicitly allows.

Limits, stated plainly: this is a heuristic scan, not a compiler. Copy built
by concatenation, and plain `val` literals in the shell modules (`androidApp`,
`desktopApp` -- window titles, tray/drop chrome), are out of scope; those
surfaces follow the native-literal allowance instead. A green run means no
known violation pattern was found; review still decides what is user-facing.

Usage: python3 tools/verify-language-policy.py
"""

from __future__ import annotations

import os
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

LOCALE_DIR = re.compile(r"^values-([a-z]{2})(?:-r[a-z]{2,3})?$")
TEST_PARTS = {
    "commonTest",
    "androidTest",
    "jvmTest",
    "iosTest",
    "desktopTest",
    "androidInstrumentedTest",
    "test",
}
SKIP_DIRS = {".git", "node_modules", "build", ".gradle", "__pycache__"}

# Compose UI modules: val-assigned copy is checked too.
UI_ROOTS = ("core", "feature", "shared")
# Shell modules: the native surfaces R-LANG-3 allows English literals for.
SHELL_ROOTS = ("androidApp", "desktopApp")
SWIFT_ROOT = "iosApp"

# The capture is the literal's static prefix (up to the first `$`), so a
# template like "+${count}" or "$label: $status" is judged by what is written
# before the interpolation, not by identifiers inside it.
TEXT_LITERAL = re.compile(r'\bText\(\s*"([^"$]*)')
CONTENT_DESCRIPTION = re.compile(r'contentDescription\s*=\s*"')
NAMED_LITERAL = re.compile(
    r'\b(title|subtitle|label|hint|placeholder|message|supportingText|'
    r'confirmText|dismissText|buttonText)\s*=\s*"([^"$]*)"'
)
# A named arg that is really a val assignment (`val label = "…"`) is judged by
# VAL_LITERAL in the UI modules and is the documented out-of-scope in shells;
# NAMED must not re-flag it under the arg name.
VAL_PREFIX = re.compile(r'\b(?:val|var)\s+$')
VAL_LITERAL = re.compile(r'\b(?:val|var)\s+\w*(?:label|title|text|hint|message)\w*\s*=\s*"([^"$]*)"')
LOCALE_BRANCH = re.compile(r'(?:language|Locale)[^\n]*==\s*"[a-z]{2}"')
SWIFT_LITERAL = re.compile(r'"([^"\n]*)"')
TURKISH_CHARS = set("İıŞşĞğÜüÖöÇç")


def _has_letter(text: str) -> bool:
    return any(char.isalpha() for char in text)


def _has_copy(text: str) -> bool:
    """Multi-word literal text: the shape of UI copy, not of an identifier."""
    return _has_letter(text) and " " in text


def locale_dir_findings(root: Path) -> list[str]:
    findings: list[str] = []
    for dirpath, dirnames, _ in os.walk(root):
        dirnames[:] = [name for name in dirnames if name not in SKIP_DIRS]
        for name in dirnames:
            if LOCALE_DIR.match(name):
                rel = (Path(dirpath) / name).relative_to(root).as_posix()
                findings.append(
                    f"{rel}: locale resource directory — R-LANG-3 is English-only "
                    "(plain values/); another locale needs an ADR first"
                )
    return findings


def _production_kotlin(base: Path) -> list[Path]:
    return [
        path
        for path in sorted(base.rglob("*.kt"))
        if not any(part in TEST_PARTS for part in path.parts)
        and "Preview" not in path.name
    ]


def kotlin_findings(root: Path) -> list[str]:
    findings: list[str] = []
    for base_name in UI_ROOTS + SHELL_ROOTS:
        base = root / base_name
        if not base.is_dir():
            continue
        for path in _production_kotlin(base):
            rel = path.relative_to(root).as_posix()
            for lineno, line in enumerate(
                path.read_text(encoding="utf-8", errors="ignore").splitlines(), 1
            ):
                match = TEXT_LITERAL.search(line)
                if match and _has_letter(match.group(1)):
                    findings.append(
                        f"{rel}:{lineno}: Text() literal — use stringResource (R-LANG-3)"
                    )
                if CONTENT_DESCRIPTION.search(line):
                    findings.append(
                        f"{rel}:{lineno}: contentDescription literal — use a string resource (R-LANG-3)"
                    )
                match = NAMED_LITERAL.search(line)
                if (
                    match
                    and _has_copy(match.group(2))
                    and not VAL_PREFIX.search(line[: match.start()])
                ):
                    findings.append(
                        f"{rel}:{lineno}: hardcoded {match.group(1)} copy — use a string resource (R-LANG-3)"
                    )
                if base_name in UI_ROOTS:
                    match = VAL_LITERAL.search(line)
                    if match and _has_copy(match.group(1)):
                        findings.append(
                            f"{rel}:{lineno}: val-assigned UI copy literal — use a string resource (R-LANG-3)"
                        )
                if LOCALE_BRANCH.search(line):
                    findings.append(
                        f"{rel}:{lineno}: locale-conditional copy — R-LANG-3 is English-only; a locale needs an ADR"
                    )
    return findings


def swift_findings(root: Path) -> list[str]:
    findings: list[str] = []
    base = root / SWIFT_ROOT
    if not base.is_dir():
        return findings
    for path in sorted(base.rglob("*.swift")):
        if any(part in SKIP_DIRS for part in path.parts):
            continue
        rel = path.relative_to(root).as_posix()
        for lineno, line in enumerate(
            path.read_text(encoding="utf-8", errors="ignore").splitlines(), 1
        ):
            if LOCALE_BRANCH.search(line):
                findings.append(
                    f"{rel}:{lineno}: locale-conditional copy — R-LANG-3 is English-only; a locale needs an ADR"
                )
            if line.strip().startswith(("//", "*", "/*")):
                continue
            if any(TURKISH_CHARS & set(lit) for lit in SWIFT_LITERAL.findall(line)):
                findings.append(
                    f"{rel}:{lineno}: Turkish literal in Swift — native surfaces use English literals (R-LANG-3)"
                )
    return findings


def findings(root: Path) -> list[str]:
    return locale_dir_findings(root) + kotlin_findings(root) + swift_findings(root)


def main() -> int:
    found = findings(ROOT)
    for finding in found:
        print(finding)
    if found:
        print(f"FAIL: language policy (R-LANG-3) violated — {len(found)} finding(s)")
        return 1
    print(
        "Language policy (R-LANG-3): PASS — English-only, no locale directories, "
        "no hardcoded UI literals, no locale branching"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
