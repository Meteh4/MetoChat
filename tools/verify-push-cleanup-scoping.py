#!/usr/bin/env python3
"""P02-028 gate: the push target of a device signed out elsewhere goes with its session, and the delta is only that.

    python3 tools/verify-push-cleanup-scoping.py [--report]

Two things are easy to get wrong in a migration like `20270118131500`, and a prose review catches neither:

1. **The binding is a claim about the request, not an argument.** If `register_device_token` took a
   `p_session_id`, the client could name any session — and a device could then be unsubscribed from notifications
   by a caller with no relation to it. The value must come from `public.current_auth_session_id()`, which reads the
   token's own claim, and both sides of the upsert must use the same reading.
2. **Two of the functions touched here are somebody else's revoke path.** `revoke_device_session` and
   `revoke_other_device_sessions` are the security functions of ADR 0038: they kill the refresh-token family, they
   delete GoTrue's session row, they hold a locking read, and the second one's integer is *decoded by the app* as
   "sessions ended". A cleanup bolted onto them has to leave all of that exactly as it was, and that is not a claim
   you can eyeball in a 60-line body.

So the middle check here is a diff, not a grep: each modified function's body is compared with its previous
definition in the chain, and every changed hunk has to be about the push cleanup (`session_id`, `push_removed`,
`device_tokens`) or the return type that carries it. A silent edit to the credential kill, the `for update`, or the
meaning of `revoke_other_device_sessions`' number turns this red — which is the same bargain P02-039 struck for
`revoke_mls_device`, one box later.
"""

from __future__ import annotations

import difflib
import re
import sys
from pathlib import Path

NEW = "supabase/migrations/20270118131500_push_registration_session_binding.sql"
NOTIFY = "supabase/migrations/20261016120000_notifications.sql"
SESSIONS = "supabase/migrations/20261101120000_device_sessions.sql"

REGISTER = "register_device_token"
UNREGISTER = "unregister_device_token"
REVOKE_ONE = "revoke_device_session"
REVOKE_OTHERS = "revoke_other_device_sessions"
MLS_FILE_MENTIONS = ("revoke_mls_device",)  # must NOT be redefined here: P02-039 owns that body
CLIENT = "core/network/src/commonMain/kotlin/com/metoly/metochat/core/network/notification/" \
         "SupabaseNotificationRemoteDataSource.kt"
CLIENT_SESSIONS = "core/network/src/commonMain/kotlin/com/metoly/metochat/core/network/user/" \
                  "SupabaseDeviceSessionRemoteDataSource.kt"

# Lines a hunk may contain without this gate objecting: the cleanup itself, and the result it reports.
# The vocabulary this box is allowed to introduce. Every line the migration adds to, or drops from, one of the four
# borrowed functions has to be explainable by it — with the understanding that a line *mentioning* device_tokens is
# not thereby licensed to do anything: C5 pins the exact scoped statements, so an "unscoped delete from device_tokens"
# hiding in the delta is refused there. The division is deliberate: C6 asks "is this change about this box", C5 asks
# "does it still say what the box promised".
ALLOWED_IN_DELTA = ("session_id", "push_removed", "device_tokens", "row_count", "get diagnostics", "removed",
                    "return 0", "auth_session_id", "current_session_id", "is distinct from", "is not null",
                    "t.user_id = me", "excluded.session_id", "returns integer", "push registrations")

SQL_COMMENT = re.compile(r"--[^\n]*")


def read(root: Path, rel: str) -> str:
    path = root / rel
    return path.read_text(encoding="utf-8", errors="replace") if path.exists() else ""


def statements(text: str) -> dict[str, str]:
    """``function name -> full create statement``, last definition winning, comments kept out.

    Slicing on the `create or replace function` keyword and the terminating `$$;` is the same narrow trick the
    sibling guards use: enough for these files (every body is dollar-quoted, one function per statement) and it
    refuses to pretend to be a Postgres parser.
    """
    out: dict[str, str] = {}
    for chunk in re.split(r"(?m)^(?=create (?:or replace )?function)", text)[1:]:
        end = chunk.find("\n$$;")
        if end < 0:
            continue
        head = re.match(r"create (?:or replace )?function\s+([\w.]+)\s*\((.*?)\)", chunk, re.S | re.I)
        if not head:
            continue
        name = head.group(1).split(".")[-1]
        out[name] = SQL_COMMENT.sub("", chunk[: end + 4])
    return out


