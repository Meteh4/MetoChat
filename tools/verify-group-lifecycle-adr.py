#!/usr/bin/env python3
"""Gate for ADR 0068 — MLS group lifecycle, commit semantics, and where authority actually sits.

The box (roadmap P04-001) asks for a record of five things: group lifecycle, proposal/commit semantics, epoch
management, admin authority, and the boundary between MLS membership authenticity and metadata hiding. Its acceptance
is a *limit*: the ADR must not claim MLS hides membership or timing from the Delivery Service. A document can satisfy
that by accident (never mention the DS) and can violate it the moment the tree moves, so the rules below re-derive
the document's substance from `supabase/migrations/` every time they run:

  A1  the record exists at its reserved path and carries the header lines the other ADRs here carry; it cites the
      decisions it must not re-decide (ADR 0077, ADR 0078) and the pages that already own the numbers it borrows.
  A2  the lifecycle table between the generated markers equals a table rebuilt from the migration tree — one row per
      stage, with the file that defines the winning version, the public tables that version writes, and the refusal
      codes it raises. A renamed function, a new write, a dropped check or a redefinition that changes the codes all
      fail here, because the table is not allowed to be a summary.
  A3  every number on the `MEASURED:` line is re-derived, unknown keys and non-integers are refused, and the writer
      census is checked for completeness: the set of functions writing the three MLS directory tables must be the
      set the table lists, or a new write path has appeared that the record does not mention.
  A4  the acceptance clause is present, and no sentence may claim MLS *hides* membership, the roster, sender
      identity or timing from the Delivery Service. The lint reads prose with code spans and the data line removed,
      because a rule aimed at a sentence and pointed at a table bans numbers instead of errors.
  A5  the metadata half is conditional on the code it describes: the per-device Welcome redaction predicate must
      still be in the winning `get_mls_group_commit_events`, since §5 says the DS redacts rather than serves every
      member's invitation bytes to everybody.
  A6  roadmap coupling: the box is checked with a closing note naming this page and this gate, and P04-010 stays
      open while the tree produces no leaf-evicting commit; P04-068 is the separate self-update acceptance.
  A7  the scope admission is structural — one verdict per layer under `**Layer status.**`, and a verdict that reads
      as a run must cite a date and a reported count.

Read-only: nothing here queries a database, builds, or runs a test suite. `--emit-table` prints what A2 expects, which
is how the table in the record was written in the first place.

Usage:
    python3 tools/verify-group-lifecycle-adr.py [--report|--emit-table]
"""

from __future__ import annotations

import importlib.util
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DOC = "docs/adr/0068-mls-group-lifecycle-and-admin-authority.md"
MIG = "supabase/migrations"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"
BOX = "P04-001"
GAP_BOX = "P04-010"
SIBLING_GATE = "tools/verify-realtime-authz-cache-limits-doc.py"

BEGIN = "<!-- BEGIN GENERATED: group lifecycle (tools/verify-group-lifecycle-adr.py) -->"
END = "<!-- END GENERATED -->"

# The record's two tracks. The MLS track is the four RPCs that move the group's key material; the membership track
# is the three that move `conversation_participants` rows. Both lists are checked, not assumed: A3's writer census
# fails if a fifth writer of the MLS tables appears anywhere in the migration tree.
MLS_TRACK = ("get_or_create_mls_group", "accept_mls_group_commit", "get_mls_group_commit_events",
             "acknowledge_mls_group_commit")
MEMBERSHIP_TRACK = ("add_group_members", "remove_group_member", "leave_group_conversation")
STAGES = (
    ("MLS", "get_or_create_mls_group"),
    ("MLS", "accept_mls_group_commit"),
    ("MLS", "get_mls_group_commit_events"),
    ("MLS", "acknowledge_mls_group_commit"),
    ("membership", "add_group_members"),
    ("membership", "remove_group_member"),
    ("membership", "leave_group_conversation"),
    ("erasure", "handoff_mls_group_creator_before_profile_delete"),
)
MLS_TABLES = ("mls_conversation_groups", "mls_group_commit_events", "mls_group_commit_acknowledgements")
# The one stage in the MLS track that only reads. Named here, and required by A3 to stay read-only: an exemption that
# is not re-checked is how a whitelist quietly becomes a hole.
READ_ONLY_MLS_STAGE = ("get_mls_group_commit_events",)
COMMIT_FN = "accept_mls_group_commit"
EVENTS_FN = "get_mls_group_commit_events"

