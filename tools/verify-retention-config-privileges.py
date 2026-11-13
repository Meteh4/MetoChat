#!/usr/bin/env python3
"""Static ratchet: the retention settings table must stay read-only for signed-in clients.

`public.retention_config` holds `retention_attachment_worker_enabled`,
`retention_attachment_marking_enabled` and the two P00 safety flags — the switches that decide
whether physical deletion of stored objects may happen. P06-032 verified live that the RLS policy
`"No direct writes to retention config"` (`FOR ALL USING (false) WITH CHECK (false)`) denies writes
to `authenticated`. P06-032's inspection also found that the platform had left write privileges
granted on the table itself, so that policy was the ONLY control, and `TRUNCATE` is not subject to
row-level security at all. Migration `20270118121900` removes those privileges so that two
independent controls must fail instead of one.

This script keeps that from silently regressing. It replays every migration in filename order,
tracking the grants and revokes that name `public.retention_config`, and asserts the end state:

  * `authenticated` holds exactly `SELECT` — the read policy needs it and nothing else.
  * `anon` holds nothing.
  * `PUBLIC` holds no write privilege.
  * nothing revokes from `postgres` or `service_role`, the authorized server-side paths.
  * the deny policy still exists and has not been dropped after being created.

WHAT THIS IS AND IS NOT. It is a **text** ratchet over migrations, not a database check. It cannot
see platform default privileges (which is precisely how the original gap appeared), so it must not
be read as proof that the deployed table is read-only. The authoritative check is the SQL printed
at the end of this run, executed against production — P06-066's acceptance requires exactly that,
after `supabase db push`.

Limitations, stated so a green run is not over-read: statement text is matched after comments are
stripped, so a grant/revoke assembled at run time (dynamic SQL, `format()` inside a function) is
invisible here; and only statements that mention this one table by name are tracked.

Usage:
    python3 tools/verify-retention-config-privileges.py
    python3 tools/verify-retention-config-privileges.py --verbose
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
MIGRATIONS = ROOT / "supabase" / "migrations"

TABLE = "public.retention_config"
ALL_PRIVILEGES = frozenset(
    {"select", "insert", "update", "delete", "truncate", "references", "trigger"}
)
WRITE_PRIVILEGES = ALL_PRIVILEGES - {"select"}
CLIENT_ROLES = ("authenticated", "anon", "public")
PROTECTED_ROLES = ("postgres", "service_role")
DENY_POLICY = "no direct writes to retention config"

STATEMENT = re.compile(
    r"\b(?P<verb>grant|revoke)\b(?P<privileges>[^;]*?)\bon\s+(?:table\s+)?"
    + re.escape(TABLE)
    + r"\s+(?P<direction>to|from)\s+(?P<roles>[^;]*?)(?:;|$)",
    re.IGNORECASE | re.DOTALL,
)
CREATE_POLICY = re.compile(
    r"create\s+policy\s+\"?" + re.escape(DENY_POLICY) + r"\"?", re.IGNORECASE
)
DROP_POLICY = re.compile(
    r"drop\s+policy\s+(?:if\s+exists\s+)?\"?" + re.escape(DENY_POLICY) + r"\"?", re.IGNORECASE
)


def strip_comments(text: str) -> str:
    """Remove `--` line comments and `/* */` block comments, preserving string literals.

    Nested block comments are handled because PostgreSQL allows them. Single-quoted literals are
    skipped over so that a `--` inside a literal is not mistaken for a comment, and doubled quotes
    inside a literal do not end it.
    """
    out: list[str] = []
    i = 0
    n = len(text)
    while i < n:
        ch = text[i]
        if ch == "'":
            out.append(ch)
            i += 1
            while i < n:
                if text[i] == "'":
                    if i + 1 < n and text[i + 1] == "'":
                        out.append("''")
                        i += 2
                        continue
                    out.append("'")
                    i += 1
                    break
                out.append(text[i])
                i += 1
            continue
        if ch == "-" and i + 1 < n and text[i + 1] == "-":
            while i < n and text[i] != "\n":
                i += 1
            continue
        if ch == "/" and i + 1 < n and text[i + 1] == "*":
            depth = 1
            i += 2
            while i < n and depth:
                if text.startswith("/*", i):
                    depth += 1
                    i += 2
                elif text.startswith("*/", i):
                    depth -= 1
                    i += 2
                else:
                    i += 1
            continue
        out.append(ch)
        i += 1
    return "".join(out)


def parse_privileges(raw: str) -> set[str]:
    found: set[str] = set()
    for token in re.split(r"[,\s]+", raw.strip().lower()):
        if not token or token in {"on", "all"}:
            if token == "all":
                found |= ALL_PRIVILEGES
            continue
        if token in ALL_PRIVILEGES:
            found.add(token)
    return found


def parse_roles(raw: str) -> set[str]:
    roles: set[str] = set()
    for token in re.split(r"[,\s]+", raw.strip().lower()):
        token = token.strip('"')
        if token:
            roles.add(token)
    return roles


def load_repository_files(directory: Path = MIGRATIONS) -> list[tuple[str, str]]:
    """Return (filename, text) for every migration, in filename order."""
    return [(path.name, path.read_text(encoding="utf-8")) for path in sorted(directory.glob("*.sql"))]


def evaluate(files: list[tuple[str, str]]) -> tuple[dict[str, set[str]], list[str]]:
    """Replay `files` (name, text) in order and return (final privilege state, findings)."""
    state: dict[str, set[str]] = {}
    findings: list[str] = []
    deny_policy_created_at: int | None = None
    deny_policy_dropped_at: int | None = None

    for index, (name, raw) in enumerate(files):
        text = strip_comments(raw)
        for match in STATEMENT.finditer(text):
            privileges = parse_privileges(match.group("privileges"))
            roles = parse_roles(match.group("roles"))
            verb = match.group("verb").lower()
            for role in roles:
                current = state.setdefault(role, set())
                if verb == "grant":
                    current |= privileges
                else:
                    current -= privileges

                if verb == "revoke" and role in PROTECTED_ROLES and privileges & {"select", "insert", "update", "delete"}:
                    findings.append(
                        f"{name}: revokes {sorted(privileges)} on {TABLE} from '{role}', which is an "
                        "authorized server-side path (P06-066 keeps postgres/service_role intact)"
                    )

        if CREATE_POLICY.search(text):
            deny_policy_created_at = index
        if DROP_POLICY.search(text):
            deny_policy_dropped_at = index

    authenticated = state.get("authenticated", set())
    if authenticated != {"select"}:
        missing = {"select"} - authenticated
        extra = authenticated - {"select"}
        detail = []
        if missing:
            detail.append(f"missing {sorted(missing)} (the read policy and owner reporting need it)")
        if extra:
            detail.append(f"has {sorted(extra)} (write privileges must not return)")
        findings.append(f"authenticated on {TABLE} should hold exactly SELECT: " + "; ".join(detail))

    anon = state.get("anon", set())
    if anon:
        findings.append(f"anon holds {sorted(anon)} on {TABLE}; 20261108120000 revoked it")

    public = state.get("public", set())
    if public & WRITE_PRIVILEGES:
        findings.append(
            f"PUBLIC holds {sorted(public & WRITE_PRIVILEGES)} on {TABLE}; this applies to every role"
        )

    if deny_policy_created_at is None:
        findings.append(
            f'policy "{DENY_POLICY}" was never created on {TABLE}; P06-032 relies on it as the second control'
        )
    elif deny_policy_dropped_at is not None and deny_policy_dropped_at >= deny_policy_created_at:
        findings.append(
            f'policy "{DENY_POLICY}" is dropped after being created; the RLS control was removed'
        )

    return state, findings


LIVE_CHECK = f"""live check (run after `supabase db push`; P06-066 requires reading production, not these files):
  select grantee, string_agg(privilege_type, ',' order by privilege_type) as privileges
  from information_schema.role_table_grants
  where table_schema = 'public' and table_name = 'retention_config'
  group by grantee order by grantee;
  expect: authenticated = SELECT only; anon = no row."""


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--verbose", action="store_true", help="print every file that touches the table")
    parser.add_argument("--migrations", type=Path, default=MIGRATIONS, help="migration directory")
    args = parser.parse_args(argv)

    paths = sorted(args.migrations.glob("*.sql"))
    if not paths:
        print(f"retention-config privileges: FAIL — no migrations found in {args.migrations}")
        return 1

    files = load_repository_files(args.migrations)
    state, findings = evaluate(files)

    if args.verbose:
        for name, text in files:
            if TABLE in strip_comments(text):
                print(f"  touches {TABLE}: {name}")

    print(
        f"retention-config privileges: {len(paths)} migrations replayed; "
        f"authenticated={sorted(state.get('authenticated', set())) or '[]'} "
        f"anon={sorted(state.get('anon', set())) or '[]'}"
    )

    if findings:
        print(f"\nFAIL — {len(findings)} finding(s):")
        for finding in findings:
            print(f"  * {finding}")
        print(f"\n{LIVE_CHECK}")
        return 1

    print("PASS — the settings table is read-only for signed-in clients in the migration history.")
    print("This is a text ratchet, NOT a check of the deployed database.")
    print(LIVE_CHECK)
    return 0


if __name__ == "__main__":
    sys.exit(main())
