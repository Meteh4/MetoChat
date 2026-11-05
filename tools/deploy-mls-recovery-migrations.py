#!/usr/bin/env python3
"""Safely apply ONLY the three MLS recovery migrations to the linked dev project.

Requires Supabase CLI 3.0.0+ and local authentication on the operator's machine. No
password, token, or connection string is accepted as an argument or stored here. A CLI
failure reports the stage and a coarse cause without echoing potentially sensitive output.
This is not native MLS/device acceptance or independent rejoin.

Usage (from repository root): python3 tools/deploy-mls-recovery-migrations.py --check
                              python3 tools/deploy-mls-recovery-migrations.py --apply
"""

import argparse
import json
from pathlib import Path
import re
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


def ensure_supported_cli() -> None:
    """Older Go CLIs have no explicit remote/skip-vault/structured plan flags."""
    try:
        result = subprocess.run(["supabase", "--version"], cwd=ROOT, capture_output=True,
                                text=True, check=False, timeout=30)
    except (OSError, subprocess.TimeoutExpired) as error:
        raise Refused("Cannot run Supabase CLI version check; no migration was attempted") from error
    if result.returncode:
        raise Refused("Cannot determine Supabase CLI version; no migration was attempted")
    match = re.search(r"(?<!\d)(\d+)\.(\d+)\.(\d+)(?!\d)", result.stdout)
    if match is None:
        raise Refused("Unrecognized Supabase CLI version; this guard requires CLI 3.0.0+")
    major, minor, patch = (int(part) for part in match.groups())
    if (major, minor, patch) < (3, 0, 0):
        raise Refused(f"Supabase CLI {major}.{minor}.{patch} lacks the guarded JSON/remote/vault "
                      "flags; use CLI 3.0.0+ locally. No migration was attempted")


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


def failure_category(output: str) -> str:
    """Never echo untrusted CLI output: it can contain credentials or database URLs."""
    text = output.lower()
    if any(word in text for word in ("unknown flag", "unknown option", "unrecognized option")):
        return "unsupported CLI flag; this guard requires Supabase CLI 3.0.0+"
    if any(word in text for word in ("remote migration versions", "migration history", "missing migration")):
        return "remote/local migration history mismatch; do NOT repair or override automatically"
    if any(word in text for word in ("connect", "dial tcp", "timeout", "network", "dns")):
        return "database connection failed; check locally"
    if any(word in text for word in ("access token", "not authorized", "unauthorized", "permission denied",
                                     "login required", "not logged in")):
        return "CLI authentication or database permission failed; check locally, do not share credentials"
    return "unknown CLI error; inspect its LOCAL stderr without sharing secrets"


def cli_push(*, dry_run: bool, stage: str = "preflight") -> object:
    command = [
        "supabase", "db", "push", f"--remote={PROJECT_REF}", "--skip-vault",
        "--output-format", "json",
    ]
    command.append("--dry-run" if dry_run else "--yes")
    try:
        result = subprocess.run(command, cwd=ROOT, capture_output=True, text=True, check=False,
                                timeout=300 if dry_run else 900)
    except subprocess.TimeoutExpired as error:
        raise Refused(f"{stage}: CLI timed out. " + (
            "No writes by this preflight." if stage == "preflight" else
            "The apply may have succeeded; read the remote migration history before any retry."
        )) from error
    if result.returncode:
        risk = ("No writes by this preflight." if stage == "preflight" else
                "The apply may have succeeded; read the remote migration history before any retry.")
        category = failure_category(result.stderr + "\n" + result.stdout)
        raise Refused(f"{stage}: CLI exit {result.returncode}: {category}. {risk}")
    try:
        return json.loads(result.stdout)
    except json.JSONDecodeError as error:
        risk = ("No writes by this preflight." if stage == "preflight" else
                "The apply may have succeeded; read the remote migration history before any retry.")
        raise Refused(f"{stage}: Supabase CLI did not return a JSON result. {risk}") from error


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    action = parser.add_mutually_exclusive_group(required=True)
    action.add_argument("--check", action="store_true", help="check the remote migration plan without writes")
    action.add_argument("--apply", action="store_true", help="apply the exact checked migration suffix")
    args = parser.parse_args()
    if shutil.which("supabase") is None:
        raise Refused("Supabase CLI not found; no migrations were applied")
    ensure_supported_cli()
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
    applied = verify_plan(cli_push(dry_run=False, stage="apply"), dry_run=False)
    if applied != pending:
        raise Refused("CLI applied a different migration list; read the remote history before retrying")
    remaining = verify_plan(cli_push(dry_run=True, stage="post-apply check"), dry_run=True)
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