HEADER_LINES = ("**Status:**", "**Date:**", "**Owners:**", "**Depends on:**")
CITED_AUTHORITIES = (
    "ADR 0077", "ADR 0078", "ADR 0064", "ADR 0036",
    "tools/verify-admin-sql-authority.py",
    "tools/verify-leaf-ceiling-and-size-bounds.py",
    "docs/security/realtime-authorization-cache-limits.md",
    "docs/security/group-fs-pcs-limits.md",
)

# The acceptance, in the record's own words. A paraphrase that drops the object ("MLS hides nothing") is not the
# claim the box asked for, so the four content words are required together.
ACCEPTANCE = re.compile(r"MLS hides nothing about group membership or delivery timing from the Delivery Service", re.I)

# A sentence that would overstate the protocol's reach is four parts: a subject that could do the hiding, a verb of
# hiding, an object that is actually metadata, and a complement naming whom it is hidden from. All four must appear,
# in order, and no negator may sit anywhere between the subject and the object — which is how the record's own honest sentences
# ("MLS hides nothing about group membership … from the Delivery Service", "the tree is not hidden from the DS")
# stay legal while the dishonest one ("MLS hides group membership from the Delivery Service") is a finding.
OVER_SUBJECT = re.compile(r"\b(?:mls|the protocol|protocol|e2ee|end-to-end encryption|encryption|openmls|"
                          r"the ratchet|ratchet tree|the key schedule)\b", re.I)
OVER_VERB = re.compile(r"\b(?:hides?|hid|conceals?|masks?|shields?|obscures?|keeps?\s+\w+\s+hidden)\b", re.I)
OVER_OBJECT = re.compile(r"\b(?:membership|roster|participant list|member list|who is in the group|group members?|"
                          r"sender identity|delivery timing|timing|metadata|epoch|epochs)\b", re.I)
OVER_FROM = re.compile(r"\b(?:from|against|from the view of|from the eyes of|against the eyes of)\b"
                       r"[^.]{0,60}\b(?:delivery service|\bds\b|backend|server|supabase|postgres|relay)\b", re.I)
OVER_NEGATOR = re.compile(r"\b(?:not|never|nothing|no|cannot|can't|won't)\b", re.I)


def overreach(sentence: str) -> str | None:
    """The offending span, or None if the sentence does not claim metadata confidentiality."""
    sub = OVER_SUBJECT.search(sentence)
    if not sub:
        return None
    verb = OVER_VERB.search(sentence, sub.end())
    if not verb:
        return None
    obj = OVER_OBJECT.search(sentence, verb.end())
    if not obj:
        return None
    # The window a reader would parse as the claim: subject through object. A negator anywhere in it — before the
    # verb ("is not hidden") or after it ("hides nothing about") — turns the sentence into the disclosure this ADR
    # exists to make, so it must not be a finding.
    if OVER_NEGATOR.search(sentence[sub.start():obj.start()]):
        return None
    frm = OVER_FROM.search(sentence, obj.end())
    if not frm:
        return None
    return sentence[sub.start():frm.end()].strip()

MEASURED_KEYS = (
    "MLS-track lifecycle functions naming an admin role in their body",
    "membership-track functions whose body tests an admin role",
    "migrations defining a proposal lane",
    "leaf_count decrements in the migration tree",
    "client-callable group ownership-transfer RPCs",
    f"tables written inside {COMMIT_FN}",
)

LIVE_MARKER = "**Live read-back"
# Either the record says a live catalog read backs its counts, with the date, the `select`-only route and the numbers
# it read, or it says plainly that no such read was made. Silence is the third option this rule exists to forbid: a
# reader who cannot tell which of the two happened will assume the stronger.
NO_LIVE_ADMISSION = re.compile(r"no live (?:catalog|database) read|no live read was made|none was run", re.I)
LIVE_ROUTE = re.compile(r"\bselect`-only", re.I)
LIVE_REF = re.compile(r"\b[a-z0-9]{20}\b")

