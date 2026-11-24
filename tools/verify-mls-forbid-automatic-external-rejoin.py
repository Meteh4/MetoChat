#!/usr/bin/env python3
"""P04-065 - automatic external rejoin must be forbidden, and recovery must be explicit.

P04-064 now supplies one explicit, user-confirmed rejected-Commit recovery action.
It does not use GroupInfo or perform an external rejoin. This gate measures that
separation and keeps P04-065 open while the GroupInfo recovery/validation path is absent.

Figures pinned here (all verified against the tree):
  RUST_GROUPINFO            0  - the protocol object, in native/mls-core
  RUST_EXTERNAL_JOIN        0  - external join APIs, including OpenMLS external_commit_builder
  ENTRY_PATHS               2  - new_from_welcome and process_message, and no third
  KOTLIN_MLS_GROUPINFO      0  - MLS GroupInfo carriers in Kotlin
  UI_GROUPS_SCREENS        12  - GroupInfoScreen/Route, which are NOT the protocol object
  UI_RECOVERY_ACTIONS       1  - explicit rejected-Commit recovery action declaration
  UI_RECOVERY_BUTTONS       1  - Devices screen action dispatch
  UI_RECOVERY_HANDLERS      1  - ViewModel starts only after confirmation
  REFUSAL_MEMBERS           3  - MlsAtomicCommitRefusal members
  ABORT_SITES               5  - AtomicCommitAbort raises

Exit code is non-zero if GroupInfo/external-join capability appears without
re-derived pins, the measured explicit action is removed or bypasses confirmation,
or the evidence page overstates the P04-064 action as an external-rejoin recovery.
"""

from __future__ import annotations

import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent

NATIVE = ROOT / "native/mls-core/src"
ATOMIC = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsAtomicCommit.kt"
PAGE = ROOT / "docs/security/mls-forbid-automatic-external-rejoin.md"
ROADMAP = ROOT / "MetoChat_E2EE_Remediation_Roadmap.md"

RUST_GROUPINFO = 0
RUST_EXTERNAL_JOIN = 0
ENTRY_PATHS = 2
KOTLIN_MLS_GROUPINFO = 0
UI_GROUPS_SCREENS = 12
UI_RECOVERY_ACTIONS = 1
UI_RECOVERY_BUTTONS = 1
UI_RECOVERY_HANDLERS = 1
REFUSAL_MEMBERS = 3
ABORT_SITES = 5

GAP_MARK = "does not use"
CLIENT_ROOTS = ("core", "feature", "shared", "androidApp", "desktopApp", "iosApp")

failures: list[str] = []


def read(path: pathlib.Path) -> str:
    if not path.is_file():
        failures.append(f"missing file: {path.relative_to(ROOT)}")
        return ""
    return path.read_text(encoding="utf-8")


# --- 1. the native crate has no external-join capability ------------------

rust_files = sorted(NATIVE.rglob("*.rs")) if NATIVE.is_dir() else []
if not rust_files:
    failures.append("native/mls-core/src holds no Rust sources; the measurement is empty")
rust = "\n".join(f.read_text(encoding="utf-8", errors="ignore") for f in rust_files)

grep_gi = len(re.findall(r"\bGroupInfo\b", rust))
if grep_gi != RUST_GROUPINFO:
    failures.append(
        f"GroupInfo in native/mls-core: measured {grep_gi}, pins {RUST_GROUPINFO}. "
        "An external join needs a GroupInfo; if one now reaches the crate, this box "
        "may be genuinely closable - or the guard it asks for is now needed."
    )

external = 0
for symbol in (
    "new_from_group_info",
    "StagedExternalJoin",
    "external_commit",
    "external_commit_builder",
    "join_by_external_commit",
    "ExternalAdd",
):
    external += len(re.findall(r"\b" + symbol + r"\b", rust))
if external != RUST_EXTERNAL_JOIN:
    failures.append(
        f"external-join symbols in native/mls-core: measured {external}, pins {RUST_EXTERNAL_JOIN}"
    )

# The two legitimate entry points, and no third.
entries = 0
if "StagedWelcome::new_from_welcome" in rust:
    entries += 1
if re.search(r"\.process_message\(", rust):
    entries += 1
if entries != ENTRY_PATHS:
    failures.append(
        f"group entry paths: measured {entries}, pins {ENTRY_PATHS} "
        "(new_from_welcome and process_message)"
    )


# --- 2. no MLS GroupInfo exists; P04-064 supplies a different recovery path ---

if not any((ROOT / r).is_dir() for r in CLIENT_ROOTS):
    failures.append("no client source roots found; the measurement is incomplete")

kotlin = "\n".join(
    p.read_text(encoding="utf-8", errors="ignore")
    for r in CLIENT_ROOTS
    if (ROOT / r).is_dir()
    for p in (ROOT / r).rglob("*.kt")
)

mls_gi = len(
    re.findall(r"\bmlsGroupInfo\b|\bMlsGroupInfo\b|newFromGroupInfo|externalJoin", kotlin)
)
if mls_gi != KOTLIN_MLS_GROUPINFO:
    failures.append(
        f"Kotlin MLS GroupInfo carriers: measured {mls_gi}, pins {KOTLIN_MLS_GROUPINFO}"
    )

