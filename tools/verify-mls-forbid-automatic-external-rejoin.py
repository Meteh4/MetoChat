#!/usr/bin/env python3
"""P04-065 - automatic external rejoin must be forbidden, and recovery must be explicit.

Both halves of this acceptance hold vacuously: there is no external-rejoin path
to forbid and no recovery action to make explicit. This gate pins that so the box
cannot be closed by noticing that nothing auto-rejoins - that is true today for
the wrong reason, and stays true only until someone builds the feature.

Figures pinned here (all verified against the tree):
  RUST_GROUPINFO            0  - the protocol object, in native/mls-core
  RUST_EXTERNAL_JOIN        0  - new_from_group_info / StagedExternalJoin / external_add
  ENTRY_PATHS               2  - new_from_welcome and process_message, and no third
  KOTLIN_MLS_GROUPINFO      0  - MLS GroupInfo carriers in Kotlin
  UI_GROUPS_SCREENS        12  - GroupInfoScreen/Route, which are NOT the protocol object
  UI_RECOVERY_ACTIONS       0  - user-visible group-repair entry points
  REFUSAL_MEMBERS           3  - MlsAtomicCommitRefusal members
  ABORT_SITES               5  - AtomicCommitAbort raises

Exit code is non-zero when an external-join capability appears (the box may now
be closable, or the guard is now genuinely needed), when a recovery action is
built, or when the page claims either exists.
"""

from __future__ import annotations

import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent

NATIVE = ROOT / "native/mls-core/src"
ATOMIC = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsAtomicCommit.kt"
PAGE = ROOT / "docs/security/mls-forbid-automatic-external-rejoin.md"
ROADMAP = ROOT / "MetoChat_E2EE_Remediation_Roadmap.md"

RUST_GROUPINFO = 0
RUST_EXTERNAL_JOIN = 0
ENTRY_PATHS = 2
KOTLIN_MLS_GROUPINFO = 0
UI_GROUPS_SCREENS = 12
UI_RECOVERY_ACTIONS = 0
REFUSAL_MEMBERS = 3
ABORT_SITES = 5

GAP_MARK = "both hold vacuously"
CLIENT_ROOTS = ("core", "feature", "shared", "androidApp", "desktopApp", "iosApp")

failures: list[str] = []


def read(path: pathlib.Path) -> str:
    if not path.is_file():
        failures.append(f"missing file: {path.relative_to(ROOT)}")
        return ""
    return path.read_text(encoding="utf-8")


# --- 1. the native crate has no external-join capability ------------------

rust_files = sorted(NATIVE.rglob("*.rs")) if NATIVE.is_dir() else []
if not rust_files:
    failures.append("native/mls-core/src holds no Rust sources; the measurement is empty")
rust = "\n".join(f.read_text(encoding="utf-8", errors="ignore") for f in rust_files)

grep_gi = len(re.findall(r"\bGroupInfo\b", rust))
if grep_gi != RUST_GROUPINFO:
    failures.append(
        f"GroupInfo in native/mls-core: measured {grep_gi}, pins {RUST_GROUPINFO}. "
        "An external join needs a GroupInfo; if one now reaches the crate, this box "
        "may be genuinely closable - or the guard it asks for is now needed."
    )

external = 0
for symbol in ("new_from_group_info", "StagedExternalJoin", "external_commit", "ExternalAdd"):
    external += len(re.findall(r"\b" + symbol + r"\b", rust))
if external != RUST_EXTERNAL_JOIN:
    failures.append(
        f"external-join symbols in native/mls-core: measured {external}, pins {RUST_EXTERNAL_JOIN}"
    )

# The two legitimate entry points, and no third.
entries = 0
if "StagedWelcome::new_from_welcome" in rust:
    entries += 1
if re.search(r"\.process_message\(", rust):
    entries += 1
if entries != ENTRY_PATHS:
    failures.append(
        f"group entry paths: measured {entries}, pins {ENTRY_PATHS} "
        "(new_from_welcome and process_message)"
    )


# --- 2. the client names no MLS GroupInfo and no recovery action ---------

if not any((ROOT / r).is_dir() for r in CLIENT_ROOTS):
    failures.append("no client source roots found; the measurement is incomplete")

kotlin = "\n".join(
    p.read_text(encoding="utf-8", errors="ignore")
    for r in CLIENT_ROOTS
    if (ROOT / r).is_dir()
    for p in (ROOT / r).rglob("*.kt")
)

