#!/usr/bin/env python3
"""Keeps the P04-005 record honest: is a commit bound to its group, its prior epoch, and its roster?

The box's acceptance is narrow — *"a commit cannot be replayed into another group or epoch context"* — and the tree
meets it at both ends, so this gate is not an admission of absence like its sibling for P04-004. It is a
**coupling**: the tick in the roadmap is only allowed while the guards that earned it exist in the files, and every
figure on the page is re-derived on each run rather than quoted from it.

  F1  the page names the three binds and cites the five sources this gate borrows authority from, and carries its
      Box line in the closed form
  F2  every number on the MEASURED line is recomputed from the tree; a figure that no longer matches is a finding
  F3  the roadmap checkbox and the guard set must agree, in both directions
  F4  the structural facts the prose leans on (six group-id sites, seven adjacency sites, the DS's three refusal
      codes, the two row locks, the non-empty roster projection) are re-read
  F5  three negation-aware overreach patterns: the store does not verify a roster, and no gate here certifies a
      build
  F6  the DS's same-cursor comparison is counted by compared fields, not by commas or `or`s on one line
  F7  the layer verdicts, and the shape of a dated `select`-only live read-back

Run:  python3 tools/verify-mls-commit-binding-context.py [--report]
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DOC = "docs/security/mls-commit-binding-and-replay-context.md"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"
LIFECYCLE = "native/mls-core/src/lifecycle.rs"
SENDER = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsOutgoingMessageSender.kt"
ENVELOPE = "core/crypto/src/commonMain/kotlin/com/metoly/metochat/core/crypto/MlsTransportEnvelope.kt"
COORDINATOR = ("core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/"
               "MlsDeviceLifecycleCoordinator.kt")
MIG = "supabase/migrations"
WINNER = "20270118131700_mls_group_commit_sequence.sql"
ACCEPT_FN = "accept_mls_group_commit"

MEASURED_KEYS = (
    "native commit boundaries comparing the exact MLS group id",
    "native sites enforcing prior-epoch adjacency",
    "native sites binding the accepted commit to the pending record by hash",
    "fields the DS compares byte-for-byte at an occupied cursor",
    "distinct MLS error codes raised by the winning accept_mls_group_commit",
    "roster digest columns the DS stores",
    "Kotlin envelope arms refusing a foreign route",
)

CLAUSES = {
    "the three binds, named": ("exact group ID", "prior epoch", "resulting roster"),
    "the refusal each produces is named, not summarised": ("EM017", "EM020", "EM019", "EM024"),
    "retry and replay are separated explicitly": ("retry is", "replay"),
    "the roster limit is stated as the store counting, not verifying": ("counts leaves", "roster digest"),
    "the closed tick is scoped to the acceptance text": ("closed by measurement", "acceptance text"),
}
BORROWED = (
    "tools/latest-migrations.py",
    "docs/security/mls-membership-policy-carriers.md",
    "scripts/selftest",
    "MlsTransportEnvelope.kt",
    WINNER,
)

GROUP_ID_SITE = re.compile(r"group_id\(\)\.as_slice\(\) != group_id")
EPOCH_ADJACENCY = re.compile(r"epoch\(\)\.as_u64\(\)\.checked_add\(1\) != Some\(accepted_epoch\)")
PENDING_HASH = re.compile(r"accepted_commit_hash != pending\.commit_hash\.as_slice\(\)")
ROSTER_REQUIRED = re.compile(r"if committed_leaf_set\.is_empty\(\)")
ROSTER_CEILING = re.compile(r"staged\.members\(\)\.count\(\)\s*>[\s\S]{0,120}max_group_leaves\(\)")
NO_FALLBACK = re.compile(r"never fall back to the 36-byte conversation UUID representation")
DS_COMPARED = re.compile(r"(?:if|or)\s+existing\.([a-z_]+)\s*<>")
DS_CODES = re.compile(r"errcode = '(E[MK][0-9]{3}|EE[0-9]{3})'")
# The three refusal codes the *winning* accept body raises. `mls_epoch_conflict`/EM020 was retired with the
# epoch cursor it belonged to; `mls_commit_conflict` (EM019) is what replaced it at the same seam.
DS_GUARDS = ("wrong_mls_group", "mls_commit_hash_mismatch", "mls_commit_conflict")
ROSTER_COLUMN = re.compile(r"(?:create table|add column)[\s\S]{0,120}?\b"
                           r"(roster|leaf_set|committed_leaf|member_digest|roster_digest)\w*"
                           r"\s+(?:text|bytea|uuid|jsonb)")
ENVELOPE_ARM = re.compile(r"MlsTransportEnvelopeFailure\.Wrong(?:Conversation|Epoch)")
LIVE_MARKER = "**Live read-back**"
STATUS_MARKER = "**Layer status.**"
LAYERS = ("gradle", "cargo", "unit-test", "device", "probe")
_UNRUN = re.compile(r"\bno\b|\bnot\b|\bnone\b|\bnever\b|unobserved|unrun|\bnot run\b", re.I)
_RAN = re.compile(r"\b(?:run|ran|executed|passed|verified)\b", re.I)
_DATED = re.compile(r"\d{4}-\d{2}-\d{2}")
_COUNT = re.compile(r"\d+ (?:passed|tests|tasks|failed|classes)")

OVERREACH = (
    (re.compile(r"(?:the|its) (?:data plane|store|DS)[^.]{0,60}(?:verif|compar|authenticat)\w{0,2}[^.]{0,40}"
                r"(?:roster|leaf set)", re.I),
     "claims the store checks a roster; §4 measures that it counts leaves and caps them, and the digest column "
     "does not exist (0 columns), so the store has nothing to compare against"),
    (re.compile(r"leaf_count[^.]{0,40}(?:is|acts as|doubles as)[^.]{0,30}(?:roster|digest|hash)", re.I),
     "reads `leaf_count` as a roster commitment; it is a counter advanced by `+ array_length(p_key_packages, 1)` "
     "in the same transaction (§4)"),
    (re.compile(r"(?:cannot|can never|impossible to) (?:be )?replayed (?:at all|ever|in any way)", re.I),
     "states an absolute; the box's acceptance is scoped to another group or epoch context, and delivery-level "
     "replay is P04-009 (§5)"),
)


def read(path: Path) -> str:
    try:
        return path.read_text(encoding="utf-8")
    except (OSError, UnicodeDecodeError):
        return ""


def strip_rs(text: str) -> str:
    text = re.sub(r"/\*[\s\S]*?\*/", "", text)
    return "\n".join(re.sub(r"//.*$", "", line) for line in text.split("\n"))


def production(text: str) -> str:
    """Drop the file's `#[cfg(test)] mod tests { … }` block so a test-only mirror cannot satisfy a count."""
    out, i = [], 0
    for m in re.finditer(r"#\[cfg\(test\)\]\s*\n\s*(?:pub(?:crate)?\s+)?mod tests\s*\{", text):
        depth, j = 1, m.end()
        while j < len(text) and depth:
            if text[j] == "{":
                depth += 1
            elif text[j] == "}":
                depth -= 1
            j += 1
        out.append(text[i:m.start()])
        i = j
    out.append(text[i:])
    return "".join(out)


