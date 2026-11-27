#!/usr/bin/env python3
"""Static verifier for P04-014: commit sequence versus the claimed prior MLS epoch.

Recomputes the ten MEASURED figures from the checked-in SQL, Kotlin, Rust, and schema sources; keeps
P04-014 open until its dependent recovery work and required evidence are complete; and requires the
roadmap, source-pinned evidence page, baseline, and owner handoff to move together.

F1 page envelope, verbatim roadmap text, section shape, UTF-8 width, and backtick parity
F2 strict MEASURED parser and ten independent source-derived figures
F3 bidirectional tick/guard coupling, companion boxes, and both roadmap census rows
F4 ten ordered hops, line-resolved citations, and source-range PINS
F5 SQL/Kotlin/Rust/ADR/PGlite structure and four verbatim source quotes
F6 six negation-aware overreach rules
F7 select-only catalog record, five layer verdicts, test pegs, and registrations

Usage:
    python3 tools/verify-mls-group-commit-sequence-and-prior-epoch-ordering.py [--report]
"""
from __future__ import annotations

import argparse
import re
import sys
from dataclasses import dataclass
from pathlib import Path

DOC = "docs/security/mls-group-commit-sequence-and-prior-epoch-ordering.md"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"
BASELINE = "docs/qa/static-verification-baseline.md"
HANDOFF = "docs/qa/e2ee-owner-handoff.md"
HANDOVER = "docs/qa/e2ee-series-agent-handover.md"
GATE = "tools/verify-mls-group-commit-sequence-and-prior-epoch-ordering.py"
TEST_FILE = "tools/test_verify_mls_group_commit_sequence_and_prior_epoch_ordering.py"
BOX = "P04-014"
PROJECT_REF = "wflcfgmqwymgqnuuxwqc"
AUDIT = "AUDIT-407"

DEMAND_VERBATIM = (
    "Implement a single authoritative per-group commit **sequence** under a per-group lock, "
    "recording the committer's claimed prior epoch separately."
)
ACCEPTANCE_VERBATIM = (
    "**Acceptance:** ordering is linear and clients never observe an epoch without its commit, "
    "while the DS does not claim the ordered commit is cryptographically valid and does not "
    "hard-advance an epoch it cannot inspect (ADR 0077)."
)

MIG_DIR = "supabase/migrations"
NATIVE_DIR = "native/mls-core/src"
KOTLIN_MAIN = "core/data/src/commonMain/kotlin"
KOTLIN_TEST = "core/data/src/commonTest/kotlin"

SQL_LIFE = f"{MIG_DIR}/20261114143610_mls_group_lifecycle.sql"
SQL_ACK = f"{MIG_DIR}/20261114143626_mls_group_welcome_acknowledgements.sql"
SQL_HARD = f"{MIG_DIR}/20261114144144_mls_group_lifecycle_runtime_hardening.sql"
SQL_HANDOFF = f"{MIG_DIR}/20261114173908_mls_account_deletion_handoff.sql"
SQL_ATTEMPT = f"{MIG_DIR}/20270118124800_mls_message_attempt_binding.sql"
SQL_CANON = f"{MIG_DIR}/20270118124900_mls_canonical_messages.sql"
SQL_CONFLICT = f"{MIG_DIR}/20270118125200_mls_message_conflict.sql"
SQL_REDACT = f"{MIG_DIR}/20270118130800_mls_group_commit_welcome_redaction.sql"
SQL_PROJECTION = f"{MIG_DIR}/20270118130900_mls_projection_ledger_requirement.sql"
SQL_SEQUENCE = f"{MIG_DIR}/20270118131700_mls_group_commit_sequence.sql"

KDATA = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data"
KT_COORD = f"{KDATA}/e2ee/MlsDeviceLifecycleCoordinator.kt"
KT_OUT = f"{KDATA}/e2ee/MlsOutgoingMessageSender.kt"
KT_REJECT = f"{KDATA}/e2ee/MlsRemoteRejection.kt"
KT_DIR = f"{KDATA}/device/MlsDeviceDirectorySource.kt"
KT_IN = f"{KDATA}/message/MlsIncomingMessageProcessor.kt"
KT_CATCH_TEST = f"{KOTLIN_TEST}/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinatorCatchUpTest.kt"
KT_REJECT_TEST = f"{KOTLIN_TEST}/com/metoly/metochat/core/data/e2ee/MlsRemoteRejectionTest.kt"

RS_LIFE = f"{NATIVE_DIR}/lifecycle.rs"
RS_RECEIVE = f"{NATIVE_DIR}/receive.rs"
RS_POLICY = f"{NATIVE_DIR}/operational_policy.rs"
ADR_0064 = "docs/adr/0064-e2ee-protocol-and-library-selection.md"
ADR_0068 = "docs/adr/0068-mls-group-lifecycle-and-admin-authority.md"
ADR_0077 = "docs/adr/0077-mls-as-ds-split-and-commit-ordering.md"
PGLITE = "tools/mls-group-lifecycle-tests/mls-group-lifecycle.test.mjs"

RELATED_DOCS = (
    ADR_0064,
    ADR_0068,
    ADR_0077,
    "docs/security/mls-commit-binding-and-replay-context.md",
    "docs/security/mls-duplicate-delivery-before-second-mutation.md",
    "docs/security/mls-rotation-on-removal-revocation-and-compromise.md",
    "docs/security/mls-group-commit-log-and-welcome-tables.md",
    "docs/qa/p04-012-admin-sql-authority.md",
    "docs/security/mls-staged-commit-credential-and-roster-verification.md",
)
OPEN_SIBLINGS = ("P04-015", "P04-065", "P04-066")

MEASURED_KEYS = (
    "winning SQL functions locking mls_conversation_groups for update",
    "winning SQL inserts into mls_group_commit_events",
    "winning SQL updates or deletes on mls_group_commit_events",
    "order by epoch asc clauses in get_mls_group_commit_events",
    "client synchronizeAcceptedEvents catch-up entry points",
    "commit-sequence identifier hits in MLS table columns, SQL parameters, Kotlin/Rust source",
    "prior-epoch identifier hits in MLS table columns, SQL parameters, Kotlin/Rust source",
    "DS MLS framing or signature checks in accept_mls_group_commit",
    "winning SQL functions hard-gating on max(mls_group_commit_events.epoch)",
    "commit supersede or invalid-commit skip paths across SQL and client",
)

CLOSING_ZERO_KEYS = (
    "commit-sequence identifier hits in MLS table columns, SQL parameters, Kotlin/Rust source",
    "prior-epoch identifier hits in MLS table columns, SQL parameters, Kotlin/Rust source",
    "DS MLS framing or signature checks in accept_mls_group_commit",
    "commit supersede or invalid-commit skip paths across SQL and client",
)

SHORT_FILE_MAP = {
    "lifecycle.rs": RS_LIFE,
    "receive.rs": RS_RECEIVE,
    "operational_policy.rs": RS_POLICY,
    "MlsDeviceLifecycleCoordinator.kt": KT_COORD,
    "MlsOutgoingMessageSender.kt": KT_OUT,
    "MlsRemoteRejection.kt": KT_REJECT,
    "MlsDeviceDirectorySource.kt": KT_DIR,
    "MlsIncomingMessageProcessor.kt": KT_IN,
    "20261114143610_mls_group_lifecycle.sql": SQL_LIFE,
    "20261114143626_mls_group_welcome_acknowledgements.sql": SQL_ACK,
    "20261114144144_mls_group_lifecycle_runtime_hardening.sql": SQL_HARD,
    "20261114173908_mls_account_deletion_handoff.sql": SQL_HANDOFF,
    "20270118124800_mls_message_attempt_binding.sql": SQL_ATTEMPT,
    "20270118124900_mls_canonical_messages.sql": SQL_CANON,
    "20270118125200_mls_message_conflict.sql": SQL_CONFLICT,
    "20270118130800_mls_group_commit_welcome_redaction.sql": SQL_REDACT,
    "20270118130900_mls_projection_ledger_requirement.sql": SQL_PROJECTION,
    "20270118131700_mls_group_commit_sequence.sql": SQL_SEQUENCE,
    "mls-group-lifecycle.test.mjs": PGLITE,
}

