#!/usr/bin/env python3
"""P04-060: keep incoming ciphertext sealed and measure group-level fork reporting.

This gate deliberately does not claim message-row labelling or complete recovery. It verifies the
existing sealed receive path plus the durable group-level incident warning, and keeps P04-060 open
until the row-level behavior and controlled validation exist.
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
COORDINATOR = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt"
DEVICE_SCREEN = ROOT / "feature/profile/impl/src/commonMain/kotlin/com/metoly/metochat/feature/profile/impl/ui/devices/DevicesScreen.kt"
PAGE = ROOT / "docs/security/mls-unresolved-fork-incoming-behavior.md"
ROADMAP = ROOT / "MetoChat_E2EE_Remediation_Roadmap.md"

EXPECTED = {
    "result_types": 4,
    "collapsed_arms": 1,
    "adapter_errors": 14,
    "declared_carriers": 3,
    "production_references": 8,
    "refusal_members": 3,
    "message_label_seats": 0,
    "durable_writes": 1,
    "ui_renderers": 1,
}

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
coordinator = read(COORDINATOR)
screen = read(DEVICE_SCREEN)
page = read(PAGE)
roadmap = read(ROADMAP)

def block(text: str, pattern: str, name: str) -> str:
    match = re.search(pattern, text, re.S)
    if match is None:
        failures.append(f"could not locate {name}; re-derive the measured shape")
        return ""
    return match.group(0)

incoming = block(atomic, r"internal sealed interface MlsIncomingReceiveResult.*?\n\}", "MlsIncomingReceiveResult")
result_types = len(re.findall(r"data (?:class|object) (\w+)", incoming))
label_seats = len(re.findall(r"data (?:class|object) \w*(?:Fork|Conflict)\w*", incoming))
if result_types != EXPECTED["result_types"]:
    failures.append(f"incoming result types: measured {result_types}, pins {EXPECTED['result_types']}")
if label_seats != EXPECTED["message_label_seats"]:
    failures.append(f"message-row fork result members: measured {label_seats}, pins {EXPECTED['message_label_seats']}")

collapsed = len(re.findall(
    r"is MlsIncomingReceiveResult\.Refused,\s*\n\s*MlsIncomingReceiveResult\.RecoveryNotReady,\s*\n\s*->",
    processor,
))
if collapsed != EXPECTED["collapsed_arms"]:
    failures.append(f"shared Refused/RecoveryNotReady arms: measured {collapsed}, pins {EXPECTED['collapsed_arms']}")
if not re.search(
    r"if \(!lifecycle\.synchronizeAcceptedEvents\(row\.conversationId\)\) \{\s*"
    r"// Membership catch-up is transient:.*?return keepSealed\(base, existing\)\s*\}",
    processor,
    re.S,
):
    failures.append("incoming catch-up refusal no longer keeps the message sealed")

adapter_block = block(adapter, r"public sealed interface MlsAdapterError.*?\n\}", "MlsAdapterError")
errors = len(re.findall(r"data object (\w+)", adapter_block))
refusal_block = block(atomic, r"internal sealed interface MlsAtomicCommitRefusal.*?\n\}", "MlsAtomicCommitRefusal")
refusals = len(re.findall(r"data (?:class|object) (\w+)", refusal_block))
carriers = (
    len(re.findall(r"data object ForkSuspected", adapter))
    + len(re.findall(r"ForkSuspected\(\"fork_suspected\"\)", diag))
    + len(re.findall(r"data object DeliveryOrderConflict", adapter))
)
# References intentionally include production construction, result handling, and diagnostic sites;
# declarations are excluded so vocabulary alone cannot masquerade as an implementation.
production_refs = 0
for source in (coordinator, read(ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsRemoteRejection.kt")):
    production_refs += len(re.findall(r"\b(?:ForkSuspected|DeliveryOrderConflict)\b", source))
production_refs -= len(re.findall(r"data class ForkSuspected|data object ForkSuspected|data object DeliveryOrderConflict", coordinator))
if errors != EXPECTED["adapter_errors"]:
    failures.append(f"MlsAdapterError members: measured {errors}, pins {EXPECTED['adapter_errors']}")
if refusals != EXPECTED["refusal_members"]:
    failures.append(f"MlsAtomicCommitRefusal members: measured {refusals}, pins {EXPECTED['refusal_members']}")
if carriers != EXPECTED["declared_carriers"]:
    failures.append(f"declared fork carriers: measured {carriers}, pins {EXPECTED['declared_carriers']}")
if production_refs != EXPECTED["production_references"]:
    failures.append(f"production fork-verdict references: measured {production_refs}, pins {EXPECTED['production_references']}")

durable_writes = len(re.findall(r"\bselfUpdateSchedules\.recordForkIncident\s*\(", coordinator))
ui_renderers = len(re.findall(r"state\.mlsForkIncidents\.orEmpty\(\)\.forEach", screen))
if durable_writes != EXPECTED["durable_writes"]:
    failures.append(f"protected incident write sites: measured {durable_writes}, pins {EXPECTED['durable_writes']}")
if ui_renderers != EXPECTED["ui_renderers"]:
    failures.append(f"Devices incident renderers: measured {ui_renderers}, pins {EXPECTED['ui_renderers']}")

if "The incoming row is not dropped. It is kept sealed" not in page:
    failures.append("page must state that incoming rows are kept sealed, not dropped")
if "not yet labelled" not in page:
    failures.append("page must disclose that the message row is not yet labelled")
if "**Box:** P04-060 — **OPEN / PARTIAL**" not in page:
    failures.append("page must keep P04-060 OPEN / PARTIAL")
for count in (*EXPECTED.values(),):
    if f"**{count}**" not in page:
        failures.append(f"page omits a measured figure {count}")
if not re.search(r"^- \[ \] \*\*P04-060", roadmap, re.M):
    failures.append("roadmap no longer keeps P04-060 open")

if failures:
    print("FAIL: P04-060 incoming fork behavior")
    for failure in failures:
        print(f"  - {failure}")
    sys.exit(1)

print(
    "PASS: P04-060 remains OPEN / PARTIAL - "
    f"{result_types} result types, sealed receive arm {collapsed}, "
    f"fork references {production_refs}, durable/UI incidents {durable_writes}/{ui_renderers}, "
    "message-specific label and controlled fork evidence still absent"
)
