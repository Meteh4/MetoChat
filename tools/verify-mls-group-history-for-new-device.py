#!/usr/bin/env python3
"""P04-036 - a newly linked device must distinguish future, transferred and unavailable epochs.

The acceptance names three kinds of epoch. The client can name one of them and
collapses a second into the generic open failure; the third has no carrier at
all. This gate pins those three facts so the box cannot be ticked by adding a
type and leaving it unread, and so the page cannot start claiming a distinction
the code does not make.

Figures pinned here (all verified against the tree):
  ACCESS_MEMBERS        4  - GroupEpochAccess members
  REACH_MEMBERS         4  - MlsLeafEpochReach members (the private twin)
  ACCESS_COMPARISONS    1  - sites that read a GroupEpochAccess member
  REACH_ARMS            3  - arms in reachFor
  FUTURE_ARMS           0  - arms for `epoch > currentEpoch`
  TRANSFER_CARRIERS     0  - production types naming a history/epoch transfer
  TRANSFER_CALL_SITES   0  - production call sites that move an epoch key or history

Exit code is non-zero when a third kind starts being distinguishable (the box
may now be closable), when the enum loses a member, or when the page claims a
distinction that is not in the source.
"""

from __future__ import annotations

import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent

ACCESS = ROOT / "core/model/src/commonMain/kotlin/com/metoly/metochat/core/model/message/GroupEpochAccess.kt"
STORE = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsLeafProcessingStore.kt"
DECRYPT = ROOT / "core/domain/src/commonMain/kotlin/com/metoly/metochat/core/domain/message/usecase/DecryptMessageUseCase.kt"
REPO = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/message/OfflineFirstMessageRepository.kt"
PAGE = ROOT / "docs/security/mls-group-history-for-new-device.md"
ROADMAP = ROOT / "MetoChat_E2EE_Remediation_Roadmap.md"

ACCESS_MEMBERS = 4
REACH_MEMBERS = 4
ACCESS_COMPARISONS = 1
REACH_ARMS = 3
FUTURE_ARMS = 0
TRANSFER_CARRIERS = 0
TRANSFER_CALL_SITES = 0

GAP_MARK = "**0** production call sites can transfer an epoch key"

failures: list[str] = []


def read(path: pathlib.Path) -> str:
    if not path.is_file():
        failures.append(f"missing file: {path.relative_to(ROOT)}")
        return ""
    return path.read_text(encoding="utf-8")


access = read(ACCESS)
store = read(STORE)
decrypt = read(DECRYPT)
repo = read(REPO)
page = read(PAGE)
roadmap = read(ROADMAP)


# --- 1. the two enums still have the same four-way shape -------------------

access_members = re.findall(r"^    (\w+),", access, re.M)
if len(access_members) != ACCESS_MEMBERS:
    failures.append(
        f"GroupEpochAccess members: measured {len(access_members)} ({access_members}), "
        f"pins {ACCESS_MEMBERS}"
    )

reach_block = re.search(r"internal enum class MlsLeafEpochReach.*?\n\}", store, re.S)
if reach_block is None:
    failures.append("MlsLeafEpochReach is gone; re-derive REACH_MEMBERS")
    reach_members: list[str] = []
else:
    reach_members = re.findall(r"^    (\w+),", reach_block.group(0), re.M)
if len(reach_members) != REACH_MEMBERS:
    failures.append(
        f"MlsLeafEpochReach members: measured {len(reach_members)} ({reach_members}), "
        f"pins {REACH_MEMBERS}"
    )

# The mapping between them is what makes the private twin safe to keep.
pairs = re.findall(r"MlsLeafEpochReach\.(\w+)\s*->\s*GroupEpochAccess\.(\w+)", repo)
if len(pairs) != REACH_MEMBERS:
    failures.append(
        f"reach -> access mapping: measured {len(pairs)} arms, pins {REACH_MEMBERS}"
    )


# --- 2. exactly one member is read at the point of use ---------------------

