#!/usr/bin/env python3
"""Keeps the P04-009 record honest: what a duplicate delivery actually meets before it can mutate state twice.

The box's acceptance is *"duplicate delivery does not double-merge a commit or skip an epoch"*, and that holds — so
the tick stands, and this gate is what makes it stand on measurement rather than on optimism: **2** production dedupe
lookups run before an incoming state transaction opens, **3** durable effects ride the first application commit while
a replay writes **0** application rows, **2** native replay branches return an already-merged commit's receipt with
**0** provider flushes behind them, and the two deployed ledgers compare **6** and **5** columns before they replay a
receipt or a row instead of inserting a second one. The title's middle class is the honest wound: the tree has
**0** production sites that ingest an incoming proposal, so "deduplicated" is a description of absence here, and this
gate refuses any sentence that dresses it up as enforcement. It also pins the asymmetry the page owns — the provider
flush runs *ahead* of the marker gate, so the marker protects application rows, not native state.

  F1  the page carries its clauses, quotes the roadmap item verbatim (both halves), and cites every source this gate
      borrows authority from
  F2  every number on the MEASURED line is recomputed from the tree
  F3  the roadmap tick and the guards that earned it must agree, in both directions
  F4  the hop table: each row pinned to the code it describes, and to the identifier it claims decides the outcome
  F5  the cited line ranges — in bounds, non-blank, and still carrying the needle pinned to them, bare cites
      resolved against the last file named before them — plus the absences, each with its witness
  F6  five negation-aware overreach patterns: no proposal deduplication, no marker protection for the provider
      flush, no content-keyed replay, no universality across the three classes, no typed `EM027` arm
  F7  the deployed read's shape and its five replay keys against the migrations that install them, the layer
      verdicts, and the cargo/unit-test figures pegged to the crate's `#[test]` census and the baseline's discover row

Run:  python3 tools/verify-mls-duplicate-delivery-idempotency.py [--report]
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DOC = "docs/security/mls-duplicate-delivery-before-second-mutation.md"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"
BASELINE = "docs/qa/static-verification-baseline.md"
GATE = "tools/verify-mls-duplicate-delivery-idempotency.py"
HANDOFF = "docs/qa/e2ee-owner-handoff.md"
BOX = "P04-009"

NATIVE_DIR = "native/mls-core/src"
LIFECYCLE = f"{NATIVE_DIR}/lifecycle.rs"
RECEIVE = f"{NATIVE_DIR}/receive.rs"
STORAGE = f"{NATIVE_DIR}/storage.rs"
SEND = f"{NATIVE_DIR}/send.rs"
NATIVE_FILES = (LIFECYCLE, RECEIVE, STORAGE, SEND)

KDATA = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data"
ATOMIC = f"{KDATA}/e2ee/MlsAtomicCommit.kt"
STORE = f"{KDATA}/e2ee/RoomMlsAtomicCommitStore.kt"
JOURNAL = f"{KDATA}/e2ee/MlsCommitJournal.kt"
JSTORE = f"{KDATA}/e2ee/RoomMlsCommitJournalStore.kt"
RECOV = f"{KDATA}/e2ee/MlsReceiveRecoveryStartup.kt"
COORD = f"{KDATA}/e2ee/MlsDeviceLifecycleCoordinator.kt"
ACK = f"{KDATA}/e2ee/MlsWelcomeAcknowledgementStore.kt"
LEAF = f"{KDATA}/e2ee/MlsLeafProcessingStore.kt"
SENDER = f"{KDATA}/e2ee/MlsOutgoingMessageSender.kt"
REJECT = f"{KDATA}/e2ee/MlsRemoteRejection.kt"
PROC = f"{KDATA}/message/MlsIncomingMessageProcessor.kt"
REPO = f"{KDATA}/message/OfflineFirstMessageRepository.kt"
DI = f"{KDATA}/di/DataModule.kt"

DB = "core/database/src/commonMain/kotlin/com/metoly/metochat/core/database"
MARKER_ENT = f"{DB}/entity/MlsDedupeMarkerEntity.kt"
EVENT_ENT = f"{DB}/entity/MlsIncomingEventEntity.kt"
JOURNAL_ENT = f"{DB}/entity/MlsCommitJournalEntity.kt"
JOURNAL_DAO = f"{DB}/dao/MlsCommitJournalDao.kt"

CC = "core/crypto/src/commonMain/kotlin/com/metoly/metochat/core/crypto"
ADAPTER = f"{CC}/MlsConversationAdapter.kt"
SERADAPTER = f"{CC}/SerializedMlsConversationAdapter.kt"
PROBE = "core/data/src/androidMain/kotlin/com/metoly/metochat/core/data/e2ee/AndroidMlsProviderStateReaderFactory.kt"

SQL_DIR = "supabase/migrations"
SQL_LIFE = f"{SQL_DIR}/20261114143610_mls_group_lifecycle.sql"
SQL_HARD = f"{SQL_DIR}/20261114144144_mls_group_lifecycle_runtime_hardening.sql"
SQL_CANON = f"{SQL_DIR}/20270118124900_mls_canonical_messages.sql"
SQL_CONFLICT = f"{SQL_DIR}/20270118125200_mls_message_conflict.sql"
SQL_SEND = f"{SQL_DIR}/20270118124800_mls_message_attempt_binding.sql"
SQL_FILES = (SQL_LIFE, SQL_HARD, SQL_CANON, SQL_CONFLICT, SQL_SEND)

FILES = {Path(p).name: p for p in (LIFECYCLE, RECEIVE, STORAGE, SEND, ATOMIC, STORE, JOURNAL, JSTORE, RECOV,
                                   COORD, ACK, LEAF, SENDER, REJECT, PROC, REPO, DI, ADAPTER, SERADAPTER, PROBE)}

MEASURED_KEYS = (
    "production dedupe lookups that run before an incoming state transaction opens",
    "durable writes the first application receive commits",
    "application writes performed by a replay branch",
    "journal rows a replay branch still deletes",
    "primary-key columns of each durable marker table on the client",
    "native replay branches for an already-merged commit",
    "provider flushes performed by those replay branches",
    "columns the deployed commit ledger compares before it replays a receipt",
    "columns the deployed message ledger compares before it replays a row",
    "production sites anywhere that ingest an incoming MLS proposal",
)

# F4 — every hop row of §2, the code the row claims describes, and the identifier the row says decides the outcome.
HOPS = (
    ("1", ((REPO, r"messages\.get\(row\.id\)\?\.let \{ openRow\(it\)\.toDomain\(\) \}"),), ("messages.get",)),
    ("2", ((PROC, r"canonicalId = row\.id"), (PROC, r"eventKind = row\.kind")), ("processNativeApplication",)),
    ("3", ((RECOV, r"if \(!maintenance\.registerGroup\(groupId\)\) \{"),), ("GroupState",)),
    ("4", ((RECOV, r"val recovery = crashRecovery"),), ("crashRecovery",)),
    ("5", ((RECOV, r"nativeAdapter\.prepare\(localDeviceId, nativeGroupId, nativeSerializedMessage\)"),),
     ("nativeAdapter.prepare",)),
    ("6", ((RECOV, r"val epochMatches = expectedEpoch == null \|\| preparedCandidate\.epoch == expectedEpoch"),
           (RECOV, r"preparedCandidate\.authenticatedData\.contentEquals\(expectedAad\)")), ("ConstraintViolation",)),
    ("7", ((RECOV, r"digest = preparedCandidate\.contentDigest\.copyOf\(\)"),), ("contentDigest",)),
    ("8", ((RECOV, r"when \(recovery\.prepareReceive\(receiveRequest"), (JOURNAL, r"MlsJournalMutation\.AlreadyExists ->")),
     ("AlreadyExists",)),
    ("9", ((RECOV, r"if \(!nativeAdapter\.commit\(preparedCandidate\.operationId\)\) \{"),),
     ("nativeAdapter.commit",)),
    ("10", ((RECOV, r"if \(recovery\.providerApplied\(key, preparedCandidate\.postStateDigest\)"),
            (JOURNAL, r"const val PROVIDER_APPLIED: String = \"provider_applied\"")), ("provider_applied",)),
    ("11", ((ATOMIC, r"when \(val lookup = store\.lookupDedupe\(request\)\) \{"),), ("lookupDedupe",)),
    ("12", ((ATOMIC, r"store\.writeCanonicalMessage\(request\.canonicalMessage\)"),
            (ATOMIC, r"deleteJournalOrAbort\(journalStore, journalKey\)")), ("deleteJournalOrAbort",)),
    ("13", ((RECOV, r"MlsIncomingReceiveResult\.Released\(release\(preparedCandidate\.plaintext\)\)"),),
     ("plaintext.fill",)),
    ("14", ((PROC, r"is MlsIncomingReceiveResult\.Replayed -> keepSealed\(base, existing\)"),), ("keepSealed",)),
    ("15", ((PROC, r"var observation: MlsLeafProcessingEvent\? = null"), (PROC, r"if \(event == null\) return"),),
     ("observation",)),
)

# F5 — the line cites the page leans hardest on, each with what must be found inside the cited range.
PINS = {
    (REPO, 1304, 1312): r"messages\.get\(row\.id\)",
    (PROC, 165, 172): r"canonicalId = row\.id",
    (PROC, 161, 162): r"var observation: MlsLeafProcessingEvent\? = null",
    (PROC, 225, 225): r"is MlsIncomingReceiveResult\.Replayed -> keepSealed",
    (PROC, 287, 288): r"if \(event == null\) return",
    (RECOV, 340, 347): r"if \(!maintenance\.registerGroup\(groupId\)\)",
    (RECOV, 349, 355): r"val recovery = crashRecovery",
    (RECOV, 360, 372): r"nativeAdapter\.prepare\(",
    (RECOV, 377, 402): r"preparedCandidate\.plaintext\.fill\(0\)",
    (RECOV, 405, 423): r"digest = preparedCandidate\.contentDigest\.copyOf\(\)",
    (RECOV, 428, 440): r"MlsJournalMutation\.Applied -> journalPrepared = true",
    (RECOV, 441, 449): r"nativeAdapter\.commit\(preparedCandidate\.operationId\)",
    (RECOV, 450, 463): r"recovery\.providerApplied\(key",
    (RECOV, 464, 488): r"when \(val committed = recovery\.commitProviderAppliedReceive",
    (ATOMIC, 260, 261): r"MlsIncomingDedupeLookup\.Missing",
    (ATOMIC, 301, 301): r"when \(val lookup = store\.lookupDedupe\(request\)\) \{",
    (ATOMIC, 457, 457): r"when \(val lookup = store\.lookupDedupe\(request\)\) \{",
    (ATOMIC, 459, 462): r"deleteJournalOrAbort\(journalStore, journalKey\)",
    (ATOMIC, 495, 506): r"The native provider has already persisted the complete mutation",
    (ATOMIC, 498, 503): r"writeOrAbort\(MlsAtomicCommitPart\.DedupeMarker\)",
    (ATOMIC, 558, 576): r"writeOrAbort\(MlsAtomicCommitPart\.GroupState\)",
    (STORE, 65, 65): r"incomingEvents\.insert\(entity\) < 0L",
    (STORE, 92, 92): r"dedupeMarkers\.insert\(entity\) < 0L",
    (STORE, 106, 139): r"marker\.contentDigest\.contentEquals\(requestDigest\)",
    (JOURNAL, 262, 262): r"MlsJournalMutation\.AlreadyExists -> MlsJournaledReceiveResult\.JournalAlreadyExists",
    (JSTORE, 24, 39): r"existing != null && existing\.samePayload\(entry\)",
    (COORD, 734, 734): r"Native state is already durable; retry only the exact DS",
    (COORD, 890, 890): r"MlsWelcomeAcknowledgementMutation\.AlreadyExists -> \{",
    (COORD, 602, 602): r"when \(val epoch = native\.currentGroupEpoch",
    (COORD, 1955, 1955): r"group commit page cursor stalled",
    (ACK, 73, 76): r"private val metadata: MetadataDao",
    (ACK, 78, 85): r"override suspend fun enqueue\(entry: MlsWelcomeAcknowledgement\)",
    (LEAF, 198, 198): r"internal class RoomMlsLeafProcessingStore",
    (LEAF, 218, 218): r"MlsLeafProcessingMutation\.Redundant",
    (LEAF, 344, 354): r"maxOf\(current\.lastProcessedEpoch \?: 0L, event\.epoch\)",
    (SENDER, 1216, 1216): r"RemoteErrorCodes\.MLS_MESSAGE_CONFLICT",
    (LIFECYCLE, 987, 987): r"if group\.epoch\(\)\.as_u64\(\) == accepted_epoch",
    (LIFECYCLE, 1269, 1269): r"fn already_applied_group_commit",
    (LIFECYCLE, 101, 101): r"^encoded$|encoded",
    (LIFECYCLE, 1000, 1000): r"if group\.epoch\(\)\.as_u64\(\)\.checked_add\(1\) != Some\(accepted_epoch\)",
    (LIFECYCLE, 1407, 1407): r"matches!\(processed\.sender\(\), Sender::Member",
    (LIFECYCLE, 1434, 1434): r"staged_commit\.epoch\(\)\.as_u64\(\) != accepted_epoch",
    (LIFECYCLE, 1276, 1276): r"if group\.members\(\)\.count\(\) >",
    (LIFECYCLE, 1471, 1471): r"if group_tag != accepted_tag",
    (LIFECYCLE, 325, 325): r"\.flush\(\)",
    (RECEIVE, 528, 531): r"return Err\(MlsNativeReceiveError::UnsupportedContent\)",
    (STORAGE, 434, 439): r"self\.append::<CURRENT_VERSION>\(PROPOSAL_QUEUE_REFS_LABEL",
    (STORAGE, 550, 550): r"\.collect::<Result<Vec<_>, _>>\(\)",
    (STORAGE, 244, 244): r"MissingRequiredValue",
    (STORAGE, 912, 926): r"fn clear_proposal_queue",
    (ADAPTER, 31, 31): r"suspend fun propose\(request: MlsProposeRequest\)",
    (SERADAPTER, 29, 31): r"delegate\.propose\(request\)",
    (PROBE, 42, 43): r"ProposalQueueRefs",
    (DI, 411, 411): r"dedupeMarkers = get\(\)",
}

# F4/F5 — sentences the page quotes from comments, which survive only in raw file text.
QUOTES = (
    (COORD, "Native state is already durable; retry only the exact DS acknowledgement",
     "§3's acknowledgement-ledger quote", True),
    (COORD, "A page is selected at the epoch held when the request began",
     "§3's same-epoch page guard", True),
    (COORD, "The catch-up cursor is independent from the durable MLS epoch",
     "§3's cursor step", True),
    (ATOMIC, "The native provider has already persisted the complete mutation", "§2's 3-vs-4 write split", True),
    (ATOMIC, "Looks up the canonical incoming identity before opening the write transaction",
     "§2's claim that the lookup precedes the write", True),
    (ATOMIC, "replay returns [MlsAtomicCommitResult.Replayed] without a state transaction",
     "§1's replay column", True),
    (RECOV, "this instance's mutex serializes its own workers", "§2's in-flight window", True),
    (PROC, "A replay is deliberately absent: its first release already counted", "§2 hop 15", True),
    (LEAF, "the local ledger keeps the first join", "§3's fold quote", True),
    (ADAPTER, "Stages one membership/self-update proposal; it does not commit or advance the epoch",
     "§4's quote of the port", True),
    (STORAGE, "write proposal to key (group_id, proposal_ref)", "§4's payload-key claim", True),
    (SQL_CONFLICT, "A concurrent insert can win the canonical client-ID constraint between the initial",
     "§6's quote of the second comparison round", True),
    (SQL_CANON, "no two rows may represent one exact send attempt", "§6's ledger-key claim", True),
    (LIFECYCLE, "Treat the exact already-installed epoch as an idempotent", "§3's replay-branch intent", True),
)

# F1 — clauses the page has to carry, so the numbers cannot be quoted without their meaning.
CLAUSES = {
    "the roadmap's demand and its acceptance are both quoted": (
        "Deduplicate commits, proposals, and application messages before a second state mutation",
        "duplicate delivery does not double-merge a commit or skip an epoch"),
    "the three classes are separated, not averaged": (
        "| class | where a duplicate is stopped | what the stop is keyed on |",
        "| proposal | nothing, because no path ingests one"),
    "the two windows are named as two mechanisms": ("Hop 8 and hop 11 are two different mechanisms",),
    "the provider flush is placed ahead of the gate": ("`nativeAdapter.commit` runs ahead of the gate",),
    "the replay branch's zero is stated with its one exception": (
        "its only durable effect is\n deleting the journal row", "writes **0** application rows"),
    "the leaf ledger's monotonic half is stated": ("maxOf(current.lastProcessedEpoch", "Redundant"),
    "the absent class is refused as a deduplication": ("satisfied by absence",),
    "the queue's shape is described as a future problem, not a present guard": (
        "The append has no membership test", "MissingRequiredValue"),
    "the deployed read names every replay key": (
        "mls_messages_conversation_client_key", "mls_group_commit_events_hash_unique",
        "mls_group_commit_events_group_matches_conversation", "messages_sender_client_key",
        "mls_group_commit_acknowledgements_pkey"),
    "the P04-008 boundary is drawn": ("P04-008 §6", "sits\n  in no index"),
    "what is deliberately not claimed is a block": ("**What is deliberately not claimed.**",),
}

BORROWED = (
    "MlsAtomicCommit.kt", "RoomMlsAtomicCommitStore.kt", "RoomMlsCommitJournalStore.kt", "MlsCommitJournal.kt",
    "MlsReceiveRecoveryStartup.kt", "MlsDeviceLifecycleCoordinator.kt", "MlsWelcomeAcknowledgementStore.kt",
    "MlsLeafProcessingStore.kt", "MlsIncomingMessageProcessor.kt", "OfflineFirstMessageRepository.kt",
    "MlsOutgoingMessageSender.kt", "MlsConversationAdapter.kt", "SerializedMlsConversationAdapter.kt",
    "lifecycle.rs", "receive.rs", "storage.rs", "MlsRemoteRejection",
    "20270118124900_mls_canonical_messages.sql", "20270118125200_mls_message_conflict.sql",
    "docs/qa/e2ee-owner-handoff.md", "AUDIT-398", "P04-007", "P04-008", "MlsReceiveProcessDeathTest",
)

DEPLOYED_MARKER = "`select`-only read of project"
STATUS_MARKER = "**Layer status.**"
LAYERS = ("gradle", "cargo", "unit-test", "device", "probe")
_UNRUN = re.compile(r"\bno\b|\bnot\b|\bnone\b|\bnever\b|unobserved|unrun|\bnot run\b", re.I)
_RAN = re.compile(r"\b(?:run|ran|executed|passed|verified)\b", re.I)
_DATED = re.compile(r"\d{4}-\d{2}-\d{2}")
_COUNT = re.compile(r"\d+ (?:passed|tests|tasks|failed|classes)|TOTAL \d+ tests")
NEGATOR = re.compile(r"\b(?:not|never|no|none|cannot|does not|isn't|absent|only|refuse|refused|absence)\b", re.I)
CARGO_LINE = re.compile(r"test result: ok\. (\d+) passed|(\d+) passed, 2026")
UNIT_LINE = re.compile(r"Ran (\d+) tests")
# A `Name.kt:12-15` cite, or a bare `:12-15` that inherits the last file named before it.
CITE = re.compile(r"`(?P<f>[A-Za-z0-9_\-]+\.(?:rs|kt)):(?P<a>\d+)(?:-(?P<b>\d+))?`"
                  r"|`:(?P<a2>\d+)(?:-(?P<b2>\d+))?`")

OVERREACH = (
    (re.compile(r"\bproposal[s]?\b[^.]{0,70}\b(?:dedup\w*|de-dup\w*|idempot\w*)\b", re.I),
     "hands the proposal class a de-duplication it does not have; §4 counts its ingestion sites at 0 and says the "
     "class is closed by absence, not by a guard"),
    (re.compile(r"\bmarker\b[^.]{0,60}\b(?:prevents|blocks|stops|guards|protects)\b[^.]{0,45}"
                r"(?:provider|native|flush)", re.I),
     "gives the durable marker a protection over the provider flush that §2 hop 9 explicitly denies it"),
    (re.compile(r"\b(?:digest|ciphertext)\b[^.]{0,40}\b(?:is |as )?(?:a |the )?(?:de?dup\w*|replay|idempot)\w*",
                re.I),
     "makes content the replay key; §5 lists the keys and every one of them is a client-generated id"),
    (re.compile(r"\b(?:all|every|each) (?:three )?(?:classes?|object classes)\b[^.]{0,50}"
                r"\b(?:dedup\w*|covered|handled|gated)\b", re.I),
     "claims the three classes are treated alike; §1's point is that they are answered differently, and one "
     "not at all"),
    (re.compile(r"\bEM027\b[^.]{0,55}\b(?:arm|table|MlsRemoteRejection)\b", re.I),
     "puts the message-ledger conflict in the typed table that §5 counts at 12 pairs without it"),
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


def _pk_columns(text: str) -> int:
    m = re.search(r"primaryKeys = \[([^\]]*)\]", text)
    return len(re.findall(r'"[a-z_]+"', m.group(1))) if m else 0


def measured(root: Path) -> dict[str, int]:
    atomic = prod_code(root, ATOMIC)
    lifecycle = prod_code(root, LIFECYCLE)
    receive = prod_code(root, RECEIVE)
    first = re.search(r"private suspend fun commitProviderBackedInsideAdmission\([\s\S]*?\n    \}\n", atomic)
    arms = re.findall(r"is MlsIncomingDedupeLookup\.Existing ->([\s\S]*?)\n                    "
                      r"(?:is MlsIncomingDedupeLookup\.Refused|\}\n)", atomic)
    body = re.search(r"fn already_applied_group_commit\([\s\S]*?\n\}\n", lifecycle)
    hard = prod_code(root, SQL_HARD)
    commit_blk = re.search(r"if existing\.id is not null then([\s\S]*?)end if;", hard)
    msg = prod_code(root, SQL_CONFLICT)
    msg_blk = re.search(r"if found then([\s\S]*?)end if;", msg)
    proposal_sites = (len(re.findall(r"[Pp]roposal", receive))
                       + len(re.findall(r"[Pp]roposal", prod_code(root, PROC)))
                       + len(re.findall(r"[Pp]roposal", prod_code(root, RECOV)))
                       + len(re.findall(r"store_pending_proposal\(|\.queue_proposal\(",
                                        "\n".join(prod_code(root, rel) for rel in NATIVE_FILES))))
    return {
        MEASURED_KEYS[0]: len(re.findall(r"store\.lookupDedupe\(request\)", atomic)),
        MEASURED_KEYS[1]: len(re.findall(r"writeOrAbort\(|deleteJournalOrAbort\(", first.group(0))) if first else 0,
        MEASURED_KEYS[2]: sum(len(re.findall(r"writeDedupeMarker|writeCanonicalMessage|writeGroupState", a))
                              for a in arms),
        MEASURED_KEYS[3]: sum(len(re.findall(r"deleteJournalOrAbort\(", a)) for a in arms),
        MEASURED_KEYS[4]: min(_pk_columns(read(root / MARKER_ENT)), _pk_columns(read(root / EVENT_ENT))),
        MEASURED_KEYS[5]: len(re.findall(r"return already_applied_group_commit\(", lifecycle)),
        MEASURED_KEYS[6]: len(re.findall(r"\.flush\(\)", body.group(0))) if body else 0,
        MEASURED_KEYS[7]: len(re.findall(r"existing\.\w+ <> ", commit_blk.group(0))) if commit_blk else 0,
        MEASURED_KEYS[8]: len(re.findall(r"saved\.\w+ is distinct from", msg_blk.group(0))) if msg_blk else 0,
        MEASURED_KEYS[9]: proposal_sites,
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
    linted as a claim and an identifier inside a table cell is not read as a sentence."""
    text = re.sub(r"`[^`\n]*(?:\n[^`\n]*)*?`", " ", text)
    lines = (l for l in text.split("\n") if not l.lstrip().startswith("|") and not l.startswith("MEASURED:"))
    return "\n".join(lines)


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
        stop = found[n + 1][0] if n + 1 < len(found) else min(len(tail), pos + 760)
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
    """Resolve every `file.ext:line[-line]` cite — bare `:line` inherits the last file named before it — then
    re-check each pinned range."""
    out: list[str] = []
    seen: set[tuple[str, int, int]] = set()
    lines_raw = raw.split("\n")
    named: list[str | None] = []
    for line in lines_raw:
        hits = [FILES.get(h) for h in re.findall(r"([A-Za-z0-9_\-]+\.(?:rs|kt))", line)]
        named.append(next((h for h in reversed(hits) if h), None))

    def owner(n: int) -> str | None:
        while n >= 0 and named[n] is None:
            n -= 1
        return named[n] if n >= 0 else None

    for line_no, line in enumerate(lines_raw, 1):
        for m in CITE.finditer(line):
            if m.group("f"):
                current = FILES.get(m.group("f"))
                if current is None:
                    out.append(f"F5: the page cites `{m.group('f')}:{m.group('a')}` and this gate cannot resolve "
                               "that file; add it to FILES or fix the name")
                    continue
                a, b = int(m.group("a")), int(m.group("b") or m.group("a"))
            else:
                current = owner(line_no - 1)
                if current is None:
                    out.append(f"F5: line {line_no} carries a bare cite `{m.group(0)}` with no file named on it or "
                               "before it, so this gate cannot check it")
                    continue
                a, b = int(m.group("a2")), int(m.group("b2") or m.group("a2"))
            seen.add((current, a, b))
            lines = read(root / current).split("\n")
            if a > b:
                out.append(f"F5: the cite `{Path(current).name}:{a}-{b}` runs backwards")
                continue
            if b > len(lines) or a < 1:
                out.append(f"F5: the cite `{Path(current).name}:{a}-{b}` is out of bounds — {Path(current).name} "
                           f"has {len(lines)} lines; the prose has to move with the file")
                continue
            if not any(l.strip() for l in lines[a - 1:b]):
                out.append(f"F5: the cite `{Path(current).name}:{a}-{b}` lands on blank lines only")
    for (rel, a, b), needle in PINS.items():
        cite = f"`{Path(rel).name}:{a}`" if a == b else f"`{Path(rel).name}:{a}-{b}`"
        needles = (needle,) if isinstance(needle, str) else needle
        first = needles[0]
        if (rel, a, b) not in seen:
            out.append(f"F5: the page no longer carries {cite}, which is where this gate anchors "
                       f"`{first[:34]}`; re-cite it or move the pin, do not delete the evidence")
            continue
        lines = read(root / rel).split("\n")
        window = " ".join(lines[a - 1:min(b, len(lines))])
        for one in needles:
            if not re.search(one, window):
                out.append(f"F5: `{cite}` no longer holds what the page says it holds (pattern {one[:44]!r}); "
                           "either the code moved and the prose is stale, or the code changed shape and the pin "
                           "must follow it deliberately")
    return out


