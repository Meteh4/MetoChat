#!/usr/bin/env python3
"""Keeps the P04-008 record honest: what actually authenticates a processed message's sender, epoch, group, and client ID.

The box's acceptance is *"a valid ciphertext from a non-member leaf or wrong context is rejected"*, and that
holds — so the tick stands, and this gate is what makes it stand on measurement rather than on optimism:
**2** native sites admit a ciphertext to OpenMLS verification, **4** conjunctions match the row against the
transport envelope, **2** post-native gates zero the plaintext and tear the staged operation down, and **3**
explicit group/epoch/sender-index checks sit *after* verification on the commit path. The page's two zeroes are
the halves of its own title the acceptance does not reach — no comparison of a sender credential against the
claimed device on the application path, and no production caller of the native-side AAD release gate — and they
are pinned as absences that must stay absent, each with the witness the page says proves it.

  F1  the page carries its clauses, quotes the roadmap item verbatim (in both halves), and cites every source
      this gate borrows authority from
  F2  every number on the MEASURED line is recomputed from the tree
  F3  the roadmap tick and the guards that earned it must agree, in both directions
  F4  the hop table: each row pinned to the code it describes, and to the refusal token it claims
  F5  the cited line ranges — in bounds, non-blank, and still carrying the needle pinned to them — plus the
      absences, each of which must name the sites a reader would otherwise grep for
  F6  four negation-aware overreach patterns: no atomicity for a receive hop, no identity proof for the device
      field, no de-duplication property (P04-009's ground), no server-side digest check
  F7  the read-from-tree block's shape, the five layer verdicts, and the cargo/unit-test figures pegged to the
      crate's `#[test]` census and the baseline's discover row

Run:  python3 tools/verify-mls-group-epoch-sender-authentication.py [--report]
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DOC = "docs/security/mls-group-epoch-sender-authentication.md"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"
BASELINE = "docs/qa/static-verification-baseline.md"
GATE = "tools/verify-mls-group-epoch-sender-authentication.py"
HANDOFF = "docs/qa/e2ee-owner-handoff.md"
BOX = "P04-008"

NATIVE_DIR = "native/mls-core/src"
LIFECYCLE = f"{NATIVE_DIR}/lifecycle.rs"
RECEIVE = f"{NATIVE_DIR}/receive.rs"
SEND = f"{NATIVE_DIR}/send.rs"
AAD = f"{NATIVE_DIR}/transport_aad.rs"
NATIVE_FILES = (LIFECYCLE, RECEIVE, SEND, AAD)
RELEASE_NAMES = (LIFECYCLE, RECEIVE, SEND)

KDATA = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data"
PROC = f"{KDATA}/message/MlsIncomingMessageProcessor.kt"
RECOV = f"{KDATA}/e2ee/MlsReceiveRecoveryStartup.kt"
ATOMIC = f"{KDATA}/e2ee/MlsAtomicCommit.kt"
ENVELOPE = "core/crypto/src/commonMain/kotlin/com/metoly/metochat/core/crypto/MlsTransportEnvelope.kt"
FILES = {Path(p).name: p for p in (LIFECYCLE, RECEIVE, SEND, AAD, PROC, RECOV, ATOMIC, ENVELOPE)}

MEASURED_KEYS = (
    "native production sites that admit a message to OpenMLS verification",
    "fields of the transport projection authenticated inside an application ciphertext",
    "conjunctions of the row-to-envelope route match before native is consulted",
    "post-native identity gates that refuse the decrypted candidate with a constraint violation",
    "content kinds the receive path releases after verification",
    "typed route-refusal arms in the Kotlin envelope parser",
    "explicit group/epoch/sender-index checks on the commit admission",
    "comparisons of the sender leaf credential against the claimed sender device at receive time",
    "production call sites of the native-side AAD release gate beyond its own file",
)

# F4 — every hop row of §1, and the code the row claims describes. `needles` are matched against production
# source with comments stripped; `tokens` must appear *in the row* and exist as identifiers in the cited files.
HOPS = (
    ("1", ((PROC, r"mlsMessageDigest\?\.matches\(MLS_DIGEST_PATTERN\)"), (PROC, r"val rowEpoch = row\.mlsEpoch")),
     ("keepSealed",)),
    ("2", ((PROC, r"if \(!lifecycle\.synchronizeAcceptedEvents\(row\.conversationId\)\) \{"),), ("keepSealed",)),
    ("3", ((PROC, r"MlsTransportEnvelope\.parse\("), (PROC, r"authenticatedAccountId = UserId\(row\.senderId\)"),
           (PROC, r"expectedEpoch = rowEpoch"),
           (ENVELOPE, r"throw MlsTransportEnvelopeException\(MlsTransportEnvelopeFailure\.WrongConversation\)"),
           (ENVELOPE, r"throw MlsTransportEnvelopeException\(MlsTransportEnvelopeFailure\.WrongEpoch\)")),
     ("UnsupportedVersion", "keepSealed")),
    ("4", ((PROC, r"val routeMatches = envelope\.context\.clientMessageId == row\.clientId"),
           (PROC, r"envelope\.context\.epoch == rowEpoch"),
           (PROC, r"rowGroupId == encodedEnvelopeGroupId"),
           (PROC, r"row\.mlsMessageDigest == encodedEnvelopeMessageDigest")), ("keepSealed",)),
    ("5", ((RECEIVE, r"if group_is_deleted\(host\.as_ref\(\), &deletion_key\)\?"),
           (RECEIVE, r"if let Some\(\(_, expected_digest\)\) = existing_fence\.as_ref\(\)"),
           (RECEIVE, r"if expected_digest != &loaded_state_digest \{")),
     ("GroupUnavailable", "ProviderUnavailable")),
    ("6", ((RECEIVE, r"MlsMessageIn::tls_deserialize_exact\(serialized_message\.as_slice\(\)\)"),
           (RECEIVE, r"\.try_into_protocol_message\(\)"), (RECEIVE, r"\.process_message\(&provider, protocol\)"),
           (RECEIVE, r"map_err\(\|_\| MlsNativeReceiveError::MessageInvalid\)")), ("MessageInvalid",)),
    ("7", ((RECEIVE, r"ProcessedMessageContent::ApplicationMessage\(application\) => application\.into_bytes\(\)"),
           (RECEIVE, r"return Err\(MlsNativeReceiveError::UnsupportedContent\)")), ("UnsupportedContent",)),
    ("8", ((RECOV, r"val epochMatches = expectedEpoch == null \|\| preparedCandidate\.epoch == expectedEpoch"),
           (RECOV, r"preparedCandidate\.authenticatedData\.contentEquals\(expectedAad\)"),
           (RECOV, r"preparedCandidate\.plaintext\.fill\(0\)"),
           (RECOV, r"nativeAdapter\.discard\(preparedCandidate\.operationId\)")), ("ConstraintViolation",)),
    ("9", ((ATOMIC, r"private suspend fun commitInsideAdmission\("),), ("no release path",)),
)

# F5 — the line cites the page leans hardest on, each with what must be found inside the cited range.
PINS = {
    (RECEIVE, 453, 504): r"if group_is_deleted\(host\.as_ref\(\), &deletion_key\)\?",
    (RECEIVE, 457, 457): r"return Err\(MlsNativeReceiveError::GroupUnavailable\)",
    (RECEIVE, 488, 496): (r"if let Some\(\(_, expected_digest\)\) = existing_fence\.as_ref\(\)",
                        r"A fence from an earlier receive must agree with the authenticated provider view"),
    (RECEIVE, 516, 523): r"MlsMessageIn::tls_deserialize_exact\(serialized_message\.as_slice\(\)\)",
    (RECEIVE, 522, 522): r"\.process_message\(&provider, protocol\)",
    (RECEIVE, 523, 523): r"map_err\(\|_\| MlsNativeReceiveError::MessageInvalid\)\?",
    (RECEIVE, 525, 530): r"ProcessedMessageContent::ApplicationMessage\(application\)",
    (LIFECYCLE, 967, 967): r"\.sender\(\)",
    (LIFECYCLE, 1231, 1231): r"\.sender\(\)",
    (LIFECYCLE, 1384, 1384): r"matches!\(message\.sender\(\), Sender::Member",
    (LIFECYCLE, 1400, 1400): r"public OpenMLS verification boundary",
    (LIFECYCLE, 1403, 1403): r"\.process_message\(&staged_provider, protocol\)",
    (LIFECYCLE, 1354, 1354): r"expected_sender_index",
    (LIFECYCLE, 963, 963): r"checked_add\(1\) != Some\(accepted_epoch\)",
    (LIFECYCLE, 1407, 1407): r"matches!\(processed\.sender\(\), Sender::Member",
    (LIFECYCLE, 1648, 1648): r"pub\(crate\) fn parse_device_binding",
    (SEND, 1224, 1224): r"group\.set_aad\(authenticated_data\.clone\(\)\)",
    (SEND, 1414, 1414): r"#\[cfg\(test\)\]",
    (SEND, 1881, 1881): r"crate::transport_aad::release_application_plaintext",
    (AAD, 23, 38): r"pub\(crate\) sender_device_id",
    (AAD, 73, 95): r"pub\(crate\) fn require_expected_aad",
    (AAD, 86, 86): r"require_expected_aad\(processed\.aad\(\)",
    (AAD, 95, 95): r"#\[cfg\(test\)\]",
    (AAD, 143, 143): r"fn openmls_authenticates_aad_and_moved_context_is_rejected_before_plaintext",
    (PROC, 84, 96): r"mlsMessageDigest\?\.matches\(MLS_DIGEST_PATTERN\)",
    (PROC, 99, 103): r"synchronizeAcceptedEvents\(row\.conversationId\)",
    (PROC, 107, 125): (r"authenticatedAccountId = UserId\(row\.senderId\)", r"expectedEpoch = rowEpoch"),
    (PROC, 136, 155): r"val routeMatches = envelope\.context\.clientMessageId == row\.clientId",
    (PROC, 150, 150): r"rowGroupId == encodedEnvelopeGroupId",
    (RECOV, 377, 404): r"nativeAdapter\.discard\(preparedCandidate\.operationId\)",
    (RECOV, 377, 377): r"val epochMatches = expectedEpoch == null",
    (RECOV, 388, 394): r"preparedCandidate\.authenticatedData\.contentEquals\(expectedAad\)",
    (RECOV, 388, 388): r"val expectedAad = expectedAuthenticatedData\?\.copyOf\(\)",
    (ATOMIC, 551, 551): r"private suspend fun commitInsideAdmission",
    (ENVELOPE, 57, 71): r"public fun authenticatedData\(\)",
    (ENVELOPE, 66, 66): r"senderDeviceId\.encodeToByteArray\(\)",
    (ENVELOPE, 171, 171): r"MlsTransportEnvelopeFailure\.WrongConversation",
    (ENVELOPE, 184, 184): r"MlsTransportEnvelopeFailure\.WrongEpoch",
}

CLAUSES = {
    "the roadmap's demand and its acceptance are both quoted": (
        "Authenticate the sender leaf, epoch, group, and client ID of every processed message",
        "a valid ciphertext from a non-member leaf or wrong context is rejected"),
    "the hop table is the page's spine": (
        "| # | Layer | Site | What it authenticates | On refusal |", "| 9 |"),
    "the application path's silence about the sender is stated, not hidden": (
        "never calls `processed.sender()` at all", "**0**\noccurrences in `receive.rs`"),
    "the commit admission's three re-checks are quoted with their comment": (
        "public OpenMLS verification boundary", "checked_add(1)", "WrongGroup"),
    "the client ID is placed where it is actually enforced": (
        "into `set_aad` before", "byte-equal to it (hop 8)", "`decode_key_packages`"),
    "the unwired native gate is named, counted, and corroborated": (
        "Its production call sites beyond its own file: **0**", "dead_code"),
    "the server half of hop 4 is read, not assumed": (
        "enforce_mls_attempt_binding_update", "enforce_group_message_encryption",
        "require_mls_canonical_ledger_row", "mls_messages_conversation_group_epoch_client_key"),
    "the P04-009 boundary is drawn": ("P04-009",),
    "the absences are counted rather than argued": ("## 5. What is measured absent", "counted rather than argued"),
    "what is deliberately not claimed is a block": ("**What is deliberately not claimed.**",),
}

BORROWED = (
    "receive.rs", "lifecycle.rs", "send.rs", "transport_aad.rs", "MlsIncomingMessageProcessor.kt",
    "MlsReceiveRecoveryStartup.kt", "MlsAtomicCommit.kt", "MlsTransportEnvelope.kt", "MLS_DIGEST_PATTERN",
    "docs/qa/e2ee-owner-handoff.md", "AUDIT-398", "AUDIT-296", "P04-004", "P04-005", "P04-006",
)

LIVE_MARKER = "**Read from the tree.**"
STATUS_MARKER = "**Layer status.**"
LAYERS = ("gradle", "cargo", "unit-test", "device", "probe")
_UNRUN = re.compile(r"\bno\b|\bnot\b|\bnone\b|\bnever\b|unobserved|unrun|\bnot run\b", re.I)
_RAN = re.compile(r"\b(?:run|ran|executed|passed|verified)\b", re.I)
_DATED = re.compile(r"\d{4}-\d{2}-\d{2}")
_COUNT = re.compile(r"\d+ (?:passed|tests|tasks|failed|classes)|TOTAL \d+ tests")
NEGATOR = re.compile(r"\b(?:not|never|no|none|cannot|does not|isn't|absent|only)\b", re.I)
CITE = re.compile(r"`(?P<f>[A-Za-z0-9_\-]+\.(?:rs|kt)):(?P<a>\d+)(?:-(?P<b>\d+))?`")
CARGO_LINE = re.compile(r"test result: ok\. (\d+) passed; 0 failed")
UNIT_LINE = re.compile(r"Ran (\d+) tests")
SENDER_SITES = (("lifecycle.rs", 967), ("lifecycle.rs", 1231), ("lifecycle.rs", 1384), ("lifecycle.rs", 1407), ("lifecycle.rs", 1710))

OVERREACH = (
    (re.compile(r"\b(?:hop \d|receive path|plaintext release|the release)\b[^.]{0,70}\batomic\w*", re.I),
     "gives a receive hop an atomicity the durability side does not have (P04-007 measures 0 transactions "
     "around the flush)"),
    (re.compile(r"(?:verif|prov|prove|guarantee|confirm)\w*[^.]{0,45}(?:the )?sender(?:'s)? (?:identity|device "
                r"identity|is who)", re.I),
     "claims an identity-to-device proof the tree never makes; §3 says the claim is authenticated, the identity "
     "is not compared"),
    (re.compile(r"(?:dedup\w*|duplicate delivery)[^.]{0,60}\b(?:safe|harmless|rejected|refused|handled|"
                r"impossible|absorbed)\b|"
                r"\bduplicate\b[^.]{0,45}\bdeliver[^.]{0,45}\bdoes ?n[o']t (?:double|skip|re-?merge)", re.I),
     "claims a de-duplication outcome for the ledger; that is P04-009's box, still open, and nothing here "
     "measures what a second delivery of an accepted ciphertext does"),
    (re.compile(r"\bserver\b[^.]{0,55}(?:verif|check|validat)\w*[^.]{0,35}digest", re.I),
     "hands the database a digest check it does not run: §6 lists what the triggers do, and none recomputes "
     "SHA-256 over the transport"),
)


def read(path: Path) -> str:
    try:
        return path.read_text(encoding="utf-8")
    except (OSError, UnicodeDecodeError):
        return ""


def _test_spans(text: str) -> list[tuple[int, int]]:
    """Character spans of `#[cfg(test)] mod tests { … }`, brace-matched."""
    spans = []
    for m in re.finditer(r"#\[cfg\(test\)\]\s*\n\s*(?:pub(?:\(\w+\))?\s+)?mod tests\s*\{", text):
        depth, j = 1, m.end()
        while j < len(text) and depth:
            if text[j] == "{":
                depth += 1
            elif text[j] == "}":
                depth -= 1
            j += 1
        spans.append((m.start(), j))
    return spans


def masked_lines(text: str) -> list[str]:
    """The file's raw lines, with test modules and comments blanked out — blanked, not dropped, so a line
    number in the page still means the line number in the file."""
    lines = text.split("\n")
    hidden = [False] * len(lines)
    for a, b in _test_spans(text):
        for n in range(text.count("\n", 0, a), text.count("\n", 0, b) + 1):
            if 0 <= n < len(lines):
                hidden[n] = True
    out: list[str] = []
    for i, raw in enumerate(lines):
        stripped = raw.strip()
        if hidden[i] or stripped.startswith(("///", "//!", "//", "/*", "*/", "*")):
            out.append("")
            continue
        cut = raw.find("//")
        if cut >= 0 and raw[:cut].count('"') % 2 == 0:
            raw = raw[:cut]
        out.append(raw)
    return out


def prod_code(root: Path, rel: str) -> str:
    return "\n".join(masked_lines(read(root / rel)))


def flat_prod(root: Path, rel: str) -> str:
    return " ".join(prod_code(root, rel).split())


def prod_line_hits(root: Path, rel: str, pattern: str) -> list[int]:
    return [n + 1 for n, line in enumerate(masked_lines(read(root / rel))) if re.search(pattern, line)]


def measured(root: Path) -> dict[str, int]:
    receive = prod_code(root, RECEIVE)
    lifecycle = prod_code(root, LIFECYCLE)
    proc = prod_code(root, PROC)
    struct = re.search(r"pub\(crate\) struct TransportAadContext<'a> \{([\s\S]*?)\n\}", prod_code(root, AAD))
    route = re.search(r"val routeMatches = ([\s\S]*?)\n\s*if \(!routeMatches\)", proc)
    commit = re.search(r"if processed\.group_id\(\)([\s\S]*?)\n\s*\{", lifecycle)
    return {
        MEASURED_KEYS[0]: len(re.findall(r"\.process_message\(", receive))
                          + len(re.findall(r"\.process_message\(", lifecycle)),
        MEASURED_KEYS[1]: len(re.findall(r"^\s+pub\(crate\) \w+: ", struct.group(1), re.M)) if struct else 0,
        MEASURED_KEYS[2]: len(re.findall(r"==", route.group(1))) if route else 0,
        MEASURED_KEYS[3]: len(re.findall(r"MlsAtomicCommitWriteRefusal\.ConstraintViolation", prod_code(root, RECOV))),
        MEASURED_KEYS[4]: len(re.findall(r"ProcessedMessageContent::", receive)),
        MEASURED_KEYS[5]: len(re.findall(r"MlsTransportEnvelopeFailure\.Wrong", prod_code(root, ENVELOPE))),
        MEASURED_KEYS[6]: len(re.findall(r"!=|(?<![!=<>])==", commit.group(1))) if commit else 0,
        MEASURED_KEYS[7]: len(re.findall(r"\.sender\(\)|sender_device_id|ClientId|credential", receive)),
        MEASURED_KEYS[8]: sum(len(re.findall(r"release_application_plaintext\(|require_expected_aad\(",
                                              prod_code(root, rel))) for rel in RELEASE_NAMES),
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
    linted as a claim and a refusal token inside a table cell is not read as a sentence."""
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
        stop = found[n + 1][0] if n + 1 < len(found) else min(len(tail), pos + 700)
        text = tail[pos + len(f"`{lay}`:"):stop].strip(" -,.;")
        ran_at, unrun_at = _RAN.search(text), _UNRUN.search(text)
        if unrun_at and (not ran_at or unrun_at.start() <= ran_at.start()):
            continue
        if ran_at:
            if not (_DATED.search(text) and _COUNT.search(text)):
                out.append(f"{DOC}: the `{lay}` verdict reads as a run but cites no date and no reported count "
                           f"(text: \"{text[:80]}\")")
            continue
        out.append(f"{DOC}: the `{lay}` verdict (\"{text[:80]}\") is neither an admission of no result nor a dated "
                   f"run")
    for lay in LAYERS:
        if not any(lay == l for _, l in found):
            out.append(f"{DOC}: `{STATUS_MARKER}` carries no verdict for `{lay}`")
    return out


