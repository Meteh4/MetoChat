#!/usr/bin/env python3
"""P04-035 - a current-roster-only shortcut cannot authenticate a departed sender.

The acceptance forbids one specific shortcut. This gate measures whether the
codebases takes it, and keeps the page honest about the fact that it does.

Figures pinned here (all verified against the tree):
  SENDER_CREDENTIAL_SOURCES   7  - call sites that resolve a sender credential from
                                   the current tree (group.members() / processed.credential())
  EXPECTED_FROM_EVENT         2  - Kotlin call sites passing expectedSenderAccountId
                                   straight from the DS-supplied event
  BINDING_COMPARISONS         9  - binding_matches_sender call sites in lifecycle.rs
  DEPARTED_STORES             0  - structures remembering a departed member's leaf,
                                   index, or epoch span
  DS_ROW_SOURCE               1  - MlsDeviceDirectorySource assigns senderAccountId
                                   from row.senderUserId (the DS row)

Exit code is non-zero when the shortcut stops being present without the box being
closed (which would mean the code changed and the page did not), or when the page
claims a guarantee it does not have.
"""

from __future__ import annotations

import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent

LIFECYCLE = ROOT / "native/mls-core/src/lifecycle.rs"
COORD = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt"
DIRSRC = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/MlsDeviceDirectorySource.kt"
E2EE = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee"
NATIVE = ROOT / "native/mls-core/src"
PAGE = ROOT / "docs/security/mls-departed-sender-authenticity.md"
ROADMAP = ROOT / "MetoChat_E2EE_Remediation_Roadmap.md"

SENDER_CREDENTIAL_SOURCES = 7
EXPECTED_FROM_EVENT = 2
BINDING_COMPARISONS = 9
DEPARTED_STORES = 0
DS_ROW_SOURCE = 1

GAP_MARK = "no record exists"

failures: list[str] = []


def read(path: pathlib.Path) -> str:
    if not path.is_file():
        failures.append(f"missing file: {path.relative_to(ROOT)}")
        return ""
    return path.read_text(encoding="utf-8")


lifecycle = read(LIFECYCLE)
coord = read(COORD)
dirsrc = read(DIRSRC)
page = read(PAGE)
roadmap = read(ROADMAP)


# --- 1. the sender credential comes from the current tree ------------------

tree_lookups = len(re.findall(r"\bgroup\.members\(\)|\bprocessed\.credential\(\)", lifecycle))
if tree_lookups != SENDER_CREDENTIAL_SOURCES:
    failures.append(
        f"sender credentials from the current tree: measured {tree_lookups}, "
        f"page/gate pins {SENDER_CREDENTIAL_SOURCES}"
    )


# --- 2. the expected identity is the DS row's claim ------------------------

from_event = len(re.findall(r"expectedSenderAccountId\s*=\s*event\.senderAccountId", coord))
if from_event != EXPECTED_FROM_EVENT:
    failures.append(
        f"expectedSenderAccountId from the DS event: measured {from_event}, "
        f"pins {EXPECTED_FROM_EVENT}"
    )

ds_assign = len(re.findall(r"senderAccountId\s*=\s*row\.senderUserId", dirsrc))
if ds_assign != DS_ROW_SOURCE:
    failures.append(
        f"MlsDeviceDirectorySource senderAccountId assignment: measured {ds_assign}, "
        f"pins {DS_ROW_SOURCE}"
    )


# --- 3. binding comparisons all take the caller's expectation --------------

binding = len(re.findall(r"\bbinding_matches_sender\(", lifecycle))
if binding != BINDING_COMPARISONS:
    failures.append(
        f"binding_matches_sender call sites: measured {binding}, pins {BINDING_COMPARISONS}"
    )


# --- 4. nothing remembers a departed member -------------------------------

DEPARTED_PATTERNS = (
    "pastMember",
    "formerMember",
    "leftMember",
    "removedMember",
    "historicalLeaf",
    "leafHistory",
    "departedSender",
    "senderHistory",
)


def departed_hits() -> int:
    hits = 0
    for d in (E2EE, NATIVE):
        if not d.is_dir():
            continue
        for f in d.iterdir():
            if f.suffix not in {".kt", ".rs"} or not f.is_file():
                continue
            text = f.read_text(encoding="utf-8", errors="ignore").lower()
            for pat in DEPARTED_PATTERNS:
                # Case-insensitive: HistoricalLeafRecord is the same concept as
                # historicalLeaf, and a gate that misses it is a gate that lies.
                hits += text.count(pat.lower())
    return hits


departed = departed_hits()
if departed != DEPARTED_STORES:
    failures.append(
        f"structures remembering a departed member: measured {departed}, pins {DEPARTED_STORES}. "
        "If leaf history was added, the box may now be closable - update the page and the box."
    )


# --- 5. the page must keep declaring the gap ------------------------------

if page:
    if GAP_MARK not in page:
        failures.append(f"page does not record the gap: expected marker {GAP_MARK!r}")

    # It must name the circularity explicitly, not merely imply it.
    if "attacker-controlled if DS is" not in page:
        failures.append("page no longer states that the expected identity is DS-supplied")

    # It must not claim the sender is authenticated independently.
    if re.search(r"\bP04-035\b[^\n]*\bCLOSED\b", page):
        failures.append("page claims P04-035 is CLOSED while no leaf history exists")

    for figure in (SENDER_CREDENTIAL_SOURCES, EXPECTED_FROM_EVENT, BINDING_COMPARISONS, DEPARTED_STORES):
        if f"**{figure}**" not in page:
            failures.append(f"page never states the measured figure {figure}")

if roadmap:
    if not re.search(r"^- \[ \] \*\*P04-035", roadmap, re.M):
        failures.append("roadmap no longer has P04-035 open; if it closed, delete this gate")


if failures:
    print("FAIL: P04-035 departed sender authenticity")
    for f in failures:
        print(f"  - {f}")
    sys.exit(1)

print(
    "PASS: P04-035 departed sender authenticity - "
    f"{SENDER_CREDENTIAL_SOURCES} current-tree lookups, {EXPECTED_FROM_EVENT} DS-supplied expectations, "
    f"{DEPARTED_STORES} departed-member records (the shortcut is still taken)"
)
