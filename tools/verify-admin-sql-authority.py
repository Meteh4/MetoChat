#!/usr/bin/env python3
"""P04-012 gate: who may submit a commit, read out of the function body that decides it.

    python3 tools/verify-admin-sql-authority.py [--report]

The box asks for a server-side check of who may submit commits/proposals on behalf of the conversation, with the
acceptance that "RLS/RPC prevents an ordinary member from forging an admin mutation, while clients still verify the
MLS-level transition". Measured, the Delivery Service has **no admin concept on this path at all**: the commit RPC
derives authority from participation plus the sender's own active device and binds the payload to its own hash.
It checks the sender-claimed prior-epoch/target adjacency as shape, but orders accepted rows only by the DS-assigned
`commit_seq`; it must not hard-gate on uninspected event epochs. That is a real answer to the box, and it is only
defensible while the body still says so, so the rules read the body rather than a summary:

* R1 — each of the four commit-path functions must still be defined by a migration, SECURITY DEFINER with a pinned
  `search_path`, and `revoke … from anon` must appear for it (no anonymous path in).
* R2 — the authority chain in `accept_mls_group_commit` is checked **inside its own body**: the membership test, the
  own-device-active test, the sha256 binding, sender-claim adjacency, DS sequence allocation, the 150-leaf ceiling
  and the size bound. A gate that searched the whole file would pass while the checks sat in a *different* function.
  The winning body must not compare a new claimed epoch against `max(e.epoch) + 1`.
* R3 — the document may not claim a server-side admin/owner check: the tree contains no `users.role` or admin
  predicate on this path, and §0.1 forbids inferring a privilege from an account column. The honest sentence — that
  the DS is content-agnostic and the semantic decision is MLS-side — is required instead.
* R4 — the client half: `MlsRemoteRejection.kt`'s (function, code) table must still name the pairs the document
  lists, and the document's table must equal the derivation.
* R5 — the claim that the RPC is the only write path holds only while the two commit-event tables have no policy of
  their own: `create policy … on … mls_group_commit_events` appearing anywhere is a finding against this document.
* R6 — live read-back is data, marked `mode = read-only`, and the scope admission ("no Gradle") is required.

Run from the repository root; everything is derived from `supabase/migrations/` and `core/`.
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

DOC = "docs/qa/p04-012-admin-sql-authority.md"
MIG = "supabase/migrations"
REJECT = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsRemoteRejection.kt"
COMMIT_RPC = "accept_mls_group_commit"
FUNCS = ["accept_mls_group_commit", "acknowledge_mls_group_commit", "commit_mls_message",
         "get_mls_group_commit_events"]
COMMIT_TABLES = ["mls_group_commit_events", "mls_group_commit_acknowledgements"]
# (label, must-appear-in-body) — the authority chain, in the order the RPC applies it.
BODY_CHECKS = [
    ("membership", re.compile(r"conversation_participants\s+cp\b[\s\S]{0,400}?c\.group_e2ee_enabled")),
    ("own active device", re.compile(r"mls_devices\s+d\b[\s\S]{0,200}?d\.user_id\s*=\s*me[\s\S]{0,120}?lifecycle\s*=\s*'active'")),
    ("hash binding", re.compile(r"sha256\s*\(\s*decoded_commit\s*\)")),
    ("sender-claim adjacency", re.compile(r"p_epoch\s*<>\s*p_claimed_prior_epoch\s*\+\s*1")),
    ("DS sequence allocation", re.compile(r"max\s*\(\s*e\.commit_seq\s*\)\s*,\s*0\s*\)\s*\+\s*1")),
    ("leaf ceiling", re.compile(r">\s*150\b")),
    ("size bound", re.compile(r">\s*6000000\b")),
]
UNINSPECTED_EPOCH_HARD_GATE = re.compile(r"max\s*\(\s*e\.epoch\s*\)", re.I)
# Quoted from the live read-back of the same function (measured 2026-11-16, read-only catalog query).
LIVE_PIN = {
    "mode": "read-only",
    "measured": "2026-11-16",
    "project_ref": "wflcfgmqwymgqnuuxwqc",
    "mls_tables": "10",
    "rls_on": "10",
    "commit_table_policies": "0",
    "commit_path_functions": "4",
    "definer": "true",
    "search_path_pinned": "true",
    "anon_exec": "false",
    "auth_exec": "true",
}


def migration_files(root: Path) -> list[Path]:
    return sorted((root / MIG).glob("*.sql"))


def bodies(root: Path) -> dict[str, str]:
    """The *winning* (last textual) definition of each commit-path function, body included.

    Scanned by hand rather than by one regex: the migration files use `$$` for some functions and `$function$` for
    others, so a pattern that hard-codes one tag silently returns nothing (measured: it did, on the first run, and
    three of the four functions looked undefined). The scan takes the opening dollar-quote it actually finds and the
    next identical closing tag.
    """
    out: dict[str, str] = {}
    for path in migration_files(root):
        text = path.read_text(encoding="utf-8", errors="ignore")
        lowered = text.lower()
        for name in FUNCS:
            start = lowered.find(f"create or replace function public.{name}(")
            while start != -1:
                open_tag = re.compile(r"\$[a-zA-Z_]*\$").search(text, text.find("as", start))
                if not open_tag:
                    break
                close = text.find(open_tag.group(0), open_tag.end())
                if close == -1:
                    break
                out[name] = text[start:close + len(open_tag.group(0))]
                start = lowered.find(f"create or replace function public.{name}(", close)
    return out


def table_policy_count(root: Path) -> dict[str, int]:
    counts = {t: 0 for t in COMMIT_TABLES}
    for path in migration_files(root):
        text = path.read_text(encoding="utf-8", errors="ignore")
        for m in re.finditer(r"create\s+policy\b[\s\S]{0,200}?\bon\s+(?:public\.)?(\w+)", text, re.I):
            if m.group(1) in counts:
                counts[m.group(1)] += 1
    return counts


def client_codes(root: Path) -> list[tuple[str, str]]:
    path = root / REJECT
    if not path.exists():
        return []
    out = []
    for m in re.finditer(r"(\w+)\(\s*\"(accept_mls_group_commit|commit_mls_message|get_mls_group_commit_events|acknowledge_mls_group_commit)\"\s*,\s*\"(E\w{4})\"",
                         path.read_text(encoding="utf-8", errors="ignore")):
        out.append((m.group(2), m.group(3)))
    return sorted(set(out))


def live_pin(text: str) -> dict[str, str]:
    out = {}
    for line in text.splitlines():
        m = re.match(r"\s*(\w+)\s*=\s*(.+?)\s*$", line)
        if m:
            out[m.group(1)] = m.group(2)
    return out


def statements(text: str) -> list[str]:
    """Semicolon-separated statements with comment lines removed.

    Splitting on `;` rather than matching a regex across the file is what makes the grant derivation honest: the
    first version let `[^;]*` walk from an unrelated `grant execute` two lines above into a `revoke` line, and
    reported `anon` as still holding execute on a read path the live catalog says it does not.
    """
    out = []
    for chunk in re.split(r";\s*(?:\n|$)", text):
        body = "\n".join(l for l in chunk.splitlines() if not l.lstrip().startswith("--")).strip()
        if body:
            out.append(body)
    return out


def effective_grants(root: Path, name: str) -> tuple[bool, bool]:
    """Replay the chain's revoke/grant statements for `public.<name>`; returns (anon_exec, authenticated_exec).

    Postgres creates functions with `EXECUTE` granted to PUBLIC, so the starting state is (True, True); a
    `create or replace function` preserves the existing ACL, which is why the redaction migration that last rewrites
    `get_mls_group_commit_events` may legitimately say nothing about grants. The rule therefore derives the *final*
    state across all files in order — the first version asked whether the last defining file contained a revoke, and
    reported a correctly restricted read path as open because the revoke lived one migration earlier.
    """
    anon, auth = True, True
    for path in migration_files(root):
        for stmt in statements(path.read_text(encoding="utf-8", errors="ignore")):
            m = re.match(r"(revoke|grant)\s+(?:all|execute)\s+on\s+function\s+([\s\S]+)", stmt, re.I)
            if not m or not re.search(rf"\bpublic\.{name}\b", m.group(2), re.I):
                continue
            verb, tail = m.group(1).lower(), m.group(2)
            if re.search(r"\b(from|to)\s+public\b", tail, re.I):
                # `from public` / `to public` is the whole-role case; PUBLIC covers anon and authenticated both.
                anon = auth = (verb == "grant")
            for role in ("anon", "authenticated"):
                hit = re.search(rf"\b(from|to)\b[^,;]*\b{role}\b", tail, re.I)
                if hit:
                    value = hit.group(1).lower() == "to"
                    if role == "anon":
                        anon = value
                    else:
                        auth = value
    return anon, auth


def check(root: Path) -> tuple[list[str], list[str]]:
    findings: list[str] = []
    notes: list[str] = []
    doc_path = root / DOC
    if not doc_path.exists():
        return [f"{DOC} is missing; the box has no written answer to check"], notes
    doc = doc_path.read_text(encoding="utf-8")
    flat = " ".join(doc.split())
    fn_bodies = bodies(root)

    # R1 — definition shape of every commit-path function.
    for name in FUNCS:
        body = fn_bodies.get(name, "")
        if not body:
            findings.append(f"R1: no migration defines `public.{name}` — the doc's chain cannot be checked against a "
                            f"function that does not exist; re-derive before editing the document")
            continue
        if not re.search(r"security\s+definer", body, re.I):
            findings.append(f"R1: `public.{name}` is no longer SECURITY DEFINER — with zero policies on the commit "
                            f"tables this RPC is the only write path, and an invoker-side body inherits the caller's "
                            f"rights")
        # `set search_path = ''` in the migration file, `SET search_path TO ''` in `pg_get_functiondef`; the first
        # run of this gate accepted only the rendered form and reported four unpinned functions in a tree where
        # every one of them pins it. Both spellings are accepted, nothing else is.
        if not re.search(r"set\s+search_path\s*(?:to|=)\s*(?:''|pg_catalog)", body, re.I):
            findings.append(f"R1: `public.{name}` has no pinned `search_path` — a definer body without one lets the "
                            f"caller decide what `conversation_participants` means")
        anon, auth = effective_grants(root, name)
        if anon:
            granted = False
            findings.append(f"R1: `public.{name}` ends the migration chain executable by `anon` — {DOC} pins "
                            f"`anon_exec = false`, and only a revoke that is never re-granted makes that true")
        if not auth:
            findings.append(f"R1: `public.{name}` ends the chain with no `authenticated` execute grant, which "
                            f"contradicts the client call sites this document describes")

    # R2 — the authority chain, inside the body that enforces it.
    body = fn_bodies.get(COMMIT_RPC, "")
    for label, rx in BODY_CHECKS:
        if body and not rx.search(body):
            findings.append(f"R2: `public.{COMMIT_RPC}` no longer contains the {label} check in its own body — that "
                            f"is the guard the acceptance is about, and {DOC} still describes it")
        if body:
            # A check that moved to a *different* function in the same migration is not the same guarantee.
            for other, other_body in fn_bodies.items():
                if other != COMMIT_RPC and rx.search(other_body) and not rx.search(body):
                    notes.append(f"{label} now lives in `{other}` rather than `{COMMIT_RPC}`")
    if body and UNINSPECTED_EPOCH_HARD_GATE.search(body):
        findings.append(
            f"R2: `public.{COMMIT_RPC}` again hard-gates on `max(e.epoch)` even though the DS cannot inspect "
            "MLS validity; sender-claimed epochs must not replace the DS-assigned commit sequence as ordering truth"
        )

    # R3 — no invented admin authority, and the honest sentence instead.
    role_words = re.compile(r"users\.role|role\s*=\s*'admin'|is_admin|admin_user_id", re.I)
    deny = re.compile(r"\b(no|not|never|without|cannot|nothing|forbids|refuses)\b", re.I)
    # Sentence-scoped, because the honest sentences in this document name those very columns to say they are absent.
    # A whole-document "does the file contain a negation" escape hatch was too wide: the first mutation still passed
    # on the unrelated phrase "no admin concept" four lines away.
    for sentence in re.split(r"(?<=[.!?])\s+", flat):
        if role_words.search(sentence) and not deny.search(sentence):
            findings.append(f"R3: {DOC} states a role/admin column as an authority source where the measured chain "
                            f"has none (the body words are participation + own active device, and §0.1 forbids "
                            f"inferring a privilege from an account column) — offending sentence: \"{sentence[:110]}"
                            f"\"")
            break
    if not re.search(r"content-agnostic|no admin concept|admin concept[^.]{0,40}no", flat, re.I):
        findings.append(f"R3: {DOC} never states the shape of the answer — that the Delivery Service has no admin "
                        f"concept on this path, so there is no admin privilege to forge; without that sentence the "
                        f"box reads as if a role check exists")

    # R4 — the client half.
    derived = client_codes(root)
    if not derived:
        findings.append(f"R4: no (function, code) pair could be read from {REJECT} — the acceptance's second half "
                        f"(clients still verify the MLS-level transition) is carried by that table")
    start, end = TABLE_START, TABLE_END
    if start in doc and end in doc:
        between = doc.split(start, 1)[1].split(end, 1)[0]
        got = [l for l in between.strip().splitlines() if l.startswith("| `")]
        if got != [l for l in new_lines(emit_table(root))]:
            findings.append("R4: " + DOC + "'s generated rejection table no longer equals the client's enum ("
                           + str(len(got)) + " row(s) here, " + str(len(derived)) +
                           " defined in " + REJECT + ") — regenerate with --emit-table")
    elif derived:
        findings.append("R4: " + DOC + " lost the generated-table markers, so its list of rejections is hand-edited "
                        "prose rather than a derivation")
    for fn, code in derived:
        if code not in doc:
            findings.append(f"R4: the client maps `{fn}` → `{code}` and the document never mentions it; the table is "
                            f"generated from the source, so a new row must reach the document too")
    for fn, code in re.findall(r"`(\w*(?:accept|commit|get|acknowledge)_mls_\w+)`[^`]*`(E\w{4})`", doc):
        if (fn, code) not in derived:
            findings.append(f"R4: {DOC} lists `{fn}` → `{code}`, which the client's rejection table does not define")

    # R5 — the RPC stays the only write path.
    counts = table_policy_count(root)
    for t, c in counts.items():
        if c:
            findings.append(f"R5: {c} policy/policies now exist on `{t}` — {DOC} states the definer RPC is the only "
                            f"write path, which is true only while RLS leaves it with no policy of its own")
    if "only write path" not in flat:
        findings.append(f"R5: {DOC} does not state that the RPC is the only write path, so R5 has nothing to defend")

    # R6 — live read-back as data, and the scope admission.
    pin = live_pin(doc)
    if not pin:
        findings.append(f"R6: {DOC} has no pinned read-back block, so its 'measured' numbers are prose")
    else:
        for k, v in LIVE_PIN.items():
            if k not in pin:
                findings.append(f"R6: the read-back block lost `{k}`")
            elif pin[k] != v:
                findings.append(f"R6: read-back `{k}` = {pin[k]!r}, the gate expects {v!r} (catalog-derived "
                                f"measures move only when the chain itself changes)")

    if "gradle" not in flat.lower():
        findings.append(f"{DOC}: no statement that no Gradle or device result underlies it — the chain is read from "
                        f"a function body and a Kotlin table, not executed")
    return findings, notes


def findings(root: Path) -> list[str]:
    return check(root)[0]


TABLE_START = "<!-- generated by tools/verify-admin-sql-authority.py --emit-table; do not hand-edit -->"
TABLE_END = "<!-- end generated table -->"


def emit_table(root: Path) -> str:
    """The (function, code) pairs the client's rejection table defines, as markdown.

    Function first and code second, in declaration order, so a reader walks each row the same way the Kotlin enum
    declares it and rule R4 can re-read the table it just checked.
    """
    lines = ["| function the client rejects on | code the Delivery Service raises |", "|---|---|"]
    for fn, code in client_codes(root):
        lines.append("| `%s` | `%s` |" % (fn, code))
    return "\n".join(lines)


def new_lines(table: str) -> list[str]:
    """Data rows only of an emitted table — the header is prose the document may keep."""
    return [l for l in table.splitlines() if l.startswith("| `")]


def main(argv: list[str]) -> int:
    root = Path(__file__).resolve().parent.parent
    if "--emit-table" in argv:
        print(emit_table(root))
        return 0
    if "--report" in argv:
        fn_bodies = bodies(root)
        for name in FUNCS:
            body = fn_bodies.get(name, "")
            hits = [label for label, rx in BODY_CHECKS if body and rx.search(body)]
            print(f"  {name:34} body={len(body):6} bytes  checks: {', '.join(hits) or '-'}")
        print("  policies on the commit-event tables (from migrations):", table_policy_count(root))
        for name in FUNCS:
            print(f"  effective grants for {name}: anon={effective_grants(root, name)[0]} "
                  f"authenticated={effective_grants(root, name)[1]}")
        print("  client rejection pairs:", client_codes(root))
        print("  admitted limit: this gate proves the source says what the document says; whether the DS refuses a "
              "specific forged commit is a probe the roadmap still owes (device/live, unowned here)")
        return 0
    findings_, notes = check(root)
    for n in notes:
        print(f"note: {n}")
    if findings_:
        for f in findings_:
            print(f"FINDING: {f}")
        print(f"FAIL: P04-012 admin SQL authority — {len(findings_)} finding(s)")
        return 1
    print(f"PASS: P04-012 — `accept_mls_group_commit` derives authority from participation + the sender's own active "
          f"device and binds hash, epoch order, leaf ceiling and size inside its own body; no role/admin predicate is "
          f"claimed anywhere in {DOC}; the client's rejection table still names "
          f"{len(client_codes(root))} (function, code) pairs the document lists; the definer RPC remains the only "
          f"write path")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