STATUS_MARKER = "**Layer status.**"
LAYERS = ("gradle", "cargo", "unit-test", "device", "probe")
_UNRUN = re.compile(r"\bno\b|\bnot\b|\bnone\b|\bnever\b|unobserved|unrun|\bnot run\b", re.I)
_RAN = re.compile(r"\b(?:run|ran|executed|passed|verified)\b", re.I)
_DATED = re.compile(r"\d{4}-\d{2}-\d{2}")
_COUNT = re.compile(r"\d+ (?:passed|tests|tasks|failed)")


def _load_sibling():
    """The migration-replay helpers live in P04-020's gate; import them rather than copying the boundaries."""
    path = ROOT / SIBLING_GATE
    spec = importlib.util.spec_from_file_location("authz_cache_gate", path)
    mod = importlib.util.module_from_spec(spec)
    assert spec.loader is not None
    spec.loader.exec_module(mod)
    return mod


SIBLING = _load_sibling()


def read(path: Path) -> str:
    return SIBLING.read(path)


def strip_comments(text: str) -> str:
    return re.sub(r"--[^\n]*", "", text)


def migrations(root: Path) -> list[Path]:
    return SIBLING.migrations(root)


def winning_definition(root: Path, name: str) -> tuple[Path | None, str]:
    """The file and executable body of the last `create or replace function public.name(` in filename order."""
    hit: tuple[Path | None, str] = (None, "")
    for path in migrations(root):
        text = path.read_text(encoding="utf-8", errors="ignore")
        for m in re.finditer(r"create\s+or\s+replace\s+function\s+public\." + re.escape(name) + r"\s*\(", text, re.I):
            tail = text[m.start():]
            start = tail.find("$$")
            body = ""
            if start >= 0:
                end = tail.find("$$;", start + 2)
                body = tail[start + 2:end] if end > 0 else tail[start + 2:]
            hit = (path, body)
    return hit


def writes(body: str) -> list[str]:
    return sorted(set(re.findall(r"(?:insert\s+into|update|delete\s+from)\s+public\.([a-z_]+)", body, re.I)))


def raises(body: str) -> list[str]:
    return sorted(set(re.findall(r"errcode\s*=\s*'([A-Z]{1,2}\d{2,3})'", body)))


def granted_to_clients(root: Path, name: str) -> bool:
    """Whether any migration grants execute on `public.name` to `anon` or `authenticated`."""
    for path in migrations(root):
        text = strip_comments(path.read_text(encoding="utf-8", errors="ignore"))
        for m in re.finditer(r"grant\s+execute\s+on\s+function\s+public\." + re.escape(name) + r"\s*\(", text, re.I):
            if re.search(r"\bto\b[^;]*\b(?:authenticated|anon)\b", text[m.start():m.start() + 400], re.I):
                return True
    return False


def mls_table_writers(root: Path) -> set[str]:
    """Every function in the tree that writes one of the three MLS directory tables."""
    out: set[str] = set()
    for path in migrations(root):
        text = strip_comments(path.read_text(encoding="utf-8", errors="ignore"))
        for table in MLS_TABLES:
            for m in re.finditer(r"(?:insert\s+into|update|delete\s+from)\s+public\." + table + r"\b", text, re.I):
                names = re.findall(r"create\s+or\s+replace\s+function\s+public\.([a-z_]+)\s*\(", text[:m.start()], re.I)
                out.add(names[-1] if names else "(top-level)")
    return out


