#!/usr/bin/env python3
"""P04-063 - a Welcome must be bound to the winning commit, not to a self-check.

The client does hash its commit bytes. That check establishes integrity, not
authority: the bytes and the hash are two parameters of the same call, supplied
by the same caller. This gate pins that distinction and the two facts that make
it exploitable - the native join must match the accepted Commit to the Welcome,
the reader must mark superseded rows, and the client must skip them before decoding.

Figures pinned here (all verified against the tree):
  COMMIT_HASH_SHA256      1  - places the native join recomputes a commit hash
  HASH_PARAMS_SAME_CALL   2  - accepted_commit and accepted_commit_hash, one call
  SUPERSEDE_OCCURRENCES  13  - `supersedes_seq` in the sequence migration
  SUPERSEDE_IN_READER     4  - of those, inside the log reader
  SUPERSEDE_PREDICATES    1  - correlated successor lookup marking a row superseded
  SUPERSEDED_MARKERS      1  - `superseded_by_seq` computed by the log reader
  CLIENT_PREDECODE_GUARD  1  - client skips a marked row before decoding bytes
  READER_SEQ_PREDICATES   2  - the reader's own window predicates (epoch, seq)
  ACK_HASH_CHECKS         1  - the receipt binding, which is a different thing
  SUPERSEDE_PRODUCTION   22  - production Kotlin references naming supersedes_seq/supersedesSeq
  NATIVE_WELCOME_BINDING  1  - confirmation tag equality between the DS commit and staged Welcome
  STAGED_RECEIPT_CLEANUP  1  - stale unjoined Welcome receipt is deleted before normal catch-up

Exit code is non-zero if native Commit/Welcome binding, the server marker, the
client pre-decode refusal, or stale receipt cleanup disappears, or if the page overclaims evidence.
"""

from __future__ import annotations

import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent

LIFECYCLE = ROOT / "native/mls-core/src/lifecycle.rs"
SEQ_MIGRATION = ROOT / "supabase/migrations/20270118131700_mls_group_commit_sequence.sql"
ACK_MIGRATION = ROOT / "supabase/migrations/20261114143626_mls_group_welcome_acknowledgements.sql"
COORDINATOR = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt"
PAGE = ROOT / "docs/security/mls-welcome-bound-to-winning-commit.md"
ROADMAP = ROOT / "MetoChat_E2EE_Remediation_Roadmap.md"

COMMIT_HASH_SHA256 = 1
HASH_PARAMS_SAME_CALL = 2
SUPERSEDE_OCCURRENCES = 13
SUPERSEDE_IN_READER = 4
SUPERSEDE_PREDICATES = 1
SUPERSEDED_MARKERS = 1
CLIENT_PREDECODE_GUARD = 1
READER_SEQ_PREDICATES = 2
ACK_HASH_CHECKS = 1
SUPERSEDE_PRODUCTION = 22
NATIVE_WELCOME_BINDING = 1
STAGED_RECEIPT_CLEANUP = 1

GAP_MARK = "a checksum. It cannot detect a substitution"

failures: list[str] = []


def read(path: pathlib.Path) -> str:
    if not path.is_file():
        failures.append(f"missing file: {path.relative_to(ROOT)}")
        return ""
    return path.read_text(encoding="utf-8")


lifecycle = read(LIFECYCLE)
seq = read(SEQ_MIGRATION)
ack = read(ACK_MIGRATION)
coordinator = read(COORDINATOR)
page = read(PAGE)
roadmap = read(ROADMAP)


# --- 1. the native join recomputes one hash and compares it ---------------

# The join body: `join_group` is a thin wrapper; the staged-Welcome checks live in
# `join_group_with_mode`, which the wrapper calls with `JoinMode::Ordinary`.
join = re.search(r"pub\(crate\) fn join_group_with_mode\(.*?\n\}", lifecycle, re.S)
if join is None:
    failures.append("join_group_with_mode is gone; re-derive COMMIT_HASH_SHA256 and HASH_PARAMS_SAME_CALL")
    join_body = ""
else:
    join_body = join.group(0)

sha_sites = len(re.findall(r"Sha256::digest\(accepted_commit\)", join_body))
if sha_sites != COMMIT_HASH_SHA256:
    failures.append(
        f"join_group commit-hash recomputations: measured {sha_sites}, pins {COMMIT_HASH_SHA256}"
    )

