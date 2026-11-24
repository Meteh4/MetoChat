#!/usr/bin/env python3
"""P04-020 — the Realtime authorization-cache limits page must keep matching the policies and RPCs it cites.

The box's acceptance is a distinction: access to hints and old ciphertext is not access to future epoch secrets.
Every sentence that keeps that distinction honest is a claim about a *policy*, a *function body*, or a *count of
call sites*, so every one of them is re-derived here instead of being read back out of the document.

Rules
    D1  the document exists and carries the three clauses as sections, and cites the two things it depends on but
        does not own: `tools/verify-realtime-hints-only.py` (the hint has no payload) and
        `docs/security/group-fs-pcs-limits.md` (why past-epoch retention still decrypts the recent past locally).
    D2  the `MEASURED:` line is re-derived key by key: how many winning SELECT policies on `realtime.messages` and on
        `public.messages` are gated by `is_conversation_participant`, whether `accept_mls_group_commit` writes
        membership at all, whether `remove_group_member` deletes it, and how many client paths can produce a
        leaf-evicting commit. A count that drifts in either direction is a finding, including one that drifts
        because the missing Remove path finally arrived.
    D3  ADR 0002 still records *why* Broadcast was chosen over per-change RLS checks. That sentence is the whole
        justification for treating a stale authorization as a limit rather than a leak; if it is edited away, this
        page's §1 has to be re-read before it can be trusted again.
    D4  no sentence may let the transport boundary stand in for the cryptographic one — a sentence about
        policies/RLS/membership may not claim that a former member is prevented from deriving future keys.
        The page's own balancing sentence is required verbatim, so it cannot be quietly softened.
    D5  roadmap coupling: the page's own box stays checked; P04-010 remains open while the measured Remove-path
        count is zero, and it cannot close merely because the separate self-update box P04-068 is checked.
    D6  the scope admission is structural: one verdict per layer under `**Layer status.**`, and a verdict that reads
        as a run must cite a date and a reported count.

Run from the repository root. Read-only: nothing here queries the database or builds anything.
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DOC = "docs/security/realtime-authorization-cache-limits.md"
MIG = "supabase/migrations"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"
ADR002 = "docs/adr/0002-messaging-architecture.md"
HINTS_GATE = "tools/verify-realtime-hints-only.py"
GROUP_DOC = "docs/security/group-fs-pcs-limits.md"
BOX = "P04-020"
GAP_BOX = "P04-010"
COMMIT_FN = "accept_mls_group_commit"
REMOVE_FN = "remove_group_member"
MEMBERSHIP = "is_conversation_participant"
WRAPPER = "SerializedMlsConversationAdapter.kt"
EXCLUDE_PARTS = ("/build/", "/bindings/", "/.git/")

CLAUSES = (
    "## 1. Hints: authorized once, when the channel is joined",
    "## 2. Old ciphertext: authorized per read",
    "## 3. Future epoch secrets: not a Realtime or an RLS matter",
)
BALANCING = "transport revocation is real and cryptographic eviction is not"

# The sentence ADR 0002 uses to record the trade this page leans on. Matched loosely on purpose: the
# wording may be reflowed, the substance may not disappear.
ADR_REASON = re.compile(r"Postgres Changes runs an RLS check per subscriber per change", re.I)

FALSE_SECURITY = re.compile(
    r"\b(?:policy|policies|RLS|realtime|membership|removal|unsubscrib\w+|cache)\b"
    r"[^.]{0,110}\b(?:prevents?|blocks?|stops?|denies?|guarantees?|ensures?|protects?)\b"
    r"[^.]{0,80}\b(?:deriv\w+|read\w+|access|decrypt\w*)\b[^.]{0,60}\b(?:future|later|subsequent)\b",
    re.I,
)


def read(path: Path) -> str:
    try:
        return path.read_text(encoding="utf-8", errors="ignore")
    except OSError:
        return ""


def migrations(root: Path) -> list[Path]:
    return sorted((root / MIG).glob("*.sql"))


def policy_state(root: Path, table: str, command: str) -> dict[str, str]:
    """The winning `name -> clause` map for policies on `table`, replayed in migration order.

    Reading the whole migration tree rather than one file is the point: a policy that a later migration drops and
    never recreates must not be counted, and a policy that a later migration replaces must be read in its new form.
    """
    state: dict[str, str] = {}
    create = re.compile(
        r"create\s+policy\s+\"(?P<name>[^\"]+)\"\s+on\s+" + re.escape(table) + r"\s+for\s+" + command + r"\b(?P<body>[\s\S]{0,600}?)\n\s*using\s*\((?P<using>[\s\S]{0,400}?)\)",
        re.I,
    )
    drop = re.compile(r"drop\s+policy\s+(?:if\s+exists\s+)?\"(?P<name>[^\"]+)\"\s+on\s+" + re.escape(table), re.I)
    for path in migrations(root):
        text = re.sub(r"--[^\n]*", "", path.read_text(encoding="utf-8", errors="ignore"))
        for m in drop.finditer(text):
            state.pop(m.group("name"), None)
        for m in create.finditer(text):
            state[m.group("name")] = m.group("using")
    return state


def function_body(root: Path, name: str) -> str:
    """The body of the *winning* definition of `public.name`, found by dollar-quote scanning."""
    text_all = ""
    # `create function` as well as `create or replace function`: a successor written with the bare form must still
    # win the ordering, or this gate would keep quoting the definition it replaced.
    DEF = r"create(?:\s+or\s+replace)?\s+function\s+public\." + re.escape(name) + r"\s*\("
    for path in migrations(root):
        text = path.read_text(encoding="utf-8", errors="ignore")
        if re.search(DEF, text, re.I):
            text_all = text
    m = list(re.finditer(DEF, text_all, re.I))
    if not m:
        return ""
    tail = text_all[m[-1].start():]
    start = tail.find("$$")
    if start < 0:
        return ""
    end = tail.find("$$;", start + 2)
    return tail[start + 2:end] if end > 0 else tail[start + 2:]


def kotlin_sources(root: Path) -> list[Path]:
    out: list[Path] = []
    for suffix in (".kt", ".swift"):
        out += [p for p in sorted(root.rglob(f"*{suffix}")) if not any(part in str(p) for part in EXCLUDE_PARTS)]
    return out


def remove_path_producers(root: Path) -> int:
    """Count only production Remove intent constructors and native Remove implementation/call sites.

    Generic `.propose(...)` calls include ordinary Add and self-update commits; they cannot establish leaf
    eviction. Likewise self-update symbols rotate only this device's leaf and are deliberately excluded.
    """
    call_sites = 0
    for path in kotlin_sources(root):
        if path.name == WRAPPER or "/commonTest/" in path.as_posix():
            continue
        call_sites += len(re.findall(r"MlsProposalIntent\.RemoveDevice\s*\(", read(path)))
    native = "\n".join(read(p) for p in sorted((root / "native/mls-core/src").glob("*.rs")))
    natives = len(re.findall(r"\bpub(?:\(crate\))?\s+fn\s+remove_member\b|\bremove_member\s*\(", native))
    return call_sites + natives


def measured(root: Path) -> dict[str, int]:
    hints = sum(1 for clause in policy_state(root, "realtime.messages", "select").values() if MEMBERSHIP in clause)
    reads = sum(1 for clause in policy_state(root, "public.messages", "select").values() if MEMBERSHIP in clause)
    commit_body = function_body(root, COMMIT_FN)
    remove_body = function_body(root, REMOVE_FN)
    writes = len(re.findall(r"(?:insert\s+into|delete\s+from|update)\s+public\.conversation_participants\b", commit_body, re.I))
    deletes = len(re.findall(r"delete\s+from\s+public\.conversation_participants\b", remove_body, re.I))
    return {
        "membership-gated SELECT policies on realtime.messages": hints,
        "membership-gated SELECT policies on public.messages": reads,
        f"membership writes inside {COMMIT_FN}": writes,
        f"membership deletes inside {REMOVE_FN}": deletes,
        "client paths that can produce a leaf-evicting commit": remove_path_producers(root),
    }


def parse_measured(raw: str) -> dict[str, int] | None:
    m = re.search(r"MEASURED:(.*?)(?:\n\s*\n)", raw, re.S)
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


STATUS_MARKER = "**Layer status.**"
LAYERS = ("gradle", "cargo", "device", "probe")
_UNRUN = re.compile(r"\bno\b|\bnot\b|\bnone\b|\bnever\b|unobserved|unrun|\bnot run\b", re.I)
_RAN = re.compile(r"\b(?:run|ran|executed|passed|verified)\b", re.I)
_DATED = re.compile(r"\d{4}-\d{2}-\d{2}")
_COUNT = re.compile(r"\d+ (?:passed|tests|tasks|failed)")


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
        return [f"{DOC}: no `{STATUS_MARKER}` bullet; the page must say per layer ({', '.join(LAYERS)}) whether a "
                f"result underlies it, in a shape a stale admission cannot also satisfy"]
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

    # D1 — the clauses and the dependencies the page borrows.
    for heading in CLAUSES:
        if heading not in raw:
            findings.append(f"D1: {DOC} lost the section `{heading}`, which is one of the three accesses the "
                            f"acceptance asks to be kept apart")
    if HINTS_GATE not in flat:
        findings.append(f"D1: the page no longer cites {HINTS_GATE}; its \"the cache is a limit, not a leak\" "
                        f"argument is only true while the hint carries no payload, and that owner must be named")
    if GROUP_DOC not in flat:
        findings.append(f"D1: the page no longer cites {GROUP_DOC}, which owns why already-held rows stay "
                        f"decryptable after retention policy")

    # D2 — the measured line.
    want = measured(root)
    got = parse_measured(raw)
    if got is None:
        findings.append("D2: no `MEASURED:` paragraph; the page's counts have to be re-derivable by something other "
                        "than the author's memory")
    else:
        for key, value in want.items():
            if key not in got:
                findings.append(f"D2: `MEASURED:` dropped `{key}`; the tree gives {value}")
            elif got[key] != value:
                findings.append(f"D2: `MEASURED:` says `{key}` = {got[key]}, the tree gives {value}")
        for key in got:
            if not key.startswith("!bad") and key not in want:
                findings.append(f"D2: `MEASURED:` carries `{key}`, which nothing here derives — remove it or make it "
                                f"derivable")
        if any(k.startswith("!bad") for k in got):
            findings.append("D2: a `MEASURED:` value is not an integer, so it cannot be compared with the tree")
    if want["membership-gated SELECT policies on realtime.messages"] == 0:
        findings.append("D2: no winning SELECT policy on `realtime.messages` is membership-gated any more, so §1's "
                        "whole premise (hints reach participants only) needs re-reading")
    if want["client paths that can produce a leaf-evicting commit"] > 0:
        findings.append("D2: a leaf-evicting commit path exists now "
                        f"({want['client paths that can produce a leaf-evicting commit']} producer(s)); §3 must be "
                        "rewritten from \"does not yet\" to the merged-commit behaviour, and the box re-measured")

    # D3 — the reason on record in ADR 0002.
    adr = read(root / ADR002)
    if not ADR_REASON.search(adr):
        findings.append(f"D3: {ADR002} no longer records that per-change RLS was traded away for Broadcast. That "
                        f"sentence is why §1 calls a stale authorization a limit; without it the page is asserting a "
                        f"trade nobody documented")

    # D4 — the boundary may not be described as cryptographic.
    # Code spans and the `MEASURED:` paragraph are left out of the claim scan: identifiers and data lines are not
    # prose, and a rule that fires on them trains the reader to ignore it. (A missing sentence terminator makes the
    # data line swallow the next paragraph, which is how the first draft reported a claim that was never made.)
    prose = re.sub(r"MEASURED:[\s\S]*?(?=\n\s*\n|$)", " ", raw)
    prose = " ".join(re.sub(r"`[^`]*`", "", prose).split())
    for sentence in re.split(r"(?<=[.!?])\s+", prose):
        m = FALSE_SECURITY.search(sentence)
        if m:
            findings.append(f"D4: a sentence lets the transport boundary stand in for the key boundary: "
                            f"\"{m.group(0)[:140]}…\"")
    if BALANCING not in flat:
        findings.append(f"D4: the page no longer states its own balancing clause (\"{BALANCING}\"), which is the one "
                        f"sentence the acceptance reduces to")

    # D5 — roadmap coupling.
    roadmap = read(root / ROADMAP)
    if re.search(r"^- \[ \] \*\*" + BOX, roadmap, re.M):
        findings.append(f"D5: {ROADMAP} still has {BOX} unchecked while the page exists; check it or delete the page")
    gap = re.search(r"^- \[([ x])\] \*\*" + GAP_BOX + r"[^\n]*", roadmap, re.M)
    if gap is None:
        findings.append(f"D5: {ROADMAP} lost {GAP_BOX}, the box that owns the missing Remove path §3 discloses")
    elif gap.group(1) == "x" and want["client paths that can produce a leaf-evicting commit"] == 0:
        findings.append(f"D5: {GAP_BOX} is checked while the tree still produces no leaf-evicting commit")

    # D6 — scope admission.
    findings.extend(status_findings(flat))

    notes.append("policies: " + " ".join(f"{k}={v}" for k, v in want.items()))
    notes.append(f"commit-fn membership writes: {want['membership writes inside ' + COMMIT_FN]}; "
                 f"remove-fn deletes: {want['membership deletes inside ' + REMOVE_FN]}")
    return findings, notes


def findings(root: Path) -> list[str]:
    return check(root)[0]


def main(argv: list[str]) -> int:
    root = ROOT
    found, notes = check(root)
    if "--report" in argv:
        for note in notes:
            print("  " + note)
        return 0
    if found:
        for f in found:
            print(f"FINDING: {f}")
        print(f"FAIL: Realtime authorization-cache limits — {len(found)} finding(s)")
        return 1
    print(f"PASS: Realtime authorization-cache limits — {DOC} keeps the three accesses apart, its MEASURED line "
          f"matches the migrations and the tree (hints and reads share `{MEMBERSHIP}`, `{COMMIT_FN}` writes no "
          f"membership, `{REMOVE_FN}` deletes exactly one, leaf eviction has "
          f"{measured(root)['client paths that can produce a leaf-evicting commit']} producers), ADR 0002 still "
          f"records the trade, no sentence confuses transport with keys, and {GAP_BOX} is still open")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