def measured(root: Path) -> dict[str, int]:
    mls_role = sum(1 for n in MLS_TRACK
                   if re.search(r"\brole\b|\badmin", strip_comments(winning_definition(root, n)[1]), re.I))
    member_admin = sum(1 for n in MEMBERSHIP_TRACK
                       if re.search(r"role\s*=\s*'admin'", strip_comments(winning_definition(root, n)[1]), re.I))
    # A *substring*, not `\bproposal\b`: the shape a proposal lane would actually take in this schema is a parameter
    # named `p_proposal` or a table named `mls_proposals`, and `\b` cannot see either because the underscore is a word
    # character. The first draft used `\bproposal\b` and stayed green while a test migration defined
    # `stage_mls_proposal(p_proposal text)` — a rule that cannot see the thing it bans.
    proposals = sum(1 for p in migrations(root)
                    if "proposal" in strip_comments(p.read_text(encoding="utf-8", errors="ignore")).lower())
    decs = sums = 0
    for path in migrations(root):
        text = strip_comments(path.read_text(encoding="utf-8", errors="ignore"))
        decs += len(re.findall(r"set\s+leaf_count\s*=\s*leaf_count\s*-", text, re.I))
        sums += len(re.findall(r"set\s+leaf_count\s*=\s*leaf_count\s*\+", text, re.I))
    transfer = 0
    for path in migrations(root):
        text = strip_comments(path.read_text(encoding="utf-8", errors="ignore"))
        for m in re.finditer(r"update\s+public\.mls_conversation_groups\b([\s\S]{0,300}?)\bwhere\b", text, re.I):
            if "created_by" in m.group(1).lower():
                names = re.findall(r"create\s+or\s+replace\s+function\s+public\.([a-z_]+)\s*\(", text[:m.start()], re.I)
                if names and granted_to_clients(root, names[-1]):
                    transfer += 1
    tables = len(writes(winning_definition(root, COMMIT_FN)[1]))
    return {
        MEASURED_KEYS[0]: mls_role,
        MEASURED_KEYS[1]: member_admin,
        MEASURED_KEYS[2]: proposals,
        MEASURED_KEYS[3]: decs,
        MEASURED_KEYS[4]: transfer,
        MEASURED_KEYS[5]: tables,
    }


def render_table(root: Path) -> str:
    rows = ["| track | function | defined by | writes | refuses |", "| --- | --- | --- | --- | --- |"]
    for track, name in STAGES:
        path, body = winning_definition(root, name)
        f = path.name if path else "**absent from the migration tree**"
        wr = ", ".join(f"`{t}`" for t in writes(strip_comments(body))) or "—"
        rc = ", ".join(f"`{c}`" for c in raises(strip_comments(body))) or "—"
        rows.append(f"| {track} | `{name}` | `{f}` | {wr} | {rc} |")
    return "\n".join(rows)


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
    """Comments, code spans and the MEASURED paragraph removed — what a reader would actually take as a claim."""
    text = re.sub(r"```[\s\S]*?```", " ", raw)
    text = re.sub(r"MEASURED:.*?(?:\n\s*\n)", "\n", text, flags=re.S)
    text = re.sub(r"`[^`\n]*`", " ", text)
    text = re.sub(r"^\s*(?:<!--.*?-->\s*)+$", "", text, flags=re.M)
    return text


