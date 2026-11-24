#!/usr/bin/env python3
"""P04-038 - an unavailable-history state must exist, and the user must be told the truth.

Both acceptance clauses hold and the box is still open, because the acceptance
forbids two bad behaviours and the title asks for a good one. This gate pins that
gap: the ledger knows the reason precisely, the user gets the generic failure, and
the code already names the box the state was deferred to.

Figures pinned here (all verified against the tree):
  REFUSAL_REASONS        4  - MlsLeafRefusalReason members (the precise ledger)
  EPOCH_ACCESS_MEMBERS   4  - GroupEpochAccess members
  RETENTION_TO_ERROR     0  - comparisons against OutsideRetainedEpochs (the fix)
  HISTORY_ERROR_SEATS    2  - MessageError members for this family
  FABRICATED_PLAINTEXT   0  - sites inventing plaintext for a dead epoch
  FORWARDED_KEY_CARRIERS 0  - paths accepting a peer-supplied past-epoch key
  BACKUP_PATH_MARKERS    2  - importKeyBundle / importKeyBundleAsLinkedDevice

Exit code is non-zero when a retention seat appears (the box may now be
closable), when the ledger loses its precise reason, or when the page starts
claiming a state that does not exist.
"""

from __future__ import annotations

import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent

STORE = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsLeafProcessingStore.kt"
ACCESS = ROOT / "core/model/src/commonMain/kotlin/com/metoly/metochat/core/model/message/GroupEpochAccess.kt"
DECRYPT = ROOT / "core/domain/src/commonMain/kotlin/com/metoly/metochat/core/domain/message/usecase/DecryptMessageUseCase.kt"
CRYPTO = ROOT / "core/crypto/src/commonMain/kotlin/com/metoly/metochat/core/crypto/CryptoPlatform.kt"
PAGE = ROOT / "docs/security/mls-unavailable-history-state.md"
ROADMAP = ROOT / "MetoChat_E2EE_Remediation_Roadmap.md"

REFUSAL_REASONS = 4
EPOCH_ACCESS_MEMBERS = 4
RETENTION_TO_ERROR = 0
HISTORY_ERROR_SEATS = 2
FABRICATED_PLAINTEXT = 0
FORWARDED_KEY_CARRIERS = 0
BACKUP_PATH_MARKERS = 2

GAP_MARK = "the user is told nothing precise"
CLIENT_ROOTS = ("core", "feature", "shared", "androidApp", "desktopApp", "iosApp")

failures: list[str] = []


def read(path: pathlib.Path) -> str:
    if not path.is_file():
        failures.append(f"missing file: {path.relative_to(ROOT)}")
        return ""
    return path.read_text(encoding="utf-8")


store = read(STORE)
access = read(ACCESS)
decrypt = read(DECRYPT)
crypto = read(CRYPTO)


# --- 1. the ledger keeps a precise reason --------------------------------

reason_block = re.search(r"enum class MlsLeafRefusalReason.*?\n\}", store, re.S)
if reason_block is None:
    failures.append("MlsLeafRefusalReason is gone; re-derive REFUSAL_REASONS")
    reasons: list[str] = []
else:
    reasons = re.findall(r"^    (\w+),", reason_block.group(0), re.M)
if len(reasons) != REFUSAL_REASONS:
    failures.append(
        f"MlsLeafRefusalReason members: measured {len(reasons)} ({reasons}), pins {REFUSAL_REASONS}"
    )
if "OutsideRetainedEpochs" not in reasons:
    failures.append(
        "MlsLeafRefusalReason no longer names OutsideRetainedEpochs; the page's premise is that "
        "the ledger knows the retention reason precisely"
    )

access_members = re.findall(r"^    (\w+),", access, re.M)
if len(access_members) != EPOCH_ACCESS_MEMBERS:
    failures.append(
        f"GroupEpochAccess members: measured {len(access_members)}, pins {EPOCH_ACCESS_MEMBERS}"
    )


# --- 2. but it is never mapped to a user-visible error -------------------

# Count comparisons, not prose: the file discusses the reason in a comment (the one
# that names P03-054) and the gate must not mistake that for the fix.
retention_to_error = len(re.findall(r"=\s*GroupEpochAccess\.OutsideRetainedEpochs|GroupEpochAccess\.OutsideRetainedEpochs\s*[!=]=", decrypt))
if retention_to_error != RETENTION_TO_ERROR:
    failures.append(
        f"OutsideRetainedEpochs comparisons in DecryptMessageUseCase: measured {retention_to_error}, "
        f"pins {RETENTION_TO_ERROR}. A comparison there is the fix this box asks for - if it "
        "appeared, the box may be closable; update the page."
    )

