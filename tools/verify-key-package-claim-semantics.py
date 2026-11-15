#!/usr/bin/env python3
"""Ratchet P03-017: a KeyPackage claim is irrevocable consumption, and nothing may ever soften that.

WHY THIS EXISTS (all of the numbers below were measured in AUDIT-321, not assumed). ADR 0078 §1 states the rule
flatly: **"A claim is irrevocable consumption. Claimed KeyPackages are never returned to stock."** Its reason is a
credential one, not a hygiene one: a lease that hands an unused KeyPackage back to the pool lets a second committer
add the same leaf under the same `init_key`, which silently forks an MLS tree.

The semantics turned out to be *already correct* in 132 migrations — which is precisely why this file exists rather
than a feature. Across the whole history, `claimed_at` is written in exactly four places and every one of them sets
`now()`: `20261114143539` (the claim RPC), `20261114143610` and `20261114144144` (the per-package claim inside
`accept_mls_group_commit`), and `20270118130000` (the lifetime-filtered redefinition of the claim RPC). No path
restores one. "Correct today" is not a property the repository protects, and a future migration that adds a
`release`/`restore` "fix" for a stuck add would look reasonable in review while breaking the protocol.

RULES
  R1  Every write to `mls_key_packages.claimed_at` assigns `now()`. No `= null`, no literal, no expression that
      could read as an un-claim.
  R2  Every statement that claims carries a `claimed_at is null` guard in the same statement, so a consumed row can
      never be re-consumed (and a claim never silently overwrites another committer's).
  R3  Every claim site asserts its own effect: the enclosing function must raise `EE024` after the claim, either via
      `get diagnostics … / if updated <> 1` (the commit path) or `returning … / if claimed is null` (the claim RPC).
      Without it a 0-row claim is invisible, the event row is inserted anyway, and a peer is promised a Welcome for
      a package nobody burned — the exact "committer that never delivers a Welcome" failure this box names.
  R4  No `insert into public.mls_key_packages` may name `claimed_at` in its column list. Delete-and-reinsert-as-
      unclaimed is the one restore route an R1-only check would miss.
  R5  No lease-shaped or restore-shaped function may exist for this table. The ADR allows a lease only as
      observability, so the enforceable form of that is: nothing in the schema may be named as a release/restore.

NOT COVERED, deliberately (so the next reader is not misled): whether each claim site sits inside a
`security definer` function with a pinned `search_path`, and whether `EE024` is the *right* refusal for a client.
Those are reviewable facts about specific functions, not invariants that stay true under editing, and a ratchet that
checks the former would be indistinguishable from the schema lints that already exist.
"""

import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
MIGRATIONS = ROOT / "supabase" / "migrations"

TABLE = "mls_key_packages"
CLAIM_ASSIGN = re.compile(r"set\s+claimed_at\s*=\s*([^;\n]+)", re.IGNORECASE)
CLAIM_TARGET = re.compile(r"update\s+public\." + TABLE + r"\b", re.IGNORECASE)
GUARD = re.compile(r"claimed_at\s+is\s+null", re.IGNORECASE)
REFUSAL = re.compile(r"errcode\s*=\s*'EE024'", re.IGNORECASE)
INSERT_COLS = re.compile(r"insert\s+into\s+public\." + TABLE + r"\s*\(([^)]*)\)", re.IGNORECASE)
BAD_FUNCTION = re.compile(
    r"create\s+(?:or\s+replace\s+)?function\s+(?:public\.)?([a-z_0-9]+)", re.IGNORECASE
)
RESTORE_SHAPE = re.compile(r"^(?:release|restore|unclaim|reclaim|revert|return|free|reset)_mls_key_package", re.IGNORECASE)


def strip_comments(text: str) -> str:
    """Drop `--` line comments so a commented-out claim cannot satisfy or fake a rule."""
    return "\n".join(line.split("--", 1)[0] for line in text.split("\n"))


