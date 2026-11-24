#!/usr/bin/env python3
"""Gate for P04-033 — past-epoch retention applied to historical decryption.

The acceptance forbids one specific sentence: that evicting cache/secrets counts as permanent history loss while the
ciphertext and retained secrets still permit decryption. That is provable structurally, because the retention policy
governs *keys* and never rows:

  - the past-epoch policy is `MaxEpochs(5)` plus a wall-clock bound, with "keep all" and "unbounded" both refused
  - every `delete from public.messages` in the tree is a user-entitlement path (account deletion, DSAR, tombstone
    TTL), and **none** is reached by advancing an epoch
  - no user-facing string describes expired history as permanent loss

The gate's sharp edge is the third figure. A future retention job that pruned messages by epoch would make the
acceptance false while leaving every other number unchanged, so the classifier is the substance here, not the
count.
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent

BOX = "P04-033"
DOC = "docs/security/mls-past-epoch-retention-and-history.md"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"
MIGRATIONS = "supabase/migrations"
POLICY = "native/mls-core/src/operational_policy.rs"
STRINGS = "feature/chat/impl/src/commonMain/composeResources/values/strings.xml"

EXPECTED_MAX_PAST_EPOCHS = 5
EXPECTED_DELETE_SITES = 10
# Strings that would turn eviction into loss. The check is deliberately about *history*, not about any use of the
# word "permanent" anywhere in the app.
LOSS_PHRASES = (
    "permanently lost",
    "permanently deleted",
    "gone forever",
    "cannot be recovered",
    "never be recovered",
)


def read(root: Path, rel: str) -> str:
    path = root / rel
    return path.read_text(encoding="utf-8") if path.is_file() else ""


def max_past_epochs(policy: str) -> int | None:
    match = re.search(r"const\s+MAX_PAST_EPOCHS:\s*usize\s*=\s*(\d+)", policy)
    return int(match.group(1)) if match else None


def classify_deletions(root: Path) -> dict[str, list[tuple[str, int]]]:
    """Split every `delete from public.messages` by the entitlement that reaches it.

    An epoch-driven deletion is the failure mode this box exists to rule out, so it gets its own bucket and is
    allowed to be empty. Anything the classifier cannot attribute is reported rather than silently bucketed.
    """
    buckets: dict[str, list[tuple[str, int]]] = {
        "epoch_driven": [],
        "account_deletion": [],
        "dsar": [],
        "tombstone_ttl": [],
        "unattributed": [],
    }
    directory = root / MIGRATIONS
    if not directory.is_dir():
        return buckets
    for path in sorted(directory.glob("*.sql")):
        text = path.read_text(encoding="utf-8")
        for match in re.finditer(r"delete\s+from\s+public\.messages\b", text, re.I):
            line = text[: match.start()].count("\n") + 1
            # The clause reaches to the semicolon; the predicate says who asked for the deletion.
            statement = text[match.start() :]
            statement = statement[: statement.find(";")] if ";" in statement else statement
            window = text[max(0, match.start() - 900) : match.start()] + statement
            name = path.name
            if re.search(r"\bepoch\b", statement, re.I) or re.search(
                r"\bepoch\b", text[max(0, match.start() - 300) : match.start()], re.I
            ):
                buckets["epoch_driven"].append((name, line))
            elif "dsar" in name:
                buckets["dsar"].append((name, line))
            elif re.search(r"message_tombstones|tombstone_ttl", window, re.I):
                buckets["tombstone_ttl"].append((name, line))
            elif re.search(r"m\.sender_id\s*=\s*me|account", window, re.I):
                buckets["account_deletion"].append((name, line))
            else:
                buckets["unattributed"].append((name, line))
    return buckets


def history_strings(strings: str) -> list[str]:
    return re.findall(r'<string name="[^"]*history[^"]*">([^<]*)</string>', strings, re.I)


def loss_phrases(strings: str) -> list[str]:
    """Loss wording that lands on *history*, judged by the string's own name or body."""
    found: list[str] = []
    for name, body in re.findall(r'<string name="([^"]+)">([^<]*)</string>', strings):
        blob = f"{name} {body}".lower()
        if not re.search(r"history|message|decrypt|epoch|key", blob):
            continue
        for phrase in LOSS_PHRASES:
            if phrase in blob:
                found.append(f"{name}: {phrase}")
    return found