# Both the bytes and the expected hash are parameters of the same function.
params = 0
if "accepted_commit: &[u8]" in join_body:
    params += 1
if "accepted_commit_hash: &[u8]" in join_body:
    params += 1
if params != HASH_PARAMS_SAME_CALL:
    failures.append(
        f"join_group hash/bytes parameters: measured {params}, pins {HASH_PARAMS_SAME_CALL}. "
        "If one of them stopped being a caller-supplied parameter, the binding changed shape - "
        "re-measure before touching the page."
    )

native_welcome_binding = len(
    re.findall(r"group_confirmation_tag\s*!=\s*commit_confirmation_tag", join_body)
)
if native_welcome_binding != NATIVE_WELCOME_BINDING:
    failures.append(
        f"native Commit/Welcome confirmation-tag comparisons: measured {native_welcome_binding}, "
        f"pins {NATIVE_WELCOME_BINDING}"
    )


# --- 2. the reader marks superseded rows; client refuses before decoding ---

occurrences = len(re.findall(r"\bsupersedes_seq\b", seq))
if occurrences != SUPERSEDE_OCCURRENCES:
    failures.append(
        f"supersedes_seq occurrences: measured {occurrences}, pins {SUPERSEDE_OCCURRENCES}"
    )

# The log reader is the last function in the file; isolate its body.
reader_match = re.search(
    r"create or replace function public\.get_mls_group_commit_events.*?\n\$\$;", seq, re.S
)
if reader_match is None:
    failures.append("get_mls_group_commit_events is gone; re-derive the reader figures")
    reader = ""
else:
    reader = reader_match.group(0)

in_reader = len(re.findall(r"\bsupersedes_seq\b", reader))
if in_reader != SUPERSEDE_IN_READER:
    failures.append(
        f"supersedes_seq inside the log reader: measured {in_reader}, pins {SUPERSEDE_IN_READER}"
    )

# A predicate would look like `supersedes_seq is null` or `... = e.supersedes_seq` in a WHERE.
# Every current occurrence is a projection in a SELECT list, so this must be 0.
predicates = len(
    re.findall(r"supersedes_seq\s+(?:is\s+null|is\s+not\s+null|=\s*[a-z]|\bin\b)", reader)
)
if predicates != SUPERSEDE_PREDICATES:
    failures.append(
        f"supersedes_seq predicates in the reader: measured {predicates}, "
        f"pins {SUPERSEDE_PREDICATES}. Re-derive the superseded-row marker."
    )

markers = len(re.findall(r"\bas\s+superseded_by_seq\b", reader))
if markers != SUPERSEDED_MARKERS:
    failures.append(
        f"superseded_by_seq markers in the reader: measured {markers}, pins {SUPERSEDED_MARKERS}"
    )

# The marker has to be consumed before either transport payload can be decoded.
guard_at = coordinator.find("if (event.supersededBySeq != null)")
commit_decode_at = coordinator.find("transportBase64.decode(event.commit)")
welcome_decode_at = coordinator.find("transportBase64.decode(event.welcome)")
client_guard = int(
    guard_at >= 0 and commit_decode_at > guard_at and welcome_decode_at > guard_at
)
if client_guard != CLIENT_PREDECODE_GUARD:
    failures.append(
        "client no longer skips a superseded event before decoding both Commit and Welcome bytes"
    )

staged_start = coordinator.find("for (staged in stagedForConversation)")
staged_guard = coordinator.find("if (event.supersededBySeq != null)", staged_start)
staged_cleanup = coordinator.find("acknowledgements.delete(staged)", staged_start)
staged_join = coordinator.find(
    "joinAcceptedEventInternal(conversationId, event, ByteArray(0))",
    staged_start,
)
staged_cleanup_count = len(re.findall(r"acknowledgements\.delete\(staged\)", coordinator))
staged_cleanup_ok = int(
    staged_start >= 0
    and staged_guard >= staged_start
    and staged_cleanup > staged_guard
    and staged_join > staged_cleanup
    and staged_cleanup_count == STAGED_RECEIPT_CLEANUP
)
if staged_cleanup_ok != STAGED_RECEIPT_CLEANUP:
    failures.append(
        "staged superseded Welcome receipt is not deleted before the staged join/retry path"
    )

