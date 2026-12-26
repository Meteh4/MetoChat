#!/usr/bin/env python3
"""Static guard for P02-039: a revocation writes an audit record, and that record stays out of the client's hands.

The box is half behaviour and half restraint, and the two are checked differently:

  A1  the audit table holds no key material. "No key material or credentials stored" is a property of the *column
      set*, so it can only be checked here: a CHECK constraint runs per row and cannot see the schema.
  A2  the record is written by the same function that performs the retirement, after it. A trigger on
      `mls_devices` sees row transitions and nothing else, so it cannot name a request; an insert placed before the
      UPDATE describes a retirement that may not happen.
  A3  the actor comes from the request, not from an argument: `auth.uid()`, `auth.role()` and
      `public.current_auth_session_id()` all have to appear in the body. A `p_reason`/`p_actor` parameter would let
      the client name whoever it likes, which is the "silently" the box is about.
  A4  the table is unreachable from a client — no grant to a client role anywhere in the chain, no policy, RLS
      enabled with zero policies, and its own BEFORE UPDATE / BEFORE TRUNCATE guards, because TRUNCATE is the one
      statement that empties a table without touching a row (P03-100's lesson) and DELETE is left to the
      account-deletion cascade deliberately.
  A5  what may be retired did not move, in either statement: the lifecycle set appears identically in the locking
      read *and* in the UPDATE, and the UPDATE retires the locked row by id and account.
  A7  the witness is still a witness: tools/p02-039-tests/ still runs, is still wired to `npm test`, and still
      asserts the outcomes this box is about. A guard that only reads SQL is a tautology with extra steps.
  A6  the client-visible shape of the RPC is unchanged: same argument list, still `returns void`. This box is a
      control-surface change, and a new parameter would be the client getting to supply its own explanation.

A2, A3 and A5 are computed against the *last* definition of the function in the chain — the one a database would
actually run — so a successor migration that quietly replaces the body and drops the record fires A2 rather than
passing a gate that only looks at this file.

The SQL is read through the same helpers as the ledger guard (importlib, not a copy) so both see the same
statement boundaries; `--report` prints facts *read out of the chain*, so a document quoting it cannot drift.

Like the other guards here, this reads repository SQL and proves nothing about a deployed database. The harness at
tools/p02-039-tests/ runs the migration against a real Postgres.

Usage:
  python3 tools/verify-revocation-audit.py
  python3 tools/verify-revocation-audit.py --report
  python3 tools/verify-revocation-audit.py --root /tmp/tree      # tests
Exit 0 on success, 1 on any failure.
"""
from __future__ import annotations

import argparse
import importlib.util
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
TABLE = "mls_device_revocation_audit"
FN = "revoke_mls_device"
BOX = "P02-039"
CLIENT_ROLES = ("anon", "authenticated", "service_role")
# Anything whose name says "copy of a secret". `id`/`key_version` are deliberately not in here: a key *version
# number* is the pointer an investigator needs, and the ledger already holds the value it points at.
MATERIAL = re.compile(r"fingerprint|signature|public_key|private_key|_material|secret|seed|entropy|token|password", re.I)
# The lifecycle set `tools/verify-mls-revoke-claims.py` pins to the app's confirmation copy. P02-039 states that
# predicate in *two* statements — the locking read that finds the row and the UPDATE that retires it — so A5
# requires "every occurrence, identically", which is strictly stronger than R4's union over occurrences and is what
# keeps the two guards agreeing: a body whose two statements disagreed would still give R4 a matching union while
# the server's real scope was the intersection. A5 refuses that tree first.
ELIGIBILITY = frozenset({"pending_approval", "active"})
ACTOR_SOURCES = ("auth.uid()", "auth.role()", "public.current_auth_session_id()")
# The four nouns the acceptance asks for, as columns: whose account, whose role, whose session, which installation.
ACTOR_COLUMNS = ("actor_user_id", "actor_role", "actor_auth_session_id", "actor_device_id")
HARNESS = Path("tools/p02-039-tests/revoke-audit.test.mjs")
PACKAGE = Path("tools/p02-039-tests/package.json")
# What the harness has to keep asserting for A2/A4's claims to be measurements rather than hopes. Each entry is a
# regex the file must still contain; the guard's own test deletes one and expects exactly this rule to fire, so
# the list cannot quietly grow into decoration.
WITNESSES = (
    ("the audit table itself", r"mls_device_revocation_audit"),
    ("the session actor column", r"actor_auth_session_id"),
    ("the role actor column", r"actor_role"),
    ("the prior state", r"prior_lifecycle"),
    ("that a refusal still answers EE022", "EE022"),
    ("that an unauthenticated call still answers EE401", "EE401"),
    ("that no client role can read it", "42501"),
    ("that it cannot be edited or emptied", "EE034"),
    ("one record per retirement, none per refusal", r"one record per successful retirement"),
    ("the retention limit, measured", r"delete from profiles"),
)

