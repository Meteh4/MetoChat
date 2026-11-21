#!/usr/bin/env python3
"""The P04 section-progress table at the end of the roadmap must match the checkboxes.

The roadmap's progress section reports the number of open P04 boxes and splits them
by section and kind, so a reader can distinguish code from owner-run work. The heading
is checked against the measured checkbox total as well as the table cells.

A table like that rots the moment a box moves. This gate re-derives every cell from the
checkbox lines, so the table cannot say something the tree no longer means.

Figures pinned here:
  SECTIONS        4  - P04-A .. P04-D
  P04_TOTAL      67
  P04_CLOSED     15
  P04_OPEN       52
  OWNER_IN_D     20  - the section that needs people, not code
"""

from __future__ import annotations

import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
ROADMAP = ROOT / "MetoChat_E2EE_Remediation_Roadmap.md"

SECTIONS = 4
P04_TOTAL = 67
P04_CLOSED = 17
P04_OPEN = 50
OWNER_IN_D = 20

HEADING = "## P04 section progress"

failures: list[str] = []


def read(path: pathlib.Path) -> str:
    if not path.is_file():
        failures.append(f"missing file: {path.relative_to(ROOT)}")
        return ""
    return path.read_text(encoding="utf-8")


roadmap = read(ROADMAP)


# --- derive ----------------------------------------------------------------

section: str | None = None
rows: dict[str, dict[str, int]] = {}
for line in roadmap.splitlines():
    m = re.match(r"^### (P04-[A-D]) —", line)
    if m:
        section = m.group(1)
        rows.setdefault(section, {"closed": 0, "open_impl": 0, "open_owner": 0})
        continue
    m2 = re.match(r"^- \[( |x)\] \*\*P04-\d{3} \[(\w+)\]", line)
    if m2 and section:
        if m2.group(1) == "x":
            rows[section]["closed"] += 1
        elif m2.group(2) == "IMPL":
            rows[section]["open_impl"] += 1
        else:
            rows[section]["open_owner"] += 1

if len(rows) != SECTIONS:
    failures.append(f"P04 sections parsed: measured {len(rows)} ({sorted(rows)}), pins {SECTIONS}")

totals = {
    "closed": sum(r["closed"] for r in rows.values()),
    "open_impl": sum(r["open_impl"] for r in rows.values()),
    "open_owner": sum(r["open_owner"] for r in rows.values()),
}
if totals["closed"] + totals["open_impl"] + totals["open_owner"] != P04_TOTAL:
    failures.append(f"P04 total: measured {sum(totals.values())}, pins {P04_TOTAL}")
if totals["closed"] != P04_CLOSED:
    failures.append(f"P04 closed: measured {totals['closed']}, pins {P04_CLOSED}")
if totals["open_impl"] + totals["open_owner"] != P04_OPEN:
    failures.append(f"P04 open: measured {totals['open_impl'] + totals['open_owner']}, pins {P04_OPEN}")
if rows.get("P04-D", {}).get("open_owner") != OWNER_IN_D:
    failures.append(
        f"P04-D [OWNER] open: measured {rows.get('P04-D', {}).get('open_owner')}, pins {OWNER_IN_D}"
    )


# --- the table must say the same thing -------------------------------------

if HEADING not in roadmap:
    failures.append(f"the roadmap has no `{HEADING}` section, so the split is not readable anywhere")
else:
    tail = roadmap[roadmap.index(HEADING):]
    open_total = totals["open_impl"] + totals["open_owner"]
    heading_match = re.search(r"where the (\d+) open boxes sit", roadmap[roadmap.index(HEADING):].splitlines()[0])
    if heading_match is None:
        failures.append("the progress heading does not state the number of open boxes")
    elif int(heading_match.group(1)) != open_total:
        failures.append(
            f"progress heading says {heading_match.group(1)} open boxes, checkboxes measure {open_total}"
        )
    for section_id, counts in sorted(rows.items()):
        m = re.search(
            rf"\|\s*\*\*{re.escape(section_id)}\*\*[^|]*\|([^|]*)\|([^|]*)\|([^|]*)\|",
            tail,
        )
        if m is None:
            failures.append(f"the progress table has no row for {section_id}")
            continue
        cells = [int(re.sub(r"\D", "", c) or -1) for c in m.groups()]
        expected = [counts["closed"], counts["open_impl"], counts["open_owner"]]
        for name, got, want in zip(("closed", "open [IMPL]", "open [OWNER]"), cells, expected):
            if got != want:
                failures.append(
                    f"{section_id} {name}: the table says {got}, the checkboxes say {want}"
                )


if failures:
    print("FAIL: P04 section progress table")
    for f in failures:
        print(f"  - {f}")
    sys.exit(1)

print(
    f"PASS: P04 section progress matches the checkboxes "
    f"({P04_TOTAL} total, {P04_CLOSED} closed, {P04_OPEN} open; "
    + ", ".join(f"{s} {r['closed']}/{r['open_impl']}/{r['open_owner']}" for s, r in sorted(rows.items()))
    + ")"
)