window = len(
    re.findall(r"e\.claimed_prior_epoch\s*>=|e\.commit_seq\s*>", reader)
)
if window != READER_SEQ_PREDICATES:
    failures.append(
        f"reader window predicates: measured {window}, pins {READER_SEQ_PREDICATES}"
    )


# --- 3. the acknowledgement path is a receipt binding, not a join one -----

ack_checks = len(
    re.findall(r"event_hash\s*<>\s*lower\(p_commit_hash\)", ack)
)
if ack_checks != ACK_HASH_CHECKS:
    failures.append(
        f"acknowledgement hash checks: measured {ack_checks}, pins {ACK_HASH_CHECKS}. "
        "This is the receipt binding the page credits - if it changed, re-read both halves."
    )


# --- 4. production Kotlin references to the optional supersede field ------

# Count the *field*, not the English word: "supersedes"/"superseded" appear in
# unrelated comments (auth sessions, sticker backups, chat warnings) and counting
# those inflated this figure to 23 before the error was caught.
production_hits = 0
for base_name in ("core", "feature", "shared", "androidApp", "desktopApp", "iosApp"):
    base = ROOT / base_name
    if not base.is_dir():
        continue
    for path in base.rglob("*.kt"):
        if "commonTest" in path.parts or "jvmTest" in path.parts:
            continue
        # This debug-only fixture deliberately exercises supersedesSeq; it is not a production
        # client call site and must not inflate the production field-reference census.
        if path.name == "MlsP04WelcomeRaceProbe.kt":
            continue
        text = path.read_text(encoding="utf-8", errors="ignore")
        production_hits += len(re.findall(r"\bsupersedes(?:_seq|Seq)\b", text))

if production_hits != SUPERSEDE_PRODUCTION:
    failures.append(
        f"production sites naming a supersede: measured {production_hits}, "
        f"pins {SUPERSEDE_PRODUCTION}. If the supersede wiring changed, re-read the page."
    )


# --- 5. the page must keep declaring the gap -----------------------------

if page:
    if GAP_MARK not in page:
        failures.append(f"page does not record the gap: expected marker {GAP_MARK!r}")

    if not re.search(r"\*\*Status: CLOSED \(2026-11-17\)\.\*\*", page):
        failures.append("page must record the authorized P04-063 closure and date")
    if "not a positive join of the winning self-update" not in page:
        failures.append("page must preserve the probe limitation: no positive winning-Welcome join")
    if "does not claim server-side MLS validation" not in page:
        failures.append("page must not overstate the server's MLS validation")

    for figure in (
        SUPERSEDE_OCCURRENCES,
        SUPERSEDE_IN_READER,
        SUPERSEDE_PREDICATES,
        SUPERSEDE_PRODUCTION,
        NATIVE_WELCOME_BINDING,
        STAGED_RECEIPT_CLEANUP,
    ):
        if f"**{figure}**" not in page:
            failures.append(f"page never states the measured figure {figure}")
    if (
        "superseded_by_seq" not in page
        or "before" not in page.lower()
        or "decoding" not in page.lower()
        or "confirmation tag" not in page.lower()
        or "staged receipt" not in page.lower()
        or "deleted" not in page.lower()
    ):
        failures.append("page does not describe native binding, client pre-decode refusal, and stale receipt cleanup")

if roadmap:
    if not re.search(r"^- \[x\] \*\*P04-063 \[IMPL\]", roadmap, re.M):
        failures.append("roadmap must mark P04-063 closed")


if failures:
    print("FAIL: P04-063 Welcome bound to the winning commit")
    for f in failures:
        print(f"  - {f}")
    sys.exit(1)

print(
    "PASS: P04-063 Welcome bound to the winning commit - "
    f"{COMMIT_HASH_SHA256} self-check over caller-supplied bytes, "
    f"{SUPERSEDE_IN_READER} supersede references/{SUPERSEDED_MARKERS} server marker, "
    f"{CLIENT_PREDECODE_GUARD} client pre-decode guard, "
    f"{NATIVE_WELCOME_BINDING} native Welcome/Commit confirmation-tag check, "
    f"{STAGED_RECEIPT_CLEANUP} stale staged-receipt cleanup, "
    f"{ACK_HASH_CHECKS} receipt binding (integrity, not authority)"
)
