#!/usr/bin/env python3
"""Guard P02-037: the per-device key-update ceiling is placed, scoped, unmasking, and still witnessed.

SIBLING. `tools/verify-registration-quota.py` guards P02-036 against the same function; the two files share the
migration reader and the reasoning, and each owns its own rules because each ceiling is a separate judgement that
has to be defensible alone. What is specific to this one is that the two clauses must stay on *opposite* branches
of one test — 036 counts devices the account has never had, 037 counts new key versions of a device it has — so a
rule about ordering is a rule about which refusals the client can ever see.

  W1 PLACEMENT   the marked clause is in the winning definition of `register_mls_device` AND in this file's own
                 definition (a successor that drops it must be caught; a mutation here that a successor masks must
                 also be caught), it sits after P02-036's clause and before both the challenge row lock and the
                 insert, and the ceiling/window literals are present.
  W2 DELTA       stripping the marked clause reproduces `20270118131200`'s body byte for byte, and stripping both
                 the 037 and the 036 clauses reproduces `20270118130400`'s. Those two together are the whole
                 claim in the header: this file added one bound and reverted no earlier hardening.
  W3 UNMASKING   the clause refuses only calls that would have created a row: a `not exists` block on the exact
                 (user, device, key_version) triple is present. Without it a device at its ceiling that re-sends a
                 version it already has is answered "wait" (EE033) instead of "you already have that" (EE021) — a
                 false refusal that costs a day and changes nothing.
  W4 THE CODE    `EE033` means exactly one thing across the whole history, arrives exactly once in the body that
                 runs, pairs with the Kotlin token, and is mapped per-RPC with `retryable = false`.
  W5 THE WITNESS `tools/p02-037-tests/` still asserts the ceiling, the no-row and no-append outcomes, the
                 per-device scope, the surviving EE021, the window, and the closed direct-write path — and is still
                 wired to `npm test`.

Static only: no Node, no migrations applied, no project touched. The run that executes the SQL is
`cd tools/p02-037-tests && npm install && npm test`.
"""

from __future__ import annotations

import argparse
import importlib.util
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
RPC = "register_mls_device"
CODE = "EE033"
TOKEN = "key_update_quota_exceeded"
BEGIN = "perform 'p02-037:begin';"
END = "perform 'p02-037:end';"
PRIOR_BEGIN = "perform 'p02-036:begin';"
PRIOR_END = "perform 'p02-036:end';"
MIGRATION = Path("supabase/migrations/20270118131300_mls_device_key_update_quota.sql")
PREDECESSOR = "20270118131200_mls_device_registration_quota.sql"
DIAGNOSTICS = Path("core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsFailureDiagnostics.kt")
REJECTION = Path("core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsRemoteRejection.kt")
HARNESS = Path("tools/p02-037-tests/key-update-quota.test.mjs")
PACKAGE = Path("tools/p02-037-tests/package.json")
WITNESS_ASSERTS = (
    ("the fifth update answers EE033", r'rejects\(register\(alice, churn, 5\), "EE033"'),
    ("the ceiling refused without creating a row", r'assert\.equal\(await rowsFor\(churn\), 5, "five rows'),
    ("a refusal appends nothing to the ledger", r"exactly one append followed the accepted update"),
    ("the ceiling is per device", r"a new device still registers while another is at its update ceiling"),
    ("a duplicate identity is still EE021", r'a version the device already has is a conflict, not a quota'),
    ("the window releases the budget", r"the refused update lands once the window has moved on"),
    ("the budget is charged by row order, not version order", r"going down is still an update"),
    ("the direct write path stays closed", r"42501"),
)


def reader():
    """The migration reader from `verify-mls-key-history-ledger.py`, shared with the rest of the family."""
    path = ROOT / "tools/verify-mls-key-history-ledger.py"
    spec = importlib.util.spec_from_file_location("verify_mls_key_history_ledger", path)
    if spec is None or spec.loader is None:  # pragma: no cover
        raise SystemExit(f"cannot load the shared SQL reader from {path}")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def definitions(root: Path) -> list[tuple[str, str]]:
    """(file, body) per definition of the RPC in history order. The last one is what a database would run."""
    mod = reader()
    out: list[tuple[str, str]] = []
    for name, sql in mod.read_history(root):
        for stmt in mod.statements(sql):
            if not re.search(rf"create\s+(?:or\s+replace\s+)?function\s+public\.{RPC}\s*\(", stmt, re.I):
                continue
            tag = re.search(r"\$(\w*)\$", stmt)
            if not tag:
                raise SystemExit(f"{name}: public.{RPC} has no dollar-quoted body; refusing to bound it")
            open_at = stmt.find(tag.group(0))
            close_at = stmt.find(tag.group(0), open_at + len(tag.group(0)))
            if close_at == -1:
                raise SystemExit(f"{name}: public.{RPC} dollar-quote {tag.group(0)} never closes; refusing to guess")
            out.append((name, stmt[open_at + len(tag.group(0)) : close_at]))
    if not out:
        raise SystemExit(f"no definition of public.{RPC} parsed anywhere; refusing to certify a quota")
    return out


