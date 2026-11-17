#!/usr/bin/env python3
"""P02-038 gate: the MLS device directory has one ceiling, it refuses above it, and nothing else moved.

    python3 tools/verify-directory-fetch-bound.py [--report]

`20270118131600` adds a row bound to `get_mls_conversation_devices`. A migration whose whole job is "answer less
often when the answer would be too big" has three ways to be wrong, and none of them shows up as a syntax error:

1. **The bound is applied to the answer.** A `limit` on the returned set turns a directory read into a *prefix*,
   and this RPC's rows are the input to a membership decision — a device missing from a prefix is indistinguishable
   from a device that does not exist. The bound has to sit in front of the answer as a refusal, which is also what
   `tools/verify-mls-directory-completeness.py` D3 demands of this statement.
2. **The bound counts a different set than the one it returns.** A probe over a narrower predicate than the answer
   is a valve that opens on the wrong pressure; it passes every test that only checks "a refusal exists".
3. **The number lives in several places.** Two literals means one of them drifts. The ceiling must be defined once
   and referenced.

So this gate pins the shape of the refusal, compares the probe's `from/join/where` with the answer's, requires the
number to appear exactly once in the SQL that executes, and — because the read is borrowed from
`20270118124700` — requires the redefinition to be *additive*: every line of the original body has to still be
there, in order. The last check is also what keeps the two existing refusals (`EE401`, `EE007`) in front of the new
one, where the box needs them: an unauthenticated caller should not learn anything about a conversation's size.
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

NEW = "supabase/migrations/20270118131600_mls_directory_fetch_bound.sql"
ORIG = "supabase/migrations/20270118124700_mls_conversation_device_checkpoint.sql"
GROUPS = "supabase/migrations/20261015120800_group_photos_and_membership_events.sql"
LIFECYCLE = "supabase/migrations/20261114143610_mls_group_lifecycle.sql"
CLIENT = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/MlsDeviceDirectorySource.kt"
COORD = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt"

READ_FN = "get_mls_conversation_devices"
LIMIT_FN = "mls_directory_row_limit"
CEILING = 10000
ERROR_TEXT = "mls_directory_too_large"
ERROR_CODE = "EE035"
COLUMNS = ("user_id uuid", "device_id text", "key_version integer", "ciphersuite text",
           "signing_key_fingerprint text", "lifecycle text")
PREDICATE = ("from public.conversation_participants cp join public.mls_devices d on d.user_id = cp.user_id "
             "where cp.conversation_id = p_conversation_id")
ORDERING = "order by d.user_id, d.device_id, d.key_version desc"

SQL_COMMENT = re.compile(r"--[^\n]*")
KOTLIN_COMMENT = re.compile(r"/\*.*?\*/|//[^\n]*", re.S)


def read(root: Path, rel: str) -> str:
    path = root / rel
    return path.read_text(encoding="utf-8", errors="replace") if path.exists() else ""


def norm(text: str) -> str:
    """Lower-case, comments gone, whitespace collapsed — the level these bodies differ at legitimately."""
    return " ".join(SQL_COMMENT.sub(" ", text).lower().split())


def fn_stmt(text: str, name: str) -> str | None:
    """The last ``create [or replace] function public.<name>`` statement in *text*, comments stripped."""
    out: str | None = None
    for m in re.finditer(r"(?mi)^create (?:or replace )?function\s+(?:public\.)?" + re.escape(name) + r"\b", text):
        end = text.find("\n$$;", m.start())
        if end >= 0:
            out = SQL_COMMENT.sub(" ", text[m.start(): end + 4])
    return out


def body(stmt: str) -> str:
    start = stmt.find("as $$")
    return stmt[start + 5: stmt.rfind("$$;")] if start >= 0 else ""


def head(stmt: str) -> str:
    start = stmt.find("as $$")
    return stmt[:start] if start >= 0 else stmt


def line_list(text: str) -> list[str]:
    return [" ".join(line.split()) for line in SQL_COMMENT.sub(" ", text).splitlines() if line.strip()]


def count_occurrences(haystack: str, needle: str) -> int:
    return len(re.findall(re.escape(needle), haystack))


def check(root: Path) -> tuple[list[str], list[str]]:
    findings: list[str] = []
    notes: list[str] = []
    new_sql = read(root, NEW)
    orig_sql = read(root, ORIG)
    if not new_sql:
        # A missing file is a finding about this box, not a traceback: the migration, the client wording and
        # this gate's NEW constant all have to move together.
        findings.append(f"B0 {NEW} does not exist: if P02-038 was resolved a different way, this gate and its "
                        "reference to the file must be updated with it, not left red")
        return findings, notes
    if not orig_sql:
        findings.append(f"B0 the definition this migration redefines ({ORIG}) is missing; the additive-only "
                        "comparison cannot be made")

    new_limit = fn_stmt(new_sql, LIMIT_FN)
    new_read = fn_stmt(new_sql, READ_FN)
    orig_read = fn_stmt(orig_sql, READ_FN)
    if new_limit is None:
        findings.append(f"B1 {LIMIT_FN}() is not defined in {NEW}: the ceiling has to live in one function")
    if new_read is None:
        findings.append(f"B2 {READ_FN} is not redefined in {NEW}")
    if new_limit is None or new_read is None or orig_read is None:
        return findings, notes

    # --- B1 the ceiling is one function, returning one literal, documented with the box that needed it --------
    limit_norm = norm(new_limit)
    limit_body = norm(body(new_limit))
    if not re.fullmatch(r"select \d+", limit_body):
        findings.append(f"B1 {LIMIT_FN}'s body must be one literal ('select {CEILING}'), got: {limit_body}")
    elif int(limit_body.split()[-1]) != CEILING:
        findings.append(f"B1 {LIMIT_FN} returns {limit_body.split()[-1]}, but this gate exists to pin the "
                        f"derived {CEILING}; if the derivation changed, change this file's CEILING in the same "
                        "commit and re-derive the sentence in the roadmap")
    for attribute in ("language sql", "immutable", "set search_path = ''"):
        if attribute not in limit_norm:
            findings.append(f"B1 {LIMIT_FN} must declare {attribute!r} — it is called from a locked-search-path "
                            "definer function and its value must not be redefinable under a running query")
    if f"comment on function public.{LIMIT_FN}" not in new_sql:
        findings.append(f"B1 no `comment on function public.{LIMIT_FN}`: the number is only maintainable if the "
                        "catalog says where it came from")
    elif "p02-038" not in norm(new_sql.split(f"comment on function public.{LIMIT_FN}")[1][:700]):
        findings.append(f"B1 the comment on {LIMIT_FN} does not cite P02-038")

    # --- B2 the refusal is typed, unique, and named exactly as the docs promise --------------------------------
    read_norm = norm(body(new_read))
    # Compared in norm()'s space: lower-cased, whitespace collapsed. A needle typed in the SQL's own case here
    # would never match, and a check that can never match is worse than no check — it reads as a guarantee.
    refusal = f"raise exception '{ERROR_TEXT}' using errcode = '{ERROR_CODE.lower()}';"
    if refusal not in read_norm:
        findings.append(f"B2 the read must refuse with {refusal!r} (a bare raise would surface as a 500 and a "
                        "reused code would report someone else's problem)")
    owners = sorted(p.name for p in (root / "supabase/migrations").glob("*.sql")
                    if ERROR_CODE in p.read_text(encoding="utf-8", errors="replace").upper()
                    and p.name != Path(NEW).name)
    if owners:
        findings.append(f"B2 {ERROR_CODE} is already used by {', '.join(owners)} — MlsRemoteRejection resolves "
                        "(rpc, code) pairs, so a shared code reports the wrong problem to the user")

    # --- B3 the size check runs before the answer, and its probe is bounded too ---------------------------------
    probe_limit = f"limit public.{LIMIT_FN}() + 1"
    if probe_limit not in read_norm:
        findings.append(f"B3 the probe must be bounded by {probe_limit!r}: an unbounded count('*) is the same "
                        "work the box is trying to refuse, and without the +1 the ceiling and 'over the ceiling' "
                        "are the same number")
    if f"if directory_rows > public.{LIMIT_FN}() then" not in read_norm:
        findings.append(f"B3 the comparison must be `directory_rows > public.{LIMIT_FN}()` — comparing to a "
                        "literal, or using >=, moves the ceiling off its single definition or off by one row")
    if "select count(*) into directory_rows" not in read_norm:
        findings.append("B3 the probe must be `select count(*) into directory_rows`; anything else and the "
                        "refusal is not derived from the count of the answer")
    at_return = read_norm.find("return query")
    if at_return < 0:
        findings.append(f"B3 {READ_FN} no longer ends in a single `return query` — D3's 'one unbounded, "
                        "deterministically ordered statement' is now false, and this box may not be the reason")
    else:
        if read_norm.find(probe_limit) > at_return:
            findings.append("B3 the size probe runs after `return query` — the rows would already be on the wire")
        if at_return and "return query" in read_norm[at_return + 5:]:
            findings.append("B3 more than one `return query`: the answer is no longer one statement")

    # --- B4 the probe counts exactly what the read returns -----------------------------------------------------
    # Anchored on what follows each copy, not just on the copy: a probe that narrows the predicate one clause
    # before its `limit` still contains PREDICATE as a substring, and would guard a smaller set than it returns.
    probe_shape = re.compile(re.escape(PREDICATE) + r"\s+limit\s+public\." + re.escape(LIMIT_FN) + r"\(\)\s*\+\s*1\s*\)")
    answer_shape = re.compile(re.escape(PREDICATE) + r"\s+" + re.escape(ORDERING) + r";")
    positions = [m.start() for m in re.finditer(re.escape(PREDICATE), read_norm)]
    if len(positions) != 2:
        findings.append(f"B4 the directory predicate ({PREDICATE!r}) must appear exactly twice in the body — once "
                        f"in the probe, once in the answer — found {len(positions)}; a valve that counts another "
                        "query than the one it guards is worse than none")
    else:
        probe, answer = positions
        if probe > at_return or answer < at_return:
            findings.append("B4 the probe and the answer are not in the expected order around `return query`")
        probe_match = probe_shape.search(read_norm)
        if probe_match is None or probe_match.start() != probe:
            findings.append("B4 the probe's bound is not attached to the directory predicate itself — a "
                            "`limit` over a narrowed copy of the join counts rows the answer does not return")
        answer_match = answer_shape.search(read_norm)
        if answer_match is None or answer_match.start() != answer:
            findings.append(f"B4 the answer must run from {PREDICATE!r} straight into `{ORDERING};` — the "
                            "ordering is what makes a complete read comparable across calls (D3), and a clause "
                            "between the two means the two statements are no longer the same query")
        gap = read_norm[probe + len(PREDICATE):at_return]
        if probe_limit not in gap:
            findings.append("B4 the probe's predicate is not the one bounded by the ceiling — the bounded "
                            "statement is guarding something else")

    # --- B5 the answer itself is untouched: six columns, same order, no limit ----------------------------------
    new_head, orig_head = norm(head(new_read)), norm(head(orig_read))
    for column in COLUMNS:
        if column not in new_head:
            findings.append(f"B5 the returned column {column!r} is gone or renamed — the client's DTO decodes "
                            "these six by name")
    if new_head.replace("create or replace function", "create function") != \
            orig_head.replace("create or replace function", "create function"):
        findings.append("B5 the signature or function attributes changed: this box may not add an argument, "
                        "change `security definer`/`set search_path`, or reorder the returned table — a changed "
                        "return type would also need a drop, and a drop takes the grants with it")
    answer_sql = read_norm[at_return:]
    for trimming in (" limit ", " offset ", " fetch first ", " row_number()"):
        if trimming in answer_sql:
            findings.append(f"B5 the answer carries {trimming.strip()} — that is a partial read presented as "
                            "complete, which D1/D3 exist to refuse")
    if f"revoke all on function public.{READ_FN}" in new_sql or "drop function" in new_sql:
        findings.append(f"B5 {NEW} churns the ACL or drops a function: `create or replace` on an unchanged "
                        "signature keeps 20270118124700's grants, and a needless drop silently resets them")

    # --- B6 the number exists once in the executable SQL, and the factors it is derived from still exist --------
    if count_occurrences(norm(new_sql), str(CEILING)) != 1:
        findings.append(f"B6 {CEILING} must appear exactly once in the executable SQL of {NEW} (in "
                        f"{LIMIT_FN}); a second copy is the drift this gate is for")
    group_sql = norm(read(root, GROUPS))
    for write_path in ("invited_count + 1", "existing_member_count + new_member_count"):
        if f"if {write_path} > 100 then" not in group_sql:
            findings.append(f"B6 the participant cap on {write_path} is gone from its latest definition in "
                            f"{GROUPS}: the directory ceiling is 100 participants × 100 generations, so if that "
                            "cap moves, this ceiling has to be re-derived, not left behind")
    if "group_too_many_members' using errcode = 'mc015" not in group_sql:
        findings.append(f"B6 the participant cap no longer refuses `group_too_many_members` / MC015 in {GROUPS}")
    if not re.search(r"leaf_count between 1 and 150(?!\d)", norm(read(root, LIFECYCLE))):
        findings.append(f"B6 the leaf CHECK in {LIFECYCLE} is gone; it is the second measured factor behind the "
                        "size of a legal MLS group and this box cites it")

    # --- B7 the redefinition is additive: nothing the checkpoint file shipped was lost --------------------------
    orig_lines, new_lines = line_list(body(orig_read)), line_list(body(new_read))
    missing = [line for line in orig_lines if line not in new_lines]
    if missing:
        findings.append("B7 lines from 20270118124700's body are missing from the redefinition: "
                        + "; ".join(missing[:4]))
    added = [line for line in new_lines if line not in orig_lines]
    vocabulary = ("directory_rows", f"{LIMIT_FN}", "oversized", ERROR_TEXT, ERROR_CODE, "count(*)", "select 1",
                  "if ", "end if", "begin", "end", "public.conversation_participants", "public.mls_devices",
                  "p_conversation_id", "limit ", "from (")
    stray = [line for line in added if not any(word in line.lower() for word in vocabulary)]
    if stray:
        findings.append("B7 unexplained lines in the redefinition (this box does not own them): " + "; ".join(stray[:4]))
    notes.append(f"B7 body lines {len(orig_lines)} -> {len(new_lines)}; added: {len(added)}")

    # --- B8 reach: the client still refuses on a bad read, and cannot tune the ceiling --------------------------
    client = norm(read(root, CLIENT))
    if not client:
        findings.append(f"B8 {CLIENT} is unreadable, so the call site could not be checked")
    else:
        if f'"{READ_FN}"' not in client:
            findings.append(f"B8 the client no longer posts {READ_FN}: who reads the directory changed, and this "
                            "gate's assumptions about the refusal's consumer are then stale")
        if "p_conversation_id" not in client:
            findings.append(f"B8 the call site no longer sends the single {READ_FN} argument")
        if "directoryrowunrecognized" not in client:
            findings.append("B8 the client's row-level refusal (DirectoryRowUnrecognized) is gone: the ceiling is "
                            "only safe while an unparseable row is still a failed read rather than a dropped one")
    # A file-level grep for `AppResult.Failure ->` would be satisfied by any other branch in a 500-line
    # coordinator, which is not the claim being made. Walk the call sites, the way D4 of the completeness gate
    # does: the bound this box adds is only safe while every reader of this RPC treats a failed read as
    # "unavailable" and refuses, rather than as "no devices".
    coord_text = KOTLIN_COMMENT.sub(" ", read(root, COORD))
    sites = list(re.finditer(r"\.loadConversationDevices\(", coord_text))
    if not sites:
        findings.append(f"B8 {COORD} no longer calls loadConversationDevices, so who absorbs a refused directory "
                        "read is unknown and B7's 'the client fails closed' note is stale")
    for site in sites:
        window = coord_text[site.end(): site.end() + 700]
        arm = re.search(r"\bAppResult\.Failure\s*->", window)
        if arm is None:
            findings.append(f"B8 a loadConversationDevices call site in {COORD} has no AppResult.Failure arm "
                            "within 700 characters: the ceiling is a refusal, and a refusal nobody handles is a "
                            "crash or a silent empty set")
            continue
        if not re.search(r"\breturn\b", window[arm.start(): arm.start() + 220]):
            findings.append(f"B8 a loadConversationDevices failure arm in {COORD} does not refuse: "
                            "EE035 must reach the wire as 'directory unavailable', never as 'directory empty'")
    kotlin_hits = sorted(str(p.relative_to(root)) for p in root.glob("*/**/*.kt")
                         if LIMIT_FN in p.read_text(encoding="utf-8", errors="replace")
                         or ERROR_CODE in p.read_text(encoding="utf-8", errors="replace"))
    if kotlin_hits:
        findings.append("B8 Kotlin now references the ceiling or the refusal code (" + ", ".join(kotlin_hits[:3]) +
                        ") — either the client is tuning a server-side bound, or a Gradle result is owed for this "
                        "box and none is recorded")
    return findings, notes


def facts(root: Path) -> dict:
    stmt = fn_stmt(read(root, NEW), READ_FN) or ""
    limit = fn_stmt(read(root, NEW), LIMIT_FN) or ""
    body_lines = line_list(body(stmt))
    return {
        "ceiling": re.search(r"select (\d+)", norm(body(limit))).group(1) if limit else "(missing)",
        "read_body_lines": len(body_lines),
        "predicate_copies": norm(body(stmt)).count(PREDICATE),
        "original_body_lines": len(line_list(body(fn_stmt(read(root, ORIG), READ_FN) or ""))),
    }


def main(argv: list[str]) -> int:
    root = Path(__file__).resolve().parent.parent
    report = "--report" in argv
    if report:
        info = facts(root)
        for key, value in info.items():
            print(f"  {key}: {value}")
        print(f"  admitted limit: nothing in a static check can measure what PostgREST puts on the wire for a "
              f"refused {READ_FN} — tools/p02-038-tests/ counts rows and byte width; this file checks shape")
        return 0
    findings, notes = check(root)
    for note in notes:
        print(f"note: {note}")
    if findings:
        for finding in findings:
            print(f"FINDING: {finding}")
        print(f"FAIL: P02-038 — {len(findings)} finding(s)")
        return 1
    print(f"PASS: P02-038 — the MLS device directory answers up to {CEILING} rows and refuses EE035 above them, "
          "the probe counts exactly the set it guards, the ceiling lives in one immutable function whose value is "
          "derived from the caps the schema already enforces, and every line the redefinition added is about the "
          "bound")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
