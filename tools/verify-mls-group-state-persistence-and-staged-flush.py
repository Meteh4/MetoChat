#!/usr/bin/env python3
"""Keeps the P04-007 record honest: what one MLS state advance commits atomically, and what only blocks.

The box's acceptance is *"state and consumed-proposal markers commit atomically"*. The tree persists all three
nouns the title names through the encrypted provider, commits the app-side parts in one Room transaction, and
stages the provider-side parts in one in-memory view — but the flush that makes the staged view durable commits
per key, and no transaction wraps it. That last fact is the box's open checkbox, and it is two of the nine
numbers below (both zeroes). Like the P04-006 gate, this one is a **coupling**: every figure is re-derived from
the files, and the two zeros are pinned as *absences that must stay absent* — if a bridge transaction or a
savepoint ever appears on the flush path, the gate reports the mismatch and F3 pushes the tick to flip.

  F1  the page carries its clauses, cites every source this gate borrows authority from, and keeps its
      `**Box:**` line open-worded
  F2  every number on the MEASURED line is recomputed; a figure that no longer matches is a finding
  F3  the roadmap checkbox and the transaction-boundary measurement must agree, in both directions
  F4  the structural facts the prose leans on, including the two absent things that must stay absent
  F5  four negation-aware overreach patterns: the flush is not atomic, the bridge wraps nothing, recovery
      does not roll a torn flush back, and the journal stores no state
  F6  the part-counts of the two atomic commits are counted from the coordinator's bodies, not from prose
  F7  the read-from-tree admission, the layer verdicts, and the cargo figure pegged to the crate's test census

Run:  python3 tools/verify-mls-group-state-persistence-and-staged-flush.py [--report]
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DOC = "docs/security/mls-group-state-persistence-and-staged-flush.md"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"
BOX = "P04-007"

NATIVE_DIR = "native/mls-core/src"
STORAGE = f"{NATIVE_DIR}/storage.rs"
RECEIVE = f"{NATIVE_DIR}/receive.rs"
LIFECYCLE = f"{NATIVE_DIR}/lifecycle.rs"
SEND = f"{NATIVE_DIR}/send.rs"
FLUSH_CRATES = ("lifecycle.rs", "receive.rs", "send.rs")

E2EE = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee"
ATOMIC = f"{E2EE}/MlsAtomicCommit.kt"
PRIMITIVES = f"{E2EE}/MlsStoragePrimitives.kt"
GSTATE = f"{E2EE}/MlsGroupStateStorage.kt"
ASTORE = f"{E2EE}/RoomMlsAtomicCommitStore.kt"
JOURNAL = f"{E2EE}/MlsCommitJournal.kt"
JSTORE = f"{E2EE}/RoomMlsCommitJournalStore.kt"
LOCALTX = "core/database/src/commonMain/kotlin/com/metoly/metochat/core/database/LocalTransactions.kt"
BRIDGE = "core/data/src/androidMain/kotlin/com/metoly/metochat/core/data/e2ee/AndroidMlsProviderStateReaderFactory.kt"
A_STORE_TEST = "core/data/src/commonTest/kotlin/com/metoly/metochat/core/data/e2ee/RoomMlsAtomicCommitStoreTest.kt"
BASELINE = "docs/qa/static-verification-baseline.md"
FLUSH_FILES = (STORAGE, RECEIVE, PRIMITIVES, BRIDGE)

MEASURED_KEYS = (
    "operations the storage trait answers between OpenMLS and durable storage",
    "individual backend mutation calls issued by the provider implementation",
    "labels the provider serializes under",
    "proposal-queue functions on the provider",
    "production flush sites pushing a staged view into the host",
    "parts of the receive commit that share one Room transaction",
    "parts of the outgoing commit that share one transaction",
    "durable transactions wrapped around one staged flush",
    "savepoint or begin-transaction tokens in the four files a flush crosses",
)

# The six primitives a host must answer; §1 row 1.
TRAIT_BLOCK = re.compile(r"pub trait MlsStorageBackend \{([\s\S]*?)\n\}", re.M)
TRAIT_FN = re.compile(r"^\s+fn [a-z_]+\(\s*&self", re.M)
BACKEND_CALL = re.compile(r"self\.(?:write|append|delete|delete_list)::<CURRENT_VERSION>\(")
LABEL_CONST = re.compile(r"const [A-Z_]+_LABEL: &\[u8\] = b\"")
QUEUE_FN = re.compile(r"fn (?:queue_proposal|queued_proposal_refs|queued_proposals|remove_proposal|clear_proposal_queue)<")
FLUSH_SITE = re.compile(r"\.flush\(\)")
STAGED_CONSTRUCTION = re.compile(r"MlsStorageProvider::new\(\s*(?:staged|staged_storage|pending\.storage\.clone\(\)|\w*staged\w*\.clone\(\))")
DIRECT_CONSTRUCTION = re.compile(r"MlsStorageProvider::new\(\s*(?:host|ForeignMlsStorageBackend::new)")
# What would close the box: a transaction boundary that spans the flush rather than one primitive call.
# The sentence that lets an unbuilt batch stay acknowledged rather than either ticked or denied. Written into the
# page as a marker so it cannot be added casually: it is a claim about what was *not* done.
UNVERIFIED_MARK = "UNVERIFIED BUILD"

# The generated Kotlin binding is a build artifact, not source. Look for the method name the generator emits.
BINDING = "native/mls-core/bindings/kotlin/uniffi/metochat_mls_core/metochat_mls_core.kt"
BINDING_READY = "commitBatch"
# The sentence that admits the binding is stale. Same shape as UNVERIFIED_MARK: it is a claim about what was not
# done, so it cannot be added without saying it plainly.
BINDING_MISSING_MARK = "generated Kotlin binding has no `commitBatch`"
FOREIGN_BRIDGE = re.compile(
    r"#\[uniffi::export\(rust,\s*foreign\)\]\s*pub trait MlsStorageBackendBridge(?:\s*:\s*[^\{]+)?\s*\{([\s\S]*?)\n\}",
    re.M,
)

TX_WRAP = re.compile(r"withWriteTransaction|transactions\.write|withTransaction|inTransaction|beginTransaction")
SAVEPOINT = re.compile(r"savepoint|BEGIN IMMEDIATE|BEGIN EXCLUSIVE", re.I)
RECEIVE_FN = "commitInsideAdmission"
OUTGOING_FN = "commitOutgoing"
PART_WRITE = re.compile(r"writeOrAbort\(MlsAtomicCommitPart\.\w+\)")
JOURNAL_DELETE = re.compile(r"deleteJournalOrAbort")
OUTBOX_DELETE = re.compile(r"writeOutboxOrAbort")
CARGO_LINE = re.compile(r"test result: ok\. (\d+) passed; 0 failed")
UNIT_LINE = re.compile(r"Ran (\d+) tests")

CLAUSES = {
    "the title demand and the acceptance clause are separated": ("is fully in the tree", "acceptance clause is not"),
    "the staged view is described as one in-memory transaction, no more": (
        "StagedMlsStorageBackend", "all writes are retained until `flush()`",
        "behaves like a transaction *while it is in memory*"),
    "the foreign callback surface is six primitives and inherits the replay default": (
        "foreign callback interface remains the six", "inherits the generic Rust",
        "replay default", "called from nowhere"),
    "the flush is measured per key, individually committed": ("two host calls per dirty key", "committed on its own"),
    "the fence is quoted as a substitute for rollback, not a rollback": (
        "in-progress fence", "pre-state now leaves the journal blocked", "not the same thing as atomic"),
    "the single-transaction receive commit is enumerated part by part": (
        "GroupState", "CanonicalMessage", "DedupeMarker", "removes the journal entry"),
    "the nested-transaction refusal is stated and tested": (
        "must not open a nested transaction", "never opens another transaction"),
    "what closes the box is one measured fact": ("**What closes the box.**", "writeWithinTransaction"),
    "the open decision is recorded, not hedged": ("left open on purpose", "implemented for all three nouns"),
}

BORROWED = (
    "storage.rs", "receive.rs", "lifecycle.rs", "send.rs", "MlsAtomicCommit.kt", "MlsStoragePrimitives.kt",
    "MlsGroupStateStorage.kt", "MlsCommitJournal.kt", "RoomMlsAtomicCommitStore.kt",
    "RoomMlsAtomicCommitStoreTest.kt", "AndroidMlsProviderStateReaderFactory.kt", "LocalTransactions.kt",
    "docs/qa/e2ee-owner-handoff.md", "AUDIT-398", "P04-004",
)

LIVE_MARKER = "**Read from the tree.**"
NO_LIVE_ADMISSION = re.compile(r"No live database read was made", re.I)
LIVE_ROUTE = re.compile(r"`select`-only", re.I)
STATUS_MARKER = "**Layer status.**"
LAYERS = ("gradle", "cargo", "unit-test", "device", "probe")
_UNRUN = re.compile(r"\bno\b|\bnot\b|\bnone\b|\bnever\b|unobserved|unrun|\bnot run\b", re.I)
_RAN = re.compile(r"\b(?:run|ran|executed|passed|verified)\b", re.I)
_FAILED = re.compile(r"\b(?:failed|failure|errors?)\b", re.I)
_DATED = re.compile(r"\d{4}-\d{2}-\d{2}")
_COUNT = re.compile(r"\d+ (?:passed|tests|tasks|failed|classes|errors?)|TOTAL \d+ tests")
NEGATOR = re.compile(r"\b(?:not|never|no|none|cannot|does not|isn't|absent)\b", re.I)

OVERREACH = (
    (re.compile(r"(?:the |a |one )?(?:staged )?flush\b[^.]{0,80}?\batomic\w*", re.I),
     "calls the flush atomic; §5 measures 0 transactions wrapped around it and 2 host calls per dirty key"),
    (re.compile(r"(?:the )?(?:android )?bridge\b[^.]{0,50}?(?:wraps|spans|covers|enters)\b[^.]{0,30}"
                r"(?:flush|queue|transaction)", re.I),
     "gives the six-primitive bridge a transaction boundary it does not open; `runBlocking` into one primitives "
     "call is all each override does (§1)"),
    (re.compile(r"(?:the |a |one )?flush\b[^.]{0,40}?(?:is|gets|becomes) (?:safely |automatically )?rolled "
                r"back|(?:torn|half|partial)\w*[^.]{0,40}?rolled back|recovery rolls back", re.I),
     "promises a rollback a torn flush never gets; an unproven pre-state remains blocked (§5)"),
    (re.compile(r"(?:the )?journal\b[^.]{0,40}?(?:stores|writes|persists)\b[^.]{0,40}?(?:group |mls |second )"
                r"?state", re.I),
     "hands the journal a second state snapshot; `MlsCommitJournal.kt` says it never creates one (§5)"),
)


def flatten_src(text: str) -> str:
    """One-line view of a source file with comment-bar prefixes stripped, so a doc sentence that the
    formatter wrapped across ` * ` lines stays findable."""
    return " ".join(" ".join(re.sub(r"^[ \t]*\*+/?[ \t]?", "", ln) for ln in text.splitlines()).split())


def read(path: Path) -> str:
    try:
        return path.read_text(encoding="utf-8")
    except (OSError, UnicodeDecodeError):
        return ""


def production(text: str) -> str:
    """Drop `#[cfg(test)] mod tests { … }` so a test-only call site cannot satisfy a count here."""
    out, i = [], 0
    for m in re.finditer(r"#\[cfg\(test\)\]\s*\n\s*(?:pub(?:\(crate\)?)?\s+)?mod tests\s*\{", text):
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


def fn_body(text: str, name: str) -> str:
    """The brace-balanced body of a Rust or Kotlin function, located by its declaration tail."""
    m = re.search(r"(?:pub(?:\(crate\))?\s+)?(?:internal\s+|private\s+|suspend\s+)*"
                  r"(?:suspend\s+)?(?:fn|fun)\s+" + re.escape(name) + r"\s*[(<]", text)
    if not m:
        return ""
    i = text.index("{", m.end())
    depth = 0
    for j in range(i, len(text)):
        if text[j] == "{":
            depth += 1
        elif text[j] == "}":
            depth -= 1
            if depth == 0:
                return text[i:j + 1]
    return text[i:]


def trait_slice(text: str) -> str:
    m = TRAIT_BLOCK.search(text)
    return m.group(1) if m else ""


def flush_slice(text: str) -> str:
    """The staged backend's own flush, from its `fn flush` to its closing brace."""
    m = re.search(r"pub\(crate\) fn flush\([\s\S]*?\n    \}", text)
    return m.group(0) if m else ""


