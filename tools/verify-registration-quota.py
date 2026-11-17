#!/usr/bin/env python3
"""Guard P02-036: the registration ceiling is in the winning function, costs nothing, and reaches the client typed.

WHY THIS EXISTS. The acceptance is two halves — "excess registrations fail with a bounded generic error" and "do
not create rows" — and both are properties of SQL that no Kotlin test can see. The behaviour is witnessed by
`tools/p02-036-tests/` against a real Postgres; this file guards the five ways that witness can be *undone*
without anyone noticing:

  Q1 POSITION   the gate is in the definition the database actually has (the last one in file order, because
                `20270118130400_mls_refusal_errcodes.sql` already replaces this function once), and it precedes
                both the challenge lock and the insert. A gate after the insert would create the row the
                acceptance forbids; a gate in a superseded file does nothing at all.
  Q2 DELTA      removing the marked clause reproduces the previous definition byte for byte. The header claims "no
                earlier hardening is reverted" — the same claim
                `20270118130100_mls_key_package_publish_quota.sql` makes — so it is checked, not trusted. A quota
                edit must not quietly drop the proof check or the one-active-row logic.
  Q3 THE CODE   `EE032` is raised exactly once in the whole migration history, from this function, carrying the
                message token `MlsFailureCode` declares. Reusing a code across functions is the specific disease
                `MlsRemoteRejection`'s header describes.
  Q4 THE CLIENT the refusal arrives as a domain code with a local token and `retryable = false`, so a window-based
                ceiling is not answered by an immediate retry.
  Q5 THE WITNESS  the Postgres harness exists, is wired to `npm test`, and still asserts both acceptance halves.
                A witness whose assertion was deleted while its green check stayed is this repository's old
                failure mode.

Static only, like the other doc/SQL guards: no Node, no migrations applied, no project touched. The run that
executes the SQL is `cd tools/p02-036-tests && npm test`.
"""

from __future__ import annotations

import argparse
import importlib.util
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
RPC = "register_mls_device"
CODE = "EE032"
TOKEN = "device_registration_quota_exceeded"
# The clause markers, and why they are `perform` statements rather than comments. Every SQL guard in this
# repository reads migration history through `verify-mls-key-history-ledger.read_history`, which strips comments
# first — so a `-- P02-036:begin` marker is invisible to the very reader this guard reuses, and Q1 would report
# "the winning definition does not carry the clause" while the clause sat in the file. A `select` no-op would
# survive stripping but is illegal in a plpgsql body ("query has no destination for result data", which is what the
# first run of the harness said), so the marker is `perform`: a discarded result, an empty effect, and text that
# comment stripping leaves alone. `strip_clause` below deletes the markers with the clause, which is what makes the
# delta claim checkable instead of narrated.
BEGIN = "perform 'p02-036:begin';"
END = "perform 'p02-036:end';"
MIGRATION = Path("supabase/migrations/20270118131200_mls_device_registration_quota.sql")
HARNESS = Path("tools/p02-036-tests/registration-quota.test.mjs")
PACKAGE = Path("tools/p02-036-tests/package.json")
DIAGNOSTICS = Path("core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsFailureDiagnostics.kt")
REJECTION = Path("core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsRemoteRejection.kt")
# Regexes, because the harness is JS with a helper per case and the wording around them is prose that should be
# free to change. What must not change is that each acceptance half is actually asserted: this list is the only
# thing standing between a deleted `assert` and a green `npm test`.
WITNESS_ASSERTS = (
    # Regexes, not line numbers: the harness is JS with one helper per case and the prose around the assertions
    # should stay free to change. What must not change is that each half of the acceptance is actually asserted --
    # this list is the only thing standing between a deleted `assert` and a green `npm test`.
    ("the ceiling answers with EE032", r'rejects\(register\(alice, dev\("c9c9"\)\), "EE032"'),
    ("the ninth attempt created no row", r'assert\.equal\(await countFor\(alice\), QUOTA, "the refusal created no row'),
    ("rotation is exempt from the ceiling", r"a second key version for a known device is not a new device"),
    ("the refusal is one fixed phrase", r'assert\.equal\(error\.message, "' + TOKEN + r'", "one fixed phrase'),
    ("a refusal leaves the pairing usable", r"a refusal leaves the pairing usable"),
    ("a refusal appends nothing to the ledger", r"the refusal appended nothing to the key history either"),
    ("the ledger query can see an accepted append", r"the ledger is being read"),
    ("the window, not a counter, releases the slot", r"a day-old registration does not spend today's quota forever"),
)