def strip_clause(text: str, begin: str = BEGIN, end: str = END) -> str:
    """Delete the marked clause, marker statements and their lines included. Literal by design: the rule is that
    what remains IS the previous definition, so a comparison that forgave spacing would also forgive a changed
    line. The markers are `perform` statements rather than comments because `read_history` strips comments, and a
    marker the reader cannot see certifies nothing."""
    while begin in text:
        start = text.rfind("\n", 0, text.index(begin)) + 1
        stop = text.find(end, start)
        if stop == -1:
            raise SystemExit("a P02-037 marker opens and never closes; refusing to guess the delta")
        stop = text.find("\n", stop + len(end)) + 1
        if text[stop : stop + 1] == "\n":
            stop += 1
        text = text[:start] + text[stop:]
    return text


def clause_of(text: str, begin: str = BEGIN, end: str = END) -> str:
    """The marked clause alone, or "" when it is not there.

    Numbers are read from this, never from the whole function body: the file carries P02-036's clause too, and a
    first-match search over the body reports *that* ceiling as this box's. The first draft of `--report` did
    exactly that and printed 8 for a ceiling of 4, which is the kind of wrong number a generated sentence then
    repeats confidently.
    """
    if begin not in text or end not in text:
        return ""
    start = text.index(begin)
    stop = text.find(end, start)
    return text[start:stop] if stop != -1 else ""