def deployed_findings(root: Path, flat: str) -> list[str]:
    """§6's five replay keys must exist as constraints in the migrations that install them, and the deployed-only
    claims must stay free of anything this environment cannot read."""
    out: list[str] = []
    sql = {rel: " ".join(read(root / rel).split()) for rel in SQL_FILES}
    keys = (
        (SQL_LIFE, "mls_group_commit_events_group_matches_conversation unique (conversation_id, group_id, epoch)"),
        (SQL_LIFE, "mls_group_commit_events_hash_unique unique (conversation_id, group_id, commit_hash)"),
        (SQL_CANON, "mls_messages_conversation_group_epoch_client_key\n        unique (conversation_id, group_id, epoch, client_id)"),
        (SQL_CANON, "mls_messages_conversation_client_key\n        unique (conversation_id, client_id)"),
    )
    for rel, needle in keys:
        if " ".join(needle.split()) not in sql[rel]:
            out.append(f"F7: `{Path(rel).name}` no longer installs `{needle[:56]}…`, and the page's §6 lists it as "
                       "a replay key read from the deployment")
    if "constraint messages_sender_client_key unique (sender_id, client_id)" not in " ".join(
            read(root / "supabase/migrations/20261008200000_messaging.sql").split()):
        out.append("F7: the projection's `messages_sender_client_key` unique constraint is no longer in "
                   "`20261008200000_messaging.sql`; §5 and §6 both cite it")
    if "on conflict on constraint messages_sender_client_key do nothing" not in sql[SQL_SEND]:
        out.append("F7: `send_mls_message` no longer inserts its projection `on conflict on constraint "
                   "messages_sender_client_key do nothing`; §6's retry exemption has to be rewritten")
    if "raise exception 'mls_commit_conflict' using errcode = 'EM019'" not in sql[SQL_HARD]:
        out.append("F7: the commit ledger's `EM019` conflict refusal is gone from the runtime-hardening "
                   "migration, which is the refusal §1 and §3 name")
    if "'mls_message_conflict' using errcode = 'EM027'" not in sql[SQL_CONFLICT]:
        out.append("F7: the message ledger's `EM027` conflict refusal is gone from "
                   "`20270118125200_mls_message_conflict.sql`; §5's mapping sentence is about that code")
    return out