# These are UI screens. Pinning them keeps the page's disclaimer honest: the
# number is real, and it is not evidence of anything on this page.
screens = len(re.findall(r"\bGroupInfoScreen\b|\bGroupInfoRoute\b", kotlin))
if screens != UI_GROUPS_SCREENS:
    failures.append(
        f"GroupInfoScreen/Route occurrences: measured {screens}, pins {UI_GROUPS_SCREENS}. "
        "If this changed, re-read the page's note about the name collision."
    )

contract = read(ROOT / "feature/profile/impl/src/commonMain/kotlin/com/metoly/metochat/feature/profile/impl/ui/devices/DevicesContract.kt")
screen = read(ROOT / "feature/profile/impl/src/commonMain/kotlin/com/metoly/metochat/feature/profile/impl/ui/devices/DevicesScreen.kt")
view_model = read(ROOT / "feature/profile/impl/src/commonMain/kotlin/com/metoly/metochat/feature/profile/impl/ui/devices/DevicesViewModel.kt")
action = "RecoverRejectedMlsCommitsClicked"
actions = len(re.findall(rf"(?m)^\s*data object {action}\s*:", contract))
buttons = len(re.findall(rf"onAction\(DevicesAction\.{action}\)", screen))
handlers = len(
    re.findall(rf"DevicesAction\.{action}\s*->\s*askToRecoverMlsGroups\(\)", view_model)
)
confirmation = len(
    re.findall(
        r"DeviceRevocationConfirmation\.MlsCommitRecovery\s*->\s*recoverRejectedMlsCommits\(\)",
        view_model,
    )
)
if actions != UI_RECOVERY_ACTIONS:
    failures.append(f"explicit Devices recovery action declarations: measured {actions}, pins {UI_RECOVERY_ACTIONS}")
if buttons != UI_RECOVERY_BUTTONS:
    failures.append(f"UI recovery buttons: measured {buttons}, pins {UI_RECOVERY_BUTTONS}")
if handlers != UI_RECOVERY_HANDLERS or confirmation != 1:
    failures.append(
        f"confirmed recovery wiring: action handlers={handlers}, confirmation dispatch={confirmation}; "
        "expected one of each"
    )


# --- 3. the refusal path is specific and does not recover ----------------

atomic = read(ATOMIC)
refusal = re.search(r"internal sealed interface MlsAtomicCommitRefusal.*?\n\}", atomic, re.S)
if refusal is None:
    failures.append("MlsAtomicCommitRefusal is gone; re-derive REFUSAL_MEMBERS")
    members: list[str] = []
else:
    members = re.findall(r"data (?:class|object) (\w+)", refusal.group(0))
if len(members) != REFUSAL_MEMBERS:
    failures.append(
        f"MlsAtomicCommitRefusal members: measured {len(members)} ({members}), "
        f"pins {REFUSAL_MEMBERS}"
    )

aborts = len(re.findall(r"AtomicCommitAbort\(", atomic))
if aborts != ABORT_SITES:
    failures.append(f"AtomicCommitAbort raises: measured {aborts}, pins {ABORT_SITES}")


# --- 4. the page must distinguish explicit Commit recovery from GroupInfo rejoin ---

page = read(PAGE)
if page:
    normalized_page = re.sub(r"\s+", " ", page)
    if re.search(r"\*\*Box:\*\*\s*`P04-065\s+\[IMPL\]`\s+CLOSED", page):
        failures.append("evidence page marks P04-065 closed while GroupInfo validation is absent")
    if GAP_MARK not in normalized_page:
        failures.append(f"page does not record the separation: expected marker {GAP_MARK!r}")
    if "RecoverRejectedMlsCommitsClicked" not in page or "P04-064" not in page:
        failures.append("page does not identify the distinct P04-064 user-confirmed action")
    if "GroupInfo validation against local pins and authenticated commit history" not in normalized_page:
        failures.append("page does not state that GroupInfo pin/history validation is still missing")
    if "| explicit rejected-Commit recovery action | **1** |" not in page:
        failures.append("page does not state the measured explicit-action count")
    if "GroupInfoScreen" not in page:
        failures.append("page no longer disclaims the GroupInfoScreen name collision")
    for symbol in ("external_commit_builder", "join_by_external_commit"):
        if symbol not in page:
            failures.append(f"page no longer records the OpenMLS external-join API guard: {symbol}")
    if re.search(r"0 UI surfaces offer the user a way to repair a group", page):
        failures.append("page still claims that no UI recovery action exists")
    for figure in (UI_GROUPS_SCREENS, UI_RECOVERY_ACTIONS, REFUSAL_MEMBERS, ABORT_SITES):
        if f"**{figure}**" not in page:
            failures.append(f"page never states the measured figure {figure}")

roadmap = read(ROADMAP)
if roadmap and not re.search(r"^- \[ \] \*\*P04-065", roadmap, re.M):
    failures.append("roadmap no longer has P04-065 open; if it closed, delete this gate")


if failures:
    print("FAIL: P04-065 forbid automatic external rejoin")
    for f in failures:
        print(f"  - {f}")
    sys.exit(1)

print(
    "PASS: P04-065 external rejoin boundary - "
    f"{RUST_GROUPINFO} GroupInfo and {RUST_EXTERNAL_JOIN} external-join symbols in the crate, "
    f"{ENTRY_PATHS} legitimate group entry paths, {UI_RECOVERY_ACTIONS} explicit P04-064 action, "
    f"{UI_RECOVERY_BUTTONS} button and {UI_RECOVERY_HANDLERS} confirmed handler, "
    f"{UI_GROUPS_SCREENS} unrelated GroupInfo-named UI screens; P04-065 remains open for its own GroupInfo policy"
)