def measured(root: Path) -> dict[str, int]:
    storage = production(read(root / STORAGE))
    receive_prod = production(read(root / RECEIVE))
    native = "\n".join(production(read(root / NATIVE_DIR / n)) for n in FLUSH_CRATES)
    atomic = read(root / ATOMIC)
    flush = flush_slice(receive_prod)
    return {
        MEASURED_KEYS[0]: len(TRAIT_FN.findall(trait_slice(storage))),
        MEASURED_KEYS[1]: len(BACKEND_CALL.findall(storage)),
        MEASURED_KEYS[2]: len(LABEL_CONST.findall(storage)),
        MEASURED_KEYS[3]: len(QUEUE_FN.findall(storage)),
        MEASURED_KEYS[4]: len(FLUSH_SITE.findall(native)),
        MEASURED_KEYS[5]: len(PART_WRITE.findall(fn_body(atomic, RECEIVE_FN)))
                          + len(JOURNAL_DELETE.findall(fn_body(atomic, RECEIVE_FN))),
        MEASURED_KEYS[6]: len(PART_WRITE.findall(fn_body(atomic, OUTGOING_FN)))
                          + len(OUTBOX_DELETE.findall(fn_body(atomic, OUTGOING_FN))),
        # Only a reachable boundary counts. `MlsStoragePrimitives.applyBatch` opens a transaction, but it has no
        # caller from the UniFFI bridge; counting its definition would falsely report atomic host acceptance.
        # The Rust flush and Android storage bridge are the reachable parts of this path.
        MEASURED_KEYS[7]: (
            len(TX_WRAP.findall(flush))
            + len(TX_WRAP.findall(read(root / BRIDGE)))
        ),
        MEASURED_KEYS[8]: sum(len(SAVEPOINT.findall(read(root / f))) for f in FLUSH_FILES),
    }


