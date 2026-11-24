#!/usr/bin/env python3
"""P04-034 - leaf credential pins must not accept another group or a replaced device.

The box asks for two refusals:

  1. a pin from another group is not accepted
  2. a pin from a replaced device is not accepted

Only the second one is implemented. The first one cannot be implemented by the
type that carries the pin, because that type has no group field at all. This gate
measures both halves rather than asserting the box is done.

Figures pinned here (all verified against the tree):
  LEAF_FIELDS          4  - MlsCommittedLeaf: accountId, deviceId, keyVersion,
                            signingKeyFingerprint. No groupId, no conversationId.
  RECORD_FIELDS        4  - DeviceKeyRecord: the same four. Also no group.
  GROUP_REFS_IN_PIN    0  - the pin chain (DeviceKeyHistory, KeyHistoryLedger,
                            KeyHistoryRepository) names no group at all.
  LEDGER_KEYED_BY      2  - the ledger keys a checkpoint by accountId + deviceId.
  ACTIVE_ONLY          2  - one guard rejecting >1 active row per identity, and the
                            filter that keeps only Active rows.
  LIFECYCLES_REFUSED   4  - PendingApproval, Revoked, Replaced, LegacyOnly.
  FAIL_CLOSED_TESTS    2  - the two Kotlin tests that hold half two.
  PERSISTED            1  - KeyHistoryStorage port + persistIfAccepted write.

Exit code is non-zero when a figure moves, when the group-refusal half silently
starts being claimed, or when the page stops recording the gap.
"""

from __future__ import annotations

import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent

LEAF = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsCommittedLeafSet.kt"
RECORD = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/DeviceKeyHistory.kt"
LEDGER = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/KeyHistoryLedger.kt"
REPO = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/KeyHistoryRepository.kt"
TEST = ROOT / "core/data/src/commonTest/kotlin/com/metoly/metochat/core/data/e2ee/MlsCommittedLeafSetTest.kt"
PAGE = ROOT / "docs/security/mls-leaf-credential-pins.md"
ROADMAP = ROOT / "MetoChat_E2EE_Remediation_Roadmap.md"

# --- the figures -----------------------------------------------------------

LEAF_FIELDS = 4
RECORD_FIELDS = 4
GROUP_REFS_IN_PIN = 0
LEDGER_KEYED_BY = 2
ACTIVE_ONLY = 2
LIFECYCLES_REFUSED = 4
FAIL_CLOSED_TESTS = 2
PERSISTED = 1

# The sentence that keeps the box honest while half of it is unimplemented.
GAP_MARK = "refuses a replaced device but cannot refuse another group"

failures: list[str] = []


def read(path: pathlib.Path) -> str:
    if not path.is_file():
        failures.append(f"missing file: {path.relative_to(ROOT)}")
        return ""
    return path.read_text(encoding="utf-8")


def check(label: str, actual: object, expected: object) -> None:
    if actual != expected:
        failures.append(f"{label}: measured {actual!r}, page/gate pins {expected!r}")


leaf_src = read(LEAF)
record_src = read(RECORD)
ledger_src = read(LEDGER)
repo_src = read(REPO)
test_src = read(TEST)
page_src = read(PAGE)
roadmap_src = read(ROADMAP)


# --- 1. the pin type carries no group --------------------------------------

def data_class_fields(src: str, name: str) -> list[str]:
    """Field names of `internal data class <name>( ... )`, one per line."""
    m = re.search(rf"internal data class {name}\((.*?)\n\)", src, re.S)
    if not m:
        return []
    return re.findall(r"^\s*val (\w+):", m.group(1), re.M)


leaf_fields = data_class_fields(leaf_src, "MlsCommittedLeaf")
check("MlsCommittedLeaf field count", len(leaf_fields), LEAF_FIELDS)
check(
    "MlsCommittedLeaf fields",
    leaf_fields,
    ["accountId", "deviceId", "keyVersion", "signingKeyFingerprint"],
)

record_fields = data_class_fields(record_src, "DeviceKeyRecord")
check("DeviceKeyRecord field count", len(record_fields), RECORD_FIELDS)


