#!/usr/bin/env python3
"""P04-060 - a message arriving during an unresolved fork must be blocked or labelled.

The acceptance allows two outcomes: block explicitly, or label explicitly. This
gate measures which of them the code produces, and keeps the page from claiming
the other one.

Figures pinned here (all verified against the tree):
  RESULT_TYPES              4  - MlsIncomingReceiveResult members
  COLLAPSED_ARMS            1  - handling arm shared by Refused and RecoveryNotReady
  ADAPTER_ERRORS           14  - MlsAdapterError members
  DEAD_FORK_CARRIERS        3  - declarations of a fork verdict (ForkSuspected x2,
                                 DeliveryOrderConflict), none produced
  PRODUCTION_SITES          0  - places that construct a fork verdict
  REFUSAL_MEMBERS           3  - MlsAtomicCommitRefusal members, none a fork
  LABEL_SEATS               0  - incoming result members that name a fork

Exit code is non-zero when a fork carrier starts being produced (the box may now
be closable), when the collapse into one arm changes, or when the page claims a
label exists.
"""

from __future__ import annotations

import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent

ATOMIC = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsAtomicCommit.kt"
PROCESSOR = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/message/MlsIncomingMessageProcessor.kt"
ADAPTER = ROOT / "core/crypto/src/commonMain/kotlin/com/metoly/metochat/core/crypto/MlsConversationAdapter.kt"
DIAG = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsFailureDiagnostics.kt"
PAGE = ROOT / "docs/security/mls-unresolved-fork-incoming-behavior.md"
ROADMAP = ROOT / "MetoChat_E2EE_Remediation_Roadmap.md"

RESULT_TYPES = 4
COLLAPSED_ARMS = 1
ADAPTER_ERRORS = 14
DEAD_FORK_CARRIERS = 3
PRODUCTION_SITES = 0
REFUSAL_MEMBERS = 3
LABEL_SEATS = 0

GAP_MARK = "not dropped. It is kept"

failures: list[str] = []


def read(path: pathlib.Path) -> str:
    if not path.is_file():
        failures.append(f"missing file: {path.relative_to(ROOT)}")
        return ""
    return path.read_text(encoding="utf-8")


atomic = read(ATOMIC)
processor = read(PROCESSOR)
adapter = read(ADAPTER)
diag = read(DIAG)
page = read(PAGE)
roadmap = read(ROADMAP)


# --- 1. the incoming result has four members, none naming a fork -----------

inflight = re.search(r"internal sealed interface MlsIncomingReceiveResult.*?\n\}", atomic, re.S)
if inflight is None:
    failures.append("MlsIncomingReceiveResult is gone; re-derive RESULT_TYPES and LABEL_SEATS")
    members = []
else:
    members = re.findall(r"data (?:class|object) (\w+)", inflight.group(0))
check_members = len(members)
if check_members != RESULT_TYPES:
    failures.append(
        f"MlsIncomingReceiveResult members: measured {check_members} ({members}), pins {RESULT_TYPES}"
    )

label_seats = len([m for m in members if re.search(r"[Ff]ork|[Cc]onflict", m)])
if label_seats != LABEL_SEATS:
    failures.append(
        f"incoming result members naming a fork: measured {label_seats}, pins {LABEL_SEATS}. "
        "If a fork seat was added, the box may be closable - update the page."
    )


# --- 2. Refused and RecoveryNotReady still share one arm -------------------

collapse = len(
    re.findall(
        r"is MlsIncomingReceiveResult\.Refused,\s*\n\s*MlsIncomingReceiveResult\.RecoveryNotReady,\s*\n\s*->",
        processor,
    )
)
if collapse != COLLAPSED_ARMS:
    failures.append(
        f"Refused+RecoveryNotReady shared arm: measured {collapse}, pins {COLLAPSED_ARMS}. "
        "If they were split, a fork label may now be distinguishable - update the page."
    )


# --- 3. refusal members: three, none a fork --------------------------------

refusal = re.search(r"internal sealed interface MlsAtomicCommitRefusal.*?\n\}", atomic, re.S)
if refusal is None:
    failures.append("MlsAtomicCommitRefusal is gone; re-derive REFUSAL_MEMBERS")
    refusal_members: list[str] = []