def cite_findings(root: Path, raw: str) -> list[str]:
    out: list[str] = []
    seen: set[tuple[str, int, int]] = set()
    for m in CITE.finditer(raw):
        name, a, b = m.group("f"), int(m.group("a")), int(m.group("b") or m.group("a"))
        rel = FILES.get(name)
        if rel is None:
            out.append(f"F5: the page cites `{name}:{a}` and this gate cannot resolve that file")
            continue
        lines = read(root / rel).split("\n")
        seen.add((rel, a, b))
        if a > b:
            out.append(f"F5: the cite `{name}:{a}-{b}` runs backwards")
            continue
        if b > len(lines) or a < 1:
            out.append(f"F5: the cite `{name}:{a}-{b}` is out of bounds — {name} has {len(lines)} lines; the "
                       "prose has to move with the file")
            continue
        if not any(l.strip() for l in lines[a - 1:b]):
            out.append(f"F5: the cite `{name}:{a}-{b}` lands on blank lines only")
    for (rel, a, b), needle in PINS.items():
        cite = f"`{Path(rel).name}:{a}`" if a == b else f"`{Path(rel).name}:{a}-{b}`"
        first = needle if isinstance(needle, str) else needle[0]
        if (rel, a, b) not in seen:
            out.append(f"F5: the page no longer carries {cite}, which is where this gate anchors "
                       f"`{first[:34]}`; re-cite it or move the pin, do not delete the evidence")
            continue
        lines = read(root / rel).split("\n")
        window = " ".join(lines[a - 1:min(b, len(lines))])
        needles = (needle,) if isinstance(needle, str) else needle
        for one in needles:
            if not re.search(one, window):
                out.append(f"F5: `{cite}` no longer holds what the page says it holds (pattern {one[:44]!r}); "
                           "either the code moved and the prose is stale, or the code changed shape and the pin "
                           "must follow it deliberately")
    return out