# --- 2. nothing in the pin chain names a group -----------------------------

pin_chain = ledger_src + record_src + repo_src
group_refs = len(re.findall(r"\bgroupId\b|\bconversationId\b", pin_chain))
check("group references in the pin chain", group_refs, GROUP_REFS_IN_PIN)


# --- 3. the ledger is keyed by account+device, so a pin is shareable ------

key_fn = re.search(r"\bfun key\(([^)]*)\)", ledger_src)
if key_fn is None:
    failures.append("KeyHistoryLedger: the key() function is gone; re-derive LEDGER_KEYED_BY")
    ledger_arity = 0
else:
    ledger_arity = len([p for p in key_fn.group(1).split(",") if p.strip()])
check("ledger key arity (account + device)", ledger_arity, LEDGER_KEYED_BY)


# --- 4. a replaced device is refused --------------------------------------

active_filter = len(re.findall(r"lifecycle == DeviceLifecycle\.Active", leaf_src))
check("Active-only filter sites", active_filter, ACTIVE_ONLY)

refused = set(re.findall(r"DeviceLifecycle\.(\w+)", test_src))
# The test enumerates four non-active lifecycles; Active rows appear too.
non_active = refused - {"Active"}
check("non-active lifecycles exercised by the Kotlin test", len(non_active), LIFECYCLES_REFUSED)
check(
    "non-active lifecycle names",
    sorted(non_active),
    ["LegacyOnly", "PendingApproval", "Replaced", "Revoked"],
)

fail_closed = re.findall(r"fun (\w*[Ff]ail\w*|\w*(?:Replaced|Fingerprint)\w*)\(\)", test_src)
check("fail-closed Kotlin tests holding half two", len(fail_closed), FAIL_CLOSED_TESTS)


# --- 5. pins actually persist ---------------------------------------------

storage_port = len(re.findall(r"internal interface KeyHistoryStorage", repo_src))
persist_write = len(re.findall(r"storage\.write\(", repo_src))
check("KeyHistoryStorage port", storage_port, PERSISTED)
if persist_write < 1:
    failures.append("KeyHistoryRepository: persistIfAccepted no longer writes; P04-034 'persist' is unproven")

# The stale comment that says the store is in memory must be gone, because it is
# no longer true and a reader would believe it over the code.
if "The store is in memory on purpose" in ledger_src:
    failures.append(
        "KeyHistoryLedger still says the store is in memory, but KeyHistoryStorage persists it"
    )


# --- 6. the page must record the half that is missing ---------------------

if page_src:
    if GAP_MARK not in page_src:
        failures.append(
            f"page does not record the gap: expected marker {GAP_MARK!r}"
        )
    for figure, caption in (
        (LEAF_FIELDS, "pin fields"),
        (LIFECYCLES_REFUSED, "refused lifecycles"),
        (FAIL_CLOSED_TESTS, "fail-closed tests"),
    ):
        if f"**{figure}**" not in page_src and f"`{figure}`" not in page_src:
            failures.append(f"page never states the figure {figure} ({caption})")

    # The page must not claim the box is closed while half of it is not.
    if re.search(r"\bP04-034\b[^\n]*\bCLOSED\b", page_src):
        failures.append("page claims P04-034 is CLOSED while the group half is unimplemented")

    # The page must name the reason the group half cannot be built.
    if "has no group field" not in page_src:
        failures.append("page does not say why the group half cannot be implemented as-is")

if roadmap_src:
    if not re.search(r"^- \[ \] \*\*P04-034", roadmap_src, re.M):
        failures.append("roadmap no longer has P04-034 open; if it closed, delete this gate")


if failures:
    print("FAIL: P04-034 leaf credential pins")
    for f in failures:
        print(f"  - {f}")
    sys.exit(1)

print(
    "PASS: P04-034 leaf credential pins - "
    f"replaced device refused ({LIFECYCLES_REFUSED} lifecycles, {FAIL_CLOSED_TESTS} tests), "
    f"another group NOT refused ({GROUP_REFS_IN_PIN} group refs in the pin chain)"
)