# Every pin is also a citation carried by the page. The regex is matched only inside this exact
# source window; page-only renumbering therefore does not re-anchor a pin.
PINS: tuple[tuple[str, int, int, str], ...] = (
    (ROADMAP, 1448, 1448, r"\[ \] \*\*P04-014 \[IMPL\]\*\*"),
    (ROADMAP, 1450, 1450, r"\[ \] \*\*P04-015 \[IMPL\]\*\*"),
    (ROADMAP, 1537, 1537, r"\[x\] \*\*P04-063 \[IMPL\]\*\*"),
    (ROADMAP, 1539, 1539, r"\[x\] \*\*P04-064 \[IMPL\]\*\*"),
    (ROADMAP, 1541, 1541, r"\[ \] \*\*P04-065 \[IMPL\]\*\*"),
    (ROADMAP, 1543, 1543, r"\[ \] \*\*P04-066 \[OWNER\]\*\*"),
    (ADR_0077, 20, 20, r"DS-assigned sequence number is not the MLS epoch"),
    (ADR_0077, 72, 75, r"claimed\*\* `prior_epoch` as separate values"),
    (ADR_0064, 125, 130, r"PURE_CIPHERTEXT_WIRE_FORMAT_POLICY"),
    (SQL_LIFE, 34, 42, r"mls_group_commit_events_epoch_nonnegative"),
    (SQL_LIFE, 83, 86, r"for update;"),
    (SQL_HARD, 73, 79, r"for update;"),
    (SQL_HARD, 83, 90, r"encode\(sha256\(decoded_commit\), 'hex'\)"),
    (SQL_HARD, 92, 110, r"mls_commit_conflict"),
    (SQL_HARD, 112, 112, r"A commit is ordered by the DS epoch cursor"),
    (SQL_HARD, 115, 120, r"max\(e\.epoch\) \+ 1"),
    (SQL_HARD, 155, 161, r"insert into public\.mls_group_commit_events"),
    (SQL_ACK, 73, 77, r"from public\.mls_group_commit_events e"),
    (SQL_HANDOFF, 45, 48, r"for update"),
    (SQL_HANDOFF, 62, 63, r"delete from public\.mls_conversation_groups"),
    (SQL_CONFLICT, 89, 99, r"for update;"),
    (SQL_CONFLICT, 319, 320, r"Membership commits are the server's epoch cursor"),
    (SQL_CONFLICT, 322, 329, r"max\(e\.epoch\)"),
    (SQL_REDACT, 94, 116, r"order by o\.epoch asc"),
    (SQL_PROJECTION, 54, 59, r"m\.client_id = new\.client_id"),
    (SQL_PROJECTION, 54, 75, r"EE031"),
    (SQL_ATTEMPT, 78, 411, r"function public\.send_mls_message"),
    (SQL_SEQUENCE, 1, 6, r"per-group sequence.*claimed MLS epoch"),
    (SQL_SEQUENCE, 39, 53, r"commit_seq_positive.*supersedes_same_group_fk"),
    (SQL_SEQUENCE, 64, 85, r"p_claimed_prior_epoch.*p_supersedes_seq.*commit_seq"),
    (SQL_SEQUENCE, 152, 158, r"for update;"),
    (SQL_SEQUENCE, 196, 218, r"p_supersedes_seq.*max\(e\.commit_seq\).*next_commit_seq"),
    (SQL_SEQUENCE, 251, 267, r"insert into public\.mls_group_commit_events.*commit_seq.*return next"),
    (SQL_SEQUENCE, 280, 367, r"p_after_sequence.*order by e\.commit_seq asc.*order by o\.commit_seq asc"),
    (SQL_SEQUENCE, 681, 702, r"p_mls_epoch.*authenticated-envelope claim"),
    (KT_COORD, 422, 422, r"receipt\.groupId != groupIdText"),
    (KT_COORD, 858, 868, r"MlsNativeGroupCommitOutcome\.Rejected"),
    (KT_COORD, 1818, 1841, r"afterSequence.*MlsAcceptedGroupCommitResult\.Rejected"),
    (KT_DIR, 88, 142, r"MlsGroupCommitReceiptDto.*commitSeq.*claimedPriorEpoch"),
    (KT_DIR, 558, 564, r'put\("p_epoch", epoch\).*put\("p_claimed_prior_epoch", claimedPriorEpoch\)'),
    (KT_DIR, 600, 613, r"p_after_sequence.*event\.commitSeq <= afterSequence"),
    (KT_DIR, 639, 642, r"row\.groupId\.isBlank\(\).*row\.commitSeq < 1"),
    (KT_IN, 99, 103, r"lifecycle\.synchronizeAcceptedEvents"),
    (KT_OUT, 1100, 1100, r"remote\.commitMlsMessage"),
    (KT_OUT, 1138, 1138, r"remote\.sendMlsMessage"),
    (KT_REJECT, 166, 166, r"AcceptCommitConflict"),
    (KT_REJECT, 173, 173, r"CommitEpochConflict"),
    (KT_REJECT, 203, 203, r"AcceptEpochConflict"),
    (RS_LIFE, 356, 356, r"pending_commit\(\)"),
    (RS_LIFE, 839, 839, r"accepted_epoch != pending\.epoch"),
    (RS_LIFE, 952, 968, r"MlsMessageIn::tls_deserialize_exact"),
    (RS_LIFE, 1170, 1171, r"staged_storage\s*\.\s*flush"),
    (RS_RECEIVE, 521, 523, r"group\s*\.\s*process_message"),
    (RS_POLICY, 97, 98, r"The DS needs to order and recipients need to bind"),
    (PGLITE, 76, 78, r"Buffer\.alloc\(32, 7\)"),
    (PGLITE, 133, 145, r"welcome-envelope.*commit_seq.*claimed_prior_epoch"),
    (PGLITE, 147, 159, r"rejected candidate.*supersede pointer"),
    (PGLITE, 161, 190, r"future claim.*commit_seq"),
    (HANDOFF, 16214, 16214, r"TOTAL 584 tests 0 failed 0 errors 0 skipped"),
)

QUOTES: tuple[tuple[str, int, int, str], ...] = (
    (
        ADR_0077,
        72,
        75,
        "The DS stores its `seq` and the committer's **claimed** `prior_epoch` as separate values. "
        "`seq` is authoritative for ordering; `prior_epoch` is a claim, not DS truth.",
    ),
    (SQL_HARD, 112, 112, "A commit is ordered by the DS epoch cursor."),
    (
        SQL_CONFLICT,
        319,
        320,
        "Membership commits are the server's epoch cursor. Epoch zero is the initial group state; "
        "after a commit is accepted, an application message must name the latest committed epoch.",
    ),
    (
        RS_POLICY,
        97,
        98,
        "The DS needs to order and recipients need to bind the public commit to the Welcome; "
        "application messages remain encrypted regardless of this handshake policy.",
    ),
)

EXPECTED_HOPS = (
    (1, "group-row lock", "20261114143610_mls_group_lifecycle.sql"),
    (2, "opaque hash check", "20270118131700_mls_group_commit_sequence.sql"),
    (3, "same-epoch supersede link", "20270118131700_mls_group_commit_sequence.sql"),
    (4, "DS sequence allocation", "20270118131700_mls_group_commit_sequence.sql"),
    (5, "append & sequence receipt", "20270118131700_mls_group_commit_sequence.sql"),
    (6, "message epoch non-gate", "20270118131700_mls_group_commit_sequence.sql"),
    (7, "sequence-ordered replay", "20270118131700_mls_group_commit_sequence.sql"),
    (8, "committer receipt merge", "MlsDeviceLifecycleCoordinator.kt"),
    (9, "recipient sequence catch-up", "MlsDeviceLifecycleCoordinator.kt"),
    (10, "native epoch bind", "lifecycle.rs"),
)

HOP_NEEDLES = {
    1: ("for update", "mls_conversation_groups"),
    2: ("sha256", "decoded_commit"),
    3: ("supersedes_seq", "claimed_prior_epoch"),
    4: ("max(e.commit_seq)", "next_commit_seq"),
    5: ("commit_seq", "claimed_prior_epoch", "accepted_at"),
    6: ("p_mls_epoch", "Delivery Service's epoch truth"),
    7: ("commit_seq asc", "p_after_sequence"),
    8: ("receipt.claimedPriorEpoch", "receipt.commitSeq", "native.commitGroup"),
    9: ("afterSequence", "Rejected"),
    10: ("OpenMLS", "confirmation_tag"),
}

_NEGATOR = re.compile(
    r"\b(?:no|not|never|neither|nor|none|nothing|without|zero|0|cannot|can't|doesn't|does\s+not|"
    r"do\s+not|fails?|refuses?|rejects?|absent|missing|unverified|uninspected|open|left\s+open|"
    r"diverges?|divergent|unmet|not\s+yet)\b",
    re.I,
)
OVERREACH_RULES: tuple[tuple[str, re.Pattern[str]], ...] = (
    (
        "box-closed",
        re.compile(r"\bP04-014\s+(?:is\s+)?(?:closed|complete|completed|satisfied|implemented)\b", re.I),
    ),
    (
        "DS-validates-commit",
        re.compile(
            r"\b(?:the\s+)?(?:DS|server|delivery\s+service|database|postgres|SQL)\s+"
            r"(?:already\s+)?(?:validates?|verifies?)\s+(?:the\s+)?(?:MLS\s+)?"
            r"(?:commit|commit\s+framing|commit\s+signature|MLS\s+signature)\b",
            re.I,
        ),
    ),
    (
        "clients-skip-rejected-commit",
        re.compile(
            r"\b(?:clients?|recipients?|members?)\s+(?:can|will|do)\s+"
            r"(?:skip|supersede|discard)\s+(?:an?\s+)?(?:invalid|rejected|unmergeable)\s+commit\b",
            re.I,
        ),
    ),
    (
        "schema-has-separate-cursors",
        re.compile(
            r"\b(?:schema|table|RPC|server|database)\b[^.;]{0,80}"
            r"\b(?:has|contains|stores|exposes|returns)\b[^.;]{0,80}"
            r"\b(?:commit_seq|claimed_prior_epoch|prior_epoch)\b",
            re.I,
        ),
    ),
    (
        "deadlock-claimed-impossible",
        re.compile(
            r"\b(?:deadlock|group\s+stuck|members?\s+stuck)\b[^.;]{0,80}"
            r"\b(?:impossible|prevented|resolved|eliminated|cannot\s+happen)\b",
            re.I,
        ),
    ),
    (
        "mixed-policy-claimed-aligned",
        re.compile(
            r"\bMIXED_PLAINTEXT_WIRE_FORMAT_POLICY\b[^.;]{0,100}"
            r"\b(?:matches|agrees\s+with|implements|resolves)\b[^.;]{0,80}"
            r"\bPURE_CIPHERTEXT_WIRE_FORMAT_POLICY\b",
            re.I,
        ),
    ),
)


@dataclass(frozen=True)
class SqlFunction:
    name: str
    filename: str
    header: str
    body: str


def read(root: Path, rel: str) -> str:
    path = root / rel
    return path.read_text(encoding="utf-8") if path.is_file() else ""


def _blank_comments(match: re.Match[str]) -> str:
    return "".join("\n" if ch == "\n" else " " for ch in match.group(0))


def mask_c_comments(src: str) -> str:
    return re.sub(r"/\*.*?\*/|//[^\n]*", _blank_comments, src, flags=re.S)


def mask_c_like(src: str) -> str:
    """Mask C/Rust/Kotlin comments and ordinary quoted strings, preserving newlines."""
    pat = re.compile(r"/\*.*?\*/|//[^\n]*|\"(?:\\.|[^\"\\])*\"", re.S)

    def repl(match: re.Match[str]) -> str:
        tok = match.group(0)
        if tok.startswith('"'):
            inner = tok[1:-1]
            return '"' + "".join("\n" if ch == "\n" else " " for ch in inner) + '"'
        return _blank_comments(match)

    return pat.sub(repl, src)


def mask_sql_comments(src: str) -> str:
    return re.sub(r"/\*.*?\*/|--[^\n]*", _blank_comments, src, flags=re.S)


def mask_sql_strings(src: str) -> str:
    return re.sub(r"'(?:''|[^'])*'", _blank_comments, src, flags=re.S)


