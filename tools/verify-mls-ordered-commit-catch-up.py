#!/usr/bin/env python3
"""Gate for P04-031 — ordered commit catch-up from the last locally merged epoch.

The acceptance splits cleanly and the tree splits with it. The *ordering* half is implemented deliberately: pages are
ordered by the DS `commit_seq`, the cursor is not MLS state, and a stalled cursor raises a named diagnostic instead
of looping. The *gap* half is absent: nothing compares an event's claimed prior epoch with the local epoch to see
whether it is ahead.

So this gate measures the comparison set rather than the prose:

  - how many `claimedPriorEpoch` comparisons exist, and how they split into `<` (stale), `==` (adjacency inside an
    event) and `>` (gap ahead of the local epoch)
  - how many distinct raise sites `GroupCommitCatchUpStalled` has
  - whether any failure code can name a gap at all
  - that the server predicate does not require adjacency

The direction that matters: the box may only be ticked when a positive-gap comparison exists, because without one
the "blocked state" the acceptance names cannot be produced. The gate also fails if the ordering half is
dismantled, so the box cannot be closed by deleting the part that works.
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent

BOX = "P04-031"
DOC = "docs/security/mls-ordered-commit-catch-up.md"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"
COORDINATOR = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt"
DIAGNOSTICS = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsFailureDiagnostics.kt"
SEQUENCE_SQL = "supabase/migrations/20270118131700_mls_group_commit_sequence.sql"

# Baseline for the ordering half. Each of these is load-bearing and must not silently disappear.
EXPECTED_STALE_COMPARISONS = 3
EXPECTED_STALLED_SITES = 3


def read(root: Path, rel: str) -> str:
    path = root / rel
    return path.read_text(encoding="utf-8") if path.is_file() else ""


def comparisons(source: str) -> dict[str, int]:
    """`claimedPriorEpoch` comparisons, split by operator."""
    return {
        "lt": len(re.findall(r"claimedPriorEpoch\s*<", source)),
        "gt": len(re.findall(r"claimedPriorEpoch\s*>", source)),
        "eq": len(re.findall(r"claimedPriorEpoch\s*==", source)),
        "total": len(re.findall(r"claimedPriorEpoch", source)),
    }


def failure_codes(source: str) -> list[str]:
    return re.findall(r"^\s{4}([A-Z][A-Za-z]+)\(\"", source, re.M)


def gap_codes(codes: list[str]) -> list[str]:
    """Codes that could name an epoch gap. None do today, and that is the measurement."""
    return [code for code in codes if re.search(r"Gap|Missing_?Epoch|EpochGap|BeyondEpoch", code)]


def findings(root: Path) -> list[str]:
    out: list[str] = []
    coordinator = read(root, COORDINATOR)
    diagnostics = read(root, DIAGNOSTICS)
    sql = read(root, SEQUENCE_SQL)

    if not coordinator:
        return [f"F1: {COORDINATOR} is missing"]
    if not diagnostics:
        return [f"F1: {DIAGNOSTICS} is missing"]

    counts = comparisons(coordinator)
    stalled = len(re.findall(r"GroupCommitCatchUpStalled", coordinator))
    codes = failure_codes(diagnostics)
    gaps = gap_codes(codes)

    # ---- F1: the ordering half still exists ----
    if counts["lt"] < EXPECTED_STALE_COMPARISONS:
        out.append(
            f"F1: the stale-candidate skip dropped to {counts['lt']} site(s), below the recorded "
            f"{EXPECTED_STALE_COMPARISONS}; a same-page candidate could then be applied on top of an epoch it "
            "never saw"
        )
    if stalled < EXPECTED_STALLED_SITES:
        out.append(
            f"F1: GroupCommitCatchUpStalled raise sites dropped to {stalled}, below the recorded "
            f"{EXPECTED_STALLED_SITES}; a non-advancing page would be re-read instead of refused"
        )
    # The ordering token appears twice: inside the `row_number()` window and again for the outer result. Only the
    # outer one decides the page's order, and a window that survives on its own would let a test pass while the
    # page was actually ordered by epoch.
    if not re.search(r"order\s+by\s+o\.commit_seq\s+asc\s*;", sql, re.I):
        out.append(f"F1: {SEQUENCE_SQL} no longer orders the page's outer result by commit_seq")
    if not re.search(r"claimed_prior_epoch\s*>=?", sql):
        out.append(f"F1: {SEQUENCE_SQL} no longer filters the page on the claimed prior epoch cursor")

    # ---- F2: the gap comparison is what the box needs, and it is absent ----
    if counts["gt"] > 0:
        # Not a failure by itself, but the page's figures then describe a tree that changed; F4 catches that.
        pass

    # ---- F3: no failure code can name a gap ----
    if gaps:
        out.append(
            f"F3: a failure code now names an epoch gap ({', '.join(gaps)}); re-measure this page, because the "
            "box may be closer to closing than its note says"
        )

    # ---- F4: the page's figures still match the tree ----
    doc = read(root, DOC)
    if not doc:
        out.append(f"F4: {DOC} is missing")
    else:
        figures = {
            "comparisons": str(counts["total"]),
            "stalled": str(stalled),
            "codes": str(len(codes)),
            "gaps": str(len(gaps)),
            "positive-gap": str(counts["gt"]),
        }
        for label, value in figures.items():
            if f"**{value}**" not in doc:
                out.append(f"F4: {DOC} does not carry the measured value {value} for {label!r}")

    # ---- F5: the box may only be ticked once a positive-gap comparison exists ----
    roadmap = read(root, ROADMAP)
    box_line = re.search(r"(?m)^- \[([ xX])\] \*\*" + BOX + r" \[", roadmap)
    if not box_line:
        out.append(f"F5: {ROADMAP} has no {BOX} box line")
    else:
        ticked = box_line.group(1).lower() == "x"
        if ticked and counts["gt"] == 0:
            out.append(
                f"F5: {BOX} is ticked while no comparison detects an event whose claimed prior epoch is ahead of "
                "the local epoch; the acceptance's 'gaps produce a blocked state' has nothing to produce it"
            )
        elif not ticked and counts["gt"] > 0 and gaps:
            out.append(
                f"F6: {BOX} is left open although a positive-gap comparison and a gap-naming failure code both "
                "exist; the gate cannot find a reason to refuse the tick"
            )

    return out


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=ROOT)
    parser.add_argument("--report", action="store_true", help="print the measured figures")
    args = parser.parse_args()

    root = args.root.resolve()
    if args.report:
        coordinator = read(root, COORDINATOR)
        diagnostics = read(root, DIAGNOSTICS)
        counts = comparisons(coordinator)
        codes = failure_codes(diagnostics)
        print(f"{BOX} measured figures")
        print(f"  claimedPriorEpoch comparisons   : {counts['total']}")
        print(f"    '<' (stale, skip)             : {counts['lt']}")
        print(f"    '==' (adjacency in one event) : {counts['eq']}")
        print(f"    '>' (gap ahead of local)      : {counts['gt']}")
        print(f"  GroupCommitCatchUpStalled sites : {len(re.findall(r'GroupCommitCatchUpStalled', coordinator))}")
        print(f"  failure codes                   : {len(codes)}")
        print(f"  gap-naming codes                : {len(gap_codes(codes))}")

    problems = findings(root)
    for problem in problems:
        print(problem)
    if problems:
        print(f"FAIL: {BOX} catch-up invariants do not hold")
        return 1
    print(
        f"PASS: {BOX} open-on-purpose invariants hold (sequence ordering and cursor restraint hold; "
        "0 comparisons detect a forward epoch gap)"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