mls_gi = len(
    re.findall(r"\bmlsGroupInfo\b|\bMlsGroupInfo\b|newFromGroupInfo|externalJoin", kotlin)
)
if mls_gi != KOTLIN_MLS_GROUPINFO:
    failures.append(
        f"Kotlin MLS GroupInfo carriers: measured {mls_gi}, pins {KOTLIN_MLS_GROUPINFO}"
    )

# These are UI screens. Pinning them keeps the page's disclaimer honest: the
# number is real, and it is not evidence of anything on this page.
screens = len(re.findall(r"\bGroupInfoScreen\b|\bGroupInfoRoute\b", kotlin))
if screens != UI_GROUPS_SCREENS:
    failures.append(
        f"GroupInfoScreen/Route occurrences: measured {screens}, pins {UI_GROUPS_SCREENS}. "
        "If this changed, re-read the page's note about the name collision."
    )

ui = "\n".join(
    p.read_text(encoding="utf-8", errors="ignore")
    for r in ("feature", "shared", "androidApp")
    if (ROOT / r).is_dir()
    for p in (ROOT / r).rglob("*.kt")
)
recovery = len(re.findall(r"\bMlsRecoveryAction\b|\brecoverGroup\b|\bRepairGroup\b", ui))
if recovery != UI_RECOVERY_ACTIONS:
    failures.append(
        f"UI recovery actions: measured {recovery}, pins {UI_RECOVERY_ACTIONS}. "
        "If a repair action now exists, the acceptance's positive clause can be met - "
        "re-measure before closing the box."
    )


# --- 3. the refusal path is specific and does not recover ----------------

atomic = read(ATOMIC)
refusal = re.search(r"internal sealed interface MlsAtomicCommitRefusal.*?\n\}", atomic, re.S)
if refusal is None:
    failures.append("MlsAtomicCommitRefusal is gone; re-derive REFUSAL_MEMBERS")
    members: list[str] = []
else:
    members = re.findall(r"data (?:class|object) (\w+)", refusal.group(0))
if len(members) != REFUSAL_MEMBERS:
    failures.append(
        f"MlsAtomicCommitRefusal members: measured {len(members)} ({members}), "
        f"pins {REFUSAL_MEMBERS}"
    )

aborts = len(re.findall(r"AtomicCommitAbort\(", atomic))
if aborts != ABORT_SITES:
    failures.append(f"AtomicCommitAbort raises: measured {aborts}, pins {ABORT_SITES}")


# --- 4. the page must keep declaring the vacuum --------------------------

page = read(PAGE)
if page:
    # Normalise whitespace first: the marker wraps across a line in the page, and
    # a check that only works on unwrapped prose breaks the first time someone
    # reflows a paragraph.
    if GAP_MARK not in re.sub(r"\s+", " ", page):
        failures.append(f"page does not record the gap: expected marker {GAP_MARK!r}")

    if re.search(r"\bP04-065\b[^\n]*\bCLOSED\b", page):
        failures.append("page claims P04-065 is CLOSED while both halves hold vacuously")

    if "GroupInfoScreen" not in page:
        failures.append("page no longer disclaims the GroupInfoScreen name collision")

    for figure in (UI_GROUPS_SCREENS, REFUSAL_MEMBERS, ABORT_SITES):
        if f"**{figure}**" not in page:
            failures.append(f"page never states the measured figure {figure}")

roadmap = read(ROADMAP)
if roadmap and not re.search(r"^- \[ \] \*\*P04-065", roadmap, re.M):
    failures.append("roadmap no longer has P04-065 open; if it closed, delete this gate")


if failures:
    print("FAIL: P04-065 forbid automatic external rejoin")
    for f in failures:
        print(f"  - {f}")
    sys.exit(1)

print(
    "PASS: P04-065 forbid automatic external rejoin - "
    f"{RUST_GROUPINFO} GroupInfo and {RUST_EXTERNAL_JOIN} external-join symbols in the crate, "
    f"{ENTRY_PATHS} entry paths (both legitimate), {UI_RECOVERY_ACTIONS} recovery actions, "
    f"{UI_GROUPS_SCREENS} UI screens that merely share the name "
    "(nothing can rejoin, so nothing rejoins automatically)"
)