def split_rust_prod(src: str) -> tuple[str, str]:
    marker = re.search(r"(?m)^\s*#\[cfg\(test\)\]\s*mod\s+\w+", src)
    return (src[:marker.start()], src[marker.start():]) if marker else (src, "")


def extract_brace_body(src: str, header_regex: str) -> str | None:
    match = re.search(header_regex, src)
    if not match:
        return None
    brace = src.find("{", match.end() - 1)
    if brace < 0:
        return None
    depth = 0
    for idx in range(brace, len(src)):
        if src[idx] == "{":
            depth += 1
        elif src[idx] == "}":
            depth -= 1
            if depth == 0:
                return src[brace:idx + 1]
    return None


def parse_sql_functions(mig_dir: Path) -> dict[str, SqlFunction]:
    """Replay CREATE/DROP function events in migration order; last definition wins by name."""
    create_re = re.compile(
        r"\bcreate\s+(?:or\s+replace\s+)?function\s+public\.([a-z0-9_]+)\s*\(", re.I
    )
    drop_re = re.compile(
        r"\bdrop\s+function\s+(?:if\s+exists\s+)?public\.([a-z0-9_]+)\b", re.I
    )
    winners: dict[str, SqlFunction] = {}
    if not mig_dir.is_dir():
        return winners
    for path in sorted(mig_dir.glob("*.sql")):
        src = mask_sql_comments(path.read_text(encoding="utf-8"))
        events: list[tuple[int, str, object]] = []
        for match in drop_re.finditer(src):
            events.append((match.start(), "drop", match.group(1).lower()))
        for match in create_re.finditer(src):
            as_match = re.search(r"\bas\s+(\$[A-Za-z0-9_]*\$)", src[match.end():], re.I)
            if not as_match:
                continue
            tag = as_match.group(1)
            open_start = match.end() + as_match.start()
            body_start = match.end() + as_match.end()
            close = src.find(tag, body_start)
            if close < 0:
                continue
            name = match.group(1).lower()
            fn = SqlFunction(
                name=name,
                filename=path.name,
                header=src[match.start():open_start],
                body=src[body_start:close],
            )
            events.append((match.start(), "create", fn))
        for _, kind, payload in sorted(events, key=lambda row: row[0]):
            if kind == "drop":
                winners.pop(str(payload), None)
            else:
                fn = payload
                assert isinstance(fn, SqlFunction)
                winners[fn.name] = fn
    return winners


def _find_matching_paren(src: str, open_idx: int) -> int | None:
    depth = 0
    single = False
    double = False
    idx = open_idx
    while idx < len(src):
        ch = src[idx]
        if single:
            if ch == "'":
                if idx + 1 < len(src) and src[idx + 1] == "'":
                    idx += 2
                    continue
                single = False
        elif double:
            if ch == '"':
                if idx + 1 < len(src) and src[idx + 1] == '"':
                    idx += 2
                    continue
                double = False
        elif ch == "'":
            single = True
        elif ch == '"':
            double = True
        elif ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
            if depth == 0:
                return idx
        idx += 1
    return None


def split_top_level_commas(src: str) -> list[str]:
    pieces: list[str] = []
    start = 0
    depth = 0
    single = False
    double = False
    idx = 0
    while idx < len(src):
        ch = src[idx]
        if single:
            if ch == "'":
                if idx + 1 < len(src) and src[idx + 1] == "'":
                    idx += 2
                    continue
                single = False
        elif double:
            if ch == '"':
                if idx + 1 < len(src) and src[idx + 1] == '"':
                    idx += 2
                    continue
                double = False
        elif ch == "'":
            single = True
        elif ch == '"':
            double = True
        elif ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
        elif ch == "," and depth == 0:
            pieces.append(src[start:idx].strip())
            start = idx + 1
        idx += 1
    pieces.append(src[start:].strip())
    return [piece for piece in pieces if piece]


def table_state(root: Path, table: str) -> tuple[list[str], int]:
    """Return effective columns and named/inline constraints from the migration chain."""
    mig_dir = root / MIG_DIR
    files = sorted(mig_dir.glob("*.sql")) if mig_dir.is_dir() else []
    columns: list[str] = []
    constraints: set[str] = set()
    target = re.escape(table)
    create_re = re.compile(
        rf"\bcreate\s+table\s+(?:if\s+not\s+exists\s+)?public\.{target}\s*\(", re.I
    )
    alter_re = re.compile(
        rf"\balter\s+table\s+(?:only\s+)?public\.{target}\s+([^;]+);", re.I | re.S
    )
    for path in files:
        src = mask_sql_comments(path.read_text(encoding="utf-8"))
        match = create_re.search(src)
        if match and not columns:
            open_idx = src.find("(", match.start())
            close_idx = _find_matching_paren(src, open_idx)
            if close_idx is not None:
                for ordinal, segment in enumerate(split_top_level_commas(src[open_idx + 1:close_idx])):
                    field = re.match(r"\s*([a-z_][a-z0-9_]*)\b", segment, re.I)
                    if not field:
                        continue
                    name = field.group(1).lower()
                    if name not in {"constraint", "primary", "foreign", "unique", "check", "exclude"}:
                        columns.append(name)
                    named = re.match(r"\s*constraint\s+([a-z_][a-z0-9_]*)\b", segment, re.I)
                    if named:
                        constraints.add(named.group(1).lower())
                    elif re.search(r"\breferences\b", segment, re.I):
                        # Catalog truth: an inline FOREIGN KEY's default name is
                        # `<table>_<column>_fkey`, so a later `drop constraint` by that name
                        # (the account-deletion handoff drops the sender FK) must remove THIS
                        # entry. The old synthetic name could never be dropped.
                        constraints.add(f"{target}_{name}_fkey")
                    elif re.search(r"\b(?:primary\s+key|unique|check)\b", segment, re.I):
                        constraints.add(f"inline_{name}_{ordinal}")
        if not columns:
            continue
        for alter in alter_re.finditer(src):
            actions = split_top_level_commas(alter.group(1))
            for action in actions:
                add_column = re.match(
                    r"\s*add\s+column\s+(?:if\s+not\s+exists\s+)?([a-z_][a-z0-9_]*)\b",
                    action,
                    re.I,
                )
                if add_column:
                    name = add_column.group(1).lower()
                    if name not in columns:
                        columns.append(name)
                    continue
                drop_column = re.match(
                    r"\s*drop\s+column\s+(?:if\s+exists\s+)?([a-z_][a-z0-9_]*)\b",
                    action,
                    re.I,
                )
                if drop_column:
                    name = drop_column.group(1).lower()
                    if name in columns:
                        columns.remove(name)
                    continue
                add_constraint = re.match(
                    r"\s*add\s+constraint\s+([a-z_][a-z0-9_]*)\b", action, re.I
                )
                if add_constraint:
                    constraints.add(add_constraint.group(1).lower())
                    continue
                drop_constraint = re.match(
                    r"\s*drop\s+constraint\s+(?:if\s+exists\s+)?([a-z_][a-z0-9_]*)\b",
                    action,
                    re.I,
                )
                if drop_constraint:
                    constraints.discard(drop_constraint.group(1).lower())
    return columns, len(constraints)


def _seq_hits(root: Path, functions: dict[str, SqlFunction]) -> int:
    seq_re = re.compile(r"\b(?:commit_seq|sequence_no|commit_sequence|sequence|seq)\b", re.I)
    total = 0
    # Effective columns from each MLS table, including later ALTER ADD/DROP operations.
    for path in sorted((root / MIG_DIR).glob("*.sql")):
        src = mask_sql_comments(path.read_text(encoding="utf-8"))
        for table_match in re.finditer(
            r"\bcreate\s+table\s+(?:if\s+not\s+exists\s+)?public\.(mls_[a-z0-9_]+)\s*\(",
            src,
            re.I,
        ):
            table = table_match.group(1).lower()
            cols, _ = table_state(root, table)
            total += sum(1 for col in cols if seq_re.fullmatch(col))
    for fn in functions.values():
        if "mls_" in fn.name or "mls_" in fn.body.lower():
            total += len(seq_re.findall(fn.header))
    for rel in _source_files(root, (KOTLIN_MAIN, NATIVE_DIR), (".kt", ".rs")):
        if rel.endswith(".kt") and not (Path(rel).stem.startswith("Mls") or "/e2ee/" in rel):
            continue
        src = mask_c_comments(read(root, rel))
        if rel.endswith(".rs"):
            src, _ = split_rust_prod(src)
        total += len(seq_re.findall(src))
    return total


def _prior_epoch_hits(root: Path, functions: dict[str, SqlFunction]) -> int:
    prior_re = re.compile(
        r"\b(?:claimed_prior_epoch|prior_epoch|claimed_epoch|base_epoch|"
        r"claimedPriorEpoch|priorEpoch|claimedEpoch|baseEpoch)\b",
        re.I,
    )
    total = 0
    for path in sorted((root / MIG_DIR).glob("*.sql")):
        src = mask_sql_comments(path.read_text(encoding="utf-8"))
        for table_match in re.finditer(
            r"\bcreate\s+table\s+(?:if\s+not\s+exists\s+)?public\.(mls_[a-z0-9_]+)\s*\(",
            src,
            re.I,
        ):
            cols, _ = table_state(root, table_match.group(1).lower())
            total += sum(1 for col in cols if prior_re.fullmatch(col))
    for fn in functions.values():
        if "mls_" in fn.name or "mls_" in fn.body.lower():
            total += len(prior_re.findall(fn.header))
    for rel in _source_files(root, (KOTLIN_MAIN, NATIVE_DIR), (".kt", ".rs")):
        if rel.endswith(".kt") and not (Path(rel).stem.startswith("Mls") or "/e2ee/" in rel):
            continue
        src = mask_c_comments(read(root, rel))
        if rel.endswith(".rs"):
            src, _ = split_rust_prod(src)
        total += len(prior_re.findall(src))
    return total


def _source_files(root: Path, dirs: tuple[str, ...], suffixes: tuple[str, ...]) -> list[str]:
    files: list[str] = []
    for rel_dir in dirs:
        base = root / rel_dir
        if not base.is_dir():
            continue
        files.extend(
            str(path.relative_to(root))
            for path in base.rglob("*")
            if path.is_file() and path.suffix in suffixes
        )
    return sorted(files)


