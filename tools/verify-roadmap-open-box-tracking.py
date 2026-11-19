#!/usr/bin/env python3
"""Gate for the roadmap's own legibility rule: every open P04 box says what it waits on.

The rule the user set is not decoration. "Completed work reads as closed, and every open box declares that it waits on
something and exactly what" is how progress is tracked from the roadmap alone, without reading 27,000 lines of diff.
A rule that nobody checks is a rule that decays - the shape it decays into is invisible, because a box that says
nothing looks exactly like a box whose note is on another page.

So this gate checks the table, not the prose:

  - every open `P04-NNN` box has exactly one row in the P04-N table, and no closed box has one
  - the tier in each row is one of the three that exist, and the three counts match the table itself (never memory)
  - each row's "waiting on" cell is a real sentence, not `nothing`, `-`, `TBD`, or an empty cell
  - each row's "waiting on" cell names at least one unblocking fact: another box id, a measured figure, a named
    file, or a named decision

The third and fourth clauses are where this gate earns its place. `nothing` is a legal answer only for a box that no
longer waits on anything - and then the box should be closed or the row should say what the work is. A row that says
`nothing` is a row whose author has not decided, and the reader cannot tell that apart from a row that is finished.
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent

ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"
SECTION = "### P04-N — What each open box is waiting for"

# The three tiers the P04-N table actually uses. Adding a fourth is a deliberate act, not a typo to absorb silently.
TIERS = ("2-D", "2-C", "3")

BOX_RE = re.compile(r"^- \[([ x])\] \*\*(P04-\d{3})(?: \[([A-Z]+)\])?\*\*", re.M)
# Four columns: Box | Tier | Waiting for | Blocked by. The earlier three-column regex swallowed the
# "Blocked by" cell into "Waiting for", which meant the gate checked the wrong cell and could never see a
# blocker - the column a reader actually uses to find out what to do next.
# Two row shapes are in use: a single box, and a range (`P04-040` … `P04-054`) for a run of boxes that all wait on
# the same thing. The range is not a shortcut to avoid writing rows - it is the honest shape when one paragraph is
# true of fourteen boxes - so the gate expands it rather than refusing it.
# The trailing cell is `[^|]*`, not `.*?`, so a row with an extra column does not match at all. That matters: a
# five-cell row would otherwise parse by letting the fourth cell swallow the fifth, and a malformed row that parses
# is worse than one that fails - it covers a box with text nobody wrote for it.
ROW_RE = re.compile(r"^\| `(P04-\d{3})`(?:\s*…\s*`(P04-\d{3})`)? \| \*\*(.+?)\*\* \| ([^|]*?) \| ([^|]*?) \|$", re.M)

# A cell that only looks like it says something. Compared case-insensitively after stripping markup.
EMPTY_CELLS = {
    "",
    "-",
    "—",
    "n/a",
    "na",
    "none",
    "nothing",
    "tbd",
    "todo",
    "?",
}

# What makes a cell a real unblocking statement: it names another box, a number, a file, or a decision.
EVIDENCE = (
    re.compile(r"P0[0-9]-\d{3}"),  # another box
    re.compile(r"\d"),  # a measured figure or line number
    re.compile(r"`[^`]+`"),  # a named file, identifier or command
    re.compile(r"\b(decision|decide|wording|owner|approval|review)\b", re.I),  # a human act
)


def read(root: Path, name: str) -> str:
    return (root / name).read_text(encoding="utf-8")


def open_boxes(roadmap: str) -> dict[str, str]:
    """Every P04 box id mapped to its checkbox state and its label, in document order."""
    boxes: dict[str, str] = {}
    for match in BOX_RE.finditer(roadmap):
        boxes[match.group(2)] = match.group(1)
    return boxes


def table_rows(roadmap: str) -> list[tuple[str, str, str, int]]:
    """(box id, tier, waiting-on cell, line number) for every row of the P04-N table."""
    start = roadmap.find(SECTION)
    if start < 0:
        return []
    rows: list[tuple[str, str, str, int]] = []
    for match in ROW_RE.finditer(roadmap[start:]):
        line = roadmap[: start + match.start()].count("\n") + 1
        # Attach the blocker to the waiting-on cell so both are inspected: a cell may read as complete while the
        # blocker column names the box that gates it, and the reader needs both facts in one place.
        cell = match.group(4).strip()
        blocked = match.group(5).strip()
        if blocked.lower() not in {"", "-", "—", "none", "nothing"}:
            cell = f"{cell} Blocked by {blocked}"
        first, last = match.group(1), match.group(2)
        for box in expand_range(first, last):
            rows.append((box, match.group(3), cell, line))
    return rows


def expand_range(first: str, last: str | None) -> list[str]:
    """`P04-040` … `P04-054` becomes every box in between, so a range row covers what it claims to."""
    if not last:
        return [first]
    lo, hi = int(first.split("-")[1]), int(last.split("-")[1])
    if hi < lo:
        lo, hi = hi, lo
    return [f"P04-{n:03d}" for n in range(lo, hi + 1)]


def findings(root: Path) -> list[str]:
    roadmap = read(root, ROADMAP)
    problems: list[str] = []

    if SECTION not in roadmap:
        return [f"F0: the roadmap has no `{SECTION}` section, so no open box declares what it waits on"]

    boxes = open_boxes(roadmap)
    if not boxes:
        return ["F0: no P04 boxes parsed; refusing to pass on an empty read"]

    open_ids = {box for box, state in boxes.items() if state == " "}
    rows = table_rows(roadmap)
    if not rows:
        return [f"F0: `{SECTION}` exists but holds no rows"]

    row_ids = [row[0] for row in rows]

    # F1 - coverage. An open box with no row is the exact failure the rule exists to prevent.
    missing = sorted(open_ids - set(row_ids))
    if missing:
        problems.append(
            f"F1: {len(missing)} open box(es) have no row in the P04-N table: {', '.join(missing)}. "
            "An open box that does not say what it waits on cannot be tracked from the roadmap."
        )

    # F2 - no closed box. A stale row is how a reader concludes work is still pending after it shipped.
    closed_with_row = sorted(set(row_ids) - open_ids)
    if closed_with_row:
        problems.append(
            f"F2: {len(closed_with_row)} row(s) describe boxes that are no longer open: "
            f"{', '.join(closed_with_row)}. Remove the row or reopen the box."
        )

    # F3 - one row per box. Two rows for one box means one of them is stale and the reader cannot know which.
    duplicates = sorted({box for box in row_ids if row_ids.count(box) > 1})
    if duplicates:
        problems.append(f"F3: duplicate rows for {', '.join(duplicates)}")

    # F4 - tiers are one of the three that exist.
    for box, tier, _cell, line in rows:
        if tier not in TIERS:
            problems.append(f"F4: line {line} row `{box}` has tier `{tier}`, not one of {', '.join(TIERS)}")

    # F5 and F6 - the cell says something, and says something checkable. `nothing` passes only when the box is
    # genuinely unblocked, which this gate cannot know; so it is refused and the author must say what the work is.
    for box, _tier, cell, line in rows:
        stripped = cell.strip()
        if stripped.lower() in EMPTY_CELLS:
            problems.append(
                f"F5: line {line} row `{box}` says `{stripped or '(empty)'}`. Every open box declares what it waits "
                "on; if the box waits on nothing, say what the remaining work is instead."
            )
            continue
        if not any(pattern.search(stripped) for pattern in EVIDENCE):
            problems.append(
                f"F6: line {line} row `{box}` names no box, figure, file or decision: nothing in it can be checked"
            )

    return problems


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=ROOT)
    parser.add_argument("--report", action="store_true", help="print the measured table")
    args = parser.parse_args()

    root = args.root.resolve()
    if args.report:
        roadmap = read(root, ROADMAP)
        boxes = open_boxes(roadmap)
        rows = table_rows(roadmap)
        print("roadmap open-box tracking")
        print(f"  P04 boxes                       : {len(boxes)}")
        print(f"  open                            : {sum(1 for s in boxes.values() if s == ' ')}")
        print(f"  rows in the table               : {len(rows)}")
        for tier in TIERS:
            print(f"  tier {tier:5s}                     : {sum(1 for r in rows if r[1] == tier)}")

    problems = findings(root)
    for problem in problems:
        print(problem)
    if problems:
        print("FAIL: the P04-N table does not track the open boxes")
        return 1
    roadmap = read(root, ROADMAP)
    rows = table_rows(roadmap)
    counts = ", ".join(f"{tier} {sum(1 for r in rows if r[1] == tier)}" for tier in TIERS)
    print(f"PASS: every open P04 box declares what it waits on ({len(rows)} rows; {counts})")
    return 0


if __name__ == "__main__":
    sys.exit(main())