_spec = importlib.util.spec_from_file_location(
    "verify_mls_key_history_ledger_for_audit", ROOT / "tools" / "verify-mls-key-history-ledger.py"
)
_ledger = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(_ledger)  # type: ignore[attr-defined]


def revoke_defs(history) -> list[tuple[str, str, str]]:
    """Every shipped definition of public.revoke_mls_device, as (file, header, body)."""
    return _ledger.latest_defs(history, FN)


def table_statements(history) -> list[tuple[str, str]]:
    """Statements anywhere in the chain that name this table, as (file, statement)."""
    return [
        (name, stmt)
        for name, sql in history
        for stmt in _ledger.statements(sql)
        if TABLE in stmt
    ]


def client_grants(history) -> list[str]:
    """Grant statements reaching a client role for this table, after replaying grants and revokes in order."""
    held: dict[str, set[str]] = {role: set() for role in CLIENT_ROLES}
    for _name, stmt in table_statements(history):
        m = re.match(
            r"\s*(grant|revoke)\s+(.*?)\s+on\s+(?:table\s+)?public\." + TABLE + r"\s+(?:from|to)\s+(.*)",
            stmt,
            re.I | re.S,
        )
        if not m:
            continue
        verb, head, tail = m.group(1).lower(), m.group(2), m.group(3)
        privs = _ledger.priv_list(head)
        for role in _ledger.role_names(tail):
            for t in CLIENT_ROLES:
                if re.fullmatch(rf"{t}|public", role, re.I):
                    held[t] |= privs if verb == "grant" else set()
                    if verb == "revoke":
                        held[t] -= privs
    return [f"{role}: {sorted(p)}" for role, p in held.items() if p]


def policies(history) -> list[str]:
    """`create policy` statements on this table that no later `drop policy` removed."""
    out: set[str] = set()
    for _name, stmt in table_statements(history):
        m = re.search(r"create policy (?:\"([^\"]+)\"|(\w+))\s+on\s+public\." + TABLE, stmt, re.I)
        if m:
            out.add(m.group(1) or m.group(2))
            continue
        d = re.search(r"drop policy (?:if exists )?(?:\"([^\"]+)\"|(\w+))\s+on\s+public\." + TABLE, stmt, re.I)
        if d:
            out.discard(d.group(1) or d.group(2))
    return sorted(out)


def update_slice(plain: str) -> dict:
    """The one UPDATE of `mls_devices` in the body, as the statement rather than as a pair of substrings.

    A5's claim is about the write, so the text it is read from is the write's own: `where id = v_row_id` (the
    record and the retirement describe one row), `user_id = v_user` (self-scoped inside the statement, not only
    in the read above it) and the lifecycle set (the same predicate the app's copy is pinned to).
    """
    at = plain.lower().find("update public.mls_devices")
    if at < 0:
        return {"present": False, "by_id": False, "by_account": False}
    end = plain.find(";", at)
    stmt = plain[at : end if end > at else len(plain)].lower()
    return {
        "present": True,
        "by_id": "id = v_row_id" in stmt,
        "by_account": "user_id = v_user" in stmt,
        # No lifecycle check here on purpose: whether the set is present, and present identically in both
        # statements, is the question A5's first two branches already answer. Two rules claiming one fact is how a
        # gate starts disagreeing with itself.
    }


def eligibility_sets(body: str) -> list:
    """Every `lifecycle in (...)` set in the body, one per statement that selects or writes on it."""
    return [
        frozenset(re.findall(r"'([^']+)'", m.group(1)))
        for m in re.finditer(r"lifecycle\s+in\s*\((.*?)\)", body, re.S | re.I)
    ]