def body(stmt: str) -> str:
    """The dollar-quoted body, comment-free, with trailing whitespace per line removed."""
    parts = stmt.split("$$")
    inner = parts[1] if len(parts) > 1 else ""
    return "\n".join(line.rstrip() for line in SQL_COMMENT.sub("", inner).strip().splitlines())


def signature(stmt: str) -> str:
    """Arguments and return type, with `or replace` normalised away.

    A successor file always says `create or replace function`; comparing the literal first line would report a move
    for every redefinition in the repository's history, which is noise that trains a reader to ignore the rule.
    """
    head = re.sub(r"\s+", " ", stmt.split("\n")[0].strip().replace("create or replace function", "create function"))
    rets = re.search(r"returns\s+\w+", stmt, re.I)
    return f"{head} {rets.group(0).lower() if rets else 'returns ???'}"


def unexplained_lines(old: str, new: str) -> list[str]:
    """Lines the delta added or dropped that nothing in this box's vocabulary explains.

    Hunk-level comparison was the first draft and it is too forgiving: difflib merges a nearby insertion into the
    same `replace` opcode as the real delta, so an unrelated statement slipped in beside the cleanup rides along.
    Comparing line multisets does not.
    """
    old_lines, new_lines = old.splitlines(), new.splitlines()
    remaining_old, remaining_new = list(old_lines), list(new_lines)
    for line in old_lines:
        if line in remaining_new:
            remaining_new.remove(line)
    for line in new_lines:
        if line in remaining_old:
            remaining_old.remove(line)

    def core(line: str) -> str:
        return line.strip().rstrip(",;").rstrip(")").strip()

    bad = []
    for line in remaining_new:
        stripped = line.strip()
        if stripped and not any(tok in stripped for tok in ALLOWED_IN_DELTA):
            bad.append(f"added line {stripped[:70]!r}")
    for line in remaining_old:
        stripped = line.strip()
        if not stripped or any(tok in stripped for tok in ALLOWED_IN_DELTA):
            continue
        # A line that merely *grew* is not a semantic change: `values (me, np, nt)` becoming
        # `values (me, np, nt, public.current_auth_session_id())` has to be allowed, or the rule would demand that
        # every modified line repeat a keyword and get rewritten until it means nothing.
        if any(core(line) and core(line) in core(other) for other in remaining_new):
            continue
        bad.append(f"removed line {stripped[:70]!r}")
    return bad


def facts(root: Path) -> dict:
    new = read(root, NEW)
    return {
        "new": new,
        "new_funcs": statements(new),
        "notify_funcs": statements(read(root, NOTIFY)),
        "sessions_funcs": statements(read(root, SESSIONS)),
        "new_lower": new.lower(),
    }


