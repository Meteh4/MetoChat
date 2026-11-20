#!/usr/bin/env python3
"""A box with its own measured security page must appear in the roadmap timeline.

The roadmap's own rule is that progress is trackable from the roadmap alone. A page
under `docs/security/` is where a box gets measured; the timeline table is where a
reader looks to see that it happened. A box measured on a page and absent from the
timeline is work that exists and cannot be found from the document that claims to
track it - which is how six boxes from this session went unrecorded until a later
pass noticed.

Two things are pinned:

  PAGES_WITH_OWN_BOX  - pages whose first line names a P04 box (the box's own page)
  UNTIMELINED         - of those, how many have no timeline row

UNTIMELINED must stay 0. A box may legitimately be mentioned on several pages; only
its *own* page (the one whose heading names it) is what this gate holds to the
timeline, because that is the page written for it.

Pages that merely cite a box - e.g. `mls-membership-policy-carriers.md` citing
P04-001's ADR - are not counted, so a citation cannot satisfy the timeline.
"""

from __future__ import annotations

import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent

ROADMAP = ROOT / "MetoChat_E2EE_Remediation_Roadmap.md"
SECURITY = ROOT / "docs/security"

UNTIMELINED = 0

# The timeline is the table whose rows start `| YYYY-MM-DD |`. A row may name the box
# in its title cell or its evidence cell; both count as recorded.
TIMELINE_ROW = re.compile(r"^\|\s*\d{4}-\d\d-\d\d\s*\|", re.M)
BOX = re.compile(r"P04-\d{3}")

failures: list[str] = []


def read(path: pathlib.Path) -> str:
    if not path.is_file():
        failures.append(f"missing file: {path.relative_to(ROOT)}")
        return ""
    return path.read_text(encoding="utf-8")


roadmap = read(ROADMAP)

# Every box named anywhere in a timeline row.
timeline_boxes: set[str] = set()
for line in roadmap.splitlines():
    if TIMELINE_ROW.match(line):
        timeline_boxes.update(BOX.findall(line))

if not timeline_boxes:
    failures.append("no timeline rows parsed; refusing to pass on an empty read")

# Each page's own box: the first heading line that names one.
own_page: dict[str, str] = {}
if not SECURITY.is_dir():
    failures.append("docs/security is missing")
else:
    for page in sorted(SECURITY.glob("*.md")):
        head = page.read_text(encoding="utf-8", errors="ignore").split("\n", 1)[0]
        found = BOX.search(head)
        if found:
            own_page.setdefault(found.group(0), page.name)

missing = sorted(b for b in own_page if b not in timeline_boxes)

if len(missing) != UNTIMELINED:
    failures.append(
        f"{len(missing)} box(es) have their own security page but no timeline row: "
        + ", ".join(f"{b} ({own_page[b]})" for b in missing)
        + ". Add a row to the timeline, or the work exists and cannot be found from the roadmap."
    )

# A page whose own box closed is fine - the timeline records closure elsewhere. What
# this gate will not allow is silence about a page that exists.

if failures:
    print(f"FAIL: owner-page coverage of the roadmap timeline ({len(own_page)} pages)")
    for f in failures:
        print(f"  - {f}")
    sys.exit(1)

print(
    f"PASS: every box with its own security page is in the timeline "
    f"({len(own_page)} own-page boxes, {len(timeline_boxes)} timeline boxes)"
)
