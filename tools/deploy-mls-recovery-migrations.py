#!/usr/bin/env python3
"""Safely apply ONLY the three pending MLS recovery migrations to the linked dev project.

Requires an authenticated Supabase CLI on the operator's machine. No password, token, or
connection string is accepted as an argument or saved here. This is a guarded one-shot CLI
invocation, not a substitute for native MLS/device acceptance or independent rejoin.

Usage (from any directory): python3 tools/deploy-mls-recovery-migrations.py --check
                            python3 tools/deploy-mls-recovery-migrations.py --apply
"""

import argparse
import json
from pathlib import Path
import shutil
import subprocess
import sys

PROJECT_REF = "wflcfgmqwymgqnuuxwqc"
MIGRATIONS = (
    "20270115120000_mls_late_epoch_delivery.sql",
    "20270116120000_mls_offline_rotation_activation.sql",
    "20270117120000_mls_membership_liveness.sql",
)
ROOT = Path(__file__).resolve().parent.parent


class Refused(RuntimeError):
    """Fail closed: do not apply migrations if the target or plan differs."""


def verify_plan(plan: object, *, dry_run: bool) -> tuple[str, ...]:
    if not isinstance(plan, dict):
        raise Refused("Supabase CLI did not return a structured migration plan")
    target = plan.get("target")
    if not isinstance(target, dict) or target.get("kind") != "linked" or target.get("project_ref") != PROJECT_REF:
        raise Refused("CLI target is not the expected linked dev project")
    if plan.get("dryRun") is not dry_run:
        raise Refused("CLI result does not match the requested dry-run mode")
    if plan.get("seeds") != [] or plan.get("roles") != []:
        raise Refused("CLI planned seed files or custom roles, not just MLS migrations")
    migrations = plan.get("migrations")
    if not isinstance(migrations, list) or any(not isinstance(row, str) for row in migrations):
        raise Refused("CLI did not provide exact migration filenames")
    pending = tuple(migrations)
    if pending and pending not in tuple(MIGRATIONS[index:] for index in range(len(MIGRATIONS))):
        raise Refused(f"CLI planned unexpected/out-of-order migrations: {pending!r}")
    if plan.get("upToDate") is not (not pending):
        raise Refused("CLI plan disagrees about whether the schema is up to date")
    return pending


def cli_push(*, dry_run: bool) -> object:
    command = [
        "supabase", "db", "push", f"--remote={PROJECT_REF}", "--skip-vault",
        "--output-format", "json",
    ]
    command.append("--dry-run" if dry_run else "--yes")
    result = subprocess.run(command, cwd=ROOT, capture_output=True, text=True, check=False)
    if result.returncode:
        # The CLI can report database details; do not copy unredacted diagnostics into logs.
        raise Refused("Supabase CLI refused the operation. Check its LOCAL output and linkage; "
                      "do not repair migration history or paste credentials here.")
    try:
        return json.loads(result.stdout)
    except json.JSONDecodeError as error:
        raise Refused("Supabase CLI JSON output is unavailable; upgrade the CLI and retry") from error


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    action = parser.add_mutually_exclusive_group(required=True)
    action.add_argument("--check", action="store_true", help="check the remote migration plan without writes")
    action.add_argument("--apply", action="store_true", help="apply the exact checked migration suffix")
    args = parser.parse_args()
    if shutil.which("supabase") is None:
        raise Refused("Supabase CLI not found; no migrations were applied")
    for name in MIGRATIONS:
        if not (ROOT / "supabase" / "migrations" / name).is_file():
            raise Refused(f"Required versioned migration is missing: {name}")
    pending = verify_plan(cli_push(dry_run=True), dry_run=True)
    if not pending:
        print("Dev MLS migrations are already up to date; no changes made.")
        return 0
    print("Exact pending migration files:", *pending, sep="\n  ")
    if args.check:
        print("Read-only preflight passed. Use --apply on this same checkout to deploy via Supabase CLI.")
        return 0
    applied = verify_plan(cli_push(dry_run=False), dry_run=False)
    if applied != pending:
        raise Refused("CLI applied a different migration list; verify the remote migration ledger")
    remaining = verify_plan(cli_push(dry_run=True), dry_run=True)
    if remaining:
        raise Refused("CLI reported remaining recovery migrations after applying: " + ", ".join(remaining))
    print("All three MLS recovery migration versions are recorded on dev. This does NOT prove native join/decrypt.")
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except Refused as error:
        print(f"Refused: {error}", file=sys.stderr)
        sys.exit(1)