else:
    refusal_members = re.findall(r"data (?:class|object) (\w+)", refusal.group(0))
if len(refusal_members) != REFUSAL_MEMBERS:
    failures.append(
        f"MlsAtomicCommitRefusal members: measured {len(refusal_members)} ({refusal_members}), "
        f"pins {REFUSAL_MEMBERS}"
    )


# --- 4. the fork carriers exist and are never produced --------------------

adapter_error_block = re.search(r"public sealed interface MlsAdapterError.*?\n\}", adapter, re.S)
if adapter_error_block is None:
    failures.append("MlsAdapterError is gone; re-derive ADAPTER_ERRORS")
    adapter_errors: list[str] = []
else:
    adapter_errors = re.findall(r"data object (\w+)", adapter_error_block.group(0))
if len(adapter_errors) != ADAPTER_ERRORS:
    failures.append(
        f"MlsAdapterError members: measured {len(adapter_errors)}, pins {ADAPTER_ERRORS}"
    )


def production_sites() -> int:
    """Count places that *construct* a fork verdict, not places that declare one."""
    hits = 0
    for base in (ROOT / "core", ROOT / "native"):
        if not base.is_dir():
            continue
        for f in base.rglob("*"):
            if not f.is_file() or f.suffix not in {".kt", ".rs"}:
                continue
            text = f.read_text(encoding="utf-8", errors="ignore")
            for line in text.splitlines():
                stripped = line.strip()
                # A declaration is `data object X`, an enum entry `X("code", ...)`, or prose.
                # `public data object` matters too: the prefix made one slip past once.
                if re.search(r"\bdata object \w+", stripped):
                    continue
                if re.match(r"^[A-Z][A-Za-z0-9]*\(", stripped) and stripped.endswith(("),", ")")):
                    continue
                    continue
                if re.search(r"\bForkSuspected\b", stripped):
                    hits += 1
                if re.search(r"\bDeliveryOrderConflict\b", stripped):
                    hits += 1
    return hits


produced = production_sites()
if produced != PRODUCTION_SITES:
    failures.append(
        f"fork verdict production sites: measured {produced}, pins {PRODUCTION_SITES}. "
        "If a fork is now detected, the box may be closable - update the page and the box."
    )

# The three declarations must still exist, or this page's premise is stale.
declared = 0
for src in (adapter, diag):
    declared += len(re.findall(r"data object ForkSuspected", src))
    declared += len(re.findall(r"ForkSuspected\(\"fork_suspected\"\)", src))
declared += len(re.findall(r"data object DeliveryOrderConflict", adapter))
if declared != DEAD_FORK_CARRIERS:
    failures.append(
        f"declared fork carriers: measured {declared}, pins {DEAD_FORK_CARRIERS}"
    )


# --- 5. the page must keep declaring the gap ------------------------------

if page:
    if GAP_MARK not in page:
        failures.append(f"page does not record the gap: expected marker {GAP_MARK!r}")

    if re.search(r"\bP04-060\b[^\n]*\bCLOSED\b", page):
        failures.append("page claims P04-060 is CLOSED while nothing labels a fork")

    # It must say the label is missing, in words, not only by omission.
    if "It is not\n**labelled**" not in page and "not **labelled**" not in page:
        failures.append("page does not state that the row is not labelled")

    for figure in (RESULT_TYPES, COLLAPSED_ARMS, ADAPTER_ERRORS, REFUSAL_MEMBERS):
        if f"**{figure}**" not in page:
            failures.append(f"page never states the measured figure {figure}")

if roadmap:
    if not re.search(r"^- \[ \] \*\*P04-060", roadmap, re.M):
        failures.append("roadmap no longer has P04-060 open; if it closed, delete this gate")


if failures:
    print("FAIL: P04-060 unresolved-fork incoming behaviour")
    for f in failures:
        print(f"  - {f}")
    sys.exit(1)

print(
    "PASS: P04-060 unresolved-fork incoming behaviour - "
    f"{RESULT_TYPES} result types, {COLLAPSED_ARMS} shared arm, "
    f"{DEAD_FORK_CARRIERS} fork carriers declared and {PRODUCTION_SITES} produced "
    "(kept sealed, never labelled)"
)