def check(root: Path) -> tuple[list[str], list[str]]:
    errors: list[str] = []
    notes: list[str] = []
    defs = definitions(root)
    origin, body = defs[-1]
    own_at = next((i for i, d in enumerate(defs) if d[0] == MIGRATION.name), None)

    # W1 -- placement, in the winner and in the file that owns the claim.
    for index in dict.fromkeys([len(defs) - 1] + ([own_at] if own_at is not None else [])):
        source, text = defs[index]
        label = "winning" if index == len(defs) - 1 else "own"
        if BEGIN not in text or END not in text:
            errors.append(
                f"W1: the {label} definition of public.{RPC} ({source}) does not carry the marked clause; this "
                "ceiling is dead SQL, superseded or dropped by a later `create or replace`"
            )
            continue
        gate_at = text.index(BEGIN)
        if PRIOR_BEGIN in text and text.index(PRIOR_BEGIN) > gate_at:
            errors.append(
                f"W1: in the {label} definition the key-update gate precedes P02-036's device gate. The order is "
                "the branch split: 036 exempts a device the account already has and 037 binds it, so reversing "
                "them makes a first registration charge the update budget"
            )
        for marker, note in (
            ("for update", "the challenge row lock"),
            ("insert into public.mls_devices", "the insert"),
        ):
            at = text.lower().find(marker)
            if at != -1 and at < gate_at:
                errors.append(
                    f"W1: in the {label} definition the gate sits after {note}, so a refusal pays for {note} before "
                    "answering"
                )
        if f"raise exception '{TOKEN}' using errcode = '{CODE}'" not in text:
            errors.append(
                f"W1: the {label} definition no longer raises {TOKEN!r} as {CODE}; the client map is keyed by both"
            )

    # W2 -- the delta, against the definition this file replaced, and the chain below it. The second comparison
    # strips the *other* box's markers (the default pair would strip this one twice, which is a no-op the second
    # time around and would have reported a broken chain that was intact).
    if own_at is None:
        errors.append(f"W2: {MIGRATION.name} does not define public.{RPC}, so the delta has nothing to compare to")
    else:
        if strip_clause(defs[own_at][1]) != defs[own_at - 1][1]:
            errors.append(
                f"W2: removing the marked clause does not reproduce {defs[own_at - 1][0]}'s definition, so this "
                "file changes more than the key-update quota"
            )
        elif own_at >= 2 and strip_clause(
            strip_clause(defs[own_at][1]), PRIOR_BEGIN, PRIOR_END
        ) != defs[own_at - 2][1]:
            errors.append(
                f"W2: removing both marked clauses does not reproduce {defs[own_at - 2][0]}'s definition, so the "
                "chain of carried-forward hardening is broken"
            )

    # W3 -- the gate must not answer for a call that could not have created a row.
    own_clause = clause_of(body)
    if own_clause:
        if "not exists" not in own_clause or "key_version = p_key_version" not in own_clause:
            errors.append(
                "W3: the key-update clause no longer skips a call whose (device, key_version) row already exists, "
                "so a duplicate identity at a full window reads as a quota instead of EE021 — that is a refusal "
                "that tells someone to wait for something that would not have written anything"
            )

    # W4 -- the code, its one meaning, its pairing with Kotlin, and the client's reading.
    all_sql = "\n".join(sql for _n, sql in reader().read_history(root))
    raisers = re.findall(r"raise exception\s+'([^']*)'\s+using errcode = '" + CODE + "'", all_sql, re.I)
    if set(raisers) != {TOKEN}:
        errors.append(
            f"W4: {CODE} is raised with {sorted(set(raisers)) or 'no'} message(s) across the history; it must "
            f"carry {TOKEN!r} and nothing else"
        )
    elif body.count(f"raise exception '{TOKEN}' using errcode = '{CODE}'") != 1:
        errors.append(f"W4: {CODE} is not raised exactly once inside the winning definition")
    elif not own_clause:
        errors.append("W3: the winning definition carries no marked clause to inspect for the duplicate exemption")
    declared = re.search(r"KeyUpdateQuotaExceeded\(\"([a-z0-9_]+)\"\)", (root / DIAGNOSTICS).read_text())
    if not declared:
        errors.append("W4: MlsFailureCode lost the KeyUpdateQuotaExceeded token")
    elif declared.group(1) != TOKEN:
        errors.append(f"W4: the SQL message is {TOKEN!r} but the diagnostic token is {declared.group(1)!r}")
    rejection = re.sub(r"\s+", " ", (root / REJECTION).read_text())
    entry = re.search(
        r"RegisterKeyUpdateQuotaExceeded\(\s*\"register_mls_device\",\s*\"EE033\",\s*"
        r"MlsFailureCode\.KeyUpdateQuotaExceeded,\s*(true|false)",
        rejection,
    )
    if not entry:
        errors.append(
            f"W4: MlsRemoteRejection lost the (register_mls_device, {CODE}) entry, so the refusal degrades to "
            "RemoteRefused and the coordinator cannot tell a key-update ceiling from a credential problem"
        )
    elif entry.group(1) != "false":
        errors.append(
            f"W4: the {CODE} entry says retryable=true. The window is fixed in hours and the harness shows the "
            "next attempt inside it repeating the refusal, so an immediate retry only spends the pairing"
        )

    # W5 -- the witness is still a witness.
    if not (root / HARNESS).is_file():
        errors.append(f"W5: {HARNESS} is gone, and the SQL behaviour this box rests on has no runner")
    else:
        harness = (root / HARNESS).read_text()
        for label, pattern in WITNESS_ASSERTS:
            if not re.search(pattern, harness):
                errors.append(f"W5: the harness no longer asserts {label}")
        if (root / PACKAGE).is_file() and HARNESS.name not in (root / PACKAGE).read_text():
            errors.append(f"W5: package.json's test script no longer runs {HARNESS.name}")

    clause = clause_of(body)
    window = re.search(r"interval '(\d+) hours'", clause)
    ceiling = re.search(r"\)\s*>=\s*(\d+)\s*then", clause)
    notes.append(
        f"winning definition: {origin}; this guard's file: {MIGRATION.name}"
        f"{' (still the winner)' if origin == MIGRATION.name else ' (carried forward since)'}; "
        f"{len(defs)} definitions replayed; window {window.group(1) + 'h' if window else 'unparsed'}; ceiling "
        f"{ceiling.group(1) if ceiling else 'unparsed'}; predecessor {PREDECESSOR}; "
        f"{len(WITNESS_ASSERTS)} witness assertions checked"
    )
    return errors, notes


def main() -> int:
    ap = argparse.ArgumentParser(description="Verify the P02-037 key-update quota end to end")
    ap.add_argument("--root", type=Path, default=ROOT)
    ap.add_argument("--report", action="store_true", help="print the parsed ceiling facts as one bullet")
    args = ap.parse_args()
    errors, notes = check(args.root)
    for e in errors:
        print(f"FAIL: {e}")
    if args.report:
        import json

        body = definitions(args.root)[-1][1]
        clause = clause_of(body)
        print(json.dumps({
            "ceiling": re.search(r"\)\s*>=\s*(\d+)\s*then", clause).group(1),
            "window": re.search(r"interval '([^']+)'", clause).group(1),
            "code": CODE,
            "message": TOKEN,
            "definition": definitions(args.root)[-1][0],
            "carries_p02_036": PRIOR_BEGIN in body,
            "skips_duplicates": "key_version = p_key_version" in body,
        }))
    elif not errors:
        print(notes[0])
        print(
            f"PASS: {CODE} binds updates of a known device ahead of the lock and the insert, leaves duplicates to "
            f"EE021, and the client reads {TOKEN} as typed and terminal"
        )
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main())