def facts(history) -> dict:
    """Everything the verdict and the report are computed from."""
    ddl = "\n".join(stmt for _name, stmt in table_statements(history) if re.match(r"\s*create table", stmt, re.I))
    create = re.search(
        r"create table (?:if not exists )?public\." + TABLE + r"\s*\((.*)\)", ddl, re.I | re.S
    )
    cols: list[str] = []
    material: list[str] = []
    channel: list[str] = []
    if create:
        depth, current, entries = 0, "", []
        for ch in create.group(1):
            if ch == "(":
                depth += 1
            elif ch == ")":
                depth -= 1
            if ch == "," and depth == 0:
                entries.append(current)
                current = ""
            else:
                current += ch
        entries.append(current)
        for entry in entries:
            head = entry.strip().split("\n")[0].strip()
            if re.match(r"^(constraint|primary|unique|foreign|check|exclude)\b", head, re.I):
                channel += [m.group(1) for m in re.finditer(r"channel\s*=\s*'([^']+)'", entry)]
                continue
            token = re.match(r"([a-z_][a-z0-9_]*)", head, re.I)
            if token:
                cols.append(token.group(1))
                if MATERIAL.search(token.group(1)):
                    material.append(token.group(1))
    defs = revoke_defs(history)
    body = defs[-1][2] if defs else ""
    plain = body
    up = plain.lower().find("update public.mls_devices")
    ins = plain.lower().find(f"insert into public.{TABLE}")
    return {
        "table_defined": create is not None,
        "columns": cols,
        "material_columns": sorted(set(material)),
        "actor_columns": [c for c in ACTOR_COLUMNS if c in cols],
        "channel_values": sorted(set(channel)),
        "definition_count": len(defs),
        "winning_file": defs[-1][0] if defs else None,
        "returns_void": bool(defs) and "returns void" in defs[-1][1].lower(),
        "signature": (re.search(r"public\." + FN + r"\s*\(([^)]*)\)", defs[-1][1], re.I).group(1).strip()
                      if defs else None),
        "update_before_insert": up >= 0 and ins > up,
        "reads": [s for s in ACTOR_SOURCES if s in plain],
        "eligibility_sets": sorted(sorted(x) for x in eligibility_sets(plain)),
        "update_scoping": update_slice(plain),
        "client_grants": client_grants(history),
        "policies": policies(history),
        "rls_enabled": any(
            re.search(r"alter table public\." + TABLE + r"\s+enable row level security", stmt, re.I)
            for _name, stmt in table_statements(history)
        )
        and not any(
            re.search(r"alter table public\." + TABLE + r"\s+disable row level security", stmt, re.I)
            for _name, stmt in table_statements(history)
        ),
        "guard_triggers": [
            f"{m.group(1)} before {m.group(2)}"
            for stmt in (s for _n, s in table_statements(history))
            for m in [re.search(r"create trigger (\w+)\s+before (update|truncate)\s+on public\." + TABLE, stmt, re.I)]
            if m
        ],
    }


