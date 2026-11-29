#!/usr/bin/env python3
"""P04-039 — the group FS/PCS limits document must keep saying what the tree does.

A page about forward secrecy and post-compromise security fails in two opposite ways. It can quote a retention
number that a later commit changed, and it can describe a capability whose absence it was written to disclose —
after which the page is not documentation, it is a stale claim with a date on it. So nothing here greps for
comforting words. The gate re-measures the source and the tree, and compares the document's own `MEASURED:` line
against the result.

Rules
  G1  the document exists and carries its three acceptance clauses as headings — past recipient copies, the
      compromised-leaf window, the update round trip. That is the box's acceptance, so a heading is the check.
  G2  every figure on the `MEASURED:` line is re-derived: the three policy constants from
      `native/mls-core/src/operational_policy.rs`, and four code-presence counts from the tree. A number that no
      longer matches is a finding; so is a key the document dropped or invented.
  G3  the prose figures the page quotes as policy (`MaxEpochs(n)`, `n` skipped generations, `n days`) are the same
      derived values, not merely present.
  G4  any sentence naming post-compromise security must qualify it — a round trip, a negation, or the open box —
      because the unqualified sentence is exactly the claim this box exists to stop.
  G5  the policy of record stays where it was written: ADR 0078 still states the self-update cadence, and the
      roadmap still carries P04-010, the separate member-eviction gap this page documents. The gate fails if
      P04-010 is checked while no production RemoveDevice intent caller exists; P04-068 may close independently
      when its self-update acceptance is validated.
  G6  the scope admission is structural: one verdict per layer under `**Layer status.**`, and a verdict that reads
      as a run must cite a date and a reported count.

Run from the repository root. Read-only; no build, no Gradle, no database.
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

DOC = "docs/security/group-fs-pcs-limits.md"
POLICY_RS = "native/mls-core/src/operational_policy.rs"
ADR = "docs/adr/0078-mls-operational-policy.md"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"
BOX = "P04-039"
GAP_BOX = "P04-010"
# Generated UniFFI bindings restate the trait surface; they are not call sites.
EXCLUDE_PARTS = ("/build/", "/bindings/", "/.git/")
CLAUSES = (
    "## Past recipient copies",
    "## The compromised-leaf window",
    "## The update round trip",
)
QUALIFIER = re.compile(r"\bnot\b|\bno\b|\bnone\b|\bcannot\b|\bnever\b|\buntil\b|\bonly\b|round|P04-0\d\d", re.I)


def read(path: Path) -> str:
    try:
        return path.read_text(encoding="utf-8", errors="ignore")
    except OSError:
        return ""


def sources(root: Path, suffix: str) -> list[Path]:
    return [p for p in sorted(root.rglob(f"*{suffix}")) if not any(part in str(p) for part in EXCLUDE_PARTS)]


def policy_constants(root: Path) -> dict[str, int]:
    """The retention/ratchet numbers, read from the file that enforces them."""
    text = read(root / POLICY_RS)

    def one(pattern: str) -> int:
        m = re.search(pattern, text)
        return int(m.group(1).replace("_", "")) if m else -1

    return {
        "MAX_PAST_EPOCHS": one(r"const MAX_PAST_EPOCHS:\s*usize\s*=\s*(\d+)"),
        "SENDER_RATCHET_OUT_OF_ORDER_TOLERANCE": one(r"const SENDER_RATCHET_OUT_OF_ORDER_TOLERANCE:\s*u32\s*=\s*(\d+)"),
        "PAST_EPOCH_CLEANUP_AGE_DAYS": one(r"const PAST_EPOCH_CLEANUP_AGE:\s*Duration\s*=\s*Duration::from_secs\((\d+)"),
    }


def tree_counts(root: Path) -> dict[str, int]:
    """How much of the update path actually exists, counted from the tree rather than from memory.

    `update call sites that could stage a self-update` is the number that decides whether the page's central
    sentence is still true, so it is the number the gate re-derives every run: `.propose(` or `.proposeSelfUpdate(` in production outside the
    serialization wrapper (excluding tests), and any construction of `SelfUpdate`/`RemoveDevice`. The native counts answer the same
    question one layer down.
    """
    wrapper = "SerializedMlsConversationAdapter.kt"
    propose = 0
    intents = 0
    kt_files = sources(root, ".kt") + sources(root, ".swift")
    for path in kt_files:
        text = read(path)
        if path.name != wrapper and not re.search(r"/(?:commonTest|androidUnitTest|jvmTest|test)/", path.as_posix()):
            propose += len(re.findall(r"\.(?:propose|proposeSelfUpdate)\(", text))
        intents += len(re.findall(r"MlsProposalIntent\.(SelfUpdate|RemoveDevice)\b|\bdata (?:object|class) (?:SelfUpdate|RemoveDevice)\b", text))
    native = "\n".join(read(p) for p in sorted((root / "native/mls-core/src").glob("*.rs")))
    return {
        "update call sites that could stage a self-update": propose,
        "`SelfUpdate` references in the tree": len(re.findall(r"\bSelfUpdate\b", "\n".join(read(p) for p in kt_files))),
        "native `propose`": len(re.findall(r"\bpub\(crate\) fn propose_intent\b|\bcrate::lifecycle::propose_intent\(", native)),
        "native `self_update` or `remove_member`": len(re.findall(r"\bpub(?:\(crate\))? fn (?:prepare_self_update|self_update_group|remove_member)\b", native)),
    }


def remove_intent_callers(root: Path) -> int:
    """Production constructors for typed member removal, excluding the enum declaration itself."""
    wrapper = "SerializedMlsConversationAdapter.kt"
    count = 0
    for path in sources(root, ".kt"):
        if path.name == wrapper or "/commonTest/" in path.as_posix():
            continue
        count += len(re.findall(r"\bMlsProposalIntent\.RemoveDevice\s*\(", read(path)))
    return count


def measured_line(raw: str) -> dict[str, int] | None:
    """`MEASURED:` key = value pairs, read across the paragraph (the document wraps at ~110 columns)."""
    m = re.search(r"MEASURED:(.*?)(?:\n\s*\n)", raw, re.S)
    if not m:
        return None
    flat = " ".join(m.group(1).split())
    out: dict[str, int] = {}
    for chunk in flat.split(";"):
        if "=" not in chunk:
            continue
        key, _, value = chunk.rpartition("=")
        key = " ".join(key.replace("`", "").split())
        value = value.strip()
        if not re.fullmatch(r"-?\d+", value):
            return {f"!bad {key}": -1}
        out[key] = int(value)
    return out


# --- G6: the scope admission as a structure, shared in shape with the two MLS ceiling gates.
STATUS_MARKER = "**Layer status.**"
_UNRUN = re.compile(r"\bno\b|\bnot\b|\bnone\b|\bnever\b|unobserved|unrun", re.I)
_RAN = re.compile(r"\b(?:run|ran|executed|passed|verified)\b", re.I)
_DATED = re.compile(r"\d{4}-\d{2}-\d{2}")
_COUNT = re.compile(r"\d+ (?:passed|tests|tasks|failed)")
LAYERS = ("gradle", "cargo", "device", "probe")


def layer_verdicts(flat: str, layers: tuple[str, ...]) -> dict[str, str]:
    i = flat.find(STATUS_MARKER)
    if i < 0:
        return {}
    tail = flat[i + len(STATUS_MARKER):]
    found = sorted((tail.find(f"`{lay}`:"), lay) for lay in layers if f"`{lay}`:" in tail)
    out: dict[str, str] = {}
    for n, (pos, lay) in enumerate(found):
        stop = found[n + 1][0] if n + 1 < len(found) else min(len(tail), pos + 340)
        out[lay] = tail[pos + len(f"`{lay}`:"):stop].strip(" -,.;")
    return out


def status_findings(flat: str) -> list[str]:
    if STATUS_MARKER not in flat:
        return [f"{DOC}: no `{STATUS_MARKER}` bullet; the page has to state per layer ({', '.join(LAYERS)}) whether a "
                f"result underlies it, and not in words a stale claim could also satisfy"]
    verdicts = layer_verdicts(flat, LAYERS)
    out: list[str] = []
    for lay in LAYERS:
        text = verdicts.get(lay, "")
        if not text:
            out.append(f"{DOC}: `{STATUS_MARKER}` carries no verdict for `{lay}`")
            continue
        ran_at, unrun_at = _RAN.search(text), _UNRUN.search(text)
        if unrun_at and (not ran_at or unrun_at.start() <= ran_at.start()):
            continue
        if ran_at:
            if not (_DATED.search(text) and _COUNT.search(text)):
                out.append(f"{DOC}: the `{lay}` verdict reads as a run but cites no date and no reported count "
                           f"(text: \"{text[:80]}\")")
            continue
        out.append(f"{DOC}: the `{lay}` verdict (\"{text[:80]}\") is neither an admission of no result nor a dated run")
    return out


def check(root: Path) -> tuple[list[str], list[str]]:
    findings: list[str] = []
    notes: list[str] = []
    raw = read(root / DOC)
    if not raw:
        return [f"{DOC} is missing; the box has no written answer to check"], notes
    flat = " ".join(raw.split())

    # G1 — the acceptance clauses.
    for heading in CLAUSES:
        if heading not in raw:
            findings.append(f"G1: {DOC} has no `{heading}` section, which is one of the three clauses the box names")
    if GAP_BOX not in flat:
        findings.append(f"G1: {DOC} never names {GAP_BOX}, so the member-eviction gap it discloses has no owner")

    # G2 — the MEASURED line against the tree.
    constants = policy_constants(root)
    counts = tree_counts(root)
    # Keys are compared with backticks removed, so the document may write `SelfUpdate` or SelfUpdate freely; a gate
    # that made the difference between those two spellings a finding would be testing typography, not the tree.
    expected = {k.replace("`", ""): v for k, v in {**constants, **counts}.items()}
    stated = measured_line(raw)
    if stated is None:
        findings.append("G2: no `MEASURED:` paragraph; every figure on this page is supposed to be re-derivable, "
                        "which starts with being derived by something other than the author's memory")
    else:
        for key, want in expected.items():
            if key not in stated:
                findings.append(f"G2: `MEASURED:` dropped `{key}`; the tree says {want}")
            elif stated[key] != want:
                findings.append(f"G2: `MEASURED:` says `{key}` = {stated[key]}, the tree gives {want}")
        for key in stated:
            if not key.startswith("!bad") and key not in expected:
                findings.append(f"G2: `MEASURED:` carries `{key}`, which nothing in the tree defines — remove it or "
                                f"point it at a source the gate can read")
        if any(k.startswith("!bad") for k in stated):
            findings.append("G2: a `MEASURED:` value is not an integer, so it cannot be compared with the tree")

    if constants["MAX_PAST_EPOCHS"] > 0 and f"`MaxEpochs({constants['MAX_PAST_EPOCHS']})`" not in flat:
        findings.append(f"G3: the prose no longer quotes `MaxEpochs({constants['MAX_PAST_EPOCHS']})`, the value "
                        f"`{POLICY_RS}` enforces")
    tol = constants["SENDER_RATCHET_OUT_OF_ORDER_TOLERANCE"]
    if tol > 0 and f"`{tol}` skipped sender generations" not in flat:
        findings.append(f"G3: the prose no longer states `{tol}` skipped sender generations as the source defines it")
    days = constants["PAST_EPOCH_CLEANUP_AGE_DAYS"]
    # Anchored to the sentence that owns the claim, not to the number: "7 days" also appears in the ADR quotation,
    # and a rule that passes because some other sentence still carries the figure is not checking anything.
    if days > 0 and f"wall-clock pass of **{days} days**" not in flat:
        findings.append(f"G3: the retention sentence no longer states the wall-clock pass as **{days} days**, the value "
                        f"`{POLICY_RS}` defines")

    # G4 — unqualified PCS claims, read from prose only: identifiers in code spans are names, not assertions, and
    # this very file's name contains "pcs".
    prose = re.sub(r"`[^`]*`", "", " ".join(raw.split()))
    for sentence in re.split(r"(?<=[.!?])\s+", prose):
        if re.search(r"post-compromise|\bPCS\b", sentence, re.I) and not QUALIFIER.search(sentence):
            findings.append(f"G4: an unqualified post-compromise claim, with no round trip, negation or open box in "
                            f"the sentence: \"{sentence[:110]}…\"")

    # G5 — the policy of record and the open gap.
    adr = read(root / ADR)
    if not re.search(r"Self-update cadence \| At least every \*\*\d+ days\*\*", adr):
        findings.append(f"G5: {ADR} no longer states the self-update cadence row. If the cadence is being dropped, "
                        f"that is a decision to make in the ADR and then re-read {DOC} against — not an edit that "
                        f"starts at the document that was written to disclose the gap")
    roadmap = read(root / ROADMAP)
    if re.search(r"^- \[ \] \*\*" + BOX, roadmap, re.M):
        findings.append(f"G5: {ROADMAP} still has {BOX} unchecked while {DOC} exists; check it or delete the page")
    gap = re.search(r"^- \[([ x])\] \*\*" + GAP_BOX + r"[^\n]*", roadmap, re.M)
    if gap is None:
        findings.append(f"G5: {ROADMAP} lost {GAP_BOX}, the box that owns the member-eviction gap this page discloses")
    elif gap.group(1) == "x" and remove_intent_callers(root) == 0:
        findings.append(f"G5: {GAP_BOX} is checked while the tree still has no production RemoveDevice caller")

    # G6 — scope admission.
    findings.extend(status_findings(flat))

    notes.append(f"constants: {' '.join(f'{k}={v}' for k, v in constants.items())}")
    notes.append(f"tree counts: {' '.join(f'{k}={v}' for k, v in counts.items())}")
    return findings, notes


def findings(root: Path) -> list[str]:
    return check(root)[0]


def main(argv: list[str]) -> int:
    root = Path(__file__).resolve().parent.parent
    findings, notes = check(root)
    if "--report" in argv:
        for note in notes:
            print("  " + note)
        return 0
    for line in notes if "--verbose" in argv else []:
        print("  " + line)
    if findings:
        for f in findings:
            print(f"FINDING: {f}")
        print(f"FAIL: group FS/PCS limits — {len(findings)} finding(s)")
        return 1
    print(f"PASS: group FS/PCS limits — {DOC} states the three clauses, its MEASURED line matches the tree "
          f"(retention {policy_constants(root)['MAX_PAST_EPOCHS']} epochs, "
          f"{policy_constants(root)['PAST_EPOCH_CLEANUP_AGE_DAYS']}-day pass, "
          f"{tree_counts(root)['update call sites that could stage a self-update']} update call sites), every "
          f"post-compromise sentence is qualified, ADR 0078's cadence row and {GAP_BOX} are both still there, and "
          f"the scope admission is per-layer rather than per-sentence")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
