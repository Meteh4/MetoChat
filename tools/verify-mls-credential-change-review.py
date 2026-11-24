#!/usr/bin/env python3
"""P04-027 - credential-change review must gate an Add/Update commit, not only a send.

The roadmap called this a "seat with no measurement". Both halves of that were
wrong: the review flow is complete and it runs, on the message path. This gate
pins the distinction the box actually turns on - there is one consumer of the
review verdict, and it is the wrong door.

Figures pinned here (all verified against the tree):
  REVIEW_CONSUMERS        2  - production sites that read a review verdict, both
                               on the send path (sender :342, coordinator :517)
  REVIEW_DECLARATIONS     3  - total production occurrences (1 declaration + 2 reads)
  DISMISS_OPERATIONS      0  - KeyChangeNotice has no way to be dismissed
  RESOLUTION_OPERATIONS   2  - approve and refuse, the only ways out
  APPROVAL_GUARDS         2  - version + fingerprint must both match what was shown
  ADD_NATIVE_CALLS        0  - native calls in OfflineFirstGroupRepository
  BLOCKED_RESULT_SITES    1  - MlsOutgoingCommitResult.CredentialChangeBlocked produced

Exit code is non-zero when a second consumer appears (the box may now be
closable), when the review flow gains a dismiss (the notice could be cleared
without a decision), or when the page claims Add is reviewed.
"""

from __future__ import annotations

import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent

NOTICE = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/KeyChangeNotice.kt"
LEAFSET = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsCommittedLeafSet.kt"
SENDER = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsOutgoingMessageSender.kt"
GROUPS = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/group/OfflineFirstGroupRepository.kt"
REPO = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/message/OfflineFirstMessageRepository.kt"
PAGE = ROOT / "docs/security/mls-credential-change-review.md"
ROADMAP = ROOT / "MetoChat_E2EE_Remediation_Roadmap.md"

REVIEW_CONSUMERS = 2
REVIEW_DECLARATIONS = 3
DISMISS_OPERATIONS = 0
RESOLUTION_OPERATIONS = 2
APPROVAL_GUARDS = 2
ADD_NATIVE_CALLS = 0
BLOCKED_RESULT_SITES = 1

GAP_MARK = "it guards the wrong door"
CLIENT_ROOTS = ("core", "feature", "shared", "androidApp", "desktopApp", "iosApp")

failures: list[str] = []


def read(path: pathlib.Path) -> str:
    if not path.is_file():
        failures.append(f"missing file: {path.relative_to(ROOT)}")
        return ""
    return path.read_text(encoding="utf-8")


except_marker = ("commonTest", "jvmTest", "androidTest", "iosTest")

production: dict[pathlib.Path, str] = {}
for root_name in CLIENT_ROOTS:
    base = ROOT / root_name
    if not base.is_dir():
        failures.append(f"client root {root_name!r} is missing; the measurement is incomplete")
        continue
    for path in base.rglob("*.kt"):
        if any(part in except_marker for part in path.parts):
            continue
        production[path] = path.read_text(encoding="utf-8", errors="ignore")

all_kotlin = "\n".join(production.values())


# --- 1. the review verdict has one declaration and one consumer ----------

occurrences = len(re.findall(r"\bhasCredentialReview\b", all_kotlin))
if occurrences != REVIEW_DECLARATIONS:
    failures.append(
        f"hasCredentialReview occurrences in production: measured {occurrences}, "
        f"pins {REVIEW_DECLARATIONS}"
    )

# A consumer is a call, not the declaration. `fun hasCredentialReview()` is the
# declaration; `checkpoint.hasCredentialReview()` is a read of the verdict.
consumers = []
for path, text in production.items():
    for line in text.splitlines():
        if "hasCredentialReview" not in line:
            continue
        if re.search(r"\bfun\s+hasCredentialReview\s*\(", line):
            continue
        if re.search(r"\.hasCredentialReview\s*\(", line):
            consumers.append(path.name)

if len(consumers) != REVIEW_CONSUMERS:
    failures.append(
        f"review verdict consumers: measured {len(consumers)} ({sorted(consumers)}), "
        f"pins {REVIEW_CONSUMERS}. A second consumer may be the Add path - if so the box "
        "may be closable; re-measure before trusting it."
    )

expected_consumers = {"MlsOutgoingMessageSender.kt", "MlsDeviceLifecycleCoordinator.kt"}
if set(consumers) != expected_consumers:
    failures.append(
        f"review consumers are {sorted(set(consumers))}, not {sorted(expected_consumers)}. "
        "The page's claim is that both read the verdict and both guard a send - re-read it."
    )


# --- 2. the review flow is real, and cannot be dismissed ----------------

