#!/usr/bin/env python3
"""Gate for the MLS group-identity / suite-mapping page (roadmap P04-002).

The box asks for a *definition* — group identity and suite mapping, held separate from legacy static-epoch ciphertext —
and its acceptance is a negative: clients cannot confuse the two formats, and a legacy conversation cannot be relabelled
as an MLS group. Both halves are properties of the tree, so both are re-measured here rather than quoted:

  B1  the page exists, carries its six clauses, and cites the owners of what it borrows (ADR 0068 for the lifecycle,
      `tools/verify-admin-sql-authority.py` for the submit-path checks, the two KeyPackage-mailbox guards for the
      suite handling on the claim side). A definition that silently re-decides a neighbour's invariant is a second
      authority on it, which is the failure this repo keeps paying for.
  B2  every number on the page's `MEASURED:` line is re-derived from the migrations and the client source, unknown
      keys and non-integers are refused, and the function scanner accepts the bare `create function` form — the only
      mutator of the conversation flag is written that way, so a scanner keyed on `create or replace function` reports
      "no mutator exists" and is wrong in the reassuring direction.
  B3  the suite mapping is *one* value: the distinct `MLS_*` literals in the migration tree must number 1, the native
      `SUPPORTED_CIPHERSUITE` constant must equal it, and the envelope's version/suite prefix must still be the three
      bytes `[2, 0, 1]`. Three layers, one string; if any of the three moves alone, the page's §3 is false.
  B4  the relabelling lint: no sentence may hand the conversation flag, the rollout RPC or a migration backfill the
      power to convert *existing* rows, and the two sentences that carry the acceptance — the envelope's
      "must not retry these bytes through the legacy decoder" and the processor's "never guessed into this receive
      path" — must still be quoted.
  B5  the page may not be checked off while the tree is unsafe: a fourth CHECK branch, a grant of the flag mutator to
      a client role, or a tombstone-free clearing of `mls_transport` is a finding even if the box is untouched.
  B6  the scope admission is structural: one verdict per layer under `**Layer status.**`, and a verdict that reads as
      a run must cite a date and a reported count.

Read-only: nothing here queries a database, builds, or runs a suite. `--report` prints what was measured.

Usage:
    python3 tools/verify-mls-group-identity-mapping.py [--report]
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DOC = "docs/security/mls-group-identity-and-suite-mapping.md"
MIG = "supabase/migrations"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"
ENVELOPE = "core/crypto/src/commonMain/kotlin/com/metoly/metochat/core/crypto/MlsTransportEnvelope.kt"
PROCESSOR = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/message/MlsIncomingMessageProcessor.kt"
NATIVE_LIFECYCLE = "native/mls-core/src/lifecycle.rs"
NATIVE_AAD = "native/mls-core/src/transport_aad.rs"
BOX = "P04-002"
CONSTRAINT = "messages_mls_attempt_binding"
FLAG_FN = "set_group_e2ee_enabled"

CITED_AUTHORITIES = (
    "ADR 0068",
    "tools/verify-admin-sql-authority.py",
    "tools/verify-key-package-claim-semantics.py",
    "tools/verify-directory-fetch-bound.py",
)

CLAUSES = (
    "## 1. What \"confusing the two formats\" would actually mean",
    "## 2. Group identity: a binding, not a derivation",
    "## 3. The suite mapping: one value, three places, three bytes in front",
    "## 4. The row-level discriminator: three shapes, and no fourth transition",
    "## 5. Why a client cannot perform the relabelling either",
    "## 6. What would make this page wrong",
)

# The two sentences the acceptance lives in. They are quoted rather than paraphrased because a paraphrase of
# "callers must not retry these bytes through the legacy decoder" is how a future edit turns a prohibition into a
# style note.
QUOTE_ENVELOPE = re.compile(r"must not retry\s+these bytes through the legacy decoder", re.I)
QUOTE_PROCESSOR = re.compile(r"never guessed into this receive path", re.I)

# A claim that the *conversation* state converts stored rows. `group_e2ee_enabled`/rollout/backfill as subject, a
# conversion verb, stored rows as object: that is the sentence the box forbids, and negators inside the window
# release it (the page says "cannot" and "not a conversion" on purpose).
RELABEL = re.compile(
    r"\b(?:group_e2ee_enabled|the flag|flag|rollout|backfill|migrat\w+)\b"
    r"[^.]{0,110}?"
    r"\b(?:converts?|relabels?|upgrades?|rewrites?|reclassifies?|turns?\s+\w+\s+into|promotes?)\b"
    r"[^.]{0,110}?"
    r"\b(?:existing|stored|legacy|historical|previous|old|already[\s-]sent)\b"
    r"[^.]{0,80}?\b(?:rows?|messages?|ciphertext|transport|history)\b",
    re.I,
)
NEGATOR = re.compile(r"\b(?:cannot|can not|can't|never|not|no\b|without|refus\w+|forbid\w+|only)\b", re.I)

MEASURED_KEYS = (
    f"attempt-binding CHECK branches on public.messages",
    f"client-callable functions that can flip a conversation's MLS flag",
    "statements that clear a bound mls_transport without tombstoning",
    "ciphersuite values named in the migration tree",
    "length-prefixed fields in the version-2 envelope",
    "envelope refusal kinds",
)

LIVE_MARKER = "**Live read-back"
# Same rule the ADR 0068 gate carries as A8, restated here because this page makes its own live claims: a read-back
# is admissible only as a dated, `select`-only, project-named measurement that quotes numbers. A page may not both
# report one and admit there was none — the reader cannot tell which half expired, and after a read is run the older
# admission is the stale one.
NO_LIVE_ADMISSION = re.compile(r"no live (?:catalog|database) read|no live read was made|none was run for this box",
                               re.I)
LIVE_ROUTE = re.compile(r"`select`-only", re.I)
LIVE_REF = re.compile(r"\b[a-z0-9]{20}\b")

STATUS_MARKER = "**Layer status.**"
LAYERS = ("gradle", "cargo", "unit-test", "device", "probe")
_UNRUN = re.compile(r"\bno\b|\bnot\b|\bnone\b|\bnever\b|unobserved|unrun|\bnot run\b", re.I)
_RAN = re.compile(r"\b(?:run|ran|executed|passed|verified)\b", re.I)
_DATED = re.compile(r"\d{4}-\d{2}-\d{2}")
_COUNT = re.compile(r"\d+ (?:passed|tests|tasks|failed)")

# Digits are part of these identifiers — `set_group_e2ee_enabled`, `get_mls_key_packages`. A class of `[a-z_]` truncates
# the name at the first digit, so the pattern below silently finds *no* mutator of the encryption flag: the exact
# "wrong in the reassuring direction" failure §5 of the page warns about, reproduced inside the tool that checks it.
FN_DEF = re.compile(r"create(?:\s+or\s+replace)?\s+function\s+public\.([a-z_][a-z0-9_]*)\s*\(", re.I)
SUITE = re.compile(r"MLS_\d+_[A-Za-z0-9_]+")   # the real names end in mixed case: …SHA256_Ed25519


def read(path: Path) -> str:
    try:
        return path.read_text(encoding="utf-8", errors="ignore")
    except OSError:
        return ""


def strip_comments(text: str) -> str:
    text = re.sub(r"/\*[\s\S]*?\*/", " ", text)
    return re.sub(r"--[^\n]*", "", text)


def migrations(root: Path) -> list[Path]:
    return sorted((root / MIG).glob("*.sql"))


def functions(root: Path) -> list[tuple[str, Path, str]]:
    """(name, file, body) for every function *definition* in the tree, in filename order.

    Both `create function` and `create or replace function` are read: the flag mutator is written with the bare form,
    and a scanner that requires `or replace` would conclude that nobody can change `group_e2ee_enabled` at all.
    """
    out: list[tuple[str, Path, str]] = []
    for path in migrations(root):
        text = strip_comments(read(path))
        for m in FN_DEF.finditer(text):
            start = text.find("$$", m.end())
            if start < 0:
                end = text.find(";", m.end())
                body = text[m.end():end if end > 0 else len(text)]
            else:
                stop = text.find("$$;", start + 2)
                body = text[start + 2:stop if stop > 0 else len(text)]
            out.append((m.group(1), path, body))
    return out


def granted_to_clients(root: Path, name: str) -> bool:
    for path in migrations(root):
        text = strip_comments(read(path))
        for m in re.finditer(r"grant\s+execute\s+on\s+function\s+public\." + re.escape(name) + r"\s*\(", text, re.I):
            if re.search(r"\bto\b[^;]*\b(?:authenticated|anon)\b", text[m.start():m.start() + 400], re.I):
                return True
    return False


def check_branches(root: Path) -> tuple[int, str]:
    """How many shapes the attempt-binding CHECK allows, read from the *winning* constraint definition."""
    text = ""
    for path in migrations(root):
        body = strip_comments(read(path))
        m = re.search(r"alter table public\.messages add constraint " + CONSTRAINT + r" check \(([\s\S]{0,2000}?)\)\s*not valid", body, re.I)
        if m:
            text = m.group(1)
    if not text:
        return 0, ""
    return len(re.findall(r"\(\s*mls_transport is (?:not )?null", text, re.I)), text


def measured(root: Path) -> dict[str, int]:
    branches, _ = check_branches(root)
    flag_mutators = [n for n, _p, b in functions(root) if re.search(r"set\s+group_e2ee_enabled\s*=", b, re.I)]
    flag_client = len({n for n in flag_mutators if granted_to_clients(root, n)})
    clears = 0
    for _name, _path, body in functions(root):
        for m in re.finditer(r"mls_transport\s*=\s*null", body, re.I):
            stmt_end = body.find(";", m.start())
            stmt = body[m.start():stmt_end if stmt_end > 0 else len(body)]
            if not re.search(r"deleted_at\s*=\s*now\(\)|deleted_at\s+is\s+not\s+null", stmt, re.I):
                clears += 1
    suites: set[str] = set()
    for path in migrations(root):
        suites.update(SUITE.findall(strip_comments(read(path))))
    env = strip_comments(read(root / ENVELOPE))
    # Two lists of the same shape live in one file: the six fields `encode()` writes, and the six the AAD projection
    # covers. `fields = listOf(` alone matches the AAD argument at line 62, so the wire list is anchored on its `val`.
    fields = _list_len(env, r"val fields = listOf\(")
    refusals = 0
    em = re.search(r"enum class MlsTransportEnvelopeFailure \{([\s\S]{0,900}?)\n\}", env)
    if em:
        refusals = len(re.findall(r"^\s{4}[A-Z][A-Za-z]+,$", em.group(1), re.M))
    return {
        MEASURED_KEYS[0]: branches,
        MEASURED_KEYS[1]: flag_client,
        MEASURED_KEYS[2]: clears,
        MEASURED_KEYS[3]: len(suites),
        MEASURED_KEYS[4]: fields,
        MEASURED_KEYS[5]: refusals,
    }


def suite_layers(root: Path) -> tuple[str | None, str | None, str | None]:
    """(the single SQL suite, the native constant, the envelope prefix) — read from the three layers, not asserted."""
    sql: set[str] = set()
    for path in migrations(root):
        sql.update(SUITE.findall(strip_comments(read(path))))
    native = None
    nm = re.search(r"const SUPPORTED_CIPHERSUITE: &str = \"([^\"]+)\"", read(root / NATIVE_LIFECYCLE))
    if nm:
        native = nm.group(1)
    prefix = None
    pm = re.search(r"const VERSION_AND_CIPHERSUITE: \[u8; 3\] = \[([^\]]+)\]", read(root / NATIVE_AAD))
    if pm:
        prefix = ",".join(x.strip() for x in pm.group(1).split(","))
    return (sorted(sql)[0] if len(sql) == 1 else None, native, prefix)


def _list_len(text: str, opener: str) -> int:
    m = re.search(opener + r"([\s\S]{0,900}?)\n\s*\)", text, re.I)
    return 1 + m.group(1).count(",\n") if m else 0


def envelope_field_lists(root: Path) -> tuple[int, int]:
    """(fields on the wire, fields covered by the authenticated-data projection) from the envelope source.

    They must be equal: the envelope's own comment says "Every field is serialized into the authenticated-data
    projection", and a seventh wire byte that the AAD does not name is a field an attacker can change.
    """
    env = strip_comments(read(root / ENVELOPE))
    return (_list_len(env, r"val fields = listOf\("),
            _list_len(env, r"\n\s*fields = listOf\("))


def parse_measured(raw: str) -> dict[str, int] | None:
    m = re.search(r"MEASURED:(.*?)(?:\n[ \t]*\n)", raw + "\n\n", re.S)
    if not m:
        return None
    flat = " ".join(m.group(1).split()).replace("`", "")
    out: dict[str, int] = {}
    for chunk in flat.split(";"):
        if "=" not in chunk:
            continue
        key, _, value = chunk.rpartition("=")
        key = " ".join(key.split())
        value = value.strip()
        if not re.fullmatch(r"-?\d+", value):
            return {f"!bad {key}": -1}
        out[key] = int(value)
    return out


def prose_only(raw: str) -> str:
    text = re.sub(r"```[\s\S]*?```", " ", raw)
    text = re.sub(r"MEASURED:.*?(?:\n[ \t]*\n)", "\n", text, flags=re.S)
    text = re.sub(r"`[^`\n]*`", " ", text)
    text = re.sub(r"^\s*(?:<!--.*?-->\s*)+$", "", text, flags=re.M)
    return text


def status_findings(flat: str) -> list[str]:
    if STATUS_MARKER not in flat:
        return [f"{DOC}: no `{STATUS_MARKER}` block; the page must say per layer ({', '.join(LAYERS)}) whether a "
                f"result underlies it, in a shape a stale admission cannot also satisfy"]
    tail = flat.split(STATUS_MARKER, 1)[1]
    found = sorted((tail.find(f"`{lay}`:"), lay) for lay in LAYERS if f"`{lay}`:" in tail)
    out: list[str] = []
    for n, (pos, lay) in enumerate(found):
        stop = found[n + 1][0] if n + 1 < len(found) else min(len(tail), pos + 340)
        text = tail[pos + len(f"`{lay}`:"):stop].strip(" -,.;")
        ran_at, unrun_at = _RAN.search(text), _UNRUN.search(text)
        if unrun_at and (not ran_at or unrun_at.start() <= ran_at.start()):
            continue
        if ran_at:
            if not (_DATED.search(text) and _COUNT.search(text)):
                out.append(f"{DOC}: the `{lay}` verdict reads as a run but cites no date and no reported count "
                           f"(text: \"{text[:80]}\")")
            continue
        out.append(f"{DOC}: the `{lay}` verdict (\"{text[:80]}\") is neither an admission of no result nor a dated run")
    for lay in LAYERS:
        if not any(lay == l for _, l in found):
            out.append(f"{DOC}: `{STATUS_MARKER}` carries no verdict for `{lay}`")
    return out


def check(root: Path) -> tuple[list[str], list[str]]:
    findings: list[str] = []
    notes: list[str] = []
    raw = read(root / DOC)
    if not raw:
        return [f"{DOC} is missing; the box has no definition to check"], notes
    flat = " ".join(raw.split())

    # B1 — clauses and borrowed authority.
    for heading in CLAUSES:
        if heading not in raw:
            findings.append(f"B1: {DOC} lost the clause \"{heading}\"; the acceptance names two formats and four "
                            f"layers, and the sections are how a reader finds each one")
    for cited in CITED_AUTHORITIES:
        if cited not in flat:
            findings.append(f"B1: the page no longer cites {cited}, which owns a fact this page borrows rather than "
                            f"proves")

    # B2 — the data line.
    want = measured(root)
    got = parse_measured(raw)
    if got is None:
        findings.append("B2: no parseable `MEASURED:` line; every figure on it is a key = integer pair, because a "
                        "number in prose cannot be re-derived")
    else:
        soft = [k for k in got if k.startswith("!bad")]
        if soft:
            findings.append(f"B2: the `MEASURED:` line has a value that is not an integer after "
                            f"`{soft[0][5:].strip()}` — a line of counts with prose in it is not a line of counts")
        else:
            for key in MEASURED_KEYS:
                if key not in got:
                    findings.append(f"B2: the `MEASURED:` line dropped `{key}`")
                elif got[key] != want[key]:
                    findings.append(f"B2: `{key}` reads {got[key]} but the tree gives {want[key]} — the page has "
                                    f"expired, or the tree moved and the page was not re-read")
            for key in got:
                if key not in MEASURED_KEYS:
                    findings.append(f"B2: `{key}` is not a figure this gate can re-derive; extend the gate first, so "
                                    f"a number cannot appear on the data line without a measurement behind it")

    # B3 — one suite, three layers.
    sql_suite, native_suite, prefix = suite_layers(root)
    if sql_suite is None:
        findings.append(f"B3: the migration tree names {want[MEASURED_KEYS[3]]} distinct ciphersuite values; §3 "
                        f"claims exactly one, and a second one is a protocol change rather than an edit")
    elif native_suite != sql_suite:
        findings.append(f"B3: native's SUPPORTED_CIPHERSUITE ({native_suite!r}) is not the suite the migrations name "
                        f"({sql_suite!r}) — the two layers this page says must agree have diverged")
    wire, aad = envelope_field_lists(root)
    if wire != aad:
        findings.append(f"B3: the envelope serializes {wire} field(s) but the authenticated-data projection covers "
                        f"{aad} — the page quotes the envelope's promise that every field is in the projection, and "
                        f"a field outside it is a field that can be rewritten in transit")
    if prefix != "2,0,1":
        findings.append(f"B3: the envelope prefix is [{prefix}] rather than [2, 0, 1], so the version and suite ID "
                        f"§3 describes are no longer what a parser reads")

    # B4 — the acceptance's own sentences, and the claim it forbids.
    if not QUOTE_ENVELOPE.search(flat):
        findings.append("B4: the envelope's own prohibition (\"callers must not retry these bytes through the legacy "
                        "decoder\") is no longer quoted; that line, not this page, is the anti-confusion contract")
    if not QUOTE_PROCESSOR.search(flat):
        findings.append("B4: the receive path's refusal to guess an unbound row into the MLS path is no longer "
                        "quoted; that is the sentence the acceptance is actually about")
    for para in prose_only(raw).split("\n\n"):
        for sentence in re.split(r"(?<=[.!?])\s+", re.sub(r"\s+", " ", para)):
            m = RELABEL.search(sentence)
            if m and not NEGATOR.search(m.group(0)):
                findings.append(f"B4: this sentence hands the conversation flag or a migration the power to convert "
                                f"stored rows, which §4's constraint set forbids: \"{m.group(0)[:150]}\"")
                break

    # B5 — the page may not be ticked off while the tree is unsafe.
    roadmap = read(root / ROADMAP)
    if re.search(r"^- \[ \] \*\*" + BOX, roadmap, re.M):
        findings.append(f"B5: {ROADMAP} still has {BOX} unchecked while the page exists; check it or delete the page")
    closed = re.search(r"^- \[x\] \*\*" + BOX + r"[^\n]*", roadmap, re.M)
    if closed and (DOC not in closed.group(0) or Path(__file__).name not in closed.group(0)):
        findings.append(f"B5: the {BOX} closing note must name both {DOC} and {Path(__file__).name}")
    branches, _ = check_branches(root)
    if branches != 3:
        findings.append(f"B5: {CONSTRAINT} defines {branches} row shape(s), not 3 — whatever the fourth is, the "
                        f"transition graph in §4 has to be redrawn before this box can be called closed")
    if want[MEASURED_KEYS[1]]:
        findings.append(f"B5: {want[MEASURED_KEYS[1]]} client-callable function(s) can flip a conversation's MLS flag "
                        f"(§5 says none), so a legacy conversation can now be turned into an MLS one from the app")
    if want[MEASURED_KEYS[2]]:
        findings.append(f"B5: {want[MEASURED_KEYS[2]]} statement(s) clear a bound mls_transport without tombstoning; "
                        f"relabelling is possible and §4's immutability sentence is false")

    # B7 — the live read-back, if any, has to be a read-back and not an adjective.
    if LIVE_MARKER in raw:
        seg = " ".join(raw.split(LIVE_MARKER, 1)[1].split("\n\n", 1)[0].split())
        if not _DATED.search(seg):
            findings.append("B7: the live read-back carries no date; a schema read is only as current as the day it "
                            "ran, and an undated one reads as a promise about today")
        if not LIVE_ROUTE.search(seg):
            findings.append("B7: the live read-back does not name its route as `select`-only, which is the reason a "
                            "catalog read is admissible here at all")
        if not LIVE_REF.search(seg):
            findings.append("B7: the live read-back does not name the project it was run against")
        if len(re.findall(r"\*\*\d+\*\*", seg)) < 2:
            findings.append("B7: the live read-back quotes no numbers, so it reads as 'we also checked' rather than "
                            "as a measurement")
        if NO_LIVE_ADMISSION.search(raw):
            findings.append("B7: the page carries a live read-back and also admits there was none — one of the two "
                            "is stale, and the reader cannot tell which")
    elif not NO_LIVE_ADMISSION.search(raw):
        findings.append("B7: the page neither reports a live catalog read nor admits that there was none; "
                        "'read from the files' and 'read from the deployed database' are different claims and a "
                        "security reader needs to know which one this is")

    # B6 — scope admission.
    findings.extend(status_findings(flat))

    notes.append("MEASURED (re-derived): " + "; ".join(f"{k}={v}" for k, v in want.items()))
    notes.append(f"suite layers: sql={sql_suite!r} native={native_suite!r} envelope-prefix=[{prefix}]")
    flag_fns = sorted({n for n, _p, b in functions(root) if re.search(r"set\s+group_e2ee_enabled\s*=", b, re.I)})
    notes.append(f"flag mutators: {', '.join(flag_fns) or '(none)'}; "
                 f"client-granted: {[n for n in flag_fns if granted_to_clients(root, n)] or '(none)'}")
    notes.append(f"{CONSTRAINT}: {branches} branches; scanner saw "
                 f"{len(functions(root))} function definitions across {len(migrations(root))} files")
    return findings, notes


def findings(root: Path) -> list[str]:
    return check(root)[0]


def main(argv: list[str]) -> int:
    found, notes = check(ROOT)
    if "--report" in argv:
        for note in notes:
            print("  " + note)
        return 0 if not found else 1
    if found:
        for f in found:
            print(f"FINDING: {f}")
        print(f"FAIL: MLS group identity/suite mapping — {len(found)} finding(s)")
        return 1
    print(f"PASS: MLS group identity/suite mapping — {DOC} keeps the two formats apart at the row, names one "
          f"ciphersuite across three layers, and quotes the two refusals that make confusion impossible "
          f"(CHECK branches=3, no client-callable flag mutator, no tombstone-free clearing)")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