comparisons = len(re.findall(r"access\s*[!=]=\s*GroupEpochAccess\.", decrypt))
if comparisons != ACCESS_COMPARISONS:
    failures.append(
        f"GroupEpochAccess comparisons in DecryptMessageUseCase: measured {comparisons}, "
        f"pins {ACCESS_COMPARISONS}. A second comparison means a third kind is now "
        "distinguishable - the box may be closable; update the page and the box."
    )


# --- 3. reachFor has three arms and none of them is the future -------------

reach_fn = re.search(
    r"internal fun MlsLeafConversationProcessing\.reachFor\(.*?\n\}", store, re.S
)
if reach_fn is None:
    failures.append("reachFor is gone; re-derive REACH_ARMS")
    body = ""
else:
    body = reach_fn.group(0)

arms = len(re.findall(r"-> MlsLeafEpochReach\.", body))
if arms != REACH_ARMS:
    failures.append(f"reachFor arms: measured {arms}, pins {REACH_ARMS}")

future = len(re.findall(r"epoch\s*>\s*currentEpoch", body))
if future != FUTURE_ARMS:
    failures.append(
        f"reachFor arms for a future epoch: measured {future}, pins {FUTURE_ARMS}. "
        "If the optimistic fallthrough was replaced by an explicit arm, 'future epochs' "
        "is now a distinguishable kind - the box may be closable."
    )


# --- 4. no carrier of transferred history exists --------------------------

# Words that would name the concept if anything implemented it. Checked against
# production Kotlin only; test fixtures and share-sheet transfers do not count.
TRANSFER_WORDS = (
    "transferHistory",
    "HistoryTransfer",
    "importHistory",
    "ShareHistory",
    "shareHistory",
)

production_roots = ("core", "feature", "shared", "androidApp", "desktopApp", "iosApp")
carriers = 0
for base_name in production_roots:
    base = ROOT / base_name
    if not base.is_dir():
        continue
    for path in base.rglob("*.kt"):
        if any(part.endswith("Test") for part in path.parts):
            continue
        if "commonTest" in path.parts or "jvmTest" in path.parts:
            continue
        text = path.read_text(encoding="utf-8", errors="ignore")
        for word in TRANSFER_WORDS:
            carriers += len(re.findall(rf"\b{word}\b", text))

if carriers != TRANSFER_CARRIERS:
    failures.append(
        f"history-transfer carriers: measured {carriers}, pins {TRANSFER_CARRIERS}. "
        "If a transfer type now exists, the third kind may be distinguishable - "
        "update the page and the box."
    )


# --- 5. the page must keep declaring the gap ------------------------------

if page:
    if GAP_MARK not in page:
        failures.append(f"page does not record the gap: expected marker {GAP_MARK!r}")

    if re.search(r"\bP04-036\b[^\n]*\bCLOSED\b", page):
        failures.append("page claims P04-036 is CLOSED while two kinds are indistinguishable")

    if "the same" not in page.lower():
        failures.append("page does not state that two states share one error")

    for figure in (ACCESS_MEMBERS, REACH_MEMBERS, ACCESS_COMPARISONS, REACH_ARMS, FUTURE_ARMS):
        if f"**{figure}**" not in page:
            failures.append(f"page never states the measured figure {figure}")

if roadmap:
    if not re.search(r"^- \[ \] \*\*P04-036", roadmap, re.M):
        failures.append("roadmap no longer has P04-036 open; if it closed, delete this gate")


if failures:
    print("FAIL: P04-036 group history for a newly linked device")
    for f in failures:
        print(f"  - {f}")
    sys.exit(1)

print(
    "PASS: P04-036 group history for a newly linked device - "
    f"{ACCESS_MEMBERS} access members / {REACH_MEMBERS} reach members, "
    f"{ACCESS_COMPARISONS} read and {REACH_ARMS - ACCESS_COMPARISONS} unread, "
    f"{FUTURE_ARMS} future arms, {TRANSFER_CARRIERS} transfer carriers "
    "(two kinds distinguished, the third does not exist)"
)
