#!/usr/bin/env python3
"""Three decision-shaped P04 boxes have a Proposed ADR and no decision.

P04-024, P04-029 and P04-033 each have an acceptance that already holds plus a choice
that is not mine to make. ADR 0084, 0085 and 0086 lay the choices out and each ends with
"Decision: Not made."

This gate keeps the three ADRs honest in the two ways they can rot:

  1. **Silent closure.** The roadmap box gets ticked while the ADR still says Proposed.
     A box is closed by a decision; if no decision was recorded, the tick is a claim.
  2. **Silent abandonment.** An ADR is edited to say "Accepted" with no decision text, or
     loses its "Not made" marker in a rewrite. Then the box can be closed later against an
     ADR that never actually decided anything.

It also pins the one external fact all three ADRs lean on: the single recovery string at
`strings.xml:658` still carrying both causes. If someone splits that string, ADR 0085's
option A has been taken and the box may become closable - so the gate says so rather than
passing quietly.

Figures pinned here:
  PROPOSED_ADRS        3  - 0084, 0085, 0086
  DECISION_UNMADE      3  - each ends without a decision
  BOXES_OPEN           3  - none of the three boxes is ticked
  MERGED_SENTENCE      1  - the string carrying both "joined later" and "key evicted"
"""

from __future__ import annotations

import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent

PROPOSED_ADRS = 3
DECISION_UNMADE = 3
BOXES_OPEN = 3
MERGED_SENTENCE = 1

# box -> ADR that owns the decision
OWNERS = {
    "P04-024": "docs/adr/0084-editing-a-durable-outbox-message.md",
    "P04-029": "docs/adr/0086-what-the-server-enforces-as-commit-identity.md",
    "P04-033": "docs/adr/0085-one-sentence-two-reasons-for-unopened-history.md",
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

proposed = 0
unmade = 0
for box, rel in sorted(OWNERS.items()):
    adr_path = ROOT / rel
    adr = read(adr_path)
    if not adr:
        continue

    # --- the ADR is still proposed ---
    if re.search(r"^(?:- )?\*\*Status:\*\*\s*\*\*Proposed\*\*", adr, re.M):
        proposed += 1
    else:
        failures.append(
            f"{rel} is no longer **Proposed**. If the owner decided, the roadmap box "
            f"{box} must be closed in the same change - a decided ADR with an open box "
            "is the same drift in the other direction."
        )

    # --- and still says so at the bottom ---
    if re.search(r"^## Decision\s*\n+\*\*Not made\.\*\*", adr, re.M):
        unmade += 1
    else:
        failures.append(
            f"{rel} no longer ends with `## Decision` / `**Not made.**`. An ADR that "
            "stops saying a decision is pending can be used to close the box later "
            "without ever deciding."
        )

    # --- the box must still name this ADR ---
    if box in roadmap and rel not in roadmap:
        failures.append(f"the roadmap does not cite {rel} for {box}; a reader cannot find the decision")

    # --- and must still be open ---
    if re.search(rf"^- \[x\] \*\*{box} \[IMPL\]\*\*", roadmap, re.M):
        failures.append(
            f"{box} is ticked while its ADR is still **Proposed**. Closing a "
            "decision-shaped box without the decision records a choice nobody made."
        )

if proposed != PROPOSED_ADRS:
    failures.append(f"Proposed ADRs: measured {proposed}, pins {PROPOSED_ADRS}")
if unmade != DECISION_UNMADE:
    failures.append(f"ADRs ending 'Not made.': measured {unmade}, pins {DECISION_UNMADE}")


# --- the one string both causes share --------------------------------------

strings = read(STRINGS)
if strings:
    merged = len(re.findall(r'name="chat_error_history_before_device"', strings))
    if merged != MERGED_SENTENCE:
        failures.append(
            f"`chat_error_history_before_device` appears {merged} times, pins {MERGED_SENTENCE}. "
            "ADR 0085 option A splits it into two strings; if that happened, P04-033 may be "
            "closable - re-measure before trusting this gate."
        )
    m = re.search(r'name="chat_error_history_before_device">([^<]+)<', strings)
    if m is None:
        failures.append("the recovery string has no body")
    elif "before this device joined" not in m.group(1):
        failures.append(
            "the recovery string no longer says 'before this device joined' - ADR 0085 "
            "describes that exact wording and is now misquoting the tree"
        )


if failures:
    print("FAIL: decision-shaped P04 boxes")
    for f in failures:
        print(f"  - {f}")
    sys.exit(1)

print(
    f"PASS: {PROPOSED_ADRS} decision-shaped boxes carry a Proposed ADR "
    "(0084 P04-024, 0085 P04-033, 0086 P04-029), all 3 say 'Not made.', all 3 boxes stay "
    f"open, and the {MERGED_SENTENCE} shared recovery string is unchanged"
)