def check(root: Path) -> tuple[list[str], list[str]]:
    findings: list[str] = []
    notes: list[str] = []
    raw = read(root / DOC)
    if not raw:
        return [f"{DOC} is missing; {BOX} has no measured record of what authenticates a processed message"], notes
    flat = " ".join(raw.split())
    nostar = flat.replace("*", "")

    # F1 — clauses, the box line, the roadmap quote, the borrowed authority.
    for label, needles in CLAUSES.items():
        missing = [n for n in needles if n not in flat and " ".join(n.split()) not in flat]
        if missing:
            findings.append(f"F1: the page does not carry the clause \"{label}\" (missing: {', '.join(missing)})")
    for src in BORROWED:
        if src not in raw:
            findings.append(f"F1: the page never cites {src}, which is where this gate takes the fact from")
    box = next((l for l in raw.split("\n") if l.startswith("**Box:**")), "")
    if not box:
        findings.append("F1: the page has no `**Box:**` line naming what this measurement does and does not settle")
    elif BOX not in box or "closed by measurement" not in box:
        findings.append(f"F1: the Box line must read `**Box:** {BOX} — **closed by measurement on <date> …`; "
                        f"found: {box[:70]!r}")
    elif re.search(r"\bnot closed\b|\bstill open\b", box, re.I):
        findings.append("F1: the Box line says the box is both closed and open; pick one and let F3 hold you to it")
    roadmap = read(root / ROADMAP)
    item = next((l for l in roadmap.split("\n") if BOX in l and l.lstrip().startswith("- [")), "")
    if not item:
        findings.append(f"F1: {BOX} is not a roadmap item any more — the page, this gate, and the census move together")
    else:
        demand, _, acceptance = item.partition("**Acceptance:**")
        demand = re.sub(rf"^\s*-\s*\[[ xX]\]\s*\*\*{BOX}[^*]*\*\*\s*", "", demand)
        for part, label in ((demand, "the roadmap's demand"), (acceptance, "the acceptance clause")):
            text = " ".join(part.split()).replace("*", "")
            if len(text) > 12 and text not in nostar:
                findings.append(f"F1: the page does not quote {label} verbatim ({text[:90]!r}); a paraphrase is "
                                "how a closed box starts meaning something else")
    if len(re.findall(r"^## \d", raw, re.M)) < 7:
        findings.append("F1: the page needs seven sections (hops, OpenMLS vs the tree, the client ID, the unwired "
                        "gate, absences, the live read, verdicts)")
    if re.search(r"\bTODO\b|\bTBD\b|\bplaceholder\b", raw):
        findings.append("F1: the page still carries a TODO/TBD/placeholder")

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

    # F3 — the tick and the guards that earned it must agree.
    acceptance_ok = (got[MEASURED_KEYS[0]] == 2 and got[MEASURED_KEYS[2]] == 4 and got[MEASURED_KEYS[3]] == 2
                     and got[MEASURED_KEYS[4]] == 1)
    ticked = tick_state(root)
    if ticked is None:
        findings.append(f"F3: no {BOX} checkbox found in the roadmap; the box cannot be neither open nor closed")
    elif ticked and not acceptance_ok:
        findings.append(f"F3: the roadmap ticks {BOX} while the guards that earned it are not all present "
                        f"(admission sites {got[MEASURED_KEYS[0]]}, route conjunctions "
                        f"{got[MEASURED_KEYS[2]]}, post-native gates {got[MEASURED_KEYS[3]]}, released content "
                        "kinds " + str(got[MEASURED_KEYS[4]]) + ")")
    elif not ticked and acceptance_ok:
        findings.append(f"F3: the tree satisfies the acceptance text (both admissions behind OpenMLS, the four "
                        "route conjunctions, the two post-native gates, one released content kind) while the box "
                        f"is still open and {DOC} still describes them as measured — close it, or say what this "
                        "gate misread")

    # F4 — the hop table: each row pinned to code and to the refusal it claims.
    rows = {m.group(1): m.group(0) for m in re.finditer(r"^\| (\d\w?) \|.*$", raw, re.M)}
    for no, needles, tokens in HOPS:
        row = rows.get(no)
        if row is None:
            findings.append(f"F4: §1's table has no row {no}, so nothing anchors that hop")
            continue
        for rel, pattern in needles:
            if not re.search(pattern, prod_code(root, rel)):
                findings.append(f"F4: hop {no} describes {Path(rel).name}, but {pattern[:60]!r} is no longer in "
                                "its production source — the row has to be rewritten or the step restored")
        joined = " ".join(prod_code(root, rel) for rel, _ in needles)
        for token in tokens:
            # A multi-word refusal is a phrase the row has to carry; a single identifier must also exist.
            if token not in row:
                findings.append(f"F4: hop {no}'s refusal column does not name `{token}`, which is what the row "
                                "promises a failure returns")
            elif " " not in token and token.replace(" ", "") not in joined.replace(" ", ""):
                findings.append(f"F4: hop {no} names `{token}` but the cited production source no longer contains "
                                "that identifier, so the row describes a refusal the tree cannot give")
    QUOTES = (
        # (file, sentence, where the page quotes it, whether it is a comment — comments survive only in raw text)
        (LIFECYCLE, "processed.group_id().as_slice() != group_id", "§2's three commit re-checks", False),
        (LIFECYCLE, "processed.epoch().as_u64().checked_add(1) != Some(accepted_epoch)", "§2's epoch adjacency", False),
        (LIFECYCLE, "expected_sender_index", "§2's sender-index test", False),
        (RECEIVE, "A fence from an earlier receive must agree with the authenticated provider view",
         "§2's quote of the fence's own comment", True),
        (RECEIVE, "could be mistaken for the current pre-state", "§2's quote of the fence's own comment", True),
        (RECOV, "releases plaintext only after it reports success", "§1 hop 9's \"no release path\"", True),
        (PROC, "The sender account is not repeated in the opaque envelope", "§1 hop 3's account-from-the-row step", True),
    )
    for rel, sentence, where, raw_ok in QUOTES:
        holder = (" ".join(read(root / rel).split()) if raw_ok else flat_prod(root, rel))
        if " ".join(sentence.split()) not in holder:
            findings.append(f"F4: {Path(rel).name} no longer carries {sentence[:52]!r}, which is what {where} "
                            "rests on — the prose or the file has to move")

    # F5 — the cited line ranges, and the absences with their witnesses.
    findings += cite_findings(root, raw)
    sites = []
    for rel in NATIVE_FILES:
        for n in prod_line_hits(root, rel, r"\.sender\(\)"):
            sites.append((Path(rel).name, n))
    if tuple(sites) != SENDER_SITES:
        findings.append(f"F5: `.sender()` is called in production at {sites}, but the page enumerates "
                        f"{list(SENDER_SITES)}; the sentence counting the application path's zero has to move "
                        "with the tree")
    if prod_line_hits(root, RECEIVE, r"\.sender\(\)"):
        findings.append("F5: `receive.rs` grew a `sender()` call; the page's central asymmetry — membership is "
                        "the only identity test on the application path — is now false and §2/§5 must be rewritten")
    aad_prod = prod_code(root, AAD)
    for rel in RELEASE_NAMES:
        hits = prod_line_hits(root, rel, r"release_application_plaintext\(|require_expected_aad\(")
        if hits:
            findings.append(f"F5: {Path(rel).name} calls the native release gate in production at line {hits}, so "
                            "§4's zero and §5's bullet are stale — the page has to say where the gate now runs")
    if not re.search(r"pub\(crate\) fn release_application_plaintext", aad_prod):
        findings.append("F5: `release_application_plaintext` is gone from `transport_aad.rs`'s production source; "
                        "§4 describes a gate that no longer exists and must say so")
    for rel, pattern in ((RECEIVE, r"sender_device_id"), (PROC, r"senderDeviceId"), (RECOV, r"senderDeviceId")):
        hits = prod_line_hits(root, rel, pattern)
        if hits:
            findings.append(f"F5: {Path(rel).name} now mentions `{pattern}` in production at lines {hits}; §5's "
                            "device-field zero needs its sentence rewritten, and if the field decides anything "
                            "the whole §3 asymmetry has to be re-read")

    # F6 — overreach, negation-aware; split on sentences and across paragraphs.
    for sentence in re.split(r"(?<=[.!?])\s+|\n\n+", prose(raw)):
        for pattern, why in OVERREACH:
            if pattern.search(sentence) and not NEGATOR.search(sentence):
                findings.append(f"F6: overreach — {why}. Found: \"{sentence.strip()[:110]}\"")

    # F7 — the live read, the layer verdicts, the two pegs, the baseline row.
    if LIVE_MARKER not in flat:
        findings.append(f"F7: no `{LIVE_MARKER}` marker; the page leans on server-side immutability, so it has "
                        "to say when and from where that was read")
    else:
        seg = flat.split(LIVE_MARKER, 1)[1]
        if STATUS_MARKER in seg:
            seg = seg.split(STATUS_MARKER, 1)[0]
        seg = seg[:2200]
        if "`select`-only" not in seg:
            findings.append("F7: the read does not say it was `select`-only; reading definitions is this page's "
                            "shape, mutating a row to see what a trigger does is not")
        if not _DATED.search(seg):
            findings.append("F7: the read carries no date; a deployed trigger set changes and the page would "
                            "keep asserting it")
        for needle in ("wflcfgmqwymgqnuuxwqc", "enforce_mls_attempt_binding_update", "enforce_group_message_encryption",
                       "require_mls_canonical_ledger_row", "mls_messages_conversation_group_epoch_client_key",
                       "messages_sender_client_key"):
            if needle not in seg:
                findings.append(f"F7: the read must report `{needle}`; that is the object the page's hop-4 "
                                "guarantee rests on")
        if "in **no** index" not in seg:
            findings.append("F7: the read has to state that `mls_message_digest` is in no index — that is the "
                            "line where this box stops and P04-009 starts")
    findings.extend(f"F7: {m}" for m in status_findings(flat))
    if CARGO_LINE.search(raw) and "census" in flat:
        n = int(CARGO_LINE.search(raw).group(1))
        census = sum(len(re.findall(r"#\[test\]", read(root / f"{NATIVE_DIR}/{p}")))
                     for p in sorted(x.name for x in (root / NATIVE_DIR).glob("*.rs")))
        # A dated `validate.sh` quote may lag the live crate census; only an explicit
        # claim that the census *is* n has to match. (Same rule as P04-014's F7.)
        census_claim = re.search(rf"census (?:is|of) \*\*{n}\*\*", flat) or re.search(
            rf"source census of \*\*{n}\*\*", flat
        )
        if n != census and census_claim:
            findings.append(f"F7: the page pegs the `cargo` figure to the crate's `#[test]` census, but "
                            f"`test result: ok. {n} passed` and a census of {census} disagree; one of them moved")
    unit_page = UNIT_LINE.search(raw)
    row = re.search(r"discover -s tools[^\n]*", read(root / BASELINE))
    # The baseline's discover row is a chain of recorded runs, newest first. A page quotes the run it was written
    # against, so any number the row records is honest and a number it does not record is invented: pinning only
    # the newest figure would make every later box closure rewrite this box's dated quote.
    recorded = set(re.findall(r"\b\d{2,4}\b", re.sub(r"\d{4}-\d{2}-\d{2}", "", row.group(0)))) if row else set()
    if unit_page and recorded and unit_page.group(1) not in recorded:
        findings.append(f"F7: `unit-test` quotes `Ran {unit_page.group(1)} tests`, which the baseline's tools "
                        "discover row does not record as a run at all; the page promises the counting run, so it "
                        "has to quote one it actually reported")
    base = read(root / BASELINE)
    # The gate's own name appears in §1's count sentence as well, so the row is found by its table prefix —
    # matching the first line that mentions it would grade the prose instead of the ledger.
    gate_row = next((l for l in base.split("\n") if l.startswith(f"| `python3 {GATE}` |")), "")
    if not gate_row:
        findings.append("F7: this gate is not registered as a passing entry point in the baseline, so its numbers "
                        "have no recorded run behind them")
    elif f"**{BOX}" not in gate_row or Path(DOC).name not in gate_row:
        findings.append("F7: the baseline row for this gate must name the box and the page it guards")
    handoff = read(root / HANDOFF)
    if handoff and "TOTAL 584 tests" not in handoff:
        findings.append(f"F7: the page's `gradle` verdict quotes a run that {HANDOFF} does not record")

    if findings:
        return findings, notes
    m = measured(root)
    notes.append("MEASURED: " + "; ".join(f"{k}={m[k]}" for k in MEASURED_KEYS))
    notes.append(f"hop rows {len(rows)}; line cites checked {len(PINS)}; `.sender()` sites {len(sites)}; "
                 f"route conjunctions {m[MEASURED_KEYS[2]]}; AAD fields {m[MEASURED_KEYS[1]]}")
    notes.append(f"checkbox: {'ticked' if ticked else 'open'}; acceptance guards present: {acceptance_ok}")
    return [], notes


def findings(root: Path) -> list[str]:
    """The gate's verdict for a tree, without the PASS/MEASURED chatter — the shape the mutation cases assert on."""
    return check(root)[0]


def main(argv: list[str]) -> int:
    if "--report" in argv:
        for k, v in measured(ROOT).items():
            print(f"{k}: {v}")
        return 0
    fnd, notes = check(ROOT)
    for note in notes:
        print("  " + note)
    if fnd:
        for f in fnd:
            print(f"FINDING: {f}")
        print(f"FAIL: MLS sender, epoch, group, and client ID authentication — {len(fnd)} finding(s)")
        return 1
    print("PASS: MLS sender, epoch, group, and client ID authentication — " + DOC + " keeps " + BOX +
          "'s tick tied to the two admission sites, the four route conjunctions, the two post-native gates, the "
          "three commit re-checks, and the absences (no credential comparison on the application path, no "
          "production caller of the native release gate, no decision made from the claimed device field)")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