# Count only the members that would carry this meaning.
seats = 0
for base_name in CLIENT_ROOTS:
    base = ROOT / base_name
    if not base.is_dir():
        continue
    for path in base.rglob("MessageError.kt"):
        text = path.read_text(encoding="utf-8", errors="ignore")
        seats += len(re.findall(r"data object (?:HistoryBeforeThisDevice|HistoryUnavailable|KeyUnavailable)", text))
if seats != HISTORY_ERROR_SEATS:
    failures.append(
        f"MessageError history seats: measured {seats}, pins {HISTORY_ERROR_SEATS}. "
        "If a retention-specific seat appeared, wire it and close the box."
    )


# --- 3. nothing fabricates plaintext, nothing accepts a forwarded key ----

fabricated = 0
for base_name in CLIENT_ROOTS:
    base = ROOT / base_name
    if not base.is_dir():
        continue
    for path in base.rglob("*.kt"):
        if any(part in ("commonTest", "jvmTest", "androidTest", "iosTest") for part in path.parts):
            continue
        text = path.read_text(encoding="utf-8", errors="ignore")
        fabricated += len(re.findall(r"\bfabricatePlaintext\b|\bsynthesizePlaintext\b|\breconstructPlaintext\b", text))
if fabricated != FABRICATED_PLAINTEXT:
    failures.append(
        f"plaintext fabrication sites: measured {fabricated}, pins {FABRICATED_PLAINTEXT}"
    )

forwarded = 0
for base_name in CLIENT_ROOTS:
    base = ROOT / base_name
    if not base.is_dir():
        continue
    for path in base.rglob("*.kt"):
        if any(part in ("commonTest", "jvmTest", "androidTest", "iosTest") for part in path.parts):
            continue
        text = path.read_text(encoding="utf-8", errors="ignore")
        forwarded += len(re.findall(r"\bforwardedKey\b|\bForwardedKey\b|\bacceptForwarded\b", text))
if forwarded != FORWARDED_KEY_CARRIERS:
    failures.append(
        f"forwarded-key carriers: measured {forwarded}, pins {FORWARDED_KEY_CARRIERS}. "
        "If a peer-supplied key path appeared, the acceptance's second clause is now live - "
        "re-read the page before it reads as compliance again."
    )

# The only key-import surface is the backup path, and the page says so.
# Match the *family*, not two literals: a third import entry point is exactly the
# thing that should turn this red, and pinning the names let one through.
markers = len(re.findall(r"\bfun importKeyBundle\w*\s*\(", crypto))
if markers != BACKUP_PATH_MARKERS:
    failures.append(
        f"key-bundle import entry points: measured {markers}, pins {BACKUP_PATH_MARKERS}. "
        "The page credits these as the backup path rather than a message path."
    )


# --- 4. the page must keep declaring the gap ----------------------------

page = read(PAGE)
if page:
    flat = re.sub(r"\s+", " ", page)
    if GAP_MARK not in flat:
        failures.append(f"page does not record the gap: expected marker {GAP_MARK!r}")

    if "P03-054" not in page:
        failures.append(
            "page no longer records that the code defers this state to P03-054 - that deferral "
            "is the reason the box is open rather than unstarted"
        )

    if re.search(r"\bP04-038\b[^\n]*\bCLOSED\b", page):
        failures.append("page claims P04-038 is CLOSED while no retention state is surfaced")

    for figure in (REFUSAL_REASONS, EPOCH_ACCESS_MEMBERS, HISTORY_ERROR_SEATS):
        if f"**{figure}**" not in page:
            failures.append(f"page never states the measured figure {figure}")

roadmap = read(ROADMAP)
if roadmap and not re.search(r"^- \[ \] \*\*P04-038", roadmap, re.M):
    failures.append("roadmap no longer has P04-038 open; if it closed, delete this gate")


if failures:
    print("FAIL: P04-038 unavailable-history state")
    for f in failures:
        print(f"  - {f}")
    sys.exit(1)

print(
    "PASS: P04-038 unavailable-history state - "
    f"{REFUSAL_REASONS} ledger reasons including OutsideRetainedEpochs, "
    f"{RETENTION_TO_ERROR} mappings to a MessageError, {HISTORY_ERROR_SEATS} history seats, "
    f"{FABRICATED_PLAINTEXT} fabricated plaintext, {BACKUP_PATH_MARKERS} backup-only import paths "
    "(the reason is recorded and the user is told nothing precise)"
)