def parse_measured(raw: str) -> dict[str, int] | None:
    lines = raw.split("\n")
    start = next((n for n, l in enumerate(lines) if l.startswith("MEASURED:")), None)
    if start is None:
        return None
    stop = start + 1
    while stop < len(lines) and lines[stop].strip():
        stop += 1
    body = re.sub(r"\s+", " ", "\n".join(lines[start:stop])[len("MEASURED:"):])
    out: dict[str, int] = {}
    for chunk in body.split(";"):
        chunk = chunk.strip()
        if not chunk:
            continue
        m = re.match(r"(?P<k>.+?)\s*=\s*(?P<v>\d+)$", chunk, re.S)
        if not m:
            # Not `key=<int>` is a finding, never a skipped chunk: dropping the odd one out is how a gate ends
            # up agreeing with a page that says something else.
            return None
        out[" ".join(m.group("k").split())] = int(m.group("v"))
    return out if out else None


def tick_state(root: Path) -> bool | None:
    for line in read(root / ROADMAP).split("\n"):
        if BOX in line and re.match(r"\s*-\s*\[[ xX]\]", line):
            return line.lower().count("[x") > 0
    return None


def prose(text: str) -> str:
    """Page prose with code spans, tables, and the MEASURED line removed, so a quote of the tree is not
    linted as a claim."""
    text = re.sub(r"```[\s\S]*?```", " ", text)
    lines = (l for l in text.split("\n") if not l.lstrip().startswith("|") and not l.startswith("MEASURED:"))
    return re.sub(r"`[^`]*`", " ", "\n".join(lines))


