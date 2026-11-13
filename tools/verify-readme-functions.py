#!/usr/bin/env python3
"""Every public function the Storage README names must actually be defined somewhere in the migration set.

Why this exists: the P06-042 rewrite named two functions that do not exist (`reserve_attachment_upload`,
`retry_failed_attachment_deletions`). A README that hands an operator a function name is a promise; a
promise that cannot be kept is worse than no documentation, because it fails at the moment somebody is
already dealing with an incident. This gate is static and cheap, and it is deliberately narrow: it checks
existence, not behaviour.

Two sources are scanned:
  * `public.<name>(` anywhere in the README -- an explicit schema-qualified call.
  * every `snake_case(` token inside a Markdown table cell, which is how the lifecycle and operator tables
    spell the functions that own each state and each repair.

A name is satisfied by `create or replace function public.<name>(` (or `create function`) in any migration.
"""
from __future__ import annotations

import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
README = ROOT / "supabase" / "README.md"
MIGRATIONS = sorted((ROOT / "supabase" / "migrations").glob("*.sql"))

# Tokens that look like function calls in prose but are not database functions.
NOT_FUNCTIONS = {
    "vault.create_secret", "create_secret", "current_role", "auth.uid", "now", "coalesce", "count",
    "jsonb_build_object", "pg_net", "supabase", "case", "select", "delete", "update", "insert",
    "split_part", "exists", "is", "distinct", "raise", "returns", "return", "begin", "end",
    # `auth.reauthenticate()` is a GoTrue client call, not a public-schema function; `max(...)` is an
    # aggregate used in prose. Neither belongs in this schema.
    "reauthenticate", "max",
}


def defined_functions() -> set[str]:
    defined: set[str] = set()
    pattern = re.compile(r"create\s+(?:or\s+replace\s+)?function\s+public\.([a-z0-9_]+)\s*\(", re.I)
    for path in MIGRATIONS:
        defined.update(m.lower() for m in pattern.findall(path.read_text(encoding="utf-8")))
    return defined


def documented_functions(text: str) -> set[str]:
    names: set[str] = set()
    for m in re.findall(r"public\.([a-z0-9_]+)\s*\(", text):
        names.add(m.lower())
    for line in text.splitlines():
        if not line.strip().startswith("|"):
            continue
        for cell in line.split("|"):
            for m in re.findall(r"`([a-z0-9_]+)\s*\(", cell):
                names.add(m.lower())
    return {n for n in names if n not in NOT_FUNCTIONS}


def main() -> int:
    if not README.exists():
        print("README not found", file=sys.stderr)
        return 2
    text = README.read_text(encoding="utf-8")
    defined = defined_functions()
    documented = documented_functions(text)
    missing = sorted(n for n in documented if n not in defined)

    # A few names are asserted by hand because the prose calls them without a table cell or a `public.`
    # prefix; they were verified live on 2026-11-11 and must not quietly disappear from the migrations.
    asserted = {"reserve_upload_path", "recover_stuck_attachment_deletions",
                "requeue_quarantined_attachment_deletion", "upload_reservation_ttl"}
    missing_asserted = sorted(n for n in asserted if n not in defined and n not in documented)

    if missing or missing_asserted:
        if missing:
            print(f"README names {len(missing)} function(s) with no definition: {', '.join(missing)}", file=sys.stderr)
        if missing_asserted:
            print(f"asserted function(s) gone from both migrations and README: {', '.join(missing_asserted)}", file=sys.stderr)
        return 1
    print(f"README function cross-check: OK — {len(documented)} documented name(s) all defined in {len(MIGRATIONS)} migration(s). "
          "Static check only; it does not prove the live database matches the migrations.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