def check(root: Path) -> tuple[list[str], list[str]]:
    red: list[str] = []
    notes: list[str] = []
    fx = facts(root)
    new, nf = fx["new"], fx["new_funcs"]

    if not new:
        return ([f"C0: {NEW} is missing or empty. Either the box was reverted — in which case `device_tokens` has "
                 "no session binding again and a device signed out from another phone keeps receiving previews — or "
                 "the file moved, and this gate, the roadmap box and the witness in tools/p02-028-tests/ all point "
                 "at the old path."], [])

    # --- C1 the column: nullable, commented, no foreign key, no index -------------------------
    adds = re.findall(r"alter table public\.device_tokens[\s\S]*?;", new, re.I)
    if len(adds) != 1:
        red.append(f"C1: expected exactly one `alter table public.device_tokens` in {NEW}, found {len(adds)}.")
    else:
        ddl = adds[0]
        if "session_id uuid" not in ddl.replace("  ", " ").replace("\n", " ").lower().replace("session_id  uuid", "session_id uuid"):
            red.append("C1: the added column is not the plain `session_id uuid` this box settled on.")
        if re.search(r"not\s+null", ddl, re.I):
            red.append("C1: `session_id` is NOT NULL. Rows written before this column exist cannot be backfilled "
                       "honestly — a migration that fills them with the caller's session binds other devices' rows "
                       "to it, and the next revocation unsubscribes a device that never left.")
        if re.search(r"references\s+auth\.sessions", new, re.I):
            red.append("C1: a foreign key to auth.sessions reappeared. GoTrue deletes rows of that table for "
                       "reasons that are not a revocation decision; a cascade here would unsubscribe devices on "
                       "them. The delete belongs in the two functions whose job is to end access.")
    if re.search(r"create\s+index[^\n]*device_tokens", new, re.I):
        red.append("C2: an index on device_tokens was added. The deletes lead on user_id, which "
                   "device_tokens_user_id_idx already covers, on a table with one row per installation; the cost "
                   "lands on every registration refresh instead.")

    # --- C3 registration binds from the request, not from an argument -------------------------
    reg = nf.get(REGISTER, "")
    if not reg:
        red.append(f"C3: {REGISTER} is not redefined in {NEW} — nothing writes the binding.")
    else:
        if "public.current_auth_session_id()" not in reg:
            red.append(f"C3: {REGISTER} must read the session from public.current_auth_session_id(); an argument "
                       "would let the caller name any session it likes.")
        if "session_id = excluded.session_id" not in reg:
            # A count of mentions would not do: `values (…, public.current_auth_session_id())` already contains
            # "session_id" twice, so the first version of this rule passed a body that never rebinds on conflict.
            red.append(f"C3: {REGISTER} writes the binding on insert but not in its `on conflict … do update` "
                       "clause. A device that changes hands then keeps the previous owner's binding, and revoking "
                       "that owner unsubscribes an installation that is now somebody else's.")
        if re.search(r"p_session_id", new, re.I):
            red.append(f"C3: a p_session_id argument appeared on {REGISTER}. That is the client supplying the "
                       "binding, which is the thing this box exists not to trust.")
        old_reg = fx["notify_funcs"].get(REGISTER, "")
        if signature(old_reg) != signature(reg):
            red.append(f"C3: {REGISTER}'s signature or return type moved: was `{signature(old_reg)}`, now "
                       f"`{signature(reg)}`. The client sends (p_platform, p_token) and decodes nothing; the "
                       "shape it has no opinion about is the one this file must keep.")

    # --- C4 unregistration answers ---------------------------------------------
    unw = nf.get(UNREGISTER, "")
    if "returns integer" not in unw:
        red.append(f"C4: {UNREGISTER} is not `returns integer` — 'result-bearing' is the acceptance's second half, "
                   "and void cannot carry it.")
    if "get diagnostics removed = row_count" not in unw:
        red.append(f"C4: {UNREGISTER} does not count what it deleted (`get diagnostics … row_count`), so it "
                   "answers with a guess.")
    if re.search(r"return;", unw):
        red.append(f"C4: a bare `return;` survived in {UNREGISTER}. The short-token path must answer `return 0;`: "
                   "silence and 'nothing matched' are different facts and were the same one.")
    if "token = normalized_token" not in unw or "user_id = me" not in unw:
        red.append(f"C4: {UNREGISTER}'s delete is no longer scoped by token *and* user_id = me — scoping to the "
                   "caller's account is what makes it safe for a definer to run.")

    # --- C5 the two revoke paths, and what they must not disturb -------------------------------
    one = nf.get(REVOKE_ONE, "")
    others = nf.get(REVOKE_OTHERS, "")
    for name, bodytxt, expect in (
        (REVOKE_ONE, one, r"delete from public\.device_tokens t\s+where t\.user_id = me\s+and t\.session_id = target\.auth_session_id"),
        (REVOKE_OTHERS, others, r"delete from public\.device_tokens t\s+where t\.user_id = me\s+and t\.session_id is not null\s+and t\.session_id is distinct from current_session_id"),
    ):
        if not bodytxt:
            red.append(f"C5: {name} is not redefined in {NEW}, so a device ended there keeps its push target.")
            continue
        if not re.search(expect, bodytxt, re.I | re.S):
            red.append(f"C5: {name}'s delete is not the scoped statement this box settled on "
                       "(user_id = me, and the session this call is ending).")
    if one:
        for must, why in (
            ("for update", "the locking read that makes two concurrent revocations of one device serialize"),
            ("MC029", "the refusal that a row which is not a live session of the caller is not revoked quietly"),
            ("return push_removed", "the count this function now answers with"),
        ):
            if must not in one:
                red.append(f"C5: revoke_device_session lost `{must}` — {why}.")
    if others:
        if "return revoked_count;" not in others:
            red.append(f"C5: {REVOKE_OTHERS} no longer returns revoked_count. Its integer is decoded by the app as "
                       "'sessions ended'; redefining what a decoded number counts is how a UI starts lying.")
        if "select count(*) into revoked_count from ended" not in others:
            red.append(f"C5: {REVOKE_OTHERS}'s revoked_count is no longer fed by the sessions it ended.")

    # --- C6 the diff rule: the delta is the delta, nothing else --------------------------------
    for name, old_src, new_src in (
        (REGISTER, fx["notify_funcs"], nf),
        (UNREGISTER, fx["notify_funcs"], nf),
        (REVOKE_ONE, fx["sessions_funcs"], nf),
        (REVOKE_OTHERS, fx["sessions_funcs"], nf),
    ):
        old_stmt, new_stmt = old_src.get(name, ""), new_src.get(name, "")
        if not old_stmt or not new_stmt:
            continue  # absence is already reported above
        for line in unexplained_lines(body(old_stmt), body(new_stmt)):
            red.append(f"C6: {name} changed something unrelated to push cleanup against its previous definition — "
                       f"{line}. Split that into its own migration, where its own risk can be reviewed.")

    # --- C7 reach: no new client surface, and not this file's business ------------------------
    for grant in re.finditer(r"(grant|revoke)[^\n]*device_tokens[^\n]*", new, re.I):
        red.append(f"C7: {NEW} changes who can reach device_tokens ({grant.group(0).strip()[:70]}). A column "
                   "added for server-side cleanup must not move the client surface.")
    for name in MLS_FILE_MENTIONS:
        # A definition, not a mention: this file's own header names revoke_mls_device to explain what it leaves
        # alone, and a rule that fired on that would be quietly rewritten into nothing the next time someone
        # documents a boundary.
        if re.search(r"create\s+or\s+replace\s+function\s+public\." + name + r"\s*\(", new, re.I):
            red.append(f"C7: this file redefines public.{name}. The MLS key-retirement path is P02-039's; taking "
                       "it from a push migration would mean two guards own one body.")
    kotlin = read(root, CLIENT)
    if kotlin == "":
        red.append(f"C7: {CLIENT} is not readable, so the claim that the client ignores these RPCs cannot be "
                   "checked and the return-type change is unverified.")
    else:
        call = re.search(r"unregister_device_token([\s\S]{0,240}?)(?=\n\s*\}|\n\s*override|\n\s*/\*)", kotlin)
        if not call or "p_token" not in call.group(1):
            red.append("C7: the client's unregister call no longer looks like the one-argument `p_token` call this "
                       "box measured, so the scoping assumptions above need re-reading.")
        if re.search(r"unregister_device_token[\s\S]{0,240}?\.decode", kotlin) or \
           re.search(r"revoke_device_session[\s\S]{0,240}?\.decode", read(root, CLIENT_SESSIONS)):
            red.append("C7: a caller now decodes the number these RPCs return. That is the point of the change, so "
                       "it is allowed — but it turns a server-side count into product state, which is a decision "
                       "with its own acceptance: update this box (and the roadmap's 'the count is currently for the "
                       "server, the witness and support' sentence) instead of letting it arrive as a rename.")

    # --- C8 the drop discipline: a return type cannot be replaced in place ---------------------
    # Postgres refuses `create or replace function` that changes a return type, so the two functions this box makes
    # answer with a number are dropped and created — and a drop takes the function's ACL and comment with it. Each
    # half of that has its own failure mode: forgetting the drop fails the migration on the way to the project, and
    # forgetting the re-grant leaves every client with `42883` on an RPC it called for a year.
    moved = [(REGISTER, fx["notify_funcs"]), (UNREGISTER, fx["notify_funcs"]),
             (REVOKE_ONE, fx["sessions_funcs"]), (REVOKE_OTHERS, fx["sessions_funcs"])]
    for name, prev in moved:
        old_stmt, new_stmt = prev.get(name, ""), nf.get(name, "")
        if not old_stmt or not new_stmt:
            continue
        old_ret = re.search(r"returns\s+(\w+)", old_stmt, re.I)
        new_ret = re.search(r"returns\s+(\w+)", new_stmt, re.I)
        changed = (old_ret and new_ret and old_ret.group(1).lower() != new_ret.group(1).lower())
        dropped = re.search(rf"drop\s+function\s+if\s+exists\s+public\.{name}\s*\(", new, re.I)
        recreated = re.search(rf"^create\s+function\s+public\.{name}\s*\(", new, re.I | re.M)
        if changed and not (dropped and recreated):
            red.append(f"C8: {name}'s return type moved to {new_ret.group(1)} without `drop function if exists` "
                       "and a plain `create function`. Postgres rejects `create or replace function` that changes a "
                       "return type — this migration would fail on the way to the project, not after it.")
        if not changed and dropped:
            red.append(f"C8: {name} is dropped although its return type did not move. A needless drop silently "
                       "resets its ACL and its comment, which is a privilege change disguised as a cleanup.")
        if dropped:
            args = re.search(rf"drop\s+function\s+if\s+exists\s+public\.{name}\s*\(([^)]*)\)", new, re.I)
            sig = re.escape(args.group(1)) if args else "[^)]*"
            for stmt, why in (
                (rf"revoke\s+execute\s+on\s+function\s+public\.{name}\s*\({sig}\)\s+from\s+public,\s*anon",
                 "the PUBLIC/anon revoke"),
                (rf"grant\s+execute\s+on\s+function\s+public\.{name}\s*\({sig}\)\s+to\s+authenticated",
                 "the grant to authenticated"),
            ):
                if not re.search(stmt, new, re.I):
                    red.append(f"C8: {name} is dropped but {why} is not re-applied afterwards. The function would "
                               f"exist with the default privileges of the schema, and the client that calls it "
                               f"would meet 42883. ({NEW})")
            if name == REVOKE_ONE and not re.search(r"comment on function public\.revoke_device_session", new, re.I):
                red.append(f"C8: {name} lost its ADR 0038 comment to the drop and did not get it back. The comment "
                           "is what a reader of `\d` finds, and it described the credential kill this function "
                           "still performs.")

    notes.append(f"{NEW}: {len(nf)} function(s) redefined; column added with a comment, no FK, no index")
    notes.append("diff-checked against the previous definitions of " + ", ".join(
        n for n in (REGISTER, UNREGISTER, REVOKE_ONE, REVOKE_OTHERS)))
    return red, notes