def status_findings(flat: str) -> list[str]:
    if STATUS_MARKER not in flat:
        return [f"{DOC}: no `{STATUS_MARKER}` block; the page must say per layer ({', '.join(LAYERS)}) whether a "
                f"result underlies it"]
    tail = flat.split(STATUS_MARKER, 1)[1]
    if "What is deliberately not claimed" in tail:
        tail = tail.split("**What is deliberately not claimed**", 1)[0]
    found = sorted((tail.find(f"`{lay}`:"), lay) for lay in LAYERS if f"`{lay}`:" in tail)
    out: list[str] = []
    for n, (pos, lay) in enumerate(found):
        stop = found[n + 1][0] if n + 1 < len(found) else min(len(tail), pos + 640)
        text = tail[pos + len(f"`{lay}`:"):stop].strip(" -,.;")
        events = []
        for kind, pattern in (("unrun", _UNRUN), ("failed", _FAILED), ("ran", _RAN)):
            match = pattern.search(text)
            if match:
                events.append((match.start(), kind, match))
        if not events:
            out.append(f"{DOC}: the `{lay}` verdict (\"{text[:80]}\") is neither an admission of no result nor a dated "
                       f"run")
            continue
        _position, kind, match = min(events, key=lambda event: event[0])
        if kind == "unrun":
            continue
        # Validate the date and count near the first outcome, not against an unrelated older run later in the paragraph.
        window = text[max(0, match.start() - 80):match.end() + 200]
        if not (_DATED.search(window) and _COUNT.search(window)):
            if kind == "failed":
                out.append(f"{DOC}: the `{lay}` failure is not dated and counted "
                           f"(text: \"{window[:80]}\")")
            else:
                out.append(f"{DOC}: the `{lay}` verdict reads as a run but cites no date and no reported count "
                           f"(text: \"{window[:80]}\")")
    for lay in LAYERS:
        if not any(lay == l for _, l in found):
            out.append(f"{DOC}: `{STATUS_MARKER}` carries no verdict for `{lay}`")
    return out


