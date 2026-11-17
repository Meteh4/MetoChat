#!/usr/bin/env python3
"""Recount §1.3 of the roadmap from the task lines, and fail if the table does not match.

The snapshot is "manually maintained", and every pass that closes a box has to move three numbers at once. That
is where the mistakes hide, so the numbers are derived here from the lines themselves. The pattern is quoted
because two plausible readings of this document differ, and a bare count is not the census:

  * a task line is `^- [ ] **Pnn-nnn ...` or `^- [x] **Pnn-nnn ...` (any indentation, checked or unchecked), and
    ids carry letter suffixes (`P00-022a`, `P03-021a`), so the pattern must stop at the two-digit phase;
  * `**Mnn ...**` phase-gate lines are NOT a phase — they are the single `M00–M10 gates` row;
  * `Applicable remaining` subtracts the approved-N/A boxes, and an approved N/A is the marker written directly
    after the bolded header (`**P00-055 [OWNER]** N/A: ...`). The string "N/A" elsewhere in the prose is not one:
    `P00-092` mentions it mid-sentence and is still an applicable task;
  * the Total row must equal the column-wise sum of the phase rows *and* the gates row.

Exit 0 = consistent. Exit 1 = names every row that disagrees.
"""

from __future__ import annotations

import argparse
import re
import sys
from collections import Counter
from pathlib import Path

DOC = "MetoChat_E2EE_Remediation_Roadmap.md"
# `\*\*([PM]\d\d)[\s-]`, not "digits then a space": boxes carry letter suffixes (`P00-022a`, `P03-021a`), and a
# pattern that requires the id to end in digits drops them silently — 74 lines, i.e. 9% of the census, on this file.
TASK = re.compile(r"^\s*- \[( |x)\] \*\*([PM]\d\d)[\s-]")
APPROVED_NA = re.compile(r"^\s*- \[ \] \*\*[PM]\d\d-\d+ \[[A-Z]+\]\*\* N/A:")
LABELS = re.compile(r"^(?:P\d\d|M00–M10 gates|Total)$")
CELL = re.compile(r"^\*{0,2}(\d+)\*{0,2}$")


def parse_table(lines: list[str]) -> dict[str, tuple[int, int, int]]:
    """The §1.3 rows, read by splitting on pipes.

    A single regex over the whole row reads as tidier and fails twice here: it has to allow the `|` separators
    between cells and the optional bold markers around each number. Splitting is boring and cannot quietly skip a
    row it does not like — which is the failure mode that matters, because a row nobody read looks like a row that
    agreed.
    """
    try:
        start = lines.index("<!-- PROGRESS_SNAPSHOT_START -->")
    except ValueError:
        raise SystemExit(f"FAIL: no PROGRESS_SNAPSHOT_START marker in {DOC}")
    end = next((i for i in range(start, len(lines)) if "PROGRESS_SNAPSHOT_END" in lines[i]), start + 24)
    rows: dict[str, tuple[int, int, int]] = {}
    for line in lines[start:end]:
        stripped = line.strip()
        if not stripped.startswith("|"):
            continue
        # strip the bold markers too: `| **Total** |` is the same row as `| P00 |` with decoration on it.
        cells = [cell.strip().strip("*").strip() for cell in stripped.strip("|").split("|")]
        if len(cells) != 4 or not LABELS.match(cells[0]):
            continue
        numbers = [CELL.match(cell) for cell in cells[1:]]
        if any(number is None for number in numbers):
            continue
        label = cells[0]
        if label in rows:
            raise SystemExit(f"FAIL: §1.3 has two rows for {label!r}, so the census is ambiguous")
        rows[label] = tuple(int(number.group(1)) for number in numbers)  # type: ignore[arg-type]
    if "Total" not in rows:
        raise SystemExit(f"FAIL: {DOC} §1.3 has no readable Total row, so there is nothing to reconcile against")
    if len(rows) < 13:
        raise SystemExit(
            f"FAIL: §1.3 exposed only {len(rows)} rows; every phase plus the gates row plus Total is 14, so this "
            "counter is reading an unexpected table shape and its agreement would mean nothing"
        )
    return rows


def recount(lines: list[str], table_span: tuple[int, int]) -> tuple[Counter, Counter, Counter]:
    """Phase -> (total, completed, approved-N/A), counted outside the table block."""
    total, completed, na = Counter(), Counter(), Counter()
    lo, hi = table_span
    for index, line in enumerate(lines):
        if lo <= index < hi:
            continue
        match = TASK.match(line)
        if not match:
            continue
        phase = "M00–M10 gates" if match.group(2).startswith("M") else match.group(2)
        total[phase] += 1
        if match.group(1) == "x":
            completed[phase] += 1
        elif APPROVED_NA.match(line):
            na[phase] += 1
    return total, completed, na


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--root", type=Path, default=Path(__file__).resolve().parents[1])
    parser.add_argument("--quiet", action="store_true")
    args = parser.parse_args()
    text = (args.root / DOC).read_text(encoding="utf-8")
    lines = text.splitlines()
    start = lines.index("<!-- PROGRESS_SNAPSHOT_START -->")
    end = next((i for i in range(start, len(lines)) if "PROGRESS_SNAPSHOT_END" in lines[i]), start + 24)
    rows = parse_table(lines)
    total, completed, na = recount(lines, (start, end))

    problems: list[str] = []
    for phase in sorted(k for k in rows if k != "Total"):
        mine = (total[phase], completed[phase], total[phase] - completed[phase] - na[phase])
        if mine != rows[phase]:
            problems.append(f"{phase}: recounted {mine}, table says {rows[phase]}")
        elif not args.quiet:
            print(f"  {phase:16s} {mine[0]:>4d} | {mine[1]:>3d} | {mine[2]:>3d}  ✓")
    missing = sorted(set(total) - set(rows))
    if missing:
        problems.append(f"task lines exist for {missing} but §1.3 has no row for them")

    phases = [k for k in rows if k != "Total"]
    summed = tuple(sum(rows[k][i] for k in phases) for i in range(3))
    if summed != rows["Total"]:
        problems.append(f"Total row is {rows['Total']}, the phase rows sum to {summed}")
    elif not args.quiet:
        print(f"  {'Total':16s} {summed[0]:>4d} | {summed[1]:>3d} | {summed[2]:>3d}  ✓")

    if problems:
        for problem in problems:
            print(f"FAIL: {problem}", file=sys.stderr)
        print(
            "FAIL: §1.3 must be regenerated from the task lines, not edited by hand — the three numbers move "
            "together whenever a box closes, and one of them is always the one that was forgotten",
            file=sys.stderr,
        )
        return 1
    print(
        f"PASS: {sum(total.values())} task lines, §1.3 reproduced exactly "
        f"({rows['Total'][0]} total / {rows['Total'][1]} completed / {rows['Total'][2]} applicable remaining)"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