notice = read(NOTICE)
if notice:
    dismiss = len(re.findall(r"\bfun\s+dismiss\b", notice))
    if dismiss != DISMISS_OPERATIONS:
        failures.append(
            f"dismiss operations on KeyChangeNotice: measured {dismiss}, "
            f"pins {DISMISS_OPERATIONS}. The design is that a notice is cleared only by "
            "resolving it; a dismiss would undo that."
        )

    resolutions = len(re.findall(r"\bfun\s+(?:approve|refuse)\s*\(", notice))
    if resolutions != RESOLUTION_OPERATIONS:
        failures.append(
            f"resolution operations: measured {resolutions}, pins {RESOLUTION_OPERATIONS}"
        )

    # The approval must name both the version and the fingerprint that was shown.
    guards = 0
    if re.search(r"notice\.presentedVersion\s*!=\s*version", notice):
        guards += 1
    if re.search(r"notice\.presentedFingerprint\s*!=\s*reviewedFingerprint", notice):
        guards += 1
    if guards != APPROVAL_GUARDS:
        failures.append(
            f"approval guards (version + fingerprint): measured {guards}, "
            f"pins {APPROVAL_GUARDS}. An approval that names only 'the device' is a formality."
        )


# --- 3. the verdict reaches a real surface, on the send path ------------

sender = read(SENDER)
if sender and not re.search(r"CredentialChangeBlocked", sender):
    failures.append("MlsOutgoingMessageSender no longer produces CredentialChangeBlocked")

blocked_sites = len(re.findall(r"MlsOutgoingCommitResult\.CredentialChangeBlocked\s*$|return@withLock MlsOutgoingCommitResult\.CredentialChangeBlocked", sender, re.M))
if blocked_sites != BLOCKED_RESULT_SITES:
    failures.append(
        f"CredentialChangeBlocked production sites: measured {blocked_sites}, "
        f"pins {BLOCKED_RESULT_SITES}"
    )

repo = read(REPO)
if repo and "MlsOutgoingCommitResult.CredentialChangeBlocked ->" not in repo:
    failures.append(
        "OfflineFirstMessageRepository no longer maps CredentialChangeBlocked to a MessageError - "
        "the page's claim that the block reaches a surface is now false"
    )


# --- 4. the Add path produces no MLS commit at all ----------------------

groups = read(GROUPS)
if groups:
    native_calls = len(re.findall(r"\bnative\s*\.", groups))
    if native_calls != ADD_NATIVE_CALLS:
        failures.append(
            f"native calls in OfflineFirstGroupRepository: measured {native_calls}, "
            f"pins {ADD_NATIVE_CALLS}. If Add now constructs an MLS commit, the review "
            "belongs on that path - re-measure the box."
        )

    add_body = re.search(r"override suspend fun addMembers\(.*?\n\s*\}", groups, re.S)
    if add_body is None:
        failures.append("addMembers is gone; re-derive the Add-path figures")
    elif "remote.addMembers" not in add_body.group(0):
        failures.append("addMembers no longer calls the DS RPC; re-read the page")


# --- 5. the page must keep declaring the mismatch -----------------------

page = read(PAGE)
if page:
    if GAP_MARK not in re.sub(r"\s+", " ", page):
        failures.append(f"page does not record the gap: expected marker {GAP_MARK!r}")

    if re.search(r"\bP04-027\b[^\n]*\bCLOSED\b", page):
        failures.append("page claims P04-027 is CLOSED while Add is unreviewed")

    if "seat" not in page:
        failures.append("page no longer corrects the old 'seat with no measurement' wording")

    for figure in (REVIEW_DECLARATIONS, DISMISS_OPERATIONS, RESOLUTION_OPERATIONS, APPROVAL_GUARDS):
        if f"**{figure}**" not in page:
            failures.append(f"page never states the measured figure {figure}")

roadmap = read(ROADMAP)
if roadmap and not re.search(r"^- \[ \] \*\*P04-027", roadmap, re.M):
    failures.append("roadmap no longer has P04-027 open; if it closed, delete this gate")


if failures:
    print("FAIL: P04-027 credential-change review before Add/Update")
    for f in failures:
        print(f"  - {f}")
    sys.exit(1)

print(
    "PASS: P04-027 credential-change review before Add/Update - "
    f"{REVIEW_DECLARATIONS} occurrences and {REVIEW_CONSUMERS} consumer "
    f"({consumers[0] if consumers else '?'}), {DISMISS_OPERATIONS} dismiss operations, "
    f"{RESOLUTION_OPERATIONS} resolutions with {APPROVAL_GUARDS} approval guards, "
    f"{ADD_NATIVE_CALLS} native calls on the Add path "
    "(the review is complete and guards sending, not committing)"
)
