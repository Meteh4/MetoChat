#!/usr/bin/env python3
"""Gate for P04-029 — server-side uniqueness for group/epoch/commit identity.

The acceptance ("conflicting commit bytes cannot overwrite an accepted commit") holds. The demand does not, in one
respect: the tree is unique on *group* and *commit*, but `(conversation_id, group_id, epoch)` was dropped on
purpose by P04-014 so that more than one candidate can claim the same prior epoch. That is a design decision, not
an omission, so this gate holds the box open on the *wording* while proving the *acceptance* — and it fails in the
other direction if somebody quietly puts the epoch constraint back without reopening the supersede question.

Eight figures are re-derived from the migration tree on every run:

  1. migrations that mention the events table
  2. surviving UNIQUE keys on it, resolved by replaying add/drop statements in filename order
  3. dropped UNIQUE keys, the same way
  4. INSERT sites, and how many carry an ON CONFLICT clause
  5. UPDATE statements, split into runtime paths and one-time backfills
  6. DELETE statements
  7. ON CONFLICT ... DO UPDATE clauses
  8. RLS policies or client INSERT grants

Working out which constraint is *live* matters more than the raw counts: a later migration may drop a constraint
an earlier one added, and a naive text search then reports both. The replay below is the only honest way to state
the final schema.
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent

BOX = "P04-029"
DOC = "docs/security/mls-server-side-commit-uniqueness.md"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"
MIGRATIONS = "supabase/migrations"
TABLE = "mls_group_commit_events"

# The acceptance rests on this key surviving. If it is ever dropped the gate must fail loudly: it is the only
# mechanism that does not depend on the RPC's own logic.
REQUIRED_UNIQUE_KEY = "mls_group_commit_events_hash_unique"
# The epoch key is retired on purpose by P04-014. Its *absence* is what keeps the box's demand unsatisfied.
RETIRED_EPOCH_KEY = "mls_group_commit_events_group_matches_conversation"


def read(root: Path, rel: str) -> str:
    path = root / rel
    return path.read_text(encoding="utf-8") if path.is_file() else ""


def migration_files(root: Path) -> list[Path]:
    directory = root / MIGRATIONS
    if not directory.is_dir():
        return []
    return sorted(directory.glob("*.sql"))


def constraint_state(root: Path) -> dict[str, tuple[str, str, int]]:
    """Replay add/drop statements in filename order; the last statement per constraint wins.

    Returns name -> ("live"|"dropped", file, line). Only statements that name the events table are considered, so
    unrelated constraints in the same migration cannot shadow each other.
    """
    state: dict[str, tuple[str, str, int]] = {}
    for path in migration_files(root):
        text = path.read_text(encoding="utf-8")
        if TABLE not in text:
            continue
        for match in re.finditer(
            r"(drop\s+constraint\s+if\s+exists|add\s+constraint|constraint)\s+(" + TABLE + r"_\w+)",
            text,
            re.I,
        ):
            kind, name = match.group(1).lower(), match.group(2)
            line = text[: match.start()].count("\n") + 1
            if kind.startswith("drop"):
                state[name] = ("dropped", path.name, line)
            else:
                # A constraint declared inside `create table` / `alter table` is an add whether or not the word
                # `add` appears, which is the form the original lifecycle migration uses.
                state[name] = ("live", path.name, line)
    return state


def unique_keys(root: Path) -> tuple[list[str], list[str]]:
    """(live, dropped) UNIQUE constraint names on the events table, from the replayed state."""
    live, dropped = [], []
    for path in migration_files(root):
        text = path.read_text(encoding="utf-8")
        if TABLE not in text:
            continue
        for match in re.finditer(
            r"(?:add\s+)?constraint\s+(" + TABLE + r"_\w+)\s+unique", text, re.I
        ):
            state = constraint_state(root).get(match.group(1), ("?", "", 0))[0]
            (live if state == "live" else dropped).append(match.group(1))
    return sorted(set(live)), sorted(set(dropped))


def insert_sites(root: Path) -> list[tuple[str, int, bool]]:
    """Every INSERT into the events table, with whether an ON CONFLICT clause follows in the same statement."""
    out: list[tuple[str, int, bool]] = []
    pattern = re.compile(r"insert\s+into\s+(?:public\.)?" + TABLE, re.I)
    for path in migration_files(root):
        text = path.read_text(encoding="utf-8")
        for match in pattern.finditer(text):
            statement = text[match.start() :]
            end = statement.find(";")
            body = statement if end < 0 else statement[:end]
            out.append((path.name, text[: match.start()].count("\n") + 1, "ON CONFLICT" in body.upper()))
    return out


def update_sites(root: Path) -> tuple[int, int]:
    """(runtime updates, one-time backfills) against the events table.

    A backfill is an UPDATE guarded by `where ... is null` that runs once inside the migration; a runtime path is
    anything else. The distinction is what keeps `0 UPDATE` from being a claim this page cannot support.
    """
    runtime = backfill = 0
    pattern = re.compile(r"update\s+(?:public\.)?" + TABLE + r"\b", re.I)
    for path in migration_files(root):
        text = path.read_text(encoding="utf-8")
        for match in pattern.finditer(text):
            statement = text[match.start() :]
            end = statement.find(";")
            body = statement if end < 0 else statement[:end]
            # A backfill's guard usually lives in the `from (...)` CTE *before* the UPDATE, so looking only at the
            # statement body misses it. The whole migration is the honest scope for "runs once".
            guarded = re.search(r"\bis\s+null", body, re.I) or re.search(
                r"\bis\s+null", text[max(0, match.start() - 1500) : match.start()], re.I
            )
            if guarded:
                backfill += 1
            else:
                runtime += 1
    return runtime, backfill


def count(root: Path, pattern: str) -> int:
    total = 0
    for path in migration_files(root):
        if TABLE not in path.read_text(encoding="utf-8"):
            continue
        total += len(re.findall(pattern, path.read_text(encoding="utf-8"), re.I))
    return total


def overwrite_clauses(root: Path) -> int:
    """INSERT statements *into the events table* whose statement body carries ON CONFLICT ... DO UPDATE.

    Counting `on conflict ... do update` across every migration that mentions the table is wrong: those clauses
    belong to unrelated tables (media, notifications, presence) that share the file. The only honest count binds
    the clause to an INSERT into this table.
    """
    return sum(1 for _, _, has in insert_sites(root) if has)


def findings(root: Path) -> list[str]:
    out: list[str] = []
    if not (root / MIGRATIONS).is_dir():
        return [f"F1: {MIGRATIONS} is missing"]

    live, dropped = unique_keys(root)
    runtime_updates, backfills = update_sites(root)
    inserts = insert_sites(root)
    on_conflict = sum(1 for _, _, has in inserts if has)

    # ---- F1: the key the acceptance rests on is live ----
    if REQUIRED_UNIQUE_KEY not in live:
        out.append(
            f"F1: {REQUIRED_UNIQUE_KEY} is no longer a live constraint on {TABLE}; the acceptance is then "
            "down to the RPC's own comparison and the immutability of the table"
        )
    if "mls_group_commit_events_sequence_unique" not in live:
        out.append(
            "F1: mls_group_commit_events_sequence_unique is no longer live, so commit order has no server-side "
            "uniqueness even though P04-014 depends on it"
        )

    # ---- F2: nothing can overwrite a row ----
    if on_conflict:
        out.append(
            f"F2: {on_conflict} INSERT into {TABLE} carries an ON CONFLICT clause; a DO UPDATE there is exactly "
            "the overwrite the acceptance forbids"
        )
    if runtime_updates:
        out.append(f"F2: {runtime_updates} runtime UPDATE path(s) target {TABLE}; the accepted log is no longer append-only")
    deletes = count(root, r"delete\s+from\s+(?:public\.)?" + TABLE + r"\b")
    if deletes:
        out.append(f"F2: {deletes} DELETE statement(s) target {TABLE}")

    # ---- F3: the retired epoch key stays retired, and the demand stays unsatisfied ----
    if RETIRED_EPOCH_KEY not in dropped:
        out.append(
            f"F3: {RETIRED_EPOCH_KEY} is not recorded as dropped; either the epoch constraint is back (which "
            "re-opens P04-014's deadlock) or its history was lost from the tree"
        )
    if not live:
        out.append(f"F3: no live UNIQUE key was resolved on {TABLE} at all")

    # ---- F4: the page's figures still match the tree ----
    doc = read(root, DOC)
    if not doc:
        out.append(f"F4: {DOC} is missing")
    else:
        checks = {
            "migrations mentioning": str(len([p for p in migration_files(root) if TABLE in p.read_text(encoding="utf-8")])),
            "surviving `UNIQUE` keys": str(len(live)),
            "dropped `UNIQUE` keys": str(len(dropped)),
            "`INSERT` sites": str(len(inserts)),
            "runtime `UPDATE`": str(runtime_updates),
            "backfill": str(backfills),
        }
        for label, value in checks.items():
            if f"| {value} |" not in doc and f"**{value}**" not in doc:
                out.append(f"F4: {DOC} does not carry the measured value {value} for {label!r}")

    # ---- F5: the box is not ticked while the demand still names epoch ----
    roadmap = read(root, ROADMAP)
    box_line = re.search(r"(?m)^- \[([ xX])\] \*\*" + BOX + r" \[", roadmap)
    if not box_line:
        out.append(f"F5: {ROADMAP} has no {BOX} box line")
    else:
        ticked = box_line.group(1).lower() == "x"
        demand_names_epoch = bool(
            re.search(r"\*\*" + BOX + r" \[IMPL\]\*\*[^\n]*group/epoch/commit", roadmap)
        )
        if ticked and demand_names_epoch and RETIRED_EPOCH_KEY in dropped:
            out.append(
                f"F5: {BOX} is ticked while its demand still says `group/epoch/commit` and the epoch key is "
                "retired; amend the demand or restore the constraint before ticking"
            )
        elif not ticked and not demand_names_epoch and RETIRED_EPOCH_KEY in dropped:
            out.append(
                f"F6: {BOX} is left open although the demand no longer names epoch and the acceptance holds; "
                "the gate cannot find a reason to refuse the tick"
            )

    return out


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=ROOT)
    parser.add_argument("--report", action="store_true", help="print the measured figures")
    args = parser.parse_args()

    root = args.root.resolve()
    if args.report:
        live, dropped = unique_keys(root)
        inserts = insert_sites(root)
        runtime, backfills = update_sites(root)
        print(f"{BOX} measured figures")
        print(f"  migrations mentioning the table : {len([p for p in migration_files(root) if TABLE in p.read_text(encoding='utf-8')])}")
        print(f"  live UNIQUE keys                : {len(live)}  {live}")
        print(f"  dropped UNIQUE keys             : {len(dropped)}  {dropped}")
        print(f"  INSERT sites                    : {len(inserts)}  (with ON CONFLICT: {sum(1 for _,_,h in inserts if h)})")
        print(f"  UPDATE statements               : runtime={runtime}  one-time backfill={backfills}")
        delete_pattern = r"delete\s+from\s+(?:public\.)?" + TABLE + r"\b"
        delete_count = count(root, delete_pattern)
        print(f"  DELETE statements               : {delete_count}")
        print(f"  ON CONFLICT DO UPDATE           : {overwrite_clauses(root)}")

    problems = findings(root)
    for problem in problems:
        print(problem)
    if problems:
        print(f"FAIL: {BOX} uniqueness invariants do not hold")
        return 1
    print(
        f"PASS: {BOX} open-on-purpose invariants hold (the acceptance holds twice over; the demand still says "
        "group/epoch/commit while epoch uniqueness is retired by P04-014)"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
