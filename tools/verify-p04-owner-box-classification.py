#!/usr/bin/env python3
"""The seven [OWNER] boxes beyond the thirteen device scenarios: is there anything to test?

`docs/qa/p04-manual-device-runbook.md` covers P04-040..052 - thirteen scenarios that need a
person and hardware. Seven more boxes are also marked [OWNER], and they are **not** all the
same kind of unrun:

  RUNNABLE    the feature exists; a person with devices can exercise it
  NOT BUILT   the feature the scenario names does not exist in this tree, so the box cannot be
              tested until it is written - it is [IMPL] work wearing an [OWNER] label
  READING     no device needed at all; it is a document review

That distinction is the whole point of this gate. A box recorded as "waiting for a device" when
nothing is built reads as blocked-on-hardware, and stays open forever for the wrong reason.

Figures pinned here (verified against the tree):
  OWNER_BOXES            7  - the boxes this gate classifies
  RUNNABLE               4  - 054, 056, 061, 066
  NOT_BUILT              2  - 062 (split-view detection), 067 (external rejoin)
  READING                1  - 057 (M04 review)
  EXTERNAL_REJOIN_PATHS  0  - external_commit / reinit / join_by_external in native
  SPLIT_VIEW_DETECTORS   0  - nothing compares what the DS told one leaf with what it told another
  FORK_MERGE_SITES       4  - merge_pending_commit call sites (1 production + 3 test-backed)
  SUPERSEDE_SQL          1  - migration carrying the supersede column
  COMMIT_OUTCOMES        6  - MlsOutgoingCommitResult members (one is success)
  TOKEN_LIFETIME_CITED   1  - the runbook must name the measured one-hour bound
"""

from __future__ import annotations

import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent

NATIVE = ROOT / "native/mls-core/src"
MIGR = ROOT / "supabase/migrations"
ROADMAP = ROOT / "MetoChat_E2EE_Remediation_Roadmap.md"
RUNBOOK = ROOT / "docs/qa/p04-manual-device-runbook.md"

OWNER_BOXES = 7
RUNNABLE = 4
NOT_BUILT = 2
READING = 1

EXTERNAL_REJOIN_PATHS = 0
SPLIT_VIEW_DETECTORS = 0
FORK_MERGE_SITES = 4
SUPERSEDE_SQL = 1
COMMIT_OUTCOMES = 6
TOKEN_LIFETIME_CITED = 1

RUNNABLE_IDS = {"P04-054", "P04-056", "P04-061", "P04-066"}
NOT_BUILT_IDS = {"P04-062", "P04-067"}
READING_IDS = {"P04-057"}

failures: list[str] = []


def read(path: pathlib.Path) -> str:
    if not path.is_file():
        failures.append(f"missing file: {path.relative_to(ROOT)}")
        return ""
    return path.read_text(encoding="utf-8")


roadmap = read(ROADMAP)
runbook = read(RUNBOOK)


# --- 1. the seven boxes are still the seven ---------------------------------

owner_ids = set(
    re.findall(r"^- \[ \] \*\*(P04-\d{3}) \[OWNER\]", roadmap, re.M)
)
# The thirteen device scenarios are the P04-040..052 range and are covered by the runbook;
# this gate is about the balance.
device_range = {f"P04-{n:03d}" for n in range(40, 53)}
beyond = owner_ids - device_range

if len(beyond) != OWNER_BOXES:
    failures.append(
        f"[OWNER] boxes beyond the device range: measured {len(beyond)} ({sorted(beyond)}), "
        f"pins {OWNER_BOXES}. If one closed, update the table below."
    )

for label, ids, expected in (
    ("runnable", RUNNABLE_IDS, RUNNABLE),
    ("not built", NOT_BUILT_IDS, NOT_BUILT),
    ("reading", READING_IDS, READING),
):
    if len(ids) != expected:
        failures.append(f"{label} set has {len(ids)} ids, pins {expected}")

if (RUNNABLE_IDS | NOT_BUILT_IDS | READING_IDS) != beyond:
    missing = beyond - (RUNNABLE_IDS | NOT_BUILT_IDS | READING_IDS)
    extra = (RUNNABLE_IDS | NOT_BUILT_IDS | READING_IDS) - beyond
    failures.append(f"classification does not cover the tree: unclassified={sorted(missing)}, stale={sorted(extra)}")