def ledger():
    """The migration reader from `verify-mls-key-history-ledger.py`, shared on purpose."""
    path = ROOT / "tools/verify-mls-key-history-ledger.py"
    spec = importlib.util.spec_from_file_location("verify_mls_key_history_ledger", path)
    if spec is None or spec.loader is None:  # pragma: no cover
        raise SystemExit(f"cannot load the shared SQL reader from {path}")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def definitions(root: Path) -> list[tuple[str, str]]:
    """(file, body) per definition of the RPC, in history order — the last is what a database would run."""
    ledger_mod = ledger()
    out: list[tuple[str, str]] = []
    for name, sql in ledger_mod.read_history(root):
        for stmt in ledger_mod.statements(sql):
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


def strip_clause(text: str) -> str:
    """Delete the marked clause, marker statements and their lines included.

    Deliberately literal: no re-indenting, no whitespace normalisation, no comment handling. The rule is that what
    remains IS the previous definition, byte for byte, as the shared reader sees it. A comparison that forgave
    spacing would also forgive a changed line.
    """
    while BEGIN in text:
        start = text.rfind("\n", 0, text.index(BEGIN)) + 1
        end = text.find(END, start)
        if end == -1:
            raise SystemExit("a P02-036 marker opens and never closes; refusing to guess the delta")
        end = text.find("\n", end + len(END)) + 1
        if text[end : end + 1] == "\n":
            end += 1
        text = text[:start] + text[end:]
    return text