def findings(root: Path) -> list[str]:
    out: list[str] = []
    policy = read(root, POLICY)
    strings = read(root, STRINGS)
    if not policy:
        return [f"F1: {POLICY} is missing"]
    if not strings:
        return [f"F1: {STRINGS} is missing"]

    # ---- F1: the retention policy is bounded in both dimensions ----
    epochs = max_past_epochs(policy)
    if epochs != EXPECTED_MAX_PAST_EPOCHS:
        out.append(
            f"F1: MAX_PAST_EPOCHS reads {epochs}, not the recorded {EXPECTED_MAX_PAST_EPOCHS}; the box's "
            "figures and the policy must move together"
        )
    if "KeepAllForbidden" not in policy:
        out.append("F1: the KeepAll retention refusal is gone, so unbounded retention becomes configurable")
    if "MaxEpochsIsUnbounded" not in policy:
        out.append("F1: the unbounded-retention refusal is gone")
    if not re.search(r"new\(32,\s*1000\)", policy):
        out.append("F1: the wall-clock retention bound new(32, 1000) is gone; only the epoch bound would remain")

    # ---- F2: no deletion of messages is epoch-driven ----
    buckets = classify_deletions(root)
    if buckets["epoch_driven"]:
        sites = ", ".join(f"{n}:{l}" for n, l in buckets["epoch_driven"])
        out.append(
            f"F2: {len(buckets['epoch_driven'])} deletion site(s) of public.messages are reached by an epoch "
            f"transition ({sites}); eviction would then genuinely destroy history, which is the acceptance"
        )
    if buckets["unattributed"]:
        sites = ", ".join(f"{n}:{l}" for n, l in buckets["unattributed"])
        out.append(f"F2: {len(buckets['unattributed'])} deletion site(s) could not be attributed: {sites}")
    total = sum(len(v) for v in buckets.values())
    if total != EXPECTED_DELETE_SITES:
        out.append(
            f"F2: the tree now has {total} `delete from public.messages` site(s), not the recorded "
            f"{EXPECTED_DELETE_SITES}; re-measure the page"
        )

    # ---- F3: no user-facing string calls the result permanent loss ----
    bad = loss_phrases(strings)
    if bad:
        out.append(
            "F3: a user-facing string describes expired history as permanent loss: " + "; ".join(bad)
        )
    # ---- F3b: the history sentence still names recovery as a choice ----
    body = " ".join(history_strings(strings))
    if "separate recovery choice" not in body:
        out.append(
            "F3: the history sentence no longer names recovery as a separate choice; without it the string reads "
            "as a closed door rather than the device limit it is"
        )

    # ---- F4: the page's figures still match the tree ----
    doc = read(root, DOC)
    if not doc:
        out.append(f"F4: {DOC} is missing")
    else:
        figures = {
            "deletions": str(total),
            "epoch": str(len(buckets["epoch_driven"])),
            "account": str(len(buckets["account_deletion"])),
            "dsar": str(len(buckets["dsar"])),
            "tombstone": str(len(buckets["tombstone_ttl"])),
            "epochs": str(epochs),
            "loss": str(len(bad)),
        }
        for label, value in figures.items():
            if f"**{value}**" not in doc:
                out.append(f"F4: {DOC} does not carry the measured value {value} for {label!r}")

    # ---- F5: the box stays open while one string serves two different causes ----
    roadmap = read(root, ROADMAP)
    box_line = re.search(r"(?m)^- \[([ xX])\] \*\*" + BOX + r" \[", roadmap)
    if not box_line:
        out.append(f"F5: {ROADMAP} has no {BOX} box line")
    else:
        ticked = box_line.group(1).lower() == "x"
        join_only = re.search(r"sent before this device joined", body, re.I) is not None
        # ADR 0085 option B keeps ONE sentence for both causes on purpose, provided the cost is
        # written down. So the tick is allowed when the ADR records which impression it accepts -
        # not only when the string itself distinguishes the two.
        adr_85 = read(root, "docs/adr/0085-one-sentence-two-reasons-for-unopened-history.md")
        b_recorded = (
            re.search(r"option B", adr_85, re.I) is not None
            and re.search(r"flatters us", adr_85) is not None
        )
        split_recorded = re.search(r"outlived[- ]window|expired[- ]epoch copy", body, re.I) is not None
        if ticked and join_only and not (split_recorded or b_recorded):
            out.append(
                f"F5: {BOX} is ticked while the single history string explains only the join case, and neither "
                "the string nor ADR 0085 records what that costs; a device whose epoch copy expired reads a "
                "sentence written for a device that never joined"
            )
        elif not ticked and (split_recorded or not join_only):
            out.append(
                f"F6: {BOX} is left open although the two causes are either split or no longer conflated; the gate "
                "cannot find a reason to refuse the tick"
            )

    return out


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=ROOT)
    parser.add_argument("--report", action="store_true", help="print the measured figures")
    args = parser.parse_args()

    root = args.root.resolve()
    if args.report:
        buckets = classify_deletions(root)
        strings = read(root, STRINGS)
        print(f"{BOX} measured figures")
        print(f"  MAX_PAST_EPOCHS                 : {max_past_epochs(read(root, POLICY))}")
        print(f"  delete-from-messages sites      : {sum(len(v) for v in buckets.values())}")
        for key in ("epoch_driven", "account_deletion", "dsar", "tombstone_ttl", "unattributed"):
            print(f"    {key:16s}: {len(buckets[key])}")
        print(f"  history strings                 : {len(history_strings(strings))}")
        print(f"  permanent-loss phrases          : {len(loss_phrases(strings))}")

    problems = findings(root)
    for problem in problems:
        print(problem)
    if problems:
        print(f"FAIL: {BOX} retention/history invariants do not hold")
        return 1
    print(
        f"PASS: {BOX} open-on-purpose invariants hold (retention governs keys, 0 epoch-driven message deletions, "
        "no string calls it permanent loss)"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