# --- 2. "not built" means the feature is really absent ----------------------

def count_in_native(pattern: str) -> int:
    total = 0
    if not NATIVE.is_dir():
        return -1
    for f in NATIVE.iterdir():
        if f.suffix == ".rs" and f.is_file():
            total += len(re.findall(pattern, f.read_text(encoding="utf-8", errors="ignore")))
    return total


external = count_in_native(r"\bexternal_commit\b|\breinit\b|\bjoin_by_external\b")
if external != EXTERNAL_REJOIN_PATHS:
    failures.append(
        f"external-rejoin paths in native: measured {external}, pins {EXTERNAL_REJOIN_PATHS}. "
        "If an external rejoin was implemented, P04-067 may now be testable and its [OWNER] label is right."
    )

split_view = 0
for base in (ROOT / "core", ROOT / "native"):
    if not base.is_dir():
        continue
    for f in base.rglob("*"):
        if f.is_file() and f.suffix in {".kt", ".rs"}:
            text = f.read_text(encoding="utf-8", errors="ignore").lower()
            split_view += text.count("split_view") + text.count("inconsistent_view")
if split_view != SPLIT_VIEW_DETECTORS:
    failures.append(
        f"split-view detectors: measured {split_view}, pins {SPLIT_VIEW_DETECTORS}. "
        "If one was added, P04-062 may now be testable."
    )


# --- 3. "runnable" means the feature is really present ----------------------

fork_merges = count_in_native(r"\.merge_pending_commit\(")
if fork_merges != FORK_MERGE_SITES:
    failures.append(f"merge_pending_commit sites: measured {fork_merges}, pins {FORK_MERGE_SITES}")

supersede = 0
if MIGR.is_dir():
    for f in MIGR.iterdir():
        if f.suffix == ".sql" and f.is_file():
            if re.search(r"add column if not exists supersedes_seq", f.read_text(encoding="utf-8", errors="ignore")):
                supersede += 1
if supersede != SUPERSEDE_SQL:
    failures.append(f"migrations carrying the supersede column: measured {supersede}, pins {SUPERSEDE_SQL}")


# --- 3b. the four runnable scenarios carry their source basis --------------

COMMIT_SRC = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsOutgoingMessageSender.kt"
if COMMIT_SRC.is_file():
    commit_src = COMMIT_SRC.read_text(encoding="utf-8", errors="ignore")
    block = re.search(r"internal sealed interface MlsOutgoingCommitResult.*?\n\}", commit_src, re.S)
    outcomes = len(re.findall(r"data (?:class|object) \w+", block.group(0))) if block else -1
    if outcomes != COMMIT_OUTCOMES:
        failures.append(
            f"MlsOutgoingCommitResult members: measured {outcomes}, pins {COMMIT_OUTCOMES}. "
            "P04-056's step 2 asks the owner to name which of them they got."
        )


# --- 4. the runbook must classify them, not just list them -----------------

if runbook:
    if "NOT BUILT" not in runbook:
        failures.append("runbook does not distinguish boxes whose feature does not exist")
    for box in sorted(NOT_BUILT_IDS):
        if box not in runbook:
            failures.append(f"runbook never mentions {box}, which cannot be tested because nothing is built")
    for box in sorted(READING_IDS):
        if box not in runbook:
            failures.append(f"runbook never mentions {box}, which needs no device at all")

    # P04-054 says "wait past the documented lifetime". A runbook that does not say
    # how long that is leaves the owner guessing, and the guess is the whole measurement.
    cited = len(re.findall(r"jwt_exp[^.]{0,40}one hour|one hour[^.]{0,40}rotation enabled", runbook))
    if cited < TOKEN_LIFETIME_CITED:
        failures.append(
            "runbook does not state the measured one-hour token lifetime for P04-054; "
            "without it the scenario has no waiting time"
        )


if failures:
    print("FAIL: the seven [OWNER] boxes beyond the device range")
    for f in failures:
        print(f"  - {f}")
    sys.exit(1)

print(
    "PASS: P04 [OWNER] boxes classified - "
    f"{RUNNABLE} runnable, {NOT_BUILT} not built ({sorted(NOT_BUILT_IDS)}), "
    f"{READING} reading ({sorted(READING_IDS)})"
)
