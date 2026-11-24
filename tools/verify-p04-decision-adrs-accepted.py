#!/usr/bin/env python3
"""The four decision-shaped P04 boxes were decided - keep the trail straight.

ADR 0084, 0085 and 0086 were decided on 2026-11-17; ADR 0083 (option A) on
2026-11-24. Each is Accepted with the option named in its Status line and the cost
recorded in its body. P04-029 and P04-033 close on their decisions. P04-024 and
P04-004 close on a decision **plus code**, and that code is un-compiled here, so
their boxes stay open until someone builds it.

This gate replaced a "must still be Proposed" check. That check was correct while the
choices were the owner's, and it would now be actively wrong: it would fail a decided ADR.
A gate that forbids the outcome you asked for is not a safety net, it is an obstacle. What
replaces it is the thing that was actually load-bearing all along - each ADR must keep
saying *which* option was taken and *what it cost*, and the boxes must agree with the ADRs.

Figures pinned here:
  ACCEPTED_ADRS        4  - 0083, 0084, 0085, 0086 all decided
  DECIDED_OPTION       4  - each names its option in the Status line
  BOXES_CLOSED         2  - 029 and 033 close on the decision alone
  BOXES_OPEN           2  - 024 and 004 wait on un-compiled code
"""

from __future__ import annotations

import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent

ACCEPTED_ADRS = 4
DECIDED_OPTION = 4
BOXES_CLOSED = 2
BOXES_OPEN = 2

# box -> (adr, must the box still be open?)
OWNERS = {
    "P04-004": ("docs/adr/0083-membership-policy-authentication-carrier.md", True),
    "P04-024": ("docs/adr/0084-editing-a-durable-outbox-message.md", True),
    "P04-033": ("docs/adr/0085-one-sentence-two-reasons-for-unopened-history.md", False),
    "P04-029": ("docs/adr/0086-what-the-server-enforces-as-commit-identity.md", False),
}

ROADMAP = ROOT / "MetoChat_E2EE_Remediation_Roadmap.md"
STRINGS = ROOT / "feature/chat/impl/src/commonMain/composeResources/values/strings.xml"

failures: list[str] = []


def read(path: pathlib.Path) -> str:
    if not path.is_file():
        failures.append(f"missing file: {path.relative_to(ROOT)}")
        return ""
    return path.read_text(encoding="utf-8", errors="ignore")


roadmap = read(ROADMAP)

accepted = 0
decided = 0
closed = 0
opened = 0

for box, (rel, must_be_open) in sorted(OWNERS.items()):
    adr = read(ROOT / rel)
    if not adr:
        continue

    status = re.search(r"^(?:- )?\*\*Status:\*\*\s*(.+)$", adr, re.M)
    if status is None:
        failures.append(f"{rel} has no Status line")
        continue
    line = status.group(1)

    if "**Accepted**" in line:
        accepted += 1
    elif "**Proposed**" in line:
        failures.append(
            f"{rel} is back to **Proposed**; it was decided. "
            "Re-opening a decision needs a new ADR, not a status edit."
        )
    else:
        failures.append(f"{rel} status is neither Proposed nor Accepted: {line!r}")

    # The option must be named in the status line, not only somewhere in the body.
    if re.search(r"option\s*[AB]\b", line, re.I):
        decided += 1
    else:
        failures.append(f"{rel} no longer names which option was taken in its Status line")

    # A decision must keep its cost, or it reads as a free choice.
    if "cost" not in adr.lower():
        failures.append(f"{rel} no longer records what the decision costs")

    # The box must agree with the ADR's own shape.
    is_open = re.search(rf"^- \[ \] \*\*{box} \[IMPL\]\*\*", roadmap, re.M) is not None
    is_closed = re.search(rf"^- \[x\] \*\*{box} \[IMPL\]\*\*", roadmap, re.M) is not None
    if must_be_open:
        if is_closed:
            failures.append(
                f"{box} is ticked but its implementation is un-compiled; the box waits on a "
                "build, not on the decision, and this environment cannot provide one"
            )
        elif is_open:
            opened += 1
        else:
            failures.append(f"{box} is neither open nor closed in the roadmap")
    else:
        if is_open:
            failures.append(
                f"{box} is decided (ADR says Accepted) but still `[ ]`; the decision is the "
                "closing condition for this box"
            )
        elif is_closed:
            closed += 1
        else:
            failures.append(f"{box} is neither open nor closed in the roadmap")

    if rel not in roadmap:
        failures.append(f"the roadmap does not cite {rel}; a reader cannot find the decision")

if accepted != ACCEPTED_ADRS:
    failures.append(f"Accepted ADRs: measured {accepted}, pins {ACCEPTED_ADRS}")
if decided != DECIDED_OPTION:
    failures.append(f"ADRs naming their option: measured {decided}, pins {DECIDED_OPTION}")
if closed != BOXES_CLOSED:
    failures.append(f"boxes closed by decision: measured {closed}, pins {BOXES_CLOSED}")
if opened != BOXES_OPEN:
    failures.append(f"boxes waiting on code: measured {opened}, pins {BOXES_OPEN}")


# --- the amended demand must keep its own caveat ----------------------------

# ADR 0086 required the amendment to say WHY epoch was dropped, or a later reader
# restores the constraint and re-opens P04-014. The roadmap line carries that note.
if "group/commit/sequence" not in roadmap:
    failures.append("the roadmap demand no longer reads `group/commit/sequence` (ADR 0086 option A)")
elif "epoch is deliberately not an enforced identity" not in roadmap:
    failures.append(
        "the amended P04-029 demand lost its caveat: without it, someone restores the epoch "
        "constraint and re-opens P04-014's deadlock"
    )


# --- ADR 0085's recorded cost must stay in those words ---------------------

adr85 = read(ROOT / OWNERS["P04-033"][0])
if adr85:
    # The recorded impression appears twice on purpose: once in the options section where the
    # cost is weighed, and once in the decision where it is accepted. A single occurrence means
    # one of the two was lost, and either loss makes option B look like a free choice.
    impression = len(re.findall(r"flatters us", adr85))
    if impression != 2:
        failures.append(
            f"ADR 0085 states the impression option B accepts {impression} times, expected 2 "
            "(once where the cost is weighed, once where the decision is taken). B is only "
            "honest while both are there."
        )

# --- and the string it decided to keep -------------------------------------

strings = read(STRINGS)
if strings:
    if len(re.findall(r'name="chat_error_history_before_device"', strings)) != 1:
        failures.append(
            "the shared recovery string is gone or duplicated - ADR 0085 option B keeps ONE "
            "string for both causes; if it was split, the decision was reversed"
        )


if failures:
    print("FAIL: decision-shaped P04 boxes")
    for f in failures:
        print(f"  - {f}")
    sys.exit(1)

print(
    f"PASS: {ACCEPTED_ADRS} ADRs accepted with the option named and its cost recorded; "
    f"{BOXES_CLOSED} boxes closed on their decisions (029, 033); "
    f"{BOXES_OPEN} stay open on un-compiled code (024, 004)"
)