CREATE_FN = re.compile(r"create\s+or\s+replace\s+function\s+public\." + ACCEPT_FN + r"\b", re.I)


def accept_body(root: Path) -> str:
    """The winning definition of the accept function, resolved the way `tools/latest-migrations.py` resolves winners.

    Matching on `function public.<name>` alone is not enough: the same file GRANTs and COMMENTs on it after the
    body, and taking the *last* mention of that loose pattern lands on the `grant execute` line and returns a
    fragment with no guards in it — which reads as "the hardening disappeared".
    """
    for path in sorted((root / MIG).glob("*.sql"), reverse=True):
        text = read(path)
        hit = list(CREATE_FN.finditer(text))
        if hit:
            start = hit[-1].start()
            end = text.find("$$;", start)
            return text[start:end if end > 0 else len(text)]
    return ""


def measured(root: Path) -> dict[str, int]:
    lifecycle = production(strip_rs(read(root / LIFECYCLE)))
    body = accept_body(root)
    fields = {m.group(1) for m in DS_COMPARED.finditer(body)}
    codes = set(DS_CODES.findall(body))
    return {
        MEASURED_KEYS[0]: len(GROUP_ID_SITE.findall(lifecycle)),
        MEASURED_KEYS[1]: len(EPOCH_ADJACENCY.findall(lifecycle)),
        MEASURED_KEYS[2]: len(PENDING_HASH.findall(lifecycle)),
        MEASURED_KEYS[3]: len(fields),
        MEASURED_KEYS[4]: len(codes),
        MEASURED_KEYS[5]: len(ROSTER_COLUMN.findall("\n".join(read(f) for f in sorted((root / MIG).glob("*.sql"))))),
        MEASURED_KEYS[6]: len(ENVELOPE_ARM.findall(read(root / ENVELOPE))),
    }


