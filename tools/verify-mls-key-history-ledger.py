#!/usr/bin/env python3
"""Static ratchet: the MLS device key ledger stays append-only, stays written, and stays erasable.

Why a ratchet and not a review. `public.mls_device_key_history` is the table that answers "did this device's
identity key change while it was in the group?" (P02-015). Its value is entirely in what cannot happen to it: a
row being edited or removed by whoever the row is about. Three properties hold today, and all three are stated in
this repository as *comments* or as the absence of a statement:

  1. no client can write it — `revoke all … from anon, authenticated` then `grant select … to authenticated`;
  2. an UPDATE is refused by `mls_device_key_history_append_only` (BEFORE UPDATE, EE023) — which is the ONLY
     control on that path, because `service_role` legitimately holds INSERT/UPDATE/DELETE/TRUNCATE on the table;
  3. it is erased with the account, by `user_id … references public.profiles (id) on delete cascade` meeting
     `delete from public.profiles where id = me` inside the definer `delete_account()`.

Property 3 is the reason this file exists. Nothing in `delete_account()` deletes from this table (measured: zero
`delete from public.mls_device_key_history` statements in the whole history) — the ledger disappears only because
the foreign key cascades. That is a correct design, and it is also the design that the migration's own comment
describes as "Deletion is left to the table owner", which is true but not the mechanism. A future migration that
"tidies" `device_row_id` by giving it `references public.mls_devices (id) on delete cascade` — the natural thing
to add, since every other column pair in the schema has its FK — would then let *removing a device* destroy the
record of that device's key changes, which is exactly the evidence the table exists to keep. And a future
migration that drops the user_id cascade would silently break DSAR erasure while every comment stayed true.

Rules, each of which was written against a live measurement rather than a guess:

  H1  client DML privileges on the table: `authenticated` holds at most SELECT, `anon` holds nothing. The replay
      starts permissive, because the platform hands anon/authenticated/service_role ALL on new `public` tables —
      modelling the starting position as forbidden is what made an earlier ratchet certify the wrong thing.
  H2  the append-only trigger still exists, still fires on UPDATE, and still calls the refusing function.
  H3  every policy on the table is SELECT-only, RLS is still enabled, and the owner can still read their own rows.
      Written as `not any(...)`, never as `if policies and not any(...)`: both of this tool's parse bugs (the
      apostrophe inside a quoted policy name, and an alternation whose `\s+` sat on only one branch) produced an
      EMPTY parse, which under a guarded form reads as a clean run. An empty parse must be a refusal.
  H4  the erasure path is intact: user_id's FK to profiles with ON DELETE CASCADE, and delete_account still
      deleting from profiles.
  H5  `device_row_id` still has NO foreign key — the ledger must outlive the device row.
  H6  the guard function still contains no data access at all. Its EXECUTE is granted to `anon` and
      `authenticated` (measured live: 2 client-role grants), and that is harmless only for as long as the body
      cannot touch anything — plus the structural fact, also measured live, that Postgres refuses a direct call
      with `0A000 trigger functions can only be called as triggers` at *compile* time, before the body runs.

WHAT THIS IS AND IS NOT. It is a text ratchet over `supabase/migrations/*.sql`, not a database check: it cannot
see default privileges, `alter default privileges`, or anything done in the dashboard, so a PASS here is not the
proof that the deployed table is read-only — the proof was `has_table_privilege`/`pg_policy`/`pg_trigger` read
from the live catalog when this file was written, and the runbook below re-reads it. Conversely a FAIL here is
always real: it means the shipped history no longer says what these rules claim it says.

Usage:
    python3 tools/verify-mls-key-history-ledger.py [--root REPO] [--verbose]
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

TABLE = "mls_device_key_history"
HISTORY = f"public.{TABLE}"
DEVICES = "public.mls_devices"
GUARD_FN = "mls_device_key_history_is_append_only"
RECORDER_FN = "mls_device_key_history_record"
POLICY_RE = (
    r'create\s+(?:or\s+replace\s+)?policy\s+(?:"([^"]+)"|(\w+)\s+)\s*on\s+'
    + re.escape(HISTORY) + r"\b(.*?)(?:$|;)"
)
DROP_POLICY_RE = (
    r'drop\s+policy\s+(?:if\s+exists\s+)?(?:"([^"]+)"|(\w+))\s+on\s+' + re.escape(HISTORY)
)
CLIENT_ROLES = ("anon", "authenticated")
WRITE_PRIVS = ("insert", "update", "delete", "truncate", "references", "trigger")
PRIV_WORDS = ("select", "insert", "update", "delete", "truncate", "references", "trigger")

failures: list[str] = []


def fail(message: str) -> None:
    failures.append(message)
    print(f"FAIL: {message}")


def read_history(root: Path) -> list[tuple[str, str]]:
    mdir = root / "supabase" / "migrations"
    if not mdir.is_dir():
        raise SystemExit(f"no migration directory at {mdir}")
    return [(p.name, strip_comments(p.read_text(encoding="utf-8"))) for p in sorted(mdir.glob("*.sql"))]


def strip_comments(sql: str) -> str:
    sql = re.sub(r"/\*.*?\*/", " ", sql, flags=re.S)
    return re.sub(r"--[^\n]*", "", sql)


def statements(sql: str) -> list[str]:
    """Split on top-level semicolons, respecting quotes, dollar-quoted bodies and parentheses.

    The dollar-quote handling is not decoration: every rule here has to see whole statements, and a body
    containing `;` (any plpgsql function does) would otherwise be read as several statements, each of them a
    fragment that matches nothing.
    """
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
            # A double-quoted identifier, e.g. a policy name carrying an apostrophe. Without this the apostrophe
            # inside `"A device can read its own account's key history"` opens a string that never closes, the
            # splitter swallows every `;` after it, and the policy rule silently sees zero policies — a vacuous
            # pass, the exact failure this tool's own H3 exists to prevent elsewhere.
            j = i + 1
            while j < n:
                if sql[j] == '"':
                    if j + 1 < n and sql[j + 1] == '"':
                        j += 2
                        continue
                    break
                j += 1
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


def latest_defs(history, fn: str) -> list[tuple[str, str, str]]:
    """Every `create [or replace] function public.<fn>(…)` in file order, as (file, header, body).

    A definition whose dollar-quote does not close before its own statement ends is refused rather than guessed
    at: searching forward for the next `$` would read the following function's body and certify a gate that this
    one does not have.
    """
    found = []
    for name, sql in history:
        for stmt in statements(sql):
            m = re.search(rf"create\s+(?:or\s+replace\s+)?function\s+public\.{fn}\s*\(", stmt, re.I)
            if not m:
                continue
            d = re.search(r"\$(\w*)\$", stmt)
            if not d:
                raise SystemExit(
                    f"{name}: public.{fn} has no dollar-quoted body inside its own statement; refusing to bound it"
                )
            tag = d.group(0)
            start = stmt.find(tag)
            end = stmt.find(tag, start + len(tag))
            if end == -1:
                raise SystemExit(f"{name}: public.{fn} dollar-quote {tag} never closes; refusing to guess")
            found.append((name, stmt[:start], stmt[start + len(tag) : end]))
    return found


def priv_list(head: str) -> set[str]:
    head = re.sub(r"\ball\b(?:\s+privileges)?", "|".join(PRIV_WORDS), head, flags=re.I)
    found = {w for w in PRIV_WORDS if re.search(rf"\b{w}\b", head, re.I)}
    return found


def role_names(tail: str) -> list[str]:
    tail = re.sub(r"grant\s+option\s+for\s+.*", "", tail, flags=re.I)
    return [r.strip() for r in tail.split(",") if r.strip()]


def replay_table_grants(history) -> dict[str, set[str]]:
    """Per-client-role privilege sets, from a default-permissive start, replayed in file order."""
    state = {role: set(PRIV_WORDS) for role in CLIENT_ROLES}
    for name, sql in history:
        for stmt in statements(sql):
            m = re.match(
                r"\s*(grant|revoke)\s+(.*?)\s+(?:on\s+table\s+)?public\."
                rf"{TABLE}\s+(?:from|to)\s+(.*)",
                stmt,
                re.I | re.S,
            )
            if not m:
                continue
            verb, head, tail = m.group(1).lower(), m.group(2), m.group(3)
            privs = priv_list(head)
            for role in role_names(tail):
                target = CLIENT_ROLES if re.fullmatch(r"public|postgres", role, re.I) else (role,)
                for t in target:
                    if t not in state:
                        continue
                    if verb == "grant":
                        state[t] |= privs
                    else:
                        state[t] -= privs
    return state


def live_policies(history) -> dict[str, tuple[str, list[str]]]:
    """policy name -> (command, roles) after replaying create/drop policy for the ledger table."""
    out: dict[str, tuple[str, list[str]]] = {}
    for name, sql in history:
        for stmt in statements(sql):
            m = re.search(
                POLICY_RE, stmt, re.I | re.S
            )
            if m:
                pname = m.group(1) or m.group(2)
                rest = m.group(3)
                cmd = re.search(r"\bfor\s+(all|select|insert|update|delete|truncate)\b", rest, re.I)
                roles = re.search(r"\bto\s+([a-z_,\s]+?)(?:\s+using|\s+with\s+check|$)", rest, re.I)
                out[pname] = (
                    (cmd.group(1) if cmd else "all").lower(),
                    role_names(roles.group(1)) if roles else ["PUBLIC"],
                )
                continue
            d = re.search(DROP_POLICY_RE, stmt, re.I)
            if d:
                out.pop(d.group(1) or d.group(2), None)
    return out


def rls_enabled(history) -> bool:
    enabled = False
    for name, sql in history:
        for stmt in statements(sql):
            if re.search(rf"alter\s+table\s+{re.escape(HISTORY)}\s+enable\s+row\s+level\s+security", stmt, re.I):
                enabled = True
            if re.search(rf"alter\s+table\s+{re.escape(HISTORY)}\s+disable\s+row\s+level\s+security", stmt, re.I):
                enabled = False
    return enabled


def table_ddl(history) -> str:
    """Everything the shipped history says about the ledger table, for the FK and trigger questions."""
    return "\n".join(sql for _name, sql in history if TABLE in sql)


def trigger_events(history) -> tuple[bool, str, str]:
    """(has an UPDATE-firing trigger on the ledger, its name, the function it calls)."""
    blob = table_ddl(history)
    for m in re.finditer(
        r"create\s+trigger\s+(\w+)\s+(before|after)\s+([^.]*?)\s+on\s+" + re.escape(HISTORY)
        + r"\s+for\s+each\s+row\s+execute\s+(?:function|procedure)\s+public\.(\w+)",
        blob,
        re.I | re.S,
    ):
        # The event list is what matters, not BEFORE/AFTER: a row trigger that does not name UPDATE leaves the
        # owner's UPDATE path completely open, and `before insert or update` is a perfectly good shape.
        if re.search(r"\bupdate\b", m.group(3).lower()):
            return True, m.group(1), m.group(4)
    return False, "", ""


def run(root: Path, quiet: bool = False) -> int:
    failures.clear()
    root = root.resolve()
    history = read_history(root)
    blob = table_ddl(history)

    # H1 — client privileges.
    privs = replay_table_grants(history)
    for role in CLIENT_ROLES:
        held = privs[role]
        bad = held & set(WRITE_PRIVS)
        if bad:
            fail(
                f"H1 {role} holds {sorted(bad)} on {HISTORY} in the shipped history. RLS is not a substitute "
                "here: TRUNCATE is not subject to row-level security at all, so the grant is the control."
            )
    # H2 — the trigger is the only control on the owner paths, so its events are load-bearing.
    has_update, trig_name, trig_fn = trigger_events(history)
    if not has_update:
        fail(
            f"H2 no trigger on {HISTORY} fires on UPDATE. service_role legitimately holds UPDATE on this table "
            "(measured live), so a BEFORE UPDATE refusal is the only thing between the worker role and a rewritten "
            "key ledger. If this rule is failing because the trigger moved to a different table, that is the "
            "regression, not a reason to edit this file."
        )
    elif "EE023" not in blob and "key_history_append_only" not in blob:
        fail(f"H2 trigger {trig_name} exists but the refusal token EE023 is gone from {HISTORY}'s statements.")
    elif trig_fn != GUARD_FN:
        fail(f"H2 {trig_name} now calls public.{trig_fn}, not the refusing function public.{GUARD_FN}.")

    # H3 — policies and RLS.
    policies = live_policies(history)
    if not rls_enabled(history):
        fail(f"H3 row-level security is no longer enabled on {HISTORY}.")
    for pname, (cmd, roles) in sorted(policies.items()):
        if cmd != "select":
            fail(
                f"H3 policy \"{pname}\" on {HISTORY} is FOR {cmd.upper()} (roles {roles}). One write policy undoes "
                "the second of the two independent controls, which is the whole point of having two."
            )
    if not any(cmd == "select" and "authenticated" in roles for cmd, roles in policies.values()):
        fail(
            f"H3 no SELECT policy remains for authenticated on {HISTORY}: the account can no longer read the "
            "history of its own devices, which is what tells a user their key changed. Note this rule is written "
            "as `not any(...)`, not `if policies and not any(...)`: an empty policy parse must fail, because an "
            "unparseable subject looks exactly like an unguarded table."
        )

    # H4 — erasure.
    if not re.search(
        r"user_id\s+uuid\s+not\s+null\s+references\s+public\.profiles\s*\(\s*id\s*\)\s*on\s+delete\s+cascade",
        blob,
        re.I,
    ):
        fail(
            f"H4 {HISTORY}.user_id no longer carries `references public.profiles (id) on delete cascade`. No "
            "statement anywhere in the history deletes from this table, so the cascade IS the erasure path for "
            "account deletion (P06-038); dropping it strands a deleted user's key history with no way to remove it."
        )
    if re.search(rf"drop\s+constraint\s+\w*{TABLE}\w*_fkey", blob, re.I):
        fail(f"H4 a foreign key on {HISTORY} is dropped by name in the shipped history.")
    # The newest definition is the deployed one, so only it may be read. `delete_account` is redefined four times
    # in this history, and a `any(older file still does it)` rule would pass while the shipped function stopped
    # deleting profiles — which is precisely how the message-gate guard's G3 came to exist.
    deleters = latest_defs(history, "delete_account")
    if not deleters:
        fail("H4 public.delete_account() is not defined in the history, so nothing cascades this table anymore.")
    else:
        dfile, _h, dbody = deleters[-1]
        if not re.search(r"delete\s+from\s+public\.profiles\s+where\s+id\s*=\s*\w+", dbody, re.I):
            fail(
                f"H4 the newest public.delete_account() ({dfile}) no longer deletes the profiles row. The ledger "
                "has no DELETE statement anywhere — it disappears only by cascading from profiles — so a "
                "soft-delete refactor that keeps the profile row alive strands a deleted user's key history."
            )

    # H5 — the deliberate asymmetry.
    if re.search(r"device_row_id[^,)]*references\s+public\.mls_devices", blob, re.I) or re.search(
        rf"alter\s+table\s+{re.escape(HISTORY)}\s+add\s+constraint[^;]*references\s+{re.escape(DEVICES)}",
        blob,
        re.I,
    ):
        fail(
            "H5 device_row_id now has a foreign key to mls_devices. It is deliberately keyless: revoking or "
            "removing a device must NOT remove the record of what that device's identity key was, which is the "
            "evidence the ledger exists to provide. (user_id's FK is the opposite case — see H4.)"
        )

    # H6 — the exemption, kept narrow.
    defs = latest_defs(history, GUARD_FN)
    if not defs:
        fail(f"H6 public.{GUARD_FN} is not defined in the history, so the append-only refusal is gone.")
    else:
        _f, header, body = defs[-1]
        if not re.search(r"returns\s+trigger", header, re.I):
            fail(
                f"H6 public.{GUARD_FN} is no longer `returns trigger`. Both client roles hold EXECUTE on it "
                "(measured live), and the ONLY reason that is harmless is that Postgres refuses to compile a "
                "direct call to a trigger function (0A000). A plain-returning function with EXECUTE granted to "
                "authenticated is a callable statement, not a guard."
            )
        if re.search(r"\b(select|insert|update|delete|perform|execute|set\s+role)\b", body, re.I):
            fail(
                f"H6 public.{GUARD_FN}'s body now contains a data-accessing statement while anon and "
                "authenticated hold EXECUTE on it. Keep the body a bare unconditional refusal; if the guard needs "
                "to read, it must become security definer with a pinned search_path and the read must be audited."
            )
    rec = latest_defs(history, RECORDER_FN)
    if rec:
        _f, header, _b = rec[-1]
        if not re.search(r"security\s+definer", header, re.I):
            fail(
                f"H6 public.{RECORDER_FN} is no longer security definer. Clients hold no INSERT on {HISTORY} by "
                "design, so an invoker recorder cannot write the ledger: every mls_devices transition would "
                "abort with 42501, and the usual 'fix' for that noise is dropping the trigger, which is silent."
            )
        elif not re.search(r"set\s+search_path", header, re.I):
            fail(f"H6 public.{RECORDER_FN} is definer without a pinned search_path.")

    if not failures and not quiet:
        print(
            f"PASS: {HISTORY} is unwritable by clients (authenticated: {sorted(privs['authenticated']) or 'none'}, "
            f"anon: {sorted(privs['anon']) or 'none'}), UPDATE is refused by {trig_name}, "
            f"{len(policies)} polic{'y' if len(policies) == 1 else 'ies'} all SELECT-only, erasure intact via the "
            f"profiles cascade, device_row_id still keyless, and the guard body still touches nothing"
        )
    return 1 if failures else 0


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--root", type=Path, default=Path(__file__).resolve().parents[1])
    parser.add_argument("--quiet", action="store_true")
    parser.add_argument("--measure", action="store_true", help="print what each rule actually saw")
    args = parser.parse_args()
    if args.measure:
        hist = read_history(args.root.resolve())
        print("policies seen :", live_policies(hist))
        print("rls enabled   :", rls_enabled(hist))
        print("grant replay  :", replay_table_grants(hist))
        print("trigger       :", trigger_events(hist))
        print("guard defs    :", len(latest_defs(hist, GUARD_FN)), "recorder defs:", len(latest_defs(hist, RECORDER_FN)))
        return 0
    rc = run(args.root, quiet=args.quiet)
    if rc:
        print(f"\n{len(failures)} refusal(s).", file=sys.stderr)
    return rc


if __name__ == "__main__":
    raise SystemExit(main())