def function_bounds(text: str, offset: int) -> tuple[int, int]:
    """(start, end) of the `create … function` body containing `offset`, end excluded."""
    start = max(
        text.lower().rfind("create or replace function", 0, offset),
        text.lower().rfind("create function", 0, offset),
    )
    if start < 0:
        return 0, len(text)
    tail = text[offset:]
    terminators = [m.start() for m in re.finditer(r"\$\$;", tail)]
    return start, (offset + terminators[0]) if terminators else len(text)


def statement_span(text: str, offset: int) -> tuple[int, int]:
    """The UPDATE statement containing `offset`, bounded by the preceding `update public.<table>` and the `;`."""
    starts = [m.start() for m in CLAIM_TARGET.finditer(text) if m.start() <= offset]
    start = starts[-1] if starts else max(offset - 400, 0)
    end = text.find(";", offset)
    return start, len(text) if end < 0 else end


def evaluate(files: list[tuple[str, str]]) -> list[str]:
    """Findings for a {(name, sql)} set. An empty list is a pass; nothing here is baselined."""
    findings: list[str] = []
    claim_sites = 0
    for name, raw in files:
        text = strip_comments(raw)
        lower = text.lower()

        for match in BAD_FUNCTION.finditer(text):
            fn = match.group(1)
            if RESTORE_SHAPE.match(fn):
                findings.append(
                    f"{name}: function `{fn}` is lease/restore-shaped for {TABLE}; ADR 0078 §1 allows a lease to "
                    "be observability-only, so no schema routine may hand a claimed KeyPackage back"
                )

        for columns in INSERT_COLS.finditer(text):
            if "claimed_at" in columns.group(1).lower():
                findings.append(
                    f"{name}: an insert into {TABLE} names `claimed_at`; consumed state must be created by the "
                    "guarded claim UPDATE (R2/R3), never written, because delete-and-reinsert-as-unclaimed evades R1"
                )

        for assign in CLAIM_ASSIGN.finditer(text):
            claim_sites += 1
            value = assign.group(1).strip().rstrip(",").lower()
            if not value.startswith("now()"):
                findings.append(
                    f"{name}: `set claimed_at = {assign.group(1).strip()}` — R1 requires `now()`; any other value "
                    "can read as an un-claim, and an un-claim lets a second committer add the same leaf under the "
                    "same init_key (ADR 0078 §1)"
                )

            start, end = statement_span(text, assign.start())
            statement = text[start:end]
            if not GUARD.search(statement):
                findings.append(
                    f"{name}: the claim near character {assign.start()} has no `claimed_at is null` guard in its own "
                    "statement (R2), so it can re-consume a package another committer already took"
                )

            _, fend = function_bounds(text, assign.start())
            if not REFUSAL.search(text[assign.start() : fend]):
                findings.append(
                    f"{name}: the claim near character {assign.start()} is not followed by an `EE024` refusal in "
                    "its function (R3), so a zero-row claim would commit the event and promise a Welcome nobody "
                    "burned a package for"
                )

    if claim_sites == 0:
        findings.append(
            f"no write to {TABLE}.claimed_at found in {len(files)} migrations: the claim path is gone, and this "
            "ratchet is the only guard on its single-use semantics"
        )
    return findings


def load_repository_files(directory: Path = MIGRATIONS) -> list[tuple[str, str]]:
    return sorted((path.name, path.read_text(encoding="utf-8")) for path in directory.glob("*.sql"))


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--migrations", type=Path, default=MIGRATIONS, help="directory of *.sql migrations")
    args = parser.parse_args(argv)
    files = load_repository_files(args.migrations)
    findings = evaluate(files)
    sites = sum(len(CLAIM_ASSIGN.findall(strip_comments(t))) for _, t in files)
    print(f"KeyPackage claim semantics: {len(files)} migrations scanned, {sites} claim site(s)")
    for finding in findings:
        print(f"  {finding}")
    if findings:
        print(f"FAIL — {len(findings)} finding(s); a claim is irrevocable consumption, so these rules are not soft.")
        return 1
    print("PASS — every claim marks now(), guards on unclaimed, refuses EE024 when it matches nothing, and no "
          "restore or lease path exists.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