def main(argv: list[str]) -> int:
    root = Path(__file__).resolve().parent.parent
    fx = facts(root)
    if "--report" in argv:
        print(f"# {NEW} — generated from the repository; see the module docstring for the rules.")
        print("#")
        for name in (REGISTER, UNREGISTER, REVOKE_ONE, REVOKE_OTHERS):
            old = (fx["notify_funcs"] if name in (REGISTER, UNREGISTER) else fx["sessions_funcs"]).get(name, "")
            new = fx["new_funcs"].get(name, "")
            moved = "signature unchanged" if signature(old) == signature(new) else \
                f"now {signature(new).split()[-1]}"
            print(f"# {name:28s} {len(body(old).splitlines()):3d} -> {len(body(new).splitlines()):3d} body lines;"
                  f" {moved}")
        print("#")
        print("# What this file cannot check: that the count is *shown* to anyone. The Kotlin callers of both RPCs")
        print("# discard the body (measured, C7), so the number is currently for the server, the witness and support.")
        return 0

    red, notes = check(root)
    for line in notes:
        print(f"  · {line}")
    if red:
        for line in red:
            print(f"FAIL: P02-028 — {line}", file=sys.stderr)
        return 1
    print("PASS: P02-028 — device_tokens remembers the session that registered it, both session-revocation paths "
          "remove the departing device's push row scoped to the caller's account, unregister and revoke answer with "
          "counts, and every line that moved in the three borrowed functions is about this cleanup")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
