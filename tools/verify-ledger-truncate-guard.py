#!/usr/bin/env python3
"""Static ratchet: the two append-only ledgers cannot be emptied with TRUNCATE, and the paths that look like
they would fix it are refused too.

Historical companion: `verify-mls-key-history-ledger.py` (removed 2026-12-27 with the MLS design). The storage-deletion-journal half of this guard is live. This file exists because of a
measurement that contradicted the obvious fix, so its rules are as much about *not* doing things as about doing
them. P03-100 read the live catalog before writing `20270118131000`:

    has_table_privilege(role, <ledger>, 'truncate')      mls_device_key_history  storage_deletion_journal
      anon / authenticated                                      false                    false
      service_role                                               TRUE                    TRUE

Both tables refuse UPDATE by trigger and the journal also refuses DELETE, but a FOR EACH ROW trigger never fires
for TRUNCATE and row-level security does not apply to it, so the worker role could empty either ledger in one
statement while 20270118122900:43-44 asserts "having both means a future role granted casually still cannot edit
history". That sentence is true for UPDATE/DELETE and false for the one operation nothing covered.

Rules:

  T1  each ledger has a `before truncate … for each statement` trigger calling its guard function, so the refusal
      also binds the table owner — measured in tools/p03-100-tests (P3d): a revoke does not bind the owner.
  T2  no non-owner role named by this project holds TRUNCATE on either ledger after replaying the history —
      replayed in two layers, because `revoke … from public` cannot strip a privilege a role holds directly,
      which is exactly why 20270118124000:150 left the hole open while looking like a full revoke.
  T3  neither ledger gains a DELETE row trigger. `mls_device_key_history` is guarded on UPDATE only *on
      purpose*: a BEFORE DELETE trigger fires for a cascaded delete (observed, P2), and since `user_id …
      references public.profiles (id) on delete cascade` IS the account-deletion path (P06-038), widening the
      guard would make every account deletion fail. The journal may have one because it has no outgoing foreign
      keys, so no cascade can reach it — the asymmetry is the point, and this rule keeps someone from "aligning"
      the two tables.
  T4  the ledger's real DELETE control is named where it lives: `public.profiles` keeps no DELETE or ALL policy
      for a client role. Measured: `anon` and `authenticated` both hold DELETE on profiles, and an RI cascade
      ignores the child's privileges entirely (observed, P6) — so if a `for delete` policy ever appears on
      profiles, a user can wipe their own key history by deleting their own profile row, no `delete_account()`
      involved, and no revoke on the ledger would notice.
  T5  the refusal reuses each ledger's existing SQLSTATE (EE023 / MC026) instead of minting a code, and nothing
      truncates either ledger anywhere in the history, so the guard cannot break a shipped path.
  T6  no non-owner role holds DELETE on either ledger. This is the rule that the post-deploy ACL read forced:
      20270118131000 removed TRUNCATE from service_role and left `d` behind, which is one statement away from
      the same outcome. It is checked for DELETE only — never for the cascade — because an RI cascade runs with
      the referencing table owner's privileges, so a child-side grant revocation cannot stop it and claiming
      otherwise would be the P03-096 mistake again.

WHAT THIS IS AND IS NOT. A text ratchet over `supabase/migrations/*.sql`. It cannot see default privileges or
anything done in the dashboard, so PASS ≠ proof about the deployed tables; the proof for those is
`select relname, relacl from pg_class where relname in ('mls_device_key_history','storage_deletion_journal')`
(no `D` for any non-owner) plus `select tgname, tgtype::int from pg_trigger where tgrelid = '<ledger>'::regclass
and not tgisinternal` (19 = BEFORE UPDATE ROW, 27 = BEFORE UPDATE OR DELETE ROW, 34 = BEFORE TRUNCATE STATEMENT),
which is also what P03-100's acceptance requires after `supabase db push`. A FAIL here is always real.

Usage:
    python3 tools/verify-ledger-truncate-guard.py [--root REPO] [--measure]
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

LEDGERS = {
    # table -> (guard function, whether a DELETE row trigger is allowed here)
    "mls_device_key_history": ("mls_device_key_history_is_append_only", False),
    "storage_deletion_journal": ("storage_deletion_journal_immutable", True),
}
# which events each ledger's ROW guard must keep covering. These are not the same set, and the difference is
# measured, not stylistic: a cascade can never reach the journal, while the key history is on the receiving end
# of the profiles cascade that account deletion depends on.
ROW_EVENTS = {
    "mls_device_key_history": {"update"},
    "storage_deletion_journal": {"update", "delete"},
}
NON_OWNERS = ("anon", "authenticated", "service_role")
PROFILE_TABLE = "public.profiles"

failures: list[str] = []


def fail(message: str) -> None:
    failures.append(message)
    print(f"FAIL: {message}")


def strip_comments(sql: str) -> str:
    sql = re.sub(r"/\*.*?\*/", " ", sql, flags=re.S)
    return re.sub(r"--[^\n]*", "", sql)


def statements(sql: str) -> list[str]:
    """Top-level `;` split, quote- and dollar-quote-aware (same rules as the ledger guard, same reason: a body
    with a `;` inside must stay one statement, and a quoted identifier may legally contain an apostrophe)."""
    out, buf, i, n = [], [], 0, len(sql)
    tag = None
    while i < n:
        ch = sql[i]
        if tag is not None:
            if sql.startswith(tag, i):
                buf.append(tag)
                i += len(tag)
                tag = None
            else:
                buf.append(ch)
                i += 1
            continue
        if ch == "$":
            m = re.match(r"\$\w*\$", sql[i:])
            if m:
                tag = m.group(0)
                buf.append(tag)
                i += len(tag)
                continue
        if ch == '"':
            j = sql.find('"', i + 1)
            j = n - 1 if j < 0 else j
            buf.append(sql[i : j + 1])
            i = j + 1
            continue
        if ch == "'":
            j = i + 1
            while j < n:
                if sql[j] == "'":
                    if j + 1 < n and sql[j + 1] == "'":
                        j += 2
                        continue
                    break
                j += 1
            buf.append(sql[i : j + 1])
            i = j + 1
            continue
        if ch == ";":
            out.append("".join(buf))
            buf = []
            i += 1
            continue
        buf.append(ch)
        i += 1
    if "".join(buf).strip():
        out.append("".join(buf))
    return out


def history_of(root: Path):
    mdir = root / "supabase" / "migrations"
    if not mdir.is_dir():
        raise SystemExit(f"no migration directory at {mdir}")
    return [(p.name, strip_comments(p.read_text(encoding="utf-8"))) for p in sorted(mdir.glob("*.sql"))]


def triggers_on(history, table: str) -> list[tuple[str, str, str, bool]]:
    """(trigger name, event list, function, statement-level?) for every trigger created on `table`."""
    out = []
    for _name, sql in history:
        for stmt in statements(sql):
            for m in re.finditer(
                r"create\s+trigger\s+(\w+)\s+(before|after)\s+(.*?)\s+on\s+public\."
                + re.escape(table)
                + r"\b\s+for\s+each\s+(row|statement)\s+execute\s+(?:function|procedure)\s+public\.(\w+)",
                stmt,
                re.I | re.S,
            ):
                out.append((m.group(1), m.group(3).lower(), m.group(5), m.group(4).lower() == "statement"))
            for m in re.finditer(
                r"drop\s+trigger\s+(?:if\s+exists\s+)?(\w+)\s+on\s+public\." + re.escape(table), stmt, re.I
            ):
                out = [t for t in out if t[0] != m.group(1)]
    return out


def replay_priv(history, table: str, priv: str) -> set[str]:
    """Which non-owner roles hold `priv` on `table`, on the same two-layer model as replay_truncate."""
    direct = {role: True for role in NON_OWNERS}
    public_layer = False
    for _name, sql in history:
        for stmt in statements(sql):
            m = re.search(
                r"\s*(grant|revoke)\b(.*?)\bon\s+(?:table\s+)?public\." + re.escape(table)
                + r"\b\s+(?:from|to)\s+(.*)",
                stmt,
                re.I | re.S,
            )
            if not m:
                continue
            if not re.search(rf"\b(all|{priv})\b", m.group(2), re.I):
                continue
            verb = m.group(1).lower()
            tail = re.sub(r"grant\s+option\s+for.*", "", m.group(3), flags=re.I)
            named = {r.strip() for r in tail.split(",") if r.strip()}
            if "public" in named:
                public_layer = verb == "grant"
            for role in named & set(NON_OWNERS):
                direct[role] = verb == "grant"
    return {r for r in NON_OWNERS if direct[r] or public_layer}


def replay_truncate(history) -> dict[str, set[str]]:
    """Which non-owner roles can still TRUNCATE each ledger, after replaying every statement naming one.

    Two layers, because the platform grants table privileges to `anon`, `authenticated` and `service_role`
    directly, and that is measurable rather than a style choice: 20270118120400:85 revoked
    `all … from public, anon, authenticated` and live the result is `anon`/`authenticated` with nothing while
    `service_role` still holds everything. So a statement naming `public` moves only the PUBLIC layer, which
    starts EMPTY for tables (the opposite of functions, where the platform grants EXECUTE to PUBLIC — the model
    that P03-094's guard depends on), and it can never strip a privilege a role was given in its own name.
    Getting this backwards in either direction is a silent error: treating `public` as clearing everything hid the
    live hole, and treating it as granting everything flags revokes that are correct.
    """
    direct = {table: {role: True for role in NON_OWNERS} for table in LEDGERS}
    public_layer = {table: False for table in LEDGERS}
    for table in LEDGERS:
        for _name, sql in history:
            for stmt in statements(sql):
                m = re.search(
                    r"\s*(grant|revoke)\b(.*?)\bon\s+(?:table\s+)?public\." + re.escape(table)
                    + r"\b\s+(?:from|to)\s+(.*)",
                    stmt,
                    re.I | re.S,
                )
                if not m:
                    continue
                if not re.search(r"\b(all|truncate)\b", m.group(2), re.I):
                    continue
                verb = m.group(1).lower()
                tail = re.sub(r"grant\s+option\s+for.*", "", m.group(3), flags=re.I)
                named = {r.strip() for r in tail.split(",") if r.strip()}
                # `postgres` is the owner; revoking from it changes nothing, so it is dropped rather than modelled.
                if "public" in named:
                    public_layer[table] = verb == "grant"
                for role in named & set(NON_OWNERS):
                    direct[table][role] = verb == "grant"
        direct[table] = {r for r in NON_OWNERS if direct[table][r] or public_layer[table]}
    return direct


def profile_write_policies(history) -> list[tuple[str, str, str]]:
    """(policy, command, roles) for every policy on public.profiles that admits a write, in the end state."""
    live: dict[str, tuple[str, str]] = {}
    for _name, sql in history:
        for stmt in statements(sql):
            m = re.search(
                r'create\s+(?:or\s+replace\s+)?policy\s+(?:"([^"]+)"|(\w+)\s+)\s*on\s+'
                + re.escape(PROFILE_TABLE)
                + r"\b(.*?)$",
                stmt,
                re.I | re.S,
            )
            if m:
                rest = m.group(3)
                cmd = re.search(r"\bfor\s+(all|select|insert|update|delete|truncate)\b", rest, re.I)
                roles = re.search(r"\bto\s+([a-z_,\s]+?)(?:\s+using|\s+with\s+check|$)", rest, re.I)
                live[m.group(1) or m.group(2)] = (
                    (cmd.group(1) if cmd else "all").lower(),
                    (roles.group(1) if roles else "public").strip(),
                )
                continue
            d = re.search(
                r'drop\s+policy\s+(?:if\s+exists\s+)?(?:"([^"]+)"|(\w+))\s+on\s+' + re.escape(PROFILE_TABLE),
                stmt,
                re.I,
            )
            if d:
                live.pop(d.group(1) or d.group(2), None)
    return [(p, c, r) for p, (c, r) in sorted(live.items()) if c in ("delete", "all")]


def run(root: Path, quiet: bool = False) -> int:
    failures.clear()
    root = root.resolve()
    hist = history_of(root)
    truncate = replay_truncate(hist)

    for table, (guard_fn, delete_ok) in LEDGERS.items():
        trigs = triggers_on(hist, table)
        trunc = [t for t in trigs if "truncate" in t[1]]
        if not trunc:
            fail(
                f"T1 public.{table} has no TRUNCATE trigger. Row triggers never fire for TRUNCATE and RLS does "
                "not apply to it, so without one the only remaining control is the ACL — and an ACL does not "
                "bind the table owner (measured, tools/p03-100-tests P3d)."
            )
        elif not all(t[3] for t in trunc):
            fail(f"T1 a TRUNCATE trigger on public.{table} is FOR EACH ROW; TRUNCATE needs FOR EACH STATEMENT.")
        elif not all(t[2] == guard_fn for t in trunc):
            fail(
                f"T5 a TRUNCATE trigger on public.{table} calls public.{trunc[0][2]}, not the ledger's existing "
                f"guard public.{guard_fn}. Reusing it keeps the SQLSTATE stable; a new code must be mapped in "
                "MlsRemoteRejection or it reaches the user as an unclassified refusal."
            )
        held = truncate[table]
        if held:
            fail(
                f"T2 {sorted(held)} still hold TRUNCATE on public.{table} in the shipped history. TRUNCATE empties "
                "the table without firing a row trigger and is not subject to RLS, so this is the one privilege "
                "that reaches an append-only ledger even with the guard in place."
            )
        rows = [t for t in trigs if not t[3]]
        for event in sorted(ROW_EVENTS[table]):
            if not any(re.search(rf"\b{event}\b", t[1]) for t in rows):
                fail(
                    f"T3 no row trigger on public.{table} covers {event.upper()}. That guard is the whole "
                    f"append-only claim for this table (P06-026 for the journal, EE023 for the key history), and "
                    "TRUNCATE coverage does not substitute for it: a statement trigger never sees a row DELETE."
                )
        deletes = [t for t in rows if re.search(r"\bdelete\b", t[1])]
        if deletes and not delete_ok:
            fail(
                f"T3 public.{table} gained a row trigger on DELETE ({deletes[0][0]}). The cascade from "
                f"{PROFILE_TABLE} runs a DELETE on this table, and a BEFORE DELETE guard fires for it: measured, "
                "the refusal aborted the parent delete and left the row behind, which is account deletion (P06-038) "
                "failing. The journal keeps a DELETE guard only because it has no outgoing foreign keys."
            )

    bad = profile_write_policies(hist)
    if bad:
        for pname, cmd, roles in bad:
            fail(
                f"T4 policy \"{pname}\" on {PROFILE_TABLE} admits FOR {cmd.upper()} for roles [{roles}]. Both "
                "client roles already hold DELETE on profiles (measured), and an RI cascade ignores the child "
                "table's privileges (measured), so that policy would let a user empty their own key-history "
                f"ledger by deleting their own profile row — with no {guard_fn}, no code factor, and no revoke on "
                "the ledger able to notice."
            )

    for table in LEDGERS:
        held_delete = replay_priv(hist, table, "delete")
        if held_delete:
            fail(
                f"T6 {sorted(held_delete)} still hold DELETE on public.{table}. Closing TRUNCATE is one statement "
                "sideways from emptying the same table, and unlike TRUNCATE this one is enforceable for the "
                "direct path — while the profiles cascade stays able to delete, on purpose: an RI cascade runs "
                "with the referencing table owner's privileges, so no child-side grant can gate it and no "
                "message here may claim that history can no longer be deleted at all."
            )

    if any(
        re.search(r"\btruncate\b\s+public\." + re.escape(table), sql, re.I)
        for table in LEDGERS
        for _n, sql in hist
    ):
        fail(
            "T5 some migration truncates a ledger, which contradicts the guard this file asserts. If that is "
            "intentional (a purge policy), the guard has to be replaced by reviewed migration text and this rule "
            "updated in the same commit — not disabled."
        )

    if not failures and not quiet:
        print(
            "PASS: both ledgers refuse TRUNCATE at the trigger (owner included) and at the ACL ("
            + ", ".join(f"{t}: {sorted(truncate[t]) or 'no non-owner truncate'}" for t in LEDGERS)
            + "), the key history still has no DELETE guard, no non-owner holds DELETE on either ledger, and "
            "profiles still admits no write policy"
        )
    return 1 if failures else 0


def main() -> int:
    parser = argparse.ArgumentParser(description="ratchet: the append-only ledgers cannot be truncated")
    parser.add_argument("--root", type=Path, default=Path(__file__).resolve().parents[1])
    parser.add_argument("--quiet", action="store_true")
    parser.add_argument("--measure", action="store_true", help="print what each rule actually saw")
    args = parser.parse_args()
    if args.measure:
        hist = history_of(args.root.resolve())
        for table in LEDGERS:
            print(f"{table}:")
            for t in triggers_on(hist, table):
                print(f"   trigger {t[0]:<42} events=[{t[1]}] fn={t[2]} stmt={t[3]}")
            print(f"   truncate held by: {sorted(replay_truncate(hist)[table]) or 'nobody'}")
            print(f"   delete   held by: {sorted(replay_priv(hist, table, 'delete')) or 'nobody'}")
        print(f"profiles write policies: {profile_write_policies(hist)}")
        return 0
    rc = run(args.root, quiet=args.quiet)
    if rc:
        print(f"\n{len(failures)} refusal(s).", file=sys.stderr)
    return rc


if __name__ == "__main__":
    raise SystemExit(main())