def _catchup_entry_count(root: Path) -> tuple[int, str, str]:
    coord = mask_c_like(read(root, KT_COORD))
    incoming = mask_c_like(read(root, KT_IN))
    prep_body = extract_brace_body(
        coord, r"\boverride\s+suspend\s+fun\s+ensureConversation\b[^\{]*\{"
    ) or ""
    incoming_class = extract_brace_body(
        incoming, r"\binternal\s+class\s+DefaultMlsIncomingMessageProcessor\b[^\{]*\{"
    ) or ""
    receive_body = extract_brace_body(
        incoming_class, r"\boverride\s+suspend\s+fun\s+process\s*\([^\{]*\{"
    ) or ""
    count = len(re.findall(r"\bsynchronizeAcceptedEventsLocked\s*\(", prep_body))
    count += len(re.findall(r"\blifecycle\.synchronizeAcceptedEvents\s*\(", receive_body))
    return count, prep_body, receive_body


def compute_measurements(root: Path) -> tuple[dict[str, int], dict[str, int], list[str]]:
    findings: list[str] = []
    mig_dir = root / MIG_DIR
    if not mig_dir.is_dir():
        return {}, {}, [f"F2: missing migration directory {MIG_DIR}"]
    functions = parse_sql_functions(mig_dir)
    accept = functions.get("accept_mls_group_commit")
    if accept is None:
        return {}, {}, ["F2: winning function public.accept_mls_group_commit is missing"]

    # Count winning function bodies, not comments, grants, dropped definitions, or old migrations.
    group_lock_re = re.compile(
        r"from\s+public\.mls_conversation_groups\b[^;]*?\bfor\s+update\b", re.I | re.S
    )
    group_locks = sum(1 for fn in functions.values() if group_lock_re.search(fn.body))
    inserts = sum(
        len(re.findall(r"\binsert\s+into\s+public\.mls_group_commit_events\b", fn.body, re.I))
        for fn in functions.values()
    )
    updates_deletes = sum(
        len(re.findall(r"\b(?:update\s+public\.mls_group_commit_events|delete\s+from\s+public\.mls_group_commit_events)\b", fn.body, re.I))
        for fn in functions.values()
    )
    replay = functions.get("get_mls_group_commit_events")
    if replay is None:
        findings.append("F2: winning function public.get_mls_group_commit_events is missing")
        epoch_order = -1
    else:
        epoch_order = len(
            re.findall(r"\border\s+by\s+(?:[a-z_][a-z0-9_]*\.)?epoch\s+asc\b", replay.body, re.I)
        )
    catchup_count, prep_body, incoming_body = _catchup_entry_count(root)

    all_migration_code = "\n".join(
        mask_sql_comments(path.read_text(encoding="utf-8")) for path in sorted(mig_dir.glob("*.sql"))
    )
    sequence_fields = _seq_hits(root, functions)
    prior_fields = _prior_epoch_hits(root, functions)
    validation_re = re.compile(
        r"\b(?:MlsMessageIn|PublicMessage|PrivateMessage|ContentType|confirmation_tag|"
        r"tls_deserialize(?:_exact)?|verify_signature|verify_ed25519|ed25519|signature_key|"
        r"parse_mls_(?:commit|message)|validate_mls_(?:commit|message))\b",
        re.I,
    )
    ds_validation = len(validation_re.findall(accept.body))

    hard_gates = 0
    for fn in functions.values():
        body = fn.body
        if (
            re.search(r"\bmax\s*\(\s*e\.epoch\s*\)", body, re.I)
            and re.search(r"\berrcode\s*=\s*'EM020'", body, re.I)
            and re.search(r"\b(?:p_epoch|p_mls_epoch)\s*<>", body, re.I)
        ):
            hard_gates += 1

    invalid_skip = 0
    sql_code = "\n".join(mask_sql_strings(fn.body) for fn in functions.values())
    invalid_skip += len(
        re.findall(
            r"\b(?:supersede|supersedes|superseded|superseding|skip_invalid_commit|"
            r"skip_rejected_commit|skip_unmergeable_commit)\b",
            sql_code,
            re.I,
        )
    )
    for rel in _source_files(root, (KOTLIN_MAIN, NATIVE_DIR), (".kt", ".rs")):
        src = read(root, rel)
        src = mask_c_like(src)
        if rel.endswith(".rs"):
            src, _ = split_rust_prod(src)
        invalid_skip += len(
            re.findall(
                r"\b(?:supersede|supersedes|superseded|superseding|skipInvalidCommit|"
                r"skipRejectedCommit|skipUnmergeableCommit)\b",
                src,
                re.I,
            )
        )
    sync_body = extract_brace_body(
        mask_c_like(read(root, KT_COORD)),
        r"\bprivate\s+suspend\s+fun\s+synchronizeAcceptedEventsLocked\b[\s\S]*?\)\s*:\s*Boolean\s*\{",
    ) or ""
    if re.search(r"\bjoinAcceptedEventInternal\s*\(", sync_body) and re.search(r"\bcontinue\b", sync_body):
        invalid_skip += 1

    sequence_order = 0
    if replay is not None:
        sequence_order = len(re.findall(r"\border\s+by\s+(?:[a-z_][a-z0-9_]*\.)?commit_seq\s+asc\b", replay.body, re.I))
    seq_receipt = 0
    for fn in functions.values():
        if fn.name in ("accept_mls_group_commit", "get_mls_group_commit_events", "acknowledge_mls_group_commit"):
            seq_receipt += len(re.findall(r"\bcommit_seq\b", fn.header + "\n" + fn.body, re.I))
    for rel in (KT_DIR, KT_COORD):
        seq_receipt += len(re.findall(r"\bcommitSeq\b|\bcommit_seq\b", mask_c_comments(read(root, rel)), re.I))

    measured = {
        MEASURED_KEYS[0]: group_locks,
        MEASURED_KEYS[1]: inserts,
        MEASURED_KEYS[2]: updates_deletes,
        MEASURED_KEYS[3]: epoch_order,
        MEASURED_KEYS[4]: catchup_count,
        MEASURED_KEYS[5]: sequence_fields,
        MEASURED_KEYS[6]: prior_fields,
        MEASURED_KEYS[7]: ds_validation,
        MEASURED_KEYS[8]: hard_gates,
        MEASURED_KEYS[9]: invalid_skip,
    }

    cargo_tests = 0
    for path in sorted((root / NATIVE_DIR).glob("*.rs")):
        cargo_tests += len(re.findall(r"(?m)^\s*#\[test\]", path.read_text(encoding="utf-8")))
    catch_tests = len(re.findall(r"(?m)^\s*@Test\b", read(root, KT_CATCH_TEST)))
    rejection_tests = len(re.findall(r"(?m)^\s*@Test\b", read(root, KT_REJECT_TEST)))
    test_path = root / TEST_FILE
    mutation_cases = len(
        re.findall(r"(?m)^\s+def\s+test_[a-z0-9_]+\s*\(", test_path.read_text(encoding="utf-8"))
    ) if test_path.is_file() else -1
    aux = {
        "winning_mls_functions": sum(1 for fn in functions.values() if "mls_" in fn.name),
        "commit_seq_order_clauses": sequence_order,
        "commit_seq_receipt_references": seq_receipt,
        "cargo_test_count": cargo_tests,
        "catchup_kotlin_test_count": catch_tests,
        "remote_rejection_kotlin_test_count": rejection_tests,
        "mutation_case_count": mutation_cases,
        "prepare_body_has_catchup": int("synchronizeAcceptedEventsLocked" in prep_body),
        "receive_body_has_catchup": int("lifecycle.synchronizeAcceptedEvents" in incoming_body),
        "migration_code_bytes": len(all_migration_code.encode("utf-8")),
    }
    return measured, aux, findings


def parse_measured(doc_text: str) -> tuple[dict[str, int] | None, list[str]]:
    lines = doc_text.splitlines()
    starts = [idx for idx, line in enumerate(lines) if line.startswith("MEASURED:")]
    if not starts:
        return None, ["F2: missing MEASURED: block"]
    if len(starts) != 1:
        return None, ["F2: document carries more than one MEASURED: block"]
    start = starts[0]
    block: list[str] = []
    errors: list[str] = []
    for idx in range(start, len(lines)):
        line = lines[idx]
        if idx > start and not line.strip():
            break
        if len(line.encode("utf-8")) > 104:
            errors.append(f"F1: MEASURED line {idx + 1} exceeds 104 UTF-8 columns")
        block.append(line)
    joined = " ".join(
        (line[len("MEASURED:"):] if index == 0 else line).strip()
        for index, line in enumerate(block)
    ).strip()
    if joined.endswith(";"):
        return None, errors + ["F2: MEASURED block must not end with a semicolon"]
    parsed: dict[str, int] = {}
    for raw in joined.split(";"):
        match = re.fullmatch(r"\s*([^=]+?)\s*=\s*(-?\d+)\s*", raw)
        if not match:
            return None, errors + [f"F2: malformed MEASURED chunk {raw.strip()!r}"]
        key = re.sub(r"\s+", " ", match.group(1).strip())
        if key in parsed:
            return None, errors + [f"F2: duplicate MEASURED key {key!r}"]
        parsed[key] = int(match.group(2))
    return parsed, errors