def check(root: Path) -> tuple[list[str], list[str]]:
    findings: list[str] = []
    notes: list[str] = []
    raw = read(root / DOC)
    if not raw:
        return [f"{DOC} is missing; {BOX} has no measured record of what a duplicate delivery meets"], notes
    flat = " ".join(raw.split())
    nostar = flat.replace("*", "")

    # F1 — clauses, the box line, the roadmap quote, the borrowed authority.
    for label, needles in CLAUSES.items():
        missing = [n for n in needles if n not in flat and " ".join(n.split()) not in flat]
        if missing:
            findings.append(f"F1: the page does not carry the clause \"{label}\" (missing: {', '.join(m[:60] for m in missing)})")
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
        findings.append("F1: the page needs seven sections (classes, the application chain, the commit half, the "
                        "proposal class, absences, the live read, verdicts)")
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
    guards = {"pre-mutation lookups": got[MEASURED_KEYS[0]], "replay app writes": got[MEASURED_KEYS[2]],
              "replay journal deletes": got[MEASURED_KEYS[3]], "native replay branches": got[MEASURED_KEYS[5]],
              "native replay flushes": got[MEASURED_KEYS[6]], "commit comparisons": got[MEASURED_KEYS[7]],
              "message comparisons": got[MEASURED_KEYS[8]]}
    want = {"pre-mutation lookups": 2, "replay app writes": 0, "replay journal deletes": 1,
            "native replay branches": 2, "native replay flushes": 0, "commit comparisons": 6,
            "message comparisons": 5}
    acceptance_ok = all(guards[k] == v for k, v in want.items())
    ticked = tick_state(root)
    if ticked is None:
        findings.append(f"F3: no {BOX} checkbox found in the roadmap; the box cannot be neither open nor closed")
    elif ticked and not acceptance_ok:
        drift = {k: (guards[k], v) for k, v in want.items() if guards[k] != v}
        findings.append(f"F3: the roadmap ticks {BOX} while the guards that earned it are not all present; drifted "
                        f"(found, expected): {drift}")
    elif not ticked and acceptance_ok:
        findings.append("F3: the tree satisfies the acceptance text (the marker gate ahead of both receive commits, "
                        "the replay branch's zero application writes, the native epoch/tag replay with nothing "
                        "flushed, and both deployed comparison sets) while the box is still open and "
                        f"{DOC} still describes them as measured — close it, or say what this gate misread")
    if got[MEASURED_KEYS[9]] != 0:
        findings.append(f"F3: the proposal class has {got[MEASURED_KEYS[9]]} production ingestion site(s); §4's "
                        "whole argument is that the class is unreachable, so §1's table and §5's bullets have to "
                        "be rewritten around a real proposal path")

    # F4 — the hop table: each row pinned to code and to the identifier it claims decides the outcome.
    rows = {m.group(1): m.group(0) for m in re.finditer(r"^\| (\d\w?) \|.*$", raw, re.M)}
    if len(rows) != 15:
        findings.append(f"F4: §2's hop table has {len(rows)} numbered rows, and this gate pins fifteen; a row "
                        "added or dropped means the chain the page measured is not the chain in the tree")
    for no, needles, tokens in HOPS:
        row = rows.get(no)
        if row is None:
            findings.append(f"F4: §2's table has no row {no}, so nothing anchors that hop")
            continue
        for rel, pattern in needles:
            if not re.search(pattern, prod_code(root, rel)):
                findings.append(f"F4: hop {no} describes {Path(rel).name}, but {pattern[:58]!r} is no longer in "
                                "its production source — the row has to be rewritten or the step restored")
        joined = " ".join(prod_code(root, rel) for rel, _ in needles)
        for token in tokens:
            if token not in row:
                findings.append(f"F4: hop {no}'s outcome column does not name `{token}`, which is what the row "
                                "promises decides it")
            elif " " not in token and token not in joined:
                findings.append(f"F4: hop {no} names `{token}` but the cited production source no longer contains "
                                "that identifier, so the row describes an outcome the tree cannot give")
    for rel, sentence, where, in_comment in QUOTES:
        holder = " ".join(read(root / rel).split()) if in_comment else flat_prod(root, rel)
        if " ".join(sentence.split()) not in holder:
            findings.append(f"F4: {Path(rel).name} no longer carries {sentence[:52]!r}, which is what {where} "
                            "rests on — the prose or the file has to move")

    # F5 — the cited line ranges, the replay keys' own witnesses, and the absences with theirs.
    findings.extend(cite_findings(root, raw))
    if prod_line_hits(root, RECEIVE, r"[Pp]roposal"):
        findings.append("F5: `receive.rs` now mentions proposals at lines "
                        f"{prod_line_hits(root, RECEIVE, r'[Pp]roposal')}; §4's zero and §1's table row for the "
                        "proposal class have to be re-read, because a proposal that is ingested can be delivered "
                        "twice")
    for rel in (ATOMIC, STORE, JOURNAL):
        hits = prod_line_hits(root, rel, r"AlreadyExists")
        if not hits:
            findings.append(f"F5: {Path(rel).name} no longer names `AlreadyExists` in production; the page says "
                            "the primary key is a live refusal path with a name, and that name is gone")
    if not re.search(r"fn already_applied_group_commit", prod_code(root, LIFECYCLE)):
        findings.append("F5: `already_applied_group_commit` is gone from `lifecycle.rs`'s production source; §3's "
                        "commit-replay paragraph describes a branch that no longer exists")
    if not re.search(r"self\.append::<CURRENT_VERSION>\(PROPOSAL_QUEUE_REFS_LABEL", prod_code(root, STORAGE)):
        findings.append("F5: `queue_proposal` no longer appends to the refs list, so §4's \"a ref queued twice "
                        "reads twice\" has to be re-read against whatever replaced it")
    if len(re.findall(r"fun lookupDedupe", prod_code(root, ATOMIC))) != 1:
        findings.append("F5: `MlsAtomicCommit.kt` no longer declares exactly one `lookupDedupe` (the interface "
                        "default the page counts); §2's four-outcome paragraph and §5's default bullet rest on it")
    if len(re.findall(r"override suspend fun lookupDedupe", prod_code(root, STORE))) != 1:
        findings.append("F5: `RoomMlsAtomicCommitStore` no longer overrides `lookupDedupe` exactly once, so the "
                        "page's claim that the deployed store beats the default has to be re-read")
    # Structural regression guard only; fake/Room runtime tests are still needed for semantics.
    store_code = prod_code(root, STORE)
    lookup = store_code.split("override suspend fun lookupDedupe", 1)[-1].split(
        "private fun MlsIncomingEventEntity.matchesCanonical", 1)[0]
    decision = re.search(
        r"if\s*\(!event\.matchesCanonical\(request\.canonicalMessage\)\)\s*\{\s*"
        r"return MlsIncomingDedupeLookup\.Refused\(MlsAtomicCommitWriteRefusal\.ConstraintViolation\)\s*\}",
        lookup,
    )
    if not decision or lookup.find("MlsIncomingDedupeLookup.Existing(") < decision.end():
        findings.append("F5: canonical event mismatch must refuse before a replay")
    comparisons = (
        r"canonicalId == expected\.canonicalId\s*&&\s*conversationId == expected\.conversationId\s*&&\s*"
        r"eventKind == expected\.eventKind\s*&&\s*epoch == expected\.epoch\s*&&\s*"
        r"groupId\.contentEquals\(expectedGroup\)\s*&&\s*ciphertext\.contentEquals\(expectedCiphertext\)\s*&&\s*"
        r"authenticatedData\.contentEquals\(expectedAad\)"
    )
    helper = store_code.split("private fun MlsIncomingEventEntity.matchesCanonical", 1)[-1].split(
        "private fun currentOwner", 1)[0]
    if not re.search(comparisons, helper):
        findings.append("F5: replay must compare all canonical event fields")
    if len(re.findall(r"MlsAtomicCommitResult\.Replayed\(lookup\.canonicalMessage\)",
                       prod_code(root, ATOMIC))) != 2:
        findings.append("F5: the two receive entry points no longer each return `Replayed(lookup.canonicalMessage)` "
                        "on an existing marker; §1's replay column counts them")

    # An affected-row acknowledgment is necessary but does not authenticate journal ownership.
    journal_dao = prod_code(root, JOURNAL_DAO)
    journal_store = prod_code(root, JSTORE)
    delete_dao = journal_dao.split("public suspend fun delete(", 1)[-1]
    delete_store = journal_store.split("override suspend fun delete(", 1)[-1].split(
        "private fun currentOwner", 1)[0]
    if not re.search(r"canonicalId: String,\s*\): Int", delete_dao):
        findings.append("F5: journal DAO delete must return an affected-row count")
    if not re.search(r"val deleted = dao\.delete\(", delete_store) or not re.search(
        r"when \(deleted\)\s*\{\s*1 -> MlsJournalMutation\.Applied\s*"
        r"0 -> MlsJournalMutation\.Missing\s*else -> MlsJournalMutation\.Conflict", delete_store
    ):
        findings.append("F5: journal delete must apply only for exactly one affected row")
    atomic_delete = prod_code(root, ATOMIC).split("private suspend fun deleteJournalOrAbort", 1)[-1].split(
        "private class AtomicCommitAbort", 1)[0]
    if not re.search(r"when \(journalStore\.delete\(key\)\)\s*\{\s*"
                     r"MlsJournalMutation\.Applied -> Unit\s*else -> throw AtomicCommitAbort", atomic_delete):
        findings.append("F5: missing or failed journal delete must abort the app transaction")

    # Local quarantine is an availability-biased structural guard, not durable ownership.
    receive_code = prod_code(root, RECOV)
    journal_admission = receive_code.split("suspend fun <T> withReadyJournalReceive", 1)[-1].split(
        "private fun MlsRecoveryRun.toStartupState", 1)[0]
    startup_run = receive_code.split("suspend fun runAtStartup", 1)[-1].split(
        "suspend fun markProviderUnavailable", 1)[0]
    native_receive = receive_code.split("override suspend fun <T> processNativeApplication", 1)[-1].split(
        "private suspend fun discardPreparedCandidate", 1)[0]
    if not re.search(r"finally\s*\{\s*if \(attempt\.unresolved\)\s*\{\s*"
                     r"unresolvedReceiveAttempt = true\s*_state\.value = MlsStartupRecoveryState\.Failed", journal_admission):
        findings.append("F5: unresolved receive must quarantine under admission lock")
    if not re.search(r"if \(unresolvedReceiveAttempt\).*?return@withLock MlsStartupRecoveryState\.Failed", startup_run, re.S):
        findings.append("F5: startup must not clear unresolved receive quarantine")
    candidate_token = receive_code.split("internal class MlsReceiveJournalAttempt", 1)[-1].split(
        "internal interface MlsReceiveAdmission", 1)[0]
    if not re.search(r"fun beforeCandidateValidation\(\)\s*\{\s*unresolved = true\s*\}", candidate_token) or not re.search(
        r"candidate = preparedCandidate\s*attempt\.beforeCandidateValidation\(\)", native_receive
    ):
        findings.append("F5: returned native candidate must arm local quarantine before validation")
    discard_gate = r"if \(nativeAdapter\.discard\(preparedCandidate\.operationId\)\) attempt\.afterCandidateDiscard\(\)"
    cleanup_gate = r"if \(!journalPrepared && discardPreparedCandidate\(candidate\)\)\s*\{\s*attempt\.afterCandidateDiscard\(\)"
    if len(re.findall(discard_gate, native_receive)) != 2 or len(re.findall(cleanup_gate, native_receive)) != 2 or not re.search(
        r"fun afterCandidateDiscard\(\)\s*\{\s*if \(!journalAttemptStarted\) unresolved = false", candidate_token
    ) or not re.search(r"fun beforeJournalPrepare\(\)\s*\{\s*journalAttemptStarted = true\s*unresolved = true", candidate_token) or native_receive.count("attempt.afterCandidateDiscard()") != 4:
        findings.append("F5: only acknowledged pre-journal discard may disarm candidate quarantine")
    if not re.search(r"attempt\.beforeJournalPrepare\(\)\s*when \(recovery\.prepareReceive", native_receive):
        findings.append("F5: quarantine must arm before journal prepare")
    if not re.search(r"MlsAtomicCommitResult\.Applied -> \{\s*attempt\.afterJournalCommit\(\)", native_receive) or not re.search(
        r"is MlsAtomicCommitResult\.Replayed -> \{\s*attempt\.afterJournalCommit\(\)", native_receive
    ) or native_receive.count("attempt.afterJournalCommit()") != 2:
        findings.append("F5: only acknowledged applied or replay outcomes disarm quarantine")

    # F6 — overreach, negation-aware; split on sentences and across paragraphs.
    for sentence in re.split(r"(?<=[.!?])\s+|\n\n+", prose(raw)):
        for pattern, why in OVERREACH:
            if pattern.search(sentence) and not NEGATOR.search(sentence):
                findings.append(f"F6: overreach — {why}. Found: \"{sentence.strip()[:110]}\"")

    # F7 — the deployed read, the layer verdicts, the two pegs, the baseline row.
    if DEPLOYED_MARKER not in flat:
        findings.append(f"F7: no `{DEPLOYED_MARKER}` marker; the page leans on deployed constraints, so it has to "
                        "say when and from where they were read")
    else:
        seg = flat.split(DEPLOYED_MARKER, 1)[1]
        if STATUS_MARKER in seg:
            seg = seg.split(STATUS_MARKER, 1)[0]
        seg = seg[:2600]
        if not _DATED.search(seg):
            findings.append("F7: the read carries no date; a deployed constraint set changes and the page would "
                            "keep asserting it")
        if "wflcfgmqwymgqnuuxwqc" not in seg:
            findings.append("F7: the read does not name the project it was taken against")
        for needle in ("pg_get_constraintdef", "pg_proc.prosrc", "mls_active_devices"):
            if needle not in seg:
                findings.append(f"F7: the read must report `{needle}`; that is what makes it a read of the "
                                "deployment rather than of the migrations")
        if "proposal count inside them is **0**" not in seg:
            findings.append("F7: the read has to state that no proposal relation exists in the deployment; that is "
                            "the second half of §4's evidence")
        if "11" not in seg or "20" not in seg:
            findings.append("F7: the read must carry both counts it is built from — the relations matched and the "
                            "unique indexes found")
        findings.extend(f"F7: {m}" for m in deployed_findings(root, flat))
    findings.extend(f"F7: {m}" for m in status_findings(flat))
    census = sum(len(re.findall(r"#\[test\]", read(root / f"{NATIVE_DIR}/{p.name}")))
                 for p in sorted((root / NATIVE_DIR).glob("*.rs")))
    cargo = re.search(r"(\d+) passed, 2026|test result: ok\. (\d+) passed", raw)
    if cargo and "census" in flat:
        n = int(next(g for g in cargo.groups() if g))
        # A dated `validate.sh` quote may lag the live crate census; only an explicit
        # claim that the census *is* n has to match. (Same rule as P04-014's F7.)
        census_claim = re.search(rf"census (?:is|of) \*\*{n}\*\*", flat) or re.search(
            rf"source census of \*\*{n}\*\*", flat
        )
        if n != census and census_claim:
            findings.append(f"F7: the page pegs the `cargo` figure to the crate's `#[test]` census, but "
                            f"`{n} passed` and a census of {census} disagree; one of them moved")
    unit_page = UNIT_LINE.search(raw)
    row = re.search(r"discover -s tools[^\n]*", read(root / BASELINE))
    # The baseline's discover row is a chain of recorded runs, newest first. A page quotes the run it was written
    # against, so any number the row records is honest and a number it does not record is invented.
    recorded = set(re.findall(r"\b\d{2,4}\b", re.sub(r"\d{4}-\d{2}-\d{2}", "", row.group(0)))) if row else set()
    if unit_page and recorded and unit_page.group(1) not in recorded:
        findings.append(f"F7: `unit-test` quotes `Ran {unit_page.group(1)} tests`, which the baseline's tools "
                        "discover row does not record as a run at all; the page promises the counting run, so it "
                        "has to quote one it actually reported")
    base = read(root / BASELINE)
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
    notes.append(f"hop rows {len(rows)}; line cites checked {len(PINS)}; quoted comments {len(QUOTES)}; "
                 f"replay keys in migrations 5; proposal ingestion sites {m[MEASURED_KEYS[9]]}")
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
        print(f"FAIL: MLS duplicate-delivery idempotency — {len(fnd)} finding(s)")
        return 1
    print("PASS: MLS duplicate-delivery idempotency — " + DOC + " keeps " + BOX +
          "'s tick tied to the two pre-mutation lookups, the replay branch's zero application writes, the two "
          "native replay branches with nothing flushed behind them, the six- and five-column deployed comparison "
          "sets, and the proposal class's measured unreachability")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