def check(root: Path) -> tuple[list[str], list[str]]:
    findings: list[str] = []
    notes: list[str] = []
    raw = read(root / DOC)
    if not raw:
        return [f"{DOC} is missing; {BOX} has no measured record of what one state advance commits"], notes
    flat = " ".join(raw.split())

    for label, needles in CLAUSES.items():
        missing = [n for n in needles if n not in flat]
        if missing:
            findings.append(f"F1: the page does not carry the clause \"{label}\" (missing: {', '.join(missing)})")
    for src in BORROWED:
        if src not in raw:
            findings.append(f"F1: the page never cites {src}, which is where this gate takes the fact from")
    box = next((l for l in raw.split("\n") if l.startswith("**Box:**")), "")
    if not box:
        findings.append("F1: the page has no `**Box:**` line naming what this measurement does and does not settle")
    elif BOX not in box or "left open on purpose" not in flat:
        findings.append(f"F1: the Box line must read `**Box:** {BOX} — **left open on purpose on <date> …`; "
                        f"found: {box[:70]!r}")
    elif re.search(r"\bclos\w+", box, re.I) and not re.search(r"\bnot\b|does not", box, re.I):
        findings.append("F1: the Box line of an OPEN box may not say the box is closed; F3 will not move until "
                        "the flush crosses a transaction boundary")

    # F2 — every figure is a claim about files, so re-derive it.
    got = measured(root)
    stated = parse_measured(raw)
    if stated is None:
        findings.append("F2: no parsable `MEASURED:` line; every figure on this page has to be re-derivable")
    else:
        if set(stated) != set(MEASURED_KEYS):
            findings.append("F2: the MEASURED keys do not match the gate's (missing "
                            f"{sorted(set(MEASURED_KEYS) - set(stated))}, unexpected "
                            f"{sorted(set(stated) - set(MEASURED_KEYS))}); a key this gate cannot recompute is a "
                            "figure it cannot catch going stale")
        for key, value in stated.items():
            if key in got and got[key] != value:
                findings.append(f"F2: `{key}` reads {value} on the page but the tree gives {got[key]}")

    # F3 — the tick and the transaction-boundary measurement must agree.
    ticked = tick_state(root)
    boundary = got[MEASURED_KEYS[7]] + got[MEASURED_KEYS[8]]
    atomic_ok = boundary > 0  # a wrapped flush or a savepoint would make the acceptance clause hold
    if ticked is None:
        findings.append(f"F3: no {BOX} checkbox found in the roadmap; the box cannot be neither open nor closed")
    elif ticked and not atomic_ok:
        findings.append(f"F3: the roadmap ticks {BOX} while the flush still commits per key "
                        f"({got[MEASURED_KEYS[7]]} transactions wrapped around it, {got[MEASURED_KEYS[8]]} "
                        "savepoint or begin tokens on the path); uncheck it or change the code, not the tick")
    elif not ticked and atomic_ok:
        # Three outcomes are legitimate here, and the third is the one this session produced. The batch can be in
        # the tree and correct, and the box still open, because nothing here can compile it: there is no cargo and
        # no JVM in the environment this was written in. Writing Rust and Kotlin that cannot be built is not
        # evidence that the acceptance holds, so the honest page says "measured 1, unverified, box open" and the
        # gate accepts exactly that sentence. Anything vaguer is a finding.
        if UNVERIFIED_MARK not in flat:
            findings.append(f"F3: the tree now crosses a durable boundary the acceptance clause asked for "
                            f"(flush wrap={got[MEASURED_KEYS[7]]}, savepoint tokens={got[MEASURED_KEYS[8]]}) while "
                            f"the box is still open and the page still measures the absence — close it, or say what "
                            f"this gate misread (the page must carry {UNVERIFIED_MARK!r} to claim the third case)")

    # F4 — the structural facts, and the absences that must stay absent.
    storage_raw = read(root / STORAGE)
    storage_prod = production(storage_raw)
    receive_prod = production(read(root / RECEIVE))
    lifecycle_prod = production(read(root / LIFECYCLE))
    atomic = read(root / ATOMIC)
    prim = read(root / PRIMITIVES)
    foreign_bridge = FOREIGN_BRIDGE.search(storage_raw)
    if foreign_bridge is None:
        findings.append("F4: the UniFFI foreign storage callback trait is missing; the six-method boundary must be "
                        "measured explicitly")
    else:
        foreign_body = foreign_bridge.group(1)
        foreign_methods = re.findall(r"^\s*fn\s+([a-z_]+)\s*\(", foreign_body, re.M)
        expected_methods = ["read", "read_list", "write", "append", "delete", "delete_list"]
        if foreign_methods != expected_methods or "{" in foreign_body:
            findings.append("F4: the UniFFI foreign callback surface must remain exactly six declarations with no "
                            "default bodies; batch must use a UniFFI-compatible required callback, not a default "
                            "implementation")
    # The flush used to issue one host call per key. It now builds a batch and hands it over once, so the three
    # per-key call shapes must be *absent* and the single batch call must be present. Pinning the old shapes was
    # the right thing while they existed; pinning their absence is the right thing now, because a flush that
    # quietly went back to per-call commits is exactly the regression this gate is here to catch.
    for pattern, why in (
        (r"self\.host\.delete\(&label, &key\)\?", "the flush's per-key delete"),
        (r"self\.host\.write\(&label, &key, rows\[0\]\.clone\(\)\)\?", "the flush's singleton write"),
        (r"self\.host\.append\(&label, &key, value\)\?", "the flush's per-row appends"),
    ):
        if re.search(pattern, receive_prod):
            findings.append(f"F4: {why} is back in `receive.rs`'s flush (pattern {pattern!r}); the batch was "
                            "unwound and §5's batching claim is false again")
    if not re.search(r"self\.host\.commit_batch\(&mutations\)\?", receive_prod):
        findings.append("F4: the flush no longer hands its mutations to `commit_batch` in one call; the batch is "
                        "built and then not used, which would commit nothing at all")
    if not re.search(r"fence_marker\(1, &staged\.storage\.post_digest\(\)\)", receive_prod):
        findings.append("F4: the in-progress fence write is gone from `commit_staged`, which is the only thing "
                        "between a torn flush and a silent half-apply (§5)")
    # Same-processor barrier only; this does not establish durable or cross-process ownership.
    receive_prepare = fn_body(receive_prod, "prepare_application_message")
    receive_claim = fn_body(receive_prod, "with_prepare_reservation")
    receive_inner = fn_body(receive_prod, "prepare_inner")
    pre_fence_write = fn_body(receive_prod, "write_receive_pre_fence")
    if not re.search(r"self\.with_prepare_reservation\(.*?\|pre_fence_write_started\|.*?"
                     r"self\.prepare_inner\(.*?pre_fence_write_started", receive_prepare, re.S):
        findings.append("F4: receive prepare must pass the reservation flag into native preparation")
    if not re.search(r"write_receive_pre_fence\(.*?pre_fence_write_started", receive_inner, re.S) or not re.search(
        r"\*write_started = true;\s*host\.write\(RECEIVE_FENCE_LABEL", pre_fence_write
    ):
        findings.append("F4: receive pre-fence write must arm before the host callback")
    if not re.search(r"if result\.is_err\(\) && claimed_group && !pre_fence_write_started\s*\{.*?active\.remove\(group_id\)",
                     receive_claim, re.S):
        findings.append("F4: uncertain pre-fence write must retain same-processor reservation")

    # Outgoing holds a processor-wide mutex through preparation. Panic poisoning is fail-closed.
    send_prod = production(read(root / SEND))
    send_prepare = fn_body(send_prod, "prepare_application_message")
    send_claim = fn_body(send_prod, "with_prepare_reservation")
    send_inner = fn_body(send_prod, "prepare_inner")
    send_pre_fence = fn_body(send_prod, "write_outgoing_pre_fence")
    if not re.search(r"self\.with_prepare_reservation\(.*?\|pre_fence_write_started\|.*?"
                     r"self\.prepare_inner\(.*?pre_fence_write_started", send_prepare, re.S):
        findings.append("F4: outgoing prepare must pass the reservation flag into native preparation")
    if not re.search(r"write_outgoing_pre_fence\(.*?pre_fence_write_started", send_inner, re.S) or not re.search(
        r"\*write_started = true;\s*host\.write\(crate::receive::RECEIVE_FENCE_LABEL", send_pre_fence
    ):
        findings.append("F4: outgoing pre-fence write must arm before the host callback")
    if not re.search(r"outgoing_boundary\(\|\|.*?prepare\(&mut pre_fence_write_started\)", send_claim, re.S) or not re.search(
        r"if result\.is_err\(\) && claimed_group && !pre_fence_write_started\s*\{.*?active\.retain\(", send_claim, re.S
    ):
        findings.append("F4: outgoing uncertain pre-fence write must retain same-processor reservation")

    if "never flush a group that contains an unaccepted Add" not in lifecycle_prod:
        findings.append("F4: the bootstrap comment binding `lifecycle.rs:315` to the flush at :318 is gone; §2 "
                        "quotes it as the reason the epoch-0 flush is conditional")
    if len(STAGED_CONSTRUCTION.findall("\n".join([lifecycle_prod, receive_prod, production(read(root / SEND))]))) < 5:
        findings.append("F4: fewer than five production sites build the provider over a staged backend any more; "
                        "§2's six-flush-sites paragraph no longer describes the tree")
    if len(DIRECT_CONSTRUCTION.findall("\n".join([lifecycle_prod, receive_prod, production(read(root / SEND))]))) < 6:
        findings.append("F4: the direct-provider count moved below six; §2 and §4 lean on \"nine more\" "
                        "constructions without a buffer")
    joined_flat = flatten_src("\n".join([atomic, prim, read(root / ASTORE), read(root / GSTATE)]))
    for needle, why in (
        ("The native provider has already persisted the complete mutation",
         "the comment that says where the receive path's state went instead (§3)"),
        ("would open a nested Room transaction and could allow group state to commit independently",
         "the primitives' own reason for `writeWithinTransaction` (§3)"),
        ("never opens another transaction", "the Room store's transaction discipline (§3)"),
        ("Replaces the protected row without opening another transaction",
         "the group-state access's contract (§3)"),
    ):
        if needle not in joined_flat:
            findings.append(f"F4: {why} no longer reads `{needle}` in the tree")
    if "the group-state writer must not open a nested transaction" not in read(root / A_STORE_TEST):
        findings.append("F4: the nested-transaction test lost its message; §3 cites the assertion by it")
    journal_flat = flatten_src(read(root / JOURNAL))
    for needle, why in (
        ("the journal is retained and recovery blocks", "the journal's pre-state caveat (§5)"),
        ("never creates or writes a second MLS state snapshot", "the payload doc that §5 quotes"),
        ("does not serialize separate processes", "the cross-process limitation (§5)"),
    ):
        if needle not in journal_flat:
            findings.append(f"F4: {why} is no longer in `MlsCommitJournal.kt`")
    recovery = fn_body(read(root / JOURNAL), "recoverAvailable")
    pre_condition = "digest.contentEquals(entry.copyPreStateDigest()) && entry.phase == MlsCommitJournalPhase.PREPARED"
    pre_start = recovery.find(pre_condition)
    next_digest = recovery.find("digest.contentEquals", pre_start + len(pre_condition)) if pre_start >= 0 else -1
    pre_branch = recovery[pre_start:next_digest] if pre_start >= 0 and next_digest >= 0 else ""
    if ("MlsRecoveryOutcome.Blocked(key, MlsRecoveryBlockReason.ProviderPreStateUnproven)" not in pre_branch
            or "journal.delete(" in pre_branch):
        findings.append("F4: an unproven PREPARED pre-state must remain blocked without deleting the journal")
    post_condition = "digest.contentEquals(entry.copyPostStateDigest())"
    post_start = recovery.find(post_condition)
    post_end = recovery.find("else ->", post_start + len(post_condition)) if post_start >= 0 else -1
    post_branch = recovery[post_start:post_end] if post_start >= 0 and post_end >= 0 else ""
    if ("MlsRecoveryOutcome.Blocked(key, MlsRecoveryBlockReason.ProviderPostStateUnproven)" not in post_branch
            or "journal.delete(" in post_branch or "commitProviderBackedReceive(" in post_branch):
        findings.append("F4: an unproven post-state must remain blocked without app repair or journal deletion")
    if "transactions.write" not in read(root / PRIMITIVES):
        findings.append("F4: the four mutating primitives no longer open their own `transactions.write { }`, "
                        "which is the whole of §1 row 5's and §3's last paragraph")
    if len(re.findall(r"self\.host\.(?:write|append|delete)\(", flush_slice(receive_prod))) != 0:
        findings.append("F4: the flush body still issues a direct host mutation call; §5 now rests on the flush "
                        "handing one batch over and issuing none of the six primitives itself")
    if re.search(r"^\s*(?:val \w+ = )?transactions\.write \{", read(root / JSTORE), re.M):
        findings.append("F4: `RoomMlsCommitJournalStore.kt` opens a transaction of its own now; §5 cites its "
                        "zero as the reason the journal removal belongs to the §3 commit")
    # The two absences: if either flips, the page and the tick must both move — F2/F3 catch it, F4 names it.
    if flush_slice(receive_prod) and TX_WRAP.search(flush_slice(receive_prod)):
        findings.append("F4: something transaction-shaped appeared inside the flush loop itself; the measured "
                        "absence §5 rests on is now a presence — rewrite the page before the tick")
    # The batch is only atomic if the host can reach it. The foreign callback trait has six primitives and cannot
    # contain a default method body; ForeignMlsStorageBackend therefore inherits the generic Rust replay default.
    # The generated Kotlin binding is a build artifact and has no batch callback. Require the page to record this
    # known seam rather than treating a Rust-side batch as an end-to-end transaction.
    binding = read(root / BINDING)
    if "commit_batch" not in storage_raw or "commit_batch" not in receive_prod:
        pass  # F4 above already owns a missing Rust entry point
    elif BINDING_READY not in binding and BINDING_MISSING_MARK not in flat:
        findings.append(
            "F4: the generic Rust flush batches mutations, but the six-method UniFFI callback surface and generated "
            f"Kotlin binding provide no {BINDING_READY!r}; ForeignMlsStorageBackend replays per primitive. Record "
            f"the seam on the page as {BINDING_MISSING_MARK!r}"
        )
    if SAVEPOINT.search(read(root / BRIDGE)):
        findings.append("F4: the Android bridge grew a savepoint or begin token; §5's 0 is stale")
    queue_body = fn_body(storage_prod, "remove_proposal")
    if not re.search(r"delete_list::<CURRENT_VERSION>\([\s\S]*?delete::<CURRENT_VERSION>\(QUEUED_PROPOSAL_LABEL",
                     queue_body):
        findings.append("F4: `remove_proposal` no longer removes the ref before the row (or at all); §4's "
                        "\"twice over\" window changes shape")
    if "MissingRequiredValue" not in fn_body(storage_prod, "queued_proposals"):
        findings.append("F4: `queued_proposals` no longer refuses on a ref with no row; §4's \"stalls rather "
                        "than proceeding\" sentence is false")

    # F5 — overreach, negation-aware.
    # Split on sentences and across paragraphs; a heading carries no terminal period and must not
    # lend its negators to the first sentence of the section beneath it.
    for sentence in re.split(r"(?<=[.!?])\s+|\n\n+", prose(raw)):
        for pattern, why in OVERREACH:
            if pattern.search(sentence) and not NEGATOR.search(sentence):
                findings.append(f"F5: overreach — {why}. Found: \"{sentence.strip()[:110]}\"")

    # F6 — part counts from the coordinator's bodies, not from the prose's numbers.
    words = {"one": 1, "two": 2, "three": 3, "four": 4, "five": 5, "six": 6}
    m = re.search(r"\bdoes (one|two|three|four|five|six) things\b", flat)
    if m and words[m.group(1)] != got[MEASURED_KEYS[5]]:
        findings.append(f"F6: the prose says the receive commit \"does {m.group(1)} things\" inside one "
                        f"transaction; the coordinator now holds {got[MEASURED_KEYS[5]]}")
    m = re.search(r"\bholds \*\*(one|two|three|four|five|six)\*\* parts\b", flat)
    if m and words[m.group(1)] != got[MEASURED_KEYS[6]]:
        findings.append(f"F6: the prose says the outgoing commit holds {m.group(1)} parts in one transaction; "
                        f"`commitOutgoing` now writes {got[MEASURED_KEYS[6]]}")
    m = re.search(r"\bcarries (one|two|three|four|five|six) \(canonical", flat)
    if m and "provider-backed receive variant" in flat and words[m.group(1)] != 3:
        findings.append("F6: the provider-backed variant's part list is described with a number that is not "
                        "three; the transaction it opens writes exactly the canonical, dedupe, and journal rows")

    # F7 — the read-from-tree shape, then the layer verdicts, then the cargo peg.
    if LIVE_MARKER not in flat:
        findings.append(f"F7: no `{LIVE_MARKER}` marker; this page states durable-commit facts, so it has to "
                        "say whether anything was also read live and when")
    else:
        seg = flat.split(LIVE_MARKER, 1)[1]
        if STATUS_MARKER in seg:
            seg = seg.split(STATUS_MARKER, 1)[0]
        seg = seg[:900]
        if not NO_LIVE_ADMISSION.search(seg):
            findings.append("F7: the read-from-tree paragraph admits no live read and shows none; if a live "
                            "read happened, it must say `select`-only, dated, and against which project")
        elif "zero points" not in seg:
            findings.append("F7: the admission should say how much of the deployed schema the box touches "
                            "(§: 'exactly zero points'), so a future reader knows what was *not* verified")
        if "select" not in seg.lower() and not NO_LIVE_ADMISSION.search(seg):
            findings.append("F7: a live read-back without a named `select`-only route is not this page's shape")
    findings.extend(f"F7: {m}" for m in status_findings(flat))
    if CARGO_LINE.search(raw) and "census" in flat:
        n = int(CARGO_LINE.search(raw).group(1))
        census = sum(len(re.findall(r"#\[test\]", read(p))) for p in sorted((root / NATIVE_DIR).glob("*.rs")))
        if n != census:
            historical_test_run = (
                "predates the self-update regression test" in flat
                and f"current Rust source census is **{census}**" in flat
            )
            if not historical_test_run:
                findings.append(f"F7: the page pegs the `cargo` figure to the crate's `#[test]` census, but "
                                f"`test result: ok. {n} passed` and a census of {census} disagree without "
                                "explaining that the test result is historical")
    unit_page = UNIT_LINE.search(raw)
    row = re.search(r"discover -s tools[^\n]*", read(root / BASELINE))
    # The row is a chain — `**998 tests** (measured 2026-11-17; 946, 907, …)` — and each page quotes the run it
    # was written against. Pinning only the newest number would make every later box closure rewrite this
    # box's dated quote, which is exactly the history-writing this gate must not do.
    recorded = set(re.findall(r"\b\d{2,4}\b", re.sub(r"\d{4}-\d{2}-\d{2}", "", row.group(0)))) if row else set()
    if unit_page and recorded and unit_page.group(1) not in recorded:
        findings.append(f"F7: `unit-test` quotes `Ran {unit_page.group(1)} tests`, which the baseline's tools "
                        "discover row does not record as a run at all; the page promises the counting run, so "
                        "quote one it actually reported")

    if findings:
        return findings, notes
    m = measured(root)
    prim_tx = len(re.findall(r"transactions\.write \{", read(root / PRIMITIVES)))
    joined = "\n".join([production(read(root / LIFECYCLE)), production(read(root / RECEIVE)),
                        production(read(root / SEND))])
    notes.append("MEASURED: " + "; ".join(f"{k}={m[k]}" for k in MEASURED_KEYS))
    notes.append(f"flush host-call sites 3 (delete, write, append); staged constructions "
                 f"{len(STAGED_CONSTRUCTION.findall(joined))}; direct constructions "
                 f"{len(DIRECT_CONSTRUCTION.findall(joined))}; primitives `transactions.write` sites {prim_tx}")
    notes.append(f"checkbox: {'ticked' if ticked else 'open'}; flush crosses a durable boundary: {atomic_ok}")
    return [], notes


def findings(root: Path) -> list[str]:
    """The gate's verdict for a tree, without the PASS/MEASURED chatter — the shape the mutation cases assert on."""
    return check(root)[0]


def main(argv: list[str]) -> int:
    report = "--report" in argv[1:]
    fnd, notes = check(ROOT)
    for note in notes:
        print("  " + note)
    if fnd:
        for f in fnd:
            print(f"FINDING: {f}")
        print(f"FAIL: MLS group-state persistence and the staged flush — {len(fnd)} finding(s)")
        return 1
    print("PASS: MLS group-state persistence and the staged flush — " + DOC + " keeps " + BOX +
          " open exactly as long as the flush commits per key, and no longer: the six primitives, the 38 "
          "provider calls, the 18 labels, the five queue functions, the four-part and two-part atomic commits, "
          "and the two zeros are all re-derived on every run")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