def check_f1(root: Path, text: str) -> list[str]:
    findings: list[str] = []
    lines = text.splitlines()
    if not lines or not lines[0].startswith("# "):
        findings.append("F1: document must begin with a level-1 title")
    if f"**Box:** {BOX}" not in text:
        findings.append(f"F1: missing '**Box:** {BOX}' banner")
    normalized = re.sub(r"\s+", " ", text)
    if DEMAND_VERBATIM not in normalized:
        findings.append("F1: roadmap demand is not reproduced verbatim")
    if ACCEPTANCE_VERBATIM not in normalized:
        findings.append("F1: roadmap acceptance is not reproduced verbatim")
    if GATE not in text:
        findings.append(f"F1: page must name its gate {GATE}")
    for rel in RELATED_DOCS:
        if rel not in text:
            findings.append(f"F1: missing related authority {rel}")
        elif not (root / rel).is_file():
            findings.append(f"F1: related authority does not exist: {rel}")
    for sibling in OPEN_SIBLINGS:
        if sibling not in text:
            findings.append(f"F1: missing companion open-box reference {sibling}")
    sections = [int(m.group(1)) for m in re.finditer(r"(?m)^## (\d+)\. ", text)]
    if sections != list(range(1, 8)):
        findings.append(f"F1: expected contiguous sections 1..7, found {sections}")
    for idx, line in enumerate(lines, 1):
        byte_len = len(line.encode("utf-8"))
        if line.startswith("```"):
            findings.append(f"F1: fenced code block prohibited at line {idx}")
        if line.lstrip().startswith("`"):
            findings.append(f"F1: line-leading backtick prohibited at line {idx}")
        if line.count("`") % 2:
            findings.append(f"F1: unbalanced backticks at line {idx}")
        if not line.startswith("|") and byte_len > 118:
            findings.append(f"F1: prose line {idx} is {byte_len} UTF-8 columns (> 118)")
        if re.search(r"\b(?:TODO|TBD|FIXME|XXX|HACK|placeholder)\b", line, re.I):
            findings.append(f"F1: unfinished marker at line {idx}")
    return findings


def _roadmap_counts(text: str) -> tuple[tuple[int, int, int], tuple[int, int, int]]:
    p04_states = re.findall(r"(?m)^- \[([ x~])\] \*\*P04-\d{3}[a-z]?\b", text)
    p04 = (
        len(p04_states),
        sum(state == "x" for state in p04_states),
        sum(state == " " for state in p04_states),
    )
    all_states = re.findall(r"(?m)^- \[([ x~])\] \*\*(?:P\d{2}-\d{3}[a-z]?|M\d{2})\b", text)
    na_unchecked = len(
        re.findall(r"(?m)^- \[ \] \*\*(?:P\d{2}-\d{3}[a-z]?|M\d{2})\b[^\n]*\*\* N/A:", text)
    )
    total = (
        len(all_states),
        sum(state == "x" for state in all_states),
        sum(state == " " for state in all_states) - na_unchecked,
    )
    return p04, total


def check_f3(root: Path, text: str, measured: dict[str, int], aux: dict[str, int]) -> list[str]:
    findings: list[str] = []
    roadmap_path = root / ROADMAP
    if not roadmap_path.is_file():
        return [f"F3: missing {ROADMAP}"]
    roadmap = roadmap_path.read_text(encoding="utf-8")
    lines = roadmap.splitlines()
    box_index = None
    box_state = None
    for idx, line in enumerate(lines):
        match = re.match(r"^- \[([ x~])\] \*\*P04-014 \[IMPL\]\*\* (.*)$", line)
        if match:
            box_index, box_state = idx, match.group(1)
            if match.group(2).strip() != f"{DEMAND_VERBATIM} {ACCEPTANCE_VERBATIM}":
                findings.append(f"F3: {BOX} roadmap demand or acceptance changed at line {idx + 1}")
            break
    if box_index is None:
        return findings + [f"F3: missing {BOX} roadmap entry"]

    expected_holds = {
        MEASURED_KEYS[0]: 4,
        MEASURED_KEYS[1]: 1,
        MEASURED_KEYS[2]: 0,
        MEASURED_KEYS[3]: 0,
        MEASURED_KEYS[4]: 2,
        MEASURED_KEYS[7]: 0,
        MEASURED_KEYS[8]: 0,
    }
    drifted_holds = [key for key, value in expected_holds.items() if measured.get(key) != value]
    if drifted_holds:
        findings.append(f"F3: P04-014 holding guards changed: {', '.join(drifted_holds)}")

    dependency_states: dict[str, str] = {}
    for dependency in ("P04-063", "P04-064", "P04-065", "P04-066"):
        match = re.search(rf"(?m)^- \[([ x~])\] \*\*{re.escape(dependency)}\b", roadmap)
        if match:
            dependency_states[dependency] = match.group(1)
    welcome_binding_closed = dependency_states.get("P04-063") == "x"
    remaining_dependencies_closed = len(dependency_states) == 4 and all(
        dependency_states.get(box) == "x" for box in ("P04-065", "P04-066")
    )
    dependencies_closed = welcome_binding_closed and remaining_dependencies_closed
    close_ready = (
        measured.get(MEASURED_KEYS[5], 0) > 0
        and measured.get(MEASURED_KEYS[6], 0) > 0
        and measured.get(MEASURED_KEYS[7], 0) == 0
        and measured.get(MEASURED_KEYS[8], 0) == 0
        and measured.get(MEASURED_KEYS[9], 0) > 0
        and aux.get("commit_seq_order_clauses", 0) == 3
        and aux.get("commit_seq_receipt_references", 0) > 0
        and aux.get("catchup_kotlin_test_count", 0) >= 4
        and dependencies_closed
        and not drifted_holds
    )
    page_open = "left OPEN on purpose" in text
    if box_state == "x" and not close_ready:
        missing = [
            key for key, condition in (
                (MEASURED_KEYS[5], measured.get(MEASURED_KEYS[5], 0) > 0),
                (MEASURED_KEYS[6], measured.get(MEASURED_KEYS[6], 0) > 0),
                (MEASURED_KEYS[8], measured.get(MEASURED_KEYS[8], 0) == 0),
                (MEASURED_KEYS[9], measured.get(MEASURED_KEYS[9], 0) > 0),
            ) if not condition
        ]
        if not welcome_binding_closed:
            missing.append("P04-063 winning-commit Welcome closure")
        if not remaining_dependencies_closed:
            outstanding = [
                box for box in ("P04-065", "P04-066")
                if dependency_states.get(box) != "x"
            ]
            missing.append(f"outstanding dependencies {', '.join(outstanding)}")
        findings.append(f"F3: {BOX} is ticked [x] while closing preconditions remain unmet: {', '.join(missing)}")
    elif box_state == "~":
        findings.append(f"F3: {BOX} cannot be marked [~] N/A")
    elif close_ready and (box_state != "x" or page_open):
        findings.append(f"F3: all {BOX} closing preconditions now measure present; update the open page and tick together")
    elif not close_ready and not page_open:
        findings.append(f"F3: {DOC} dropped 'left OPEN on purpose' while closing preconditions remain unmet")

    if box_index + 1 >= len(lines) or not lines[box_index + 1].startswith("  * **MEASURED "):
        findings.append(f"F3: missing MEASURED sub-bullet directly beneath {BOX}")
    else:
        note = lines[box_index + 1]
        if DOC not in note or GATE not in note:
            findings.append(f"F3: {BOX} MEASURED sub-bullet must name {DOC} and {GATE}")
        if box_state == " " and "left OPEN on purpose" not in note:
            findings.append(f"F3: [ ] {BOX} note must say 'left OPEN on purpose'")
        if "64 mutation" not in note:
            findings.append(f"F3: {BOX} MEASURED sub-bullet must report 64 mutation cases")

    for sibling in OPEN_SIBLINGS:
        match = re.search(rf"(?m)^- \[([ x~])\] \*\*{re.escape(sibling)}\b", roadmap)
        if not match:
            findings.append(f"F3: companion box {sibling} missing from {ROADMAP}")
        elif match.group(1) != " ":
            is_completed_dependency = (
                sibling in {"P04-063", "P04-064", "P04-065", "P04-066"}
                and match.group(1) == "x"
                and box_state == "x"
                and close_ready
                and not page_open
            )
            if not is_completed_dependency:
                findings.append(f"F3: companion box {sibling} is now [{match.group(1)}]; re-evaluate {DOC}")

    p04_actual, total_actual = _roadmap_counts(roadmap)
    p04_row = re.search(r"(?m)^\|\s*P04\s*\|\s*(\d+)\s*\|\s*(\d+)\s*\|\s*(\d+)\s*\|", roadmap)
    total_row = re.search(
        r"(?m)^\|\s*\*\*Total\*\*\s*\|\s*\*\*(\d+)\*\*\s*\|\s*(\d+)\s*\|\s*(\d+)\s*\|",
        roadmap,
    )
    if not p04_row or tuple(map(int, p04_row.groups())) != p04_actual:
        findings.append(f"F3: P04 census differs from task lines: actual={p04_actual}")
    if not total_row or tuple(map(int, total_row.groups())) != total_actual:
        findings.append(f"F3: Total census differs from task lines: actual={total_actual}")
    return findings


def _resolve_path(root: Path, raw: str) -> str | None:
    if (root / raw).is_file():
        return raw
    if raw in SHORT_FILE_MAP and (root / SHORT_FILE_MAP[raw]).is_file():
        return SHORT_FILE_MAP[raw]
    matches = [str(path.relative_to(root)) for path in root.rglob(Path(raw).name) if path.is_file()]
    matches = sorted(set(matches))
    return matches[0] if len(matches) == 1 else None


def _parse_ranges_tail(tail: str) -> list[tuple[int, int]]:
    ranges: list[tuple[int, int]] = []
    for match in re.finditer(r"(?:^|,)\s*:?(\d+)(?:-(\d+))?", tail):
        start = int(match.group(1))
        end = int(match.group(2)) if match.group(2) else start
        ranges.append((start, end))
    return ranges