def parse_measured(raw: str) -> dict[str, int] | None:
    lines = raw.split("\n")
    start = next((n for n, l in enumerate(lines) if l.startswith("MEASURED:")), None)
    if start is None:
        return None
    stop = start + 1
    while stop < len(lines) and lines[stop].strip():
        stop += 1
    # The block wraps: it is one statement across several physical lines, so joining first is the difference
    # between parsing seven figures and parsing the three that happened to land on the first line.
    body = re.sub(r"\s+", " ", "\n".join(lines[start:stop])[len("MEASURED:"):])
    out: dict[str, int] = {}
    for chunk in body.split(";"):
        chunk = chunk.strip()
        if not chunk:
            continue
        m = re.match(r"(?P<k>.+?)\s*=\s*(?P<v>\d+)$", chunk, re.S)
        if not m:
            # An entry that is not `key=<int>` is a finding, never a skipped chunk: silently dropping the odd
            # one out is how a gate ends up agreeing with a page that says something else.
            return None
        out[" ".join(m.group("k").split())] = int(m.group("v"))
    return out if out else None


def tick_state(root: Path) -> bool | None:
    for line in read(root / ROADMAP).split("\n"):
        if "P04-005" in line and re.match(r"\s*-\s*\[[ xX]\]", line):
            return line.lower().count("[x") > 0
    return None


NEGATOR = re.compile(r"\b(?:not|never|no|cannot|does not|isn't)\b", re.I)


def prose(text: str) -> str:
    """Page prose with code spans and the MEASURED line removed, so a quote of the tree is not linted as a claim."""
    text = re.sub(r"```[\s\S]*?```", " ", text)
    return re.sub(r"`[^`]*`", " ", "\n".join(l for l in text.split("\n") if not l.startswith("MEASURED:")))