def check(root: Path) -> tuple[list[str], dict]:
    history = _ledger.read_history(root)
    f = facts(history)
    errors: list[str] = []
    if not f["table_defined"]:
        return [f"A1 no CREATE TABLE for public.{TABLE} in the chain — the box has nowhere to put a record"], f
    if f["material_columns"]:
        errors.append(
            f"A1 public.{TABLE} stores key material in {f['material_columns']}: an audit table with a different "
            "reader set is not a place for a second copy of a secret-shaped value, and the ledger already holds the "
            "key for anyone who needs *what* it was"
        )
    if len(f["actor_columns"]) != len(ACTOR_COLUMNS):
        errors.append(
            f"A3 public.{TABLE} names only {f['actor_columns']} of {list(ACTOR_COLUMNS)}: the acceptance asks for the "
            "initiating account *and device*, and the role is what lets a reader tell a person's tap from a write "
            "made under another role"
        )
    if not f["update_before_insert"]:
        errors.append(
            f"A2 {FN} does not insert into public.{TABLE} after its UPDATE of public.mls_devices — a record written "
            "before the retirement describes something that may not happen, and a trigger cannot see the request"
        )
    if len(f["reads"]) != len(ACTOR_SOURCES):
        errors.append(
            f"A3 {FN} reads only {f['reads']} of {list(ACTOR_SOURCES)}: the actor has to come from the request "
            "frame, because anything the caller passes as an argument is a claim, not evidence"
        )
    if len(f["channel_values"]) != 1:
        errors.append(
            f"A4 {TABLE}.channel admits {f['channel_values']}; exactly one value today, so a second writer has to "
            "change a CHECK constraint where a reviewer sees it (and no CHECK at all leaves the column free text)"
        )
    if f["client_grants"]:
        errors.append(
            f"A4 public.{TABLE} is held by client roles ({'; '.join(f['client_grants'])}): mls_devices has a "
            "conversation-participant read policy, so an actor column on that surface would tell the people in a "
            "chat which account retired which key"
        )
    if f["policies"]:
        errors.append(
            f"A4 public.{TABLE} has {len(f['policies'])} RLS policy/policies ({', '.join(f['policies'])}); the "
            "design is zero policies and no grants, which is a decision rather than an omission"
        )
    if not f["rls_enabled"]:
        errors.append(
            f"A4 public.{TABLE} does not enable row level security, so an absent policy is an accident rather than "
            "the control"
        )
    if len(f["guard_triggers"]) < 2:
        errors.append(
            f"A4 public.{TABLE} guards only {f['guard_triggers']}; it needs BEFORE UPDATE and BEFORE TRUNCATE, "
            "because TRUNCATE empties a table without touching a row and no RLS or row grant stops it (P03-100)"
        )
    sets = [frozenset(x) for x in f["eligibility_sets"]]
    if len(sets) < 2:
        errors.append(
            f"A5 {FN} states the retirement predicate {len(sets)} time(s); P02-039 needs it in both the locking "
            "read and the UPDATE, so the write does not depend on the read above it having been the only possible "
            "reader — and 'both, identically' is what makes the copy guard's set comparison meaningful"
        )
    elif any(x != ELIGIBILITY for x in sets):
        errors.append(
            f"A5 the retirement predicate diverged inside {FN}: {[sorted(x) for x in sets]} against the pinned "
            f"{sorted(ELIGIBILITY)}. tools/verify-mls-revoke-claims.py compares the app's copy against a *union* "
            "over these sets, so a body whose statements disagree would satisfy it while the server's real scope "
            "was the intersection; move the copy in the same commit instead of letting it drift"
        )
    scoping = f["update_scoping"]
    if not (scoping["present"] and scoping["by_id"] and scoping["by_account"]):
        errors.append(
            f"A5 the UPDATE of mls_devices in {FN} is {scoping}; it has to retire the locked row by id and scope it "
            "to the calling account, so that the record and the retirement describe one row"
        )
    harness = root / HARNESS
    if not harness.exists():
        errors.append(
            f"A7 {HARNESS} is gone, and the SQL behaviour this box rests on has no runner — A1 to A5 would be "
            "assertions about a file nobody executes"
        )
    else:
        text = harness.read_text(encoding="utf-8")
        for label, pattern in WITNESSES:
            if not re.search(pattern, text):
                errors.append(f"A7 the harness no longer asserts {label} ({pattern})")
        pkg = root / PACKAGE
        if not pkg.exists() or harness.name not in pkg.read_text(encoding="utf-8"):
            errors.append(
                f"A7 {PACKAGE}'s test script no longer runs {HARNESS.name}, so `npm test` in that directory would "
                "skip the only execution of this box"
            )
    if not f["returns_void"] or (f["signature"] or "").replace(" ", "") != "p_device_idtext,p_key_versioninteger":
        errors.append(
            f"A6 {FN} now has signature {f['signature']!r} returning {f['returns_void']!r}: this box is a "
            "server-side control change, and a client-visible signature change belongs to the box that owns the "
            "device-removal UX, not here"
        )
    return errors, f


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--root", type=Path, default=ROOT, help="repository root to read (tests)")
    ap.add_argument("--report", action="store_true", help="print the facts read out of the migration chain")
    args = ap.parse_args()

    errors, f = check(args.root)
    if args.report:
        print(json.dumps(f, ensure_ascii=False, sort_keys=True))
        return 1 if errors else 0
    if errors:
        for e in errors:
            print(f"FAIL: {e}", file=sys.stderr)
        print(f"{len(errors)} failure(s)", file=sys.stderr)
        return 1
    print(
        f"PASS: {BOX} — public.{TABLE} has {len(f['columns'])} columns and no key material; "
        f"{f['definition_count']} definitions of public.{FN} in the chain, the last in {f['winning_file']}, "
        f"writing the record after the retirement from {len(f['reads'])} request identity sources; "
        f"{len(f['policies'])} policies / {len(f['client_grants'])} client grants / {len(f['guard_triggers'])} "
        "append-only triggers; the retirement predicate is stated identically twice, and the signature is unchanged"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