def check_f4(root: Path, text: str) -> list[str]:
    findings: list[str] = []
    section = re.search(r"(?ms)^## 1\. .*?(?=^## 2\. )", text)
    if not section:
        findings.append("F4: missing §1 hop table")
    else:
        rows: list[tuple[int, str, str, str, str]] = []
        for line in section.group(0).splitlines():
            if not line.startswith("|"):
                continue
            cells = [cell.strip() for cell in line.strip("|").split("|")]
            if len(cells) != 5 or not cells[0].isdigit():
                continue
            rows.append((int(cells[0]), cells[1], cells[2], cells[3], cells[4]))
        if len(rows) != len(EXPECTED_HOPS):
            findings.append(f"F4: expected 10 hop rows in §1, found {len(rows)}")
        else:
            for got, expected in zip(rows, EXPECTED_HOPS):
                n, stage, site, verification, gap = got
                exp_n, exp_stage, exp_site = expected
                if n != exp_n or stage != exp_stage or exp_site not in site:
                    findings.append(
                        f"F4: hop {exp_n} expected stage={exp_stage!r} site~={exp_site!r}, "
                        f"got ({n}, {stage!r}, {site!r})"
                    )
                if not verification or not gap:
                    findings.append(f"F4: hop {exp_n} has an empty verification or gap cell")
                row_text = " ".join(map(str, got)).lower()
                for needle in HOP_NEEDLES[exp_n]:
                    if needle.lower() not in row_text:
                        findings.append(f"F4: hop {exp_n} omits evidence token {needle!r}")

    file_lines: dict[str, list[str]] = {}
    cited_ranges: set[tuple[str, int, int]] = set()
    span_re = re.compile(r"`([^`]+)`")
    full_re = re.compile(
        r"([A-Za-z0-9_./-]+\.(?:rs|kt|sql|md|py|mjs)):(\d+)(?:-(\d+))?"
        r"((?:\s*,\s*:?[0-9]+(?:-[0-9]+)?)*)"
    )
    bare_re = re.compile(r"(?<![A-Za-z0-9_./:-]):(\d+)(?:-(\d+))?")
    bare_name_re = re.compile(r"[A-Za-z0-9_./-]+\.(?:rs|kt|sql|md|py|mjs)")

    def validate(rel: str, start: int, end: int, doc_line: int) -> None:
        if rel not in file_lines:
            path = root / rel
            if not path.is_file():
                findings.append(f"F4: citation on doc line {doc_line} resolves to missing file {rel}")
                return
            file_lines[rel] = path.read_text(encoding="utf-8").splitlines()
        lines = file_lines[rel]
        if start < 1 or end < start or end > len(lines):
            findings.append(f"F4: citation {rel}:{start}-{end} out of bounds (1..{len(lines)})")
            return
        if not any(line.strip() for line in lines[start - 1:end]):
            findings.append(f"F4: citation {rel}:{start}-{end} lands on blank lines")
            return
        cited_ranges.add((rel, start, end))

    for doc_line, line in enumerate(text.splitlines(), 1):
        current_file: str | None = None
        for span_match in span_re.finditer(line):
            span = span_match.group(1)
            full_matches = list(full_re.finditer(span))
            occupied: list[tuple[int, int]] = []
            if full_matches:
                for match in full_matches:
                    raw_path = match.group(1)
                    rel = _resolve_path(root, raw_path)
                    if rel is None:
                        findings.append(f"F4: citation on doc line {doc_line} has unresolved file {raw_path}")
                        continue
                    current_file = rel
                    start = int(match.group(2))
                    end = int(match.group(3)) if match.group(3) else start
                    validate(rel, start, end, doc_line)
                    for extra_start, extra_end in _parse_ranges_tail(match.group(4)):
                        validate(rel, extra_start, extra_end, doc_line)
                    occupied.append((match.start(), match.end()))
            residual = list(span)
            for start, end in occupied:
                residual[start:end] = " " * (end - start)
            residual_text = "".join(residual)
            bare_matches = list(bare_re.finditer(residual_text))
            if bare_matches:
                if current_file is None:
                    findings.append(f"F4: bare cite `{span}` has no filename on the same line")
                else:
                    for match in bare_matches:
                        start = int(match.group(1))
                        end = int(match.group(2)) if match.group(2) else start
                        validate(current_file, start, end, doc_line)
            elif not full_matches:
                name_match = bare_name_re.fullmatch(span.strip())
                if name_match:
                    current_file = _resolve_path(root, name_match.group(0))

    for rel, start, end, needle in PINS:
        path = root / rel
        if not path.is_file():
            findings.append(f"F4: pinned source missing: {rel}")
            continue
        lines = path.read_text(encoding="utf-8").splitlines()
        if start < 1 or end > len(lines):
            findings.append(f"F4: pin {rel}:{start}-{end} out of bounds (source has {len(lines)} lines)")
            continue
        window = "\n".join(lines[start - 1:end])
        if not re.search(needle, window, re.I | re.S):
            findings.append(f"F4: pin {rel}:{start}-{end} no longer holds {needle!r}")
        if (rel, start, end) not in cited_ranges:
            findings.append(f"F4: page no longer cites pinned range {rel}:{start}-{end}")
    return findings


def _source_quote(root: Path, rel: str, start: int, end: int) -> str:
    lines = read(root, rel).splitlines()[start - 1:end]
    cleaned: list[str] = []
    for line in lines:
        line = re.sub(r"^\s*(?:///?|--|\*|-)\s?", "", line)
        cleaned.append(line.strip())
    return re.sub(r"\s+", " ", " ".join(cleaned)).strip()


def _table_shape_issues(root: Path) -> list[str]:
    findings: list[str] = []
    expected = {
        "mls_conversation_groups": 5,
        "mls_group_commit_events": 15,
        "mls_group_commit_acknowledgements": 7,
        "mls_messages": 9,
    }
    for table, count in expected.items():
        columns, _ = table_state(root, table)
        if len(columns) != count:
            findings.append(f"F5: {table} expected {count} effective columns, found {len(columns)}")
    # The account-deletion handoff really drops the sender-profile FK
    # (20261114173908:24-25), which the synthetic inline name used to hide.
    _, constraints = table_state(root, "mls_group_commit_events")
    if constraints != 14:
        findings.append(f"F5: mls_group_commit_events expected 14 effective constraints, found {constraints}")
    return findings