def status_findings(flat: str) -> list[str]:
    if STATUS_MARKER not in flat:
        return [f"{DOC}: no `{STATUS_MARKER}` block; the record must say per layer ({', '.join(LAYERS)}) whether a "
                f"result underlies it, in a shape a stale admission cannot also satisfy"]
    i = flat.find(STATUS_MARKER)
    tail = flat[i + len(STATUS_MARKER):]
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
        return [f"{DOC} is missing; the box has no record to check"], notes
    flat = " ".join(raw.split())

    # A1 — shape and citation.
    for line in HEADER_LINES:
        if line not in raw:
            findings.append(f"A1: the record has no `{line}` line, so a reader cannot tell what it decides or for whom")
    if BOX not in raw:
        findings.append(f"A1: the record does not name {BOX}, the box that asked for it")
    for cited in CITED_AUTHORITIES:
        if cited not in flat:
            findings.append(f"A1: the record no longer cites {cited}, which owns a decision this page must not "
                            f"re-decide or restate as its own")

    # A2 — the generated lifecycle table must equal the tree.
    if BEGIN not in raw or END not in raw:
        findings.append(f"A2: {DOC} lost the generated-block markers; the table is derived, so it must sit between "
                        f"`{BEGIN[:24]}…` and `{END}`")
    else:
        block = raw.split(BEGIN, 1)[1].split(END, 1)[0].strip()
        want = render_table(root)
        if " ".join(block.split()) != " ".join(want.split()):
            got_rows = [r for r in block.splitlines() if r.startswith("|")][2:]
            want_rows = [r for r in want.splitlines() if r.startswith("|")][2:]
            diffs = [f"   tree: {w}\n   page: {g}" for g, w in zip(got_rows, want_rows)
                     if " ".join(g.split()) != " ".join(w.split())]
            if len(got_rows) != len(want_rows):
                diffs.insert(0, f"   the tree defines {len(want_rows)} lifecycle stages, the page lists {len(got_rows)}")
            findings.append("A2: the lifecycle table no longer matches the migration tree — "
                            f"{len(diffs)} row(s) differ:\n" + "\n".join(diffs))

    # A3 — the MEASURED line, and the writer census that keeps the table complete.
    want = measured(root)
    got = parse_measured(raw)
    if got is None:
        findings.append("A3: no parseable `MEASURED:` line; every number on it is a key = integer pair, because a "
                        "figure in prose alone cannot be re-measured")
    else:
        soft = [k for k in got if k.startswith("!bad")]
        if soft:
            # One message, not seven: a value that will not parse is the line failing, and reporting every key as
            # "dropped" on top of it would send a reader to the wrong part of the page.
            findings.append(f"A3: the `MEASURED:` line has a value that is not an integer after "
                            f"`{soft[0][5:].strip()}` — every figure here is a count, so prose wearing a "
                            f"measurement's place on the data line makes the whole line unreadable")
            return findings, notes + ["MEASURED (re-derived): " + "; ".join(f"{k}={v}" for k, v in want.items())]
        for key in MEASURED_KEYS:
            if key not in got:
                findings.append(f"A3: the `MEASURED:` line dropped `{key}`")
                continue
            if got[key] != want[key]:
                findings.append(f"A3: `{key}` reads {got[key]} but the tree gives {want[key]} — the record has "
                                f"expired, or the tree moved and the record was not re-read")
        for key in got:
            if key not in MEASURED_KEYS and not key.startswith("!bad"):
                findings.append(f"A3: `{key}` is not a figure this gate can re-derive; drop it or extend the gate "
                                f"first, so the number cannot be prose wearing a measurement's clothes")
        listed = {name for _, name in STAGES}
        writers = mls_table_writers(root)
        extra = sorted(writers - listed - {"(top-level)"})
        if extra:
            findings.append(f"A3: {', '.join(extra)} write{'s' if len(extra) == 1 else 'es'} the MLS directory tables "
                            f"but no lifecycle stage names it; either the record is incomplete or the write path "
                            f"should not exist")
        # …and the track labels have to mean something. A membership row may never write an MLS directory table: if
        # the two halves ever move the same rows, §4's claim that the tracks are separate is the sentence that dies,
        # so it is a finding rather than a footnote. The MLS track is read-only in exactly one place, and that place
        # is whitelisted *and checked*, so the whitelist cannot outlive the fact it excuses.
        for track, name in STAGES:
            if track == "membership" and name in writers:
                findings.append(f"A3: `{name}` is a membership-track row and yet writes an MLS directory table; the "
                                f"tracks §4 separates are no longer separate")
        for name in READ_ONLY_MLS_STAGE:
            if ("MLS", name) not in STAGES:
                findings.append(f"A3: `{name}` is exempted as the read-only MLS stage but is no longer listed that "
                                f"way; drop the exemption or restore the row")
            if name in writers:
                findings.append(f"A3: `{name}` now writes an MLS directory table, so the read-only exemption is stale "
                                f"and §1 has to say what it writes")

    # A4 — the acceptance, stated; the overstatement, absent.
    if not ACCEPTANCE.search(flat):
        findings.append("A4: the acceptance clause is gone — the record must say in as many words that MLS hides "
                        "nothing about group membership or delivery timing from the Delivery Service")
    for para in prose_only(raw).split("\n\n"):
        for sentence in re.split(r"(?<=[.!?])\s+", re.sub(r"\s+", " ", para)):
            hit = overreach(sentence)
            if hit:
                findings.append(f"A4: this sentence hands MLS a metadata-confidentiality claim the Delivery Service "
                                f"cannot honour: \"{hit[:140]}\"")
                break

    # A5 — the metadata half is only true while the redaction is in the code.
    events_body = strip_comments(winning_definition(root, EVENTS_FN)[1])
    if not re.search(r"recipient_device_ids\s*&&\s*my_devices", events_body, re.I):
        findings.append(f"A5: `{EVENTS_FN}` no longer redacts a Welcome the caller's devices are not named in, so "
                        f"the §5 sentence about what the DS serves (and what it therefore sees) has to be rewritten")

    # A6 — roadmap coupling.
    roadmap = read(root / ROADMAP)
    if re.search(r"^- \[ \] \*\*" + BOX, roadmap, re.M):
        findings.append(f"A6: {ROADMAP} still has {BOX} unchecked while the record exists; check it or delete the page")
    closed = re.search(r"^- \[x\] \*\*" + BOX + r"[^\n]*", roadmap, re.M)
    if closed and (DOC not in closed.group(0) or Path(__file__).name not in closed.group(0)):
        findings.append(f"A6: the {BOX} closing note must name both {DOC} and {Path(__file__).name}, so a reader can "
                        f"find the thing that keeps it honest")
    gap = re.search(r"^- \[([ x])\] \*\*" + GAP_BOX + r"[^\n]*", roadmap, re.M)
    if gap is None:
        findings.append(f"A6: {ROADMAP} lost {GAP_BOX}, the box that owns the missing Remove path §2 discloses")
    elif gap.group(1) == "x":
        try:
            if SIBLING.remove_path_producers(root) == 0:
                findings.append(f"A6: {GAP_BOX} is checked while the tree still produces no leaf-evicting commit")
        except Exception as exc:  # pragma: no cover - the sibling gate is a hard dependency
            findings.append(f"A6: {GAP_BOX} is checked, and the producer count could not be read to confirm it ({exc})")

    # A8 — the live read-back, if any, has to be a read-back and not an adjective.
    if LIVE_MARKER in raw:
        seg = " ".join(raw.split(LIVE_MARKER, 1)[1].split("\n\n", 1)[0].split())
        if not _DATED.search(seg):
            findings.append("A8: the live read-back carries no date; a schema read is only as current as the day it "
                            "ran, and an undated one becomes a promise about today")
        if not LIVE_ROUTE.search(seg):
            findings.append("A8: the live read-back does not name its route as `select`-only, which is the whole "
                            "reason a catalog read is admissible here at all")
        if not LIVE_REF.search(seg):
            findings.append("A8: the live read-back does not name the project it was run against")
        if len(re.findall(r"\*\*\d+\*\*", seg)) < 2:
            findings.append("A8: the live read-back quotes no numbers, so it reads as 'we also checked' rather "
                            "than as a measurement")
        if NO_LIVE_ADMISSION.search(raw):
            findings.append("A8: the record carries a live read-back and also admits there was no live read — one of "
                            "the two is stale, and the reader cannot tell which")
    elif not NO_LIVE_ADMISSION.search(raw):
        findings.append("A8: the record neither reports a live catalog read nor admits that there was none; the "
                        "distinction between 'read from the files' and 'read from the database' is the thing a "
                        "security reader needs first")

    # A7 — scope admission.
    findings.extend(status_findings(flat))

    notes.append("MEASURED (re-derived): " + "; ".join(f"{k}={v}" for k, v in want.items()))
    notes.append("writer census of the MLS directory tables: " + ", ".join(sorted(mls_table_writers(root))))
    updates = adds = drops = 0
    for path in migrations(root):
        text = strip_comments(path.read_text(encoding="utf-8", errors="ignore"))
        adds += len(re.findall(r"set\s+leaf_count\s*=\s*leaf_count\s*\+", text, re.I))
        drops += len(re.findall(r"set\s+leaf_count\s*=\s*leaf_count\s*-", text, re.I))
        updates += len(re.findall(r"set\s+leaf_count\s*=", text, re.I))
    notes.append(f"leaf_count assignments in the tree: {updates} (increments {adds}, decrements {drops})")
    return findings, notes


def findings(root: Path) -> list[str]:
    return check(root)[0]


def main(argv: list[str]) -> int:
    if "--emit-table" in argv:
        print(render_table(ROOT))
        return 0
    found, notes = check(ROOT)
    if "--report" in argv:
        for note in notes:
            print("  " + note)
        return 0
    if found:
        for f in found:
            print(f"FINDING: {f}")
        print(f"FAIL: ADR 0068 group-lifecycle record — {len(found)} finding(s)")
        return 1
    print(f"PASS: ADR 0068 — {DOC} keeps the lifecycle table equal to the migrations, states the acceptance's limit, "
          f"claims no metadata confidentiality the Delivery Service cannot give, and leaves P04-010 open")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
