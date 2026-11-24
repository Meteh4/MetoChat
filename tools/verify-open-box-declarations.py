#!/usr/bin/env python3
"""Every open `[ ]` box in the P04 section must declare what it waits on.

The owner's standing rule for this roadmap: completed work reads as closed, and
every open box says that it is waiting and exactly what for. That rule is easy to
believe and easy to break — a box added without a note reads as unstarted rather
than as blocked, and the next person schedules it as verification work.

This gate enforces the rule mechanically. For every `- [ ] **P04-NNN` line it
requires **one** of:

  * a following `MEASURED` / `DECIDED` sub-bullet  — for boxes with a finding
  * a `**State:**` field on the box line itself    — older compact form
  * an `[OWNER]` label                             — a manual run by definition
                                                    waits on a device, and the
                                                    runbook is the declaration

An `[OWNER]` box is satisfied by its label because `[OWNER]` *is* the answer to
"what does this wait on": a person and a device. The runbook
(`docs/qa/p04-manual-device-runbook.md`) must exist and must mention the box, or
the label is an assertion with nothing behind it.

Exit code is non-zero when a new box lands without a declaration, or when an
`[OWNER]` box has no runbook entry.
"""

from __future__ import annotations

import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
ROADMAP = ROOT / "MetoChat_E2EE_Remediation_Roadmap.md"
RUNBOOK = ROOT / "docs/qa/p04-manual-device-runbook.md"

BOX = re.compile(r"^- \[ \] \*\*(P04-\d+) \[(IMPL|OWNER)\]\*\*")
DECLARATION = re.compile(r"\* \*\*(?:RE-)?(MEASURED|DECIDED)\b")

# Boxes that are open with a note on the same line rather than a sub-bullet.
INLINE_STATE = "**State:**"

failures: list[str] = []


def read(path: pathlib.Path) -> str:
    if not path.is_file():
        failures.append(f"missing file: {path.relative_to(ROOT)}")
        return ""
    return path.read_text(encoding="utf-8")


roadmap = read(ROADMAP)
runbook = read(RUNBOOK)

if not roadmap:
    print("FAIL: open-box declarations")
    for f in failures:
        print(f"  - {f}")
    sys.exit(1)

lines = roadmap.splitlines()
open_boxes: list[tuple[int, str, str]] = []
for index, line in enumerate(lines):
    match = BOX.match(line)
    if match:
        open_boxes.append((index, match.group(1), match.group(2)))

if not open_boxes:
    failures.append("no open P04 boxes found; the parser or the roadmap shape changed")

undeclared: list[str] = []
owner_boxes: list[str] = []
for index, box, kind in open_boxes:
    line = lines[index]
    if kind == "OWNER":
        owner_boxes.append(box)
        # The label is the declaration; the runbook is its evidence.
        if box not in runbook:
            failures.append(
                f"{box} is [OWNER] but has no runbook entry in "
                f"{RUNBOOK.relative_to(ROOT)} - the label asserts a manual run with "
                "nothing behind it"
            )
        continue

    following = lines[index + 1] if index + 1 < len(lines) else ""
    if INLINE_STATE in line or DECLARATION.search(following):
        continue
    undeclared.append(box)

for box in undeclared:
    failures.append(
        f"{box} is open with no declaration of what it waits on: add a "
        "`* **MEASURED …**` sub-bullet, a `**State:**` field, or an [OWNER] label"
    )

if failures:
    print("FAIL: every open box declares what it waits on")
    for f in failures:
        print(f"  - {f}")
    sys.exit(1)

print(
    "PASS: every open box declares what it waits on - "
    f"{len(open_boxes)} open P04 boxes, "
    f"{len(owner_boxes)} [OWNER] (each with a runbook entry), "
    f"{len(open_boxes) - len(owner_boxes)} [IMPL] with a MEASURED/DECIDED/State declaration"
)