def check_f5(root: Path, text: str, measured: dict[str, int], aux: dict[str, int]) -> list[str]:
    findings: list[str] = []
    functions = parse_sql_functions(root / MIG_DIR)
    accept = functions.get("accept_mls_group_commit")
    replay = functions.get("get_mls_group_commit_events")
    message = functions.get("commit_mls_message")
    sender = functions.get("send_mls_message")
    trigger = functions.get("require_mls_canonical_ledger_row")
    if accept is None or replay is None or message is None or sender is None or trigger is None:
        findings.append("F5: one or more winning MLS SQL functions are missing")
        return findings

    _accept = accept.body.lower()
    for token in (
        "from public.mls_conversation_groups as g",
        "for update",
        "decode(p_commit, 'base64')",
        "encode(sha256(decoded_commit), 'hex')",
        "from public.mls_group_commit_events e",
        "p_epoch <> p_claimed_prior_epoch + 1",
        "existing.claimed_prior_epoch <> p_claimed_prior_epoch",
        "superseded.claimed_prior_epoch <> p_claimed_prior_epoch",
        "max(e.commit_seq)",
        "insert into public.mls_group_commit_events",
        "update public.mls_conversation_groups",
    ):
        if token not in _accept:
            findings.append(f"F5: accept_mls_group_commit lost structural token {token!r}")
    if any(token in _accept for token in ("max(e.epoch)", "errcode = 'em020'")):
        findings.append("F5: accept_mls_group_commit hard-gates on the uninspected MLS epoch")
    if not all(token in accept.header.lower() for token in ("p_claimed_prior_epoch", "p_supersedes_seq", "commit_seq", "claimed_prior_epoch")):
        findings.append("F5: acceptance receipt/header lost the separate sequence, prior-epoch claim, or supersede reference")
    if len(re.findall(r"\binsert\s+into\s+public\.mls_group_commit_events\b", _accept)) != 1:
        findings.append("F5: accept_mls_group_commit must keep its single append INSERT")
    if re.search(r"\b(?:update\s+public\.mls_group_commit_events|delete\s+from\s+public\.mls_group_commit_events)\b", _accept):
        findings.append("F5: accept_mls_group_commit mutates an accepted commit row")
    _assert_order(
        _accept,
        (
            "from public.mls_conversation_groups as g",
            "for update",
            "select coalesce(max(e.commit_seq), 0) + 1",
            "insert into public.mls_group_commit_events",
        ),
        "F5: sequence allocation",
        findings,
    )

    replay_body = replay.body.lower()
    sequence_orders = len(re.findall(r"\border\s+by\s+(?:[a-z_][a-z0-9_]*\.)?commit_seq\s+asc\b", replay_body))
    if sequence_orders != 3:
        findings.append("F5: get_mls_group_commit_events must order all three windows/results by commit_seq ASC")
    if re.search(r"\border\s+by\s+(?:[a-z_][a-z0-9_]*\.)?epoch\s+asc\b", replay_body):
        findings.append("F5: get_mls_group_commit_events still orders by MLS epoch")
    for token in (
        "p_after_epoch",
        "p_after_sequence",
        "e.claimed_prior_epoch",
        "e.commit_seq",
        "o.commit",
        "o.commit_hash",
        "order by o.commit_seq asc",
        "case when o.welcome_for_me then o.welcome",
    ):
        if token not in replay_body:
            findings.append(f"F5: get_mls_group_commit_events lost {token!r}")
    if not all(token in replay.header.lower() + replay.body.lower() for token in ("commit_seq", "claimed_prior_epoch", "supersedes_seq")):
        findings.append("F5: event page lost sequence, claimed-prior-epoch, or supersede fields")

    msg_body = message.body.lower()
    if any(token in msg_body for token in ("max(e.epoch)", "current_epoch", "errcode = 'em020'")):
        findings.append("F5: commit_mls_message retains an uninspected epoch hard gate")
    if not all(token in msg_body for token in ("envelope_epoch <> p_mls_epoch", "saved.epoch is distinct from p_mls_epoch")):
        findings.append("F5: commit_mls_message lost exact envelope/ledger epoch binding")
    sender_body = sender.body.lower()
    for table in ("mls_conversation_groups", "mls_group_commit_events", "mls_messages"):
        if re.search(rf"\b(?:from|join|update|insert\s+into)\s+public\.{table}\b", sender_body):
            findings.append(f"F5: send_mls_message now reads or writes public.{table}")

    trigger_body = trigger.body.lower()
    join = re.search(r"from\s+public\.mls_messages\s+m\s+where(.*?)\)", trigger_body, re.S)
    got_join_fields = set(re.findall(r"\bm\.([a-z_][a-z0-9_]*)\s*=\s*new\.", join.group(1))) if join else set()
    if got_join_fields != {"conversation_id", "sender_id", "client_id"}:
        findings.append(f"F5: require_mls_canonical_ledger_row join fields changed: {sorted(got_join_fields)}")
    if not re.search(r"before\s+insert\s+on\s+public\.messages", read(root, SQL_PROJECTION), re.I):
        findings.append("F5: canonical-ledger guard is no longer attached BEFORE INSERT on public.messages")

    # RLS and client write protection are migration-owned; grants to RPCs are not table grants.
    life_src = mask_sql_comments(read(root, SQL_LIFE)).lower()
    if "alter table public.mls_group_commit_events enable row level security" not in life_src:
        findings.append("F5: mls_group_commit_events RLS enablement disappeared")
    if not re.search(r"revoke\s+all\s+on\s+public\.mls_group_commit_events\s+from\s+anon\s*,\s*authenticated", life_src):
        findings.append("F5: mls_group_commit_events client table revoke disappeared")
    migration_chain = "\n".join(mask_sql_comments(p.read_text(encoding="utf-8")) for p in sorted((root / MIG_DIR).glob("*.sql")))
    if re.search(r"\bcreate\s+policy\b[^;]*\bon\s+public\.mls_group_commit_events\b", migration_chain, re.I | re.S):
        findings.append("F5: an RLS policy now exposes mls_group_commit_events")
    if re.search(r"\bgrant\s+(?:select|insert|update|delete|all)\b[^;]*\bon\s+public\.mls_group_commit_events\b[^;]*\bto\s+(?:anon|authenticated)\b", migration_chain, re.I | re.S):
        findings.append("F5: client table grant now exposes mls_group_commit_events")
    findings.extend(_table_shape_issues(root))

    # Kotlin callers are fail-closed and catch up before decrypt or a fresh outgoing native group operation.
    coord = mask_c_like(read(root, KT_COORD))
    incoming = mask_c_like(read(root, KT_IN))
    prep_body = extract_brace_body(coord, r"\boverride\s+suspend\s+fun\s+ensureConversation\b[^\{]*\{") or ""
    incoming_class = extract_brace_body(
        incoming, r"\binternal\s+class\s+DefaultMlsIncomingMessageProcessor\b[^\{]*\{"
    ) or ""
    receive_body = extract_brace_body(
        incoming_class, r"\boverride\s+suspend\s+fun\s+process\s*\([^\{]*\{"
    ) or ""
    sync_body = extract_brace_body(
        coord,
r"\bprivate\s+suspend\s+fun\s+synchronizeAcceptedEventsLocked\b[\s\S]*?\)\s*:\s*Boolean\s*\{",
    ) or ""
    assert_sequence = (
        (prep_body, ("synchronizeAcceptedEventsLocked(", "native.ensureGroup("), "outgoing ensureConversation"),
        (
            receive_body,
            (
                "lifecycle.synchronizeAcceptedEvents(",
                "return keepSealed(base, existing)",
                "receiver.processNativeApplication(",
            ),
            "incoming process",
        ),
        (
            prep_body,
            (
                "source.acceptGroupCommit(",
                "receipt.groupId != groupIdText",
                "receipt.epoch != group.epoch",
                "receipt.claimedPriorEpoch != group.epoch - 1",
                "receipt.commitSeq < 1",
                "receipt.commitHash.equals(",
                "native.commitGroupChecked(",
            ),
            "commit receipt gate",
        ),
    )
    for body, needles, label in assert_sequence:
        cursor = -1
        for needle in needles:
            pos = body.find(needle, cursor + 1)
            if pos < 0:
                findings.append(f"F5: {label} missing or reordered {needle!r}")
                break
            cursor = pos
    for needle in (
        "var afterSequence = 0L",
        "var hasUnresolvedRejectedCandidate = false",
        "event.commitSeq <= lastSequence",
        "event.claimedPriorEpoch < localEpoch",
        "MlsAcceptedGroupCommitResult.Rejected ->",
        "hasUnresolvedRejectedCandidate = true",
        "return !hasUnresolvedRejectedCandidate",
    ):
        if needle not in sync_body:
            findings.append(f"F5: sequence catch-up lost {needle!r}")
    join_body = extract_brace_body(
        coord, r"\bprivate\s+suspend\s+fun\s+joinAcceptedEventInternal\b[^\{]*\{"
    ) or ""
    for needle in (
        "MlsNativeGroupCommitOutcome.Rejected",
        "MlsNativeGroupCommitOutcome.Unavailable",
        "MlsAcceptedGroupCommitResult.Rejected",
        "acknowledgements.delete(expected)",
    ):
        if needle not in join_body:
            findings.append(f"F5: typed native Commit outcome handling lost {needle!r}")
    dir_code = mask_c_comments(read(root, KT_DIR))
    for needle in (
        "row.groupId.isBlank() || row.commit.isBlank() || row.commitHash.length != 64",
        "row.commitSeq < 1",
        "row.claimedPriorEpoch < 0",
        "row.epoch != row.claimedPriorEpoch + 1",
        "event.commitSeq <= afterSequence",
    ):
        if needle not in dir_code:
            findings.append(f"F5: malformed sequence event validation lost {needle!r}")
    catch_test = read(root, KT_CATCH_TEST)
    for test_name in (
        "rejectedCommitMovesOnlyTheSequenceCursorAndStillReportsCatchUpFailure",
        "anOrderedReplacementCanApplyFromTheUnchangedEpochAfterARejectedCandidate",
        "aPageWithNoTargetedWelcomeCanAdvanceAcrossSequencePages",
        "theCatchUpStartsAtTheHeldEpochWithASeparateZeroSequenceCursor",
    ):
        if test_name not in catch_test:
            findings.append(f"F5: catch-up test coverage lost {test_name}")
    if len(re.findall(r"synchronizeAcceptedEventsLocked\s*\(", prep_body)) != 1 or len(re.findall(r"lifecycle\.synchronizeAcceptedEvents\s*\(", receive_body)) != 1:
        findings.append("F5: the two inbound/outbound catch-up entry points changed")

    # Native commit-before-epoch, OpenMLS parse/verification, adjacency, confirmation-tag, and flush order.
    life_raw = read(root, RS_LIFE)
    life_prod_raw, _ = split_rust_prod(life_raw)
    life_prod = mask_c_like(life_prod_raw)
    pending_body = extract_brace_body(life_prod, r"\bfn\s+commit_group_pending\b[^\{]*\{") or ""
    required_pending = ("accepted_epoch != pending.epoch", "accepted_commit_hash != pending.commit_hash", "merge_pending_commit", ".flush()")
    _assert_order(pending_body, required_pending, "F5: commit_group_pending", findings)
    existing_body = extract_brace_body(
        life_prod, r"\bfn\s+process_existing_group_commit\b[^\{]*\{"
    ) or ""
    apply_body = extract_brace_body(
        life_prod, r"\bfn\s+apply_existing_group_commit\b[^\{]*\{"
    ) or ""
    already_body = extract_brace_body(
        life_prod, r"\bfn\s+already_applied_group_commit\b[^\{]*\{"
    ) or ""
    for name, body, tokens in (
        (
            "process_existing_group_commit",
            existing_body,
            ("MlsMessageIn::tls_deserialize_exact", "already_applied_group_commit", "accepted_epoch"),
        ),
        (
            "apply_existing_group_commit",
            apply_body,
            ("MlsMessageIn::tls_deserialize_exact", "confirmation_tag()", "accepted_epoch"),
        ),
        (
            "already_applied_group_commit",
            already_body,
            ("confirmation_tag()", "accepted_tag != group_tag", "binding_matches_sender"),
        ),
    ):
        for token in tokens:
            if token not in body:
                findings.append(f"F5: native {name} lost {token!r}")
        if name != "already_applied_group_commit" and "checked_add(1)" not in body and "epoch() + 1" not in body:
            findings.append(f"F5: native {name} lost epoch adjacency")
    receive_code = mask_c_like(read(root, RS_RECEIVE))
    if not re.search(r"\bgroup\s*\.\s*process_message\s*\(", receive_code):
        findings.append("F5: application receive no longer passes through OpenMLS group.process_message")

    # Shipped handshake policy versus both ADR decisions.
    policy = mask_c_comments(read(root, RS_POLICY))
    mixed_calls = len(re.findall(r"wire_format_policy\(MIXED_PLAINTEXT_WIRE_FORMAT_POLICY\)", policy))
    adr_0064 = read(root, ADR_0064)
    adr_0077 = read(root, ADR_0077)
    if mixed_calls != 2 or "PURE_CIPHERTEXT_WIRE_FORMAT_POLICY" not in adr_0064 or "PURE_CIPHERTEXT_WIRE_FORMAT_POLICY" not in adr_0077:
        findings.append("F5: shipped MIXED wire policy / ADR PURE policy divergence changed; update §4")

    # PGlite deliberately accepts opaque non-MLS bytes and exercises the storage/cursor contract,
    # not client-side OpenMLS validity or production SHA-256 behavior.
    pglite = read(root, PGLITE)
    for token in (
        "Buffer.alloc(32, 7)",
        '"welcome-envelope"',
        "replacement.rows[0].commit_seq, 2",
        "replacement.rows[0].supersedes_seq, 1",
        "future.rows[0].claimed_prior_epoch, 8",
        "afterFirstSequence.rows.map((row) => row.commit_seq), [2, 3]",
    ):
        if token not in pglite:
            findings.append(f"F5: PGlite sequence/supersede witness lost {token!r}")

    # Pin each copied quotation to its actual source, then insist the page carries the same words.
    flat_doc = re.sub(r"\s+", " ", text)
    for rel, start, end, quote in QUOTES:
        source_quote = _source_quote(root, rel, start, end)
        flat_quote = re.sub(r"\s+", " ", quote).strip()
        if flat_quote not in source_quote:
            findings.append(f"F5: source quote no longer matches {rel}:{start}-{end}")
        if flat_quote not in flat_doc:
            findings.append(f"F5: page no longer carries verbatim quote from {rel}:{start}-{end}")
    return findings


def _assert_order(body: str, needles: tuple[str, ...], label: str, findings: list[str]) -> None:
    cursor = -1
    for needle in needles:
        pos = body.find(needle, cursor + 1)
        if pos < 0:
            findings.append(f"{label} missing ordered step {needle!r}")
            return
        cursor = pos