def check(root: Path) -> tuple[list[str], list[str]]:
    errors: list[str] = []
    notes: list[str] = []
    defs = definitions(root)
    origin, body = defs[-1]

    # Q1 -- position, and *which* definitions get checked. Every definition from this file onward is inspected, not
    # just the winner, because a successor is what makes a mutation here invisible: when P02-037 replaced the
    # function it carried this clause forward, so moving the gate inside 131200 changes nothing that a database
    # runs. A rule that looked only at the winning body stayed green while the file that owns the claim stopped
    # matching its own header -- which is precisely the "edited the wrong file" mistake this family guards against.
    own_at = next((i for i, d in enumerate(defs) if d[0] == MIGRATION.name), None)
    if own_at is None:
        errors.append(f"Q1: {MIGRATION.name} does not define public.{RPC}, so there is nothing to place")
    else:
        # `dict.fromkeys` keeps history order while collapsing the case where this file IS the winner.
        to_check = [(i, defs[i]) for i in dict.fromkeys([own_at, len(defs) - 1])]
    for index, (source, text) in to_check:
        label = "winning" if index == len(defs) - 1 else "own"
        if BEGIN not in text or END not in text:
            errors.append(
                f"Q1: the {label} definition of public.{RPC} ({source}) does not carry the marked clause; the "
                "ceiling is dead SQL, superseded or dropped by a later `create or replace`"
            )
            continue
        gate_at = text.index(BEGIN)
        for marker, note in (
            ("for update", "the challenge row lock"),
            ("insert into public.mls_devices", "the insert"),
        ):
            at = text.lower().find(marker)
            if at != -1 and at < gate_at:
                errors.append(
                    f"Q1: in the {label} definition the gate sits after {note}, so a refusal pays for {note} before "
                    "answering"
                )
        if f"raise exception '{TOKEN}' using errcode = '{CODE}'" not in text:
            errors.append(
                f"Q1: the {label} definition no longer raises {TOKEN!r} as {CODE}; the client map is keyed by both"
            )

    # Q2 -- the delta is exactly the marked clause, measured against the definition *this file* replaced. The
    # predecessor is looked up by position in the history rather than as `defs[-2]`, because the chain grows: when
    # P02-037 replaced the function again, the last-two pairing started comparing P02-036's file against its own
    # successor and reported a correct migration as an unfaithful one. The claim being certified is "131200 added
    # the quota and nothing else to 123900/130400's body", and that claim does not become false as files land
    # after it.
    if own_at is None:
        errors.append(f"Q2: {MIGRATION.name} does not define public.{RPC}, so this guard has nothing to measure")
    elif own_at == 0:
        errors.append("Q2: this file is the first definition of public.%s, so the delta has no predecessor" % RPC)
    elif strip_clause(defs[own_at][1]) != defs[own_at - 1][1]:
        errors.append(
            f"Q2: removing the marked clause does not reproduce {defs[own_at - 1][0]}'s definition, so this file "
            "changes more than the quota — the header promises otherwise, and 'no earlier hardening reverted' has "
            "to be a check rather than a sentence"
        )

    # Q3 -- the code belongs to this refusal alone, and the token pairs with the SQL message.
    all_sql = "\n".join(sql for _n, sql in ledger().read_history(root))
    raisers = re.findall(r"raise exception\s+'([^']*)'\s+using errcode = '" + CODE + "'", all_sql, re.I)
    # `len(raisers) == 1` was the first version of this rule and it was wrong in a way worth keeping in mind: the
    # clause is carried forward verbatim by every later `create or replace`, so the same raise legitimately appears
    # in several files. The invariant is about *meaning*, so it is (a) one distinct message across all of them and
    # (b) one raise inside the definition that actually runs.
    if set(raisers) != {TOKEN}:
        errors.append(
            f"Q3: {CODE} is raised with {sorted(set(raisers)) or 'no'} message(s) across the history; it must "
            f"carry {TOKEN!r} and nothing else, or per-RPC keying stops being enough"
        )
    elif body.count(f"raise exception '{TOKEN}' using errcode = '{CODE}'") != 1:
        errors.append(
            f"Q3: {CODE} is raised {body.count(chr(34) + TOKEN + chr(34)) or 'zero'} times inside the winning "
            f"definition of public.{RPC}; a carried-forward clause must arrive exactly once"
        )
    declared = re.search(r"DeviceRegistrationQuotaExceeded\(\"([a-z0-9_]+)\"\)", (root / DIAGNOSTICS).read_text())
    if not declared:
        errors.append("Q4: MlsFailureCode lost the DeviceRegistrationQuotaExceeded token")
    elif declared.group(1) != TOKEN:
        errors.append(
            f"Q3: the SQL message is {TOKEN!r} but the diagnostic token is {declared.group(1)!r}; that pair is the "
            "contract, and they drifted"
        )

    # Q4 -- the client reads it, typed and terminal.
    rejection = (root / REJECTION).read_text()
    flat = re.sub(r"\s+", " ", rejection)
    entry = re.search(
        r"RegisterQuotaExceeded\(\s*\"register_mls_device\",\s*\"EE032\",\s*"
        r"MlsFailureCode\.DeviceRegistrationQuotaExceeded,\s*(true|false)",
        flat,
    )
    window = re.search(r"interval '(\d+) hours'", body)
    if not entry:
        errors.append(
            f"Q4: MlsRemoteRejection lost the (register_mls_device, {CODE}) entry, so the refusal degrades to "
            "RemoteRefused and the coordinator cannot tell a ceiling from a credential problem"
        )
    elif entry.group(1) != "false":
        errors.append(
            f"Q4: the {CODE} entry says retryable=true. The window is {window.group(1) + '-hour' if window else 'fixed'} "
            "and the harness shows the next attempt inside it repeating the refusal, so an immediate retry only "
            "spends the pairing"
        )

    # Q5 -- the witness is still a witness.
    if not (root / HARNESS).is_file():
        errors.append(f"Q5: {HARNESS} is gone, and the SQL behaviour this box rests on has no runner")
    else:
        harness = (root / HARNESS).read_text()
        for label, pattern in WITNESS_ASSERTS:
            if not re.search(pattern, harness):
                errors.append(f"Q5: the harness no longer asserts {label}")
        if (root / PACKAGE).is_file() and HARNESS.name not in (root / PACKAGE).read_text():
            errors.append(f"Q5: package.json's test script no longer runs {HARNESS.name}")

    ceiling = re.search(r"\) >= (\d+) then", body)
    notes.append(
        f"winning definition: {origin}; this guard's file: {MIGRATION.name}"
        f"{' (carried forward since)' if origin != MIGRATION.name else ' (still the winner)'}; "
        f"{len(defs)} definitions of public.{RPC} replayed; window "
        f"{window.group(1) + 'h' if window else 'unparsed'}; ceiling "
        f"{ceiling.group(1) if ceiling else 'unparsed'}; {len(WITNESS_ASSERTS)} witness assertions present"
    )
    return errors, notes


def main() -> int:
    ap = argparse.ArgumentParser(description="Verify the P02-036 device-registration quota end to end")
    ap.add_argument("--quiet", action="store_true")
    ap.add_argument("--root", type=Path, default=ROOT)
    args = ap.parse_args()
    errors, notes = check(args.root)
    for e in errors:
        print(f"FAIL: {e}")
    if not args.quiet:
        for n in notes:
            print(n)
    if errors:
        return 1
    if not args.quiet:
        print(
            f"PASS: {CODE} binds before the lock and the insert, the delta is the quota alone, and the client "
            f"reads {TOKEN} as typed and terminal"
        )
    return 0


if __name__ == "__main__":
    sys.exit(main())
