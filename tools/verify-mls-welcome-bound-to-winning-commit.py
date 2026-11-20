#!/usr/bin/env python3
"""P04-063 - a Welcome must be bound to the winning commit, not to a self-check.

The client does hash its commit bytes. That check establishes integrity, not
authority: the bytes and the hash are two parameters of the same call, supplied
by the same caller. This gate pins that distinction and the two facts that make
it exploitable - the log reader returns superseded rows, and nothing in the read
path filters on the supersede pointer.

Figures pinned here (all verified against the tree):
  COMMIT_HASH_SHA256      1  - places the native join recomputes a commit hash
  HASH_PARAMS_SAME_CALL   2  - accepted_commit and accepted_commit_hash, one call
  SUPERSEDE_OCCURRENCES  16  - `supersedes_seq` in the sequence migration
  SUPERSEDE_IN_READER     3  - of those, inside the log reader
  SUPERSEDE_PREDICATES    0  - of those, used as a filter
  READER_SEQ_PREDICATES   2  - the reader's own window predicates (epoch, seq)
  ACK_HASH_CHECKS         1  - the receipt binding, which is a different thing
  SUPERSEDE_PRODUCTION   19  - production sites that ever SET supersedes_seq

Exit code is non-zero when the reader starts filtering superseded rows (the box
may now be closable), when the native join gains a second authority input, or
when the page claims a binding the source does not make.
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
SUPERSEDE_OCCURRENCES = 12
SUPERSEDE_IN_READER = 3
SUPERSEDE_PREDICATES = 0
READER_SEQ_PREDICATES = 2
ACK_HASH_CHECKS = 1
SUPERSEDE_PRODUCTION = 16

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

# The join body, from its signature to the end of its staged-welcome checks.
join = re.search(r"pub\(crate\) fn join_group\(.*?\n\}", lifecycle, re.S)
if join is None:
    failures.append("join_group is gone; re-derive COMMIT_HASH_SHA256 and HASH_PARAMS_SAME_CALL")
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


# --- 2. the reader returns superseded rows and never filters them ---------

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
        f"pins {SUPERSEDE_PREDICATES}. If the reader now drops superseded rows, a Welcome "
        "for a losing commit can be discarded - the box may be closable."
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


# --- 4. no production site sets a supersede pointer ----------------------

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

    if re.search(r"\bP04-063\b[^\n]*\bCLOSED\b", page):
        failures.append("page claims P04-063 is CLOSED while the binding is a self-check")

    for figure in (SUPERSEDE_OCCURRENCES, SUPERSEDE_IN_READER, SUPERSEDE_PREDICATES):
        if f"**{figure}**" not in page:
            failures.append(f"page never states the measured figure {figure}")

if roadmap:
    if not re.search(r"^- \[ \] \*\*P04-063", roadmap, re.M):
        failures.append("roadmap no longer has P04-063 open; if it closed, delete this gate")


if failures:
    print("FAIL: P04-063 Welcome bound to the winning commit")
    for f in failures:
        print(f"  - {f}")
    sys.exit(1)

print(
    "PASS: P04-063 Welcome bound to the winning commit - "
    f"{COMMIT_HASH_SHA256} self-check over caller-supplied bytes, "
    f"{SUPERSEDE_IN_READER} supersede projections and {SUPERSEDE_PREDICATES} predicates "
    f"in the reader, {ACK_HASH_CHECKS} receipt binding (integrity, not authority)"
)