def status_findings(flat: str) -> list[str]:
    if STATUS_MARKER not in flat:
        return [f"{DOC}: no `{STATUS_MARKER}` block; the page must say per layer ({', '.join(LAYERS)}) whether a "
                f"result underlies it"]
    tail = flat.split(STATUS_MARKER, 1)[1]
    found = sorted((tail.find(f"`{lay}`:"), lay) for lay in LAYERS if f"`{lay}`:" in tail)
    out: list[str] = []
    for n, (pos, lay) in enumerate(found):
        stop = found[n + 1][0] if n + 1 < len(found) else min(len(tail), pos + 360)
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
        return [f"{DOC} is missing; P04-005 has no measured record of what binds a commit to its context"], notes

    for label, needles in CLAUSES.items():
        missing = [n for n in needles if n not in raw]
        if missing:
            findings.append(f"F1: the page does not carry the clause \"{label}\" (missing: {', '.join(missing)})")
    for src in BORROWED:
        if src not in raw:
            findings.append(f"F1: the page never cites {src}, which is where this gate takes the fact from")
    box = next((l for l in raw.split("\n") if l.startswith("**Box:**")), "")
    if not box:
        findings.append("F1: the page has no `**Box:**` line naming what this measurement does and does not settle")
    elif "P04-005" not in box or "closed by measurement" not in box:
        findings.append("F1: the Box line must read `**Box:** P04-005 — **closed by measurement on <date> …`; "
                        f"found: {box[:70]!r}")
    elif re.search(r"\bnot closed\b|\bstill open\b", box, re.I):
        findings.append("F1: the Box line says the box is both closed and open; pick one and let F3 hold you to it")

    # F2 — the MEASURED line is a claim about files, so re-derive it.
    got = measured(root)
    stated = parse_measured(raw)
    if stated is None:
        findings.append("F2: no parsable `MEASURED:` line; every figure on this page has to be re-derivable")
    else:
        if set(stated) != set(MEASURED_KEYS):
            extra = sorted(set(stated) - set(MEASURED_KEYS))
            missing = sorted(set(MEASURED_KEYS) - set(stated))
            findings.append(f"F2: the MEASURED line keys do not match the gate's (missing {missing}, unexpected "
                            f"{extra}); a key this gate cannot recompute is a figure it cannot catch going stale")
        for key, value in stated.items():
            if key in got and got[key] != value:
                findings.append(f"F2: `{key}` reads {value} on the page but the tree gives {got[key]}")

    # F3 — the tick and the guard set must agree.
    body = accept_body(root)
    guards_present = all(g in body for g in DS_GUARDS)
    ticked = tick_state(root)
    if ticked is None:
        findings.append("F3: no P04-005 checkbox found in the roadmap; the box cannot be neither open nor closed")
    elif ticked and not (got[MEASURED_KEYS[0]] and got[MEASURED_KEYS[1]] and guards_present):
        findings.append("F3: the roadmap ticks P04-005 while the guards that earned it are not all present "
                        f"(group-id sites {got[MEASURED_KEYS[0]]}, adjacency sites {got[MEASURED_KEYS[1]]}, "
                        f"DS guards complete: {guards_present})")
    elif not ticked and got[MEASURED_KEYS[0]] and got[MEASURED_KEYS[1]] and guards_present:
        findings.append("F3: the tree satisfies the acceptance text (group-id equality, epoch adjacency, the three "
                        "DS refusal codes) while the box is still open and the page still describes the guards as "
                        "measured — close it, or say what this gate misread")

    # F4 — the structural facts the prose rests on.
    lifecycle = production(strip_rs(read(root / LIFECYCLE)))
    if not ROSTER_REQUIRED.search(lifecycle):
        findings.append("F4: `encode_group_result` no longer refuses an empty committed leaf set, so §4's "
                        "\"the client refuses to build a commit without one\" is false")
    elif "may not be empty" not in raw:
        findings.append("F4: the leaf-set non-empty guard exists but the page no longer states it")
    if not ROSTER_CEILING.search(lifecycle):
        findings.append("F4: the staged roster is no longer checked against `max_group_leaves()`, which is the only "
                        "place §4's \"sized\" claim lives")
    if not NO_FALLBACK.search(read(root / SENDER)):
        findings.append("F4: the send path no longer carries the 36-byte-UUID fallback refusal, and §2 is built on "
                        "that sentence existing next to the code it governs")
    if "coalesce(max(e.commit_seq), 0) + 1" not in body:
        findings.append("F4: the DS no longer allocates order from `coalesce(max(e.commit_seq), 0) + 1`; §3's "
                        "cursor paragraph depends on the sequence being the only ordering truth")
    if "coalesce(max(e.epoch) + 1, 1)" in body or "max(e.epoch) + 1" in body:
        findings.append("F4: the winning accept body still infers ordering from `max(e.epoch) + 1`; the sequence "
                        "must be the cursor, and an epoch maximum reintroduces the slot the sender controls")
    if body.count("for update") < 3:
        findings.append(f"F4: the accept function takes {body.count('for update')} row lock(s); §3's "
                        "\"looked up … with `for update`\" depends on three — the group row, the existing-hash "
                        "row and the supersede target")
    for guard in DS_GUARDS:
        if guard not in body and f"`{guard}`" not in raw:
            findings.append(f"F4: `{guard}` is gone from the winning accept body and the page does not say so")
    if got[MEASURED_KEYS[6]] < 2:
        findings.append(f"F4: the Kotlin envelope throws {got[MEASURED_KEYS[6]]} route-refusal arm(s); §1 lists both "
                        "as the decode-time catch that precedes MLS state")
    if not re.search(r"it\.epoch == nativeLifecycle\.epoch", read(root / COORDINATOR)):
        findings.append("F4: the coordinator no longer epoch-checks the leaf set it parses, which is the only "
                        "client-side link between §4's projection and the commit that carried it")

    # F5 — overreach, negation-aware.
    text = prose(raw)
    for sentence in re.split(r"(?<=[.!?])\s+", text):
        for pattern, why in OVERREACH:
            if pattern.search(sentence) and not NEGATOR.search(sentence):
                findings.append(f"F5: overreach — {why}. Found: \"{sentence.strip()[:110]}\"")

    # F6 — the same-cursor comparison counted by compared columns, not by `or`s on one line.
    fields = sorted({m.group(1) for m in DS_COMPARED.finditer(body)})
    if len(fields) < 8:
        findings.append(f"F6: the same-cursor check compares {len(fields)} field(s) ({fields}); the page's "
                        "\"eight fields … must match it exactly\" needs the list to say so too")
    elif len(fields) > 8 and re.search(r"eight fields", raw):
        findings.append(f"F6: the store now compares {len(fields)} fields at an occupied cursor while the page "
                        "still counts eight — the wider the check, the more the prose has to move")

    # F7 — the read-back shape, then the layer verdicts.
    flat = " ".join(raw.split())
    if LIVE_MARKER not in flat:
        findings.append("F7: no `**Live read-back**` marker; this page asserts what a deployed function contains, "
                        "so it has to say when that was read and how")
    else:
        tail = flat.split(LIVE_MARKER, 1)[1][:900]
        if "select" not in tail.lower():
            findings.append("F7: the read-back does not say it was `select`-only; reading a function definition is "
                            "fine, writing one from a verification page is not")
        if not _DATED.search(tail):
            findings.append("F7: the read-back carries no date; `pg_get_functiondef` drifts without one")
        if "wflcfgmqwymgqnuuxwqc" not in tail:
            findings.append("F7: the read-back does not name the project ref it read, so the number cannot be "
                            "re-checked against anything")
        for needle in ("mls_group_commit_events", "accept_mls_group_commit"):
            if needle not in tail:
                findings.append(f"F7: the read-back must report `{needle}`; {needle} is what the box's store claims "
                                "rest on")
    findings.extend(status_findings(flat))

    if findings:
        return findings, notes
    m = measured(root)
    notes.append("MEASURED: " + "; ".join(f"{k}={m[k]}" for k in MEASURED_KEYS))
    notes.append(f"winning accept body: {len(body)} chars, {body.count('raise exception')} raises, "
                 f"{body.count('for update')} locks")
    notes.append(f"checkbox: {'ticked' if ticked else 'open'}; DS guards complete: {guards_present}")
    return [], notes


def findings(root: Path) -> list[str]:
    """The gate's verdict for a tree, without the PASS/MEASURED chatter — the shape the mutation cases assert on."""
    return check(root)[0]


def main(argv: list[str]) -> int:
    findings, notes = check(ROOT)
    for note in notes:
        print("  " + note)
    if findings:
        for f in findings:
            print(f"FINDING: {f}")
        print(f"FAIL: MLS commit binding context — {len(findings)} finding(s)")
        return 1
    print("PASS: MLS commit binding context — docs/security/mls-commit-binding-context.md keeps P04-005's tick "
          "tied to the guards that earned it: group-id equality and epoch adjacency in native, the DS's group "
          "comparison, epoch cursor and digest recomputation, and a roster the store counts but cannot verify")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