def check_f6(text: str) -> list[str]:
    cleaned = re.sub(r"(?ms)^MEASURED:.*?(?:\n\n|\Z)", "\n\n", text)
    cleaned = re.sub(r"(?ms)^## 5\. .*?(?=^## 6\. )", "\n\n", cleaned)
    cleaned = re.sub(r"`[^`]*`", " CODE ", cleaned)
    cleaned = "\n".join(line for line in cleaned.splitlines() if not line.startswith("|"))
    findings: list[str] = []
    for sentence in re.split(r"(?<=[.!?])\s+|\n\n+", cleaned):
        normalized = re.sub(r"\s+", " ", sentence).strip()
        if not normalized:
            continue
        for label, pattern in OVERREACH_RULES:
            for match in pattern.finditer(normalized):
                if not _NEGATOR.search(match.group(0)):
                    findings.append(f"F6 ({label}): un-negated overreach {normalized[:150]!r}")
    return findings


def _section(text: str, number: int) -> str:
    match = re.search(rf"(?ms)^## {number}\. .*?(?=^## {number + 1}\. |\Z)", text)
    return match.group(0) if match else ""


def check_f7(root: Path, text: str, aux: dict[str, int]) -> list[str]:
    findings: list[str] = []
    sec6 = re.sub(r"\s+", " ", _section(text, 6))
    if not sec6:
        findings.append("F7: missing §6 catalog read")
    else:
        for required, label in (
            ("2026-11-17", "dated read"),
            ("`select`-only", "select-only constraint"),
            (f"`{PROJECT_REF}`", "project ref"),
            ("information_schema.columns", "column catalog"),
            ("information_schema.role_table_grants", "grant catalog"),
            ("pg_class", "relation catalog"),
            ("pg_constraint", "constraint catalog"),
            ("pg_policies", "policy catalog"),
            ("pg_proc.prosrc", "function-body catalog"),
            ("pg_get_constraintdef", "constraint-definition read"),
            ("pg_get_triggerdef", "trigger-definition read"),
            ("zero writes", "read-only outcome"),
        ):
            if required not in sec6:
                findings.append(f"F7: §6 missing {label}")
        for token in ("**97**", "**25**", "**10**", "**13**"):
            if token not in sec6:
                findings.append(f"F7: §6 missing deployed catalog count {token}")
        if re.search(r"\b(?:executed|ran)\s+(?:an?\s+)?(?:insert|update|delete|alter|drop)\b", sec6, re.I):
            findings.append("F7: §6 describes a mutating live catalog query")

    sec7 = re.sub(r"\s+", " ", _section(text, 7))
    if not sec7:
        findings.append("F7: missing §7 verdicts")
        return findings
    for marker in ("**Layer status.**", "**What is deliberately not claimed.**"):
        if marker not in sec7:
            findings.append(f"F7: §7 missing {marker}")

    gradle_quote = "TOTAL 584 tests 0 failed 0 errors 0 skipped (76 classes)"
    handoff = read(root, HANDOFF)
    if gradle_quote not in handoff or "AUDIT-398" not in handoff:
        findings.append("F7: dated AUDIT-398 owner JVM baseline is missing from handoff")
    if not re.search(r"`gradle`:\s*not re-run(?:(?!`cargo`:).)*AUDIT-398(?:(?!`cargo`:).)*2026-11-17(?:(?!`cargo`:).)*TOTAL 584 tests", sec7):
        findings.append("F7: invalid or missing `gradle` verdict")

    cargo = aux.get("cargo_test_count", -1)
    # The owner's last validate.sh run is dated evidence and may predate the live census;
    # the census line itself must always equal the tree.
    if not re.search(
        r"`cargo`:\s*not run here(?:(?!`unit-test`:).)*owner has now reported `\./native/mls-core/validate\.sh` "
        r"with pinned Rust 1\.91\.0 passed \*\*\d+/\d+ Rust tests\*\*",
        sec7,
    ) or f"current Rust source census is **{cargo}** `#[test]` functions" not in sec7:
        findings.append(f"F7: invalid or missing owner-reported `cargo` verdict / live #[test] count ({cargo})")
    if "36 passed; 0 failed" not in sec7:
        findings.append("F7: §7 must quote the dated owner cargo result and count")

    catch_tests = aux.get("catchup_kotlin_test_count", -1)
    reject_tests = aux.get("remote_rejection_kotlin_test_count", -1)
    if f"`MlsDeviceLifecycleCoordinatorCatchUpTest` (**{catch_tests}** tests" not in sec7:
        findings.append(f"F7: catch-up Kotlin @Test count drifted from {catch_tests}")
    if f"`MlsRemoteRejectionTest` (**{reject_tests}** tests" not in sec7:
        findings.append(f"F7: remote-rejection Kotlin @Test count drifted from {reject_tests}")

    baseline = read(root, BASELINE)
    baseline_flat = re.sub(r"\s+", " ", baseline)
    if f"| `python3 {GATE}` | 0 |" not in baseline:
        findings.append(f"F7: {BASELINE} is missing the P04-014 gate row")
    if f"{GATE}` | 0 | **P04-014 (open on purpose)**" not in baseline:
        findings.append("F7: baseline row must register P04-014 as open on purpose")
    if "**97 separate verifier entry points**" not in baseline_flat or "91 `tools/verify-*.py`" not in baseline_flat:
        findings.append("F7: baseline entry-point figures must be 97 total and 91 tools verifiers")
    tools_count = len(list((root / "tools").glob("verify-*.py"))) if (root / "tools").is_dir() else -1
    scripts_count = len([p for p in (root / "scripts").glob("verify-*") if p.is_file()]) if (root / "scripts").is_dir() else -1
    total_entrypoints = tools_count + scripts_count + int((root / "tools/design-system-reuse-check.py").is_file())
    if (tools_count, scripts_count, total_entrypoints) != (91, 5, 97):
        findings.append(f"F7: filesystem verifier entry points drifted: tools={tools_count}, scripts={scripts_count}, total={total_entrypoints}")
    unit_row = re.search(r"(?m)^\| `python3 -m unittest discover -s tools -p 'test_\*\.py'` \| 0 \| \*\*(\d+) tests\*\*", baseline)
    if not unit_row or int(unit_row.group(1)) != 1994 or "1253" not in baseline:
        findings.append("F7: baseline tools unittest row must record 1994 and preserve the 1253 history")
    doc_total = re.search(r"`Ran (\d+) tests`, OK", sec7)
    if not doc_total or int(doc_total.group(1)) != 1994:
        findings.append("F7: §7 unit-test verdict must peg the recorded baseline at Ran 1994 tests, OK")
    case_count = aux.get("mutation_case_count", -1)
    if f"**{case_count}** mutation" not in sec7 or case_count != 64:
        findings.append(f"F7: §7 must report the live 64-case mutation suite; source count={case_count}")

    if "`device`: not run" not in sec7 or "No connected devices!" not in sec7:
        findings.append("F7: `device` must remain explicitly unrun with the recorded no-device reason")
    if "`probe`: not run" not in sec7 or "no invalid commit row was" not in sec7:
        findings.append("F7: `probe` must remain explicitly unrun without a live invalid-commit write")

    expected_handoff = (
        f"### {AUDIT}",
        "2026-11-17",
        "P04-014",
        DOC,
        GATE,
        "64",
        "P04-015",
    )
    for token in expected_handoff:
        if token not in handoff:
            findings.append(f"F7: owner handoff missing {AUDIT} registration token {token!r}")
    if f"**Next box:** P04-027 (`{ROADMAP}:1478`)" not in read(root, HANDOVER):
        findings.append(f"F7: {HANDOVER} must advance its next-box pin to P04-027 at {ROADMAP}:1478")
    handover_flat = re.sub(r"\s+", " ", read(root, HANDOVER))
    for token in ("87 total", "81 `tools/verify-*.py`", "1994", AUDIT, "P04-014"):
        if token not in handover_flat:
            findings.append(f"F7: {HANDOVER} missing current series state {token!r}")
    if not re.search(r"P04-014[^\n]{0,180}(?:deliberately|purpose|open)", handover_flat, re.I):
        findings.append(f"F7: {HANDOVER} must include P04-014 in the deliberately-open state")
    return findings


def verify_repo(root: Path) -> tuple[list[str], dict[str, int], dict[str, int]]:
    page = root / DOC
    if not page.is_file():
        return [f"F1: missing document {DOC}"], {}, {}
    text = page.read_text(encoding="utf-8")
    findings: list[str] = []
    findings.extend(check_f1(root, text))
    doc_metrics, parse_errors = parse_measured(text)
    findings.extend(parse_errors)
    actual, aux, measurement_errors = compute_measurements(root)
    findings.extend(measurement_errors)
    if doc_metrics is not None and actual:
        if tuple(doc_metrics) != MEASURED_KEYS:
            findings.append(f"F2: MEASURED key order/list changed: expected {list(MEASURED_KEYS)}, got {list(doc_metrics)}")
        for key in MEASURED_KEYS:
            if key in doc_metrics and doc_metrics[key] != actual[key]:
                findings.append(f"F2: MEASURED {key!r} says {doc_metrics[key]} but source measures {actual[key]}")
    if actual:
        findings.extend(check_f3(root, text, actual, aux))
        findings.extend(check_f4(root, text))
        findings.extend(check_f5(root, text, actual, aux))
        findings.extend(check_f6(text))
        findings.extend(check_f7(root, text, aux))
    return findings, actual, aux


def format_report(actual: dict[str, int], aux: dict[str, int]) -> str:
    lines = [f"{BOX} ({DOC}) — source-derived measurements:"]
    lines.extend(f"  {key}={actual.get(key)}" for key in MEASURED_KEYS)
    lines.extend(f"  [aux] {key}={value}" for key, value in sorted(aux.items()))
    return "\n".join(lines)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=Path(__file__).resolve().parents[1])
    parser.add_argument("--report", action="store_true", help="print source-derived counts")
    args = parser.parse_args(argv)
    root = args.root.resolve()
    findings, actual, aux = verify_repo(root)
    if args.report:
        print(format_report(actual, aux))
    if findings:
        for item in findings:
            print(f"FAIL: {item}", file=sys.stderr)
        if not args.report:
            print(f"{GATE}: {len(findings)} finding(s)", file=sys.stderr)
        return 1
    if args.report:
        print(f"PASS: {BOX} source measurements and registrations agree")
    else:
        summary = ", ".join(f"{key}={actual[key]}" for key in MEASURED_KEYS)
        print(f"PASS: {BOX} open-on-purpose invariants hold ({summary})")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
