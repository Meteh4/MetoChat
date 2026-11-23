#!/usr/bin/env python3
"""P04-058 / P04-059: measure partial echo integration without claiming completion.

ADR 0078 §2 decides a fork-recovery policy: compare epoch state out of band, then
`readd` for a small known divergent set or `reboot` otherwise, stopping after 2 failed
attempts. OpenMLS's `fork-resolution` feature is enabled.

The native echo primitive is now wired to publish a signature after a device applies an
exact DS-accepted Commit. The coordinator then reads peer echoes, authenticates them against
locally approved pins, and compares them with its own durable state. Authenticated same-epoch
divergence becomes a `ForkSuspected` result that makes catch-up fail closed, is recorded in the
protected vault so the block survives restart, and is counted on the Devices screen; missing or
rejected peers are `IncompleteEvidence`, never consistency. Nothing recovers yet (P04-059), and no
two-device run exists. The DS commit log remains a catch-up stream.

Figures pinned here:
  NATIVE_AUTHENTICATOR_READS       1  - used by the native fingerprint accessor
  NATIVE_FINGERPRINT_EXPORTS       1
  AUTHENTICATOR_PROBE_READS        2  - debug probe plus publication preflight
  AUTHENTICATOR_ECHO_PUBLISHERS    6  - declarations/call sites; one production path
  COMPARATOR_DEFINITIONS           1  - pure logic
  AUTHENTICATOR_ECHO_COMPARISONS   1  - production call, via MlsGroupStateForkAssessor
  FORK_SUSPECTED_FAIL_CLOSED       2  - catch-up arms that stop on an internal fork signal
  FORK_HELPERS                     2  - Kotlin readd/reboot calls, all through MlsForkRecoveryExecutor
  NATIVE_READD_STAGING             1  - native OpenMLS recover_fork_by_readding call (staged Commit)
  NATIVE_REBOOT                    1  - native OpenMLS reboot call (staged first Commit of the new group)
  NATIVE_FORK_REJOIN               1  - recipient Welcome join that replaces stale forked state
  AVAILABLE_EXECUTORS              0  - production executors that report themselves available
  COMMIT_LOG_RPC_CALLS             1  - get_mls_group_commit_events, the catch-up read
  STALE_CURSOR_SKIPS               1  - skips a stale event; does NOT surface divergence
  FORK_SUSPICION_RECORDS           1  - durable vault write of a ForkSuspected verdict
  FORK_SUSPICION_GATES             2  - catch-up / single-event entry points refusing on a record
  DIVERGENCE_SURFACED              1  - Devices screen render of the persisted verdict count
  RETRY_BOUND                      1  - durable 2-attempt bound reserved before each attempt
  FORK_FEATURE_ENABLED            1  - Cargo.toml
"""

from __future__ import annotations

import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent

NATIVE_AUTHENTICATOR_READS = 1
NATIVE_FINGERPRINT_EXPORTS = 1
AUTHENTICATOR_PROBE_READS = 2
CLIENT_AUTHENTICATOR_LITERALS = 0
AUTHENTICATOR_ECHO_PUBLISHERS = 6
COMPARATOR_DEFINITIONS = 1
AUTHENTICATOR_ECHO_COMPARISONS = 1
FORK_SUSPECTED_FAIL_CLOSED = 2
FORK_HELPERS = 2
NATIVE_READD_STAGING = 1
NATIVE_REBOOT = 1
NATIVE_FORK_REJOIN = 1
AVAILABLE_EXECUTORS = 0
COMMIT_LOG_RPC_CALLS = 1
STALE_CURSOR_SKIPS = 1
FORK_SUSPICION_RECORDS = 1
FORK_SUSPICION_GATES = 2
DIVERGENCE_SURFACED = 1
DEVICES_SCREEN = ROOT / "feature/profile/impl/src/commonMain/kotlin/com/metoly/metochat/feature/profile/impl/ui/devices/DevicesScreen.kt"
RETRY_BOUND = 1
RECOVERY = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsForkRecovery.kt"
FORK_FEATURE_ENABLED = 1
NATIVE_SEND = ROOT / "native/mls-core/src/send.rs"
NATIVE_ECHO = ROOT / "native/mls-core/src/group_state_echo.rs"
COORDINATOR = ROOT / "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt"

# `app/` does not exist in this tree. It was in this tuple from the start, which meant
# the scan skipped shared/, androidApp/, desktopApp/ and iosApp/ - four roots holding
# real UI code - and every "0" below rested on a partial read. Root list now matches
# the tree; a missing root is an error, not a silent skip.
CLIENT_ROOTS = ("core", "feature", "shared", "androidApp", "desktopApp", "iosApp")
APP_SUFFIXES = (".kt", ".java")
TEST_PATH_PARTS = (
    "/src/test/",
    "/src/commonTest/",
    "/src/androidTest/",
    "/src/androidUnitTest/",
    "/src/jvmTest/",
    "/src/iosTest/",
)
DOC_COMMENT = re.compile(r"^\s*(?:\*|//|/\*)")

failures: list[str] = []


def client_files() -> list[pathlib.Path]:
    out: list[pathlib.Path] = []
    for name in CLIENT_ROOTS:
        base = ROOT / name
        if not base.is_dir():
            failures.append(f"client root {name!r} is missing; the measurement is incomplete")
            continue
        for p in base.rglob("*"):
            normalized = f"/{p.as_posix()}/"
            if (
                p.is_file()
                and p.suffix in APP_SUFFIXES
                and not any(part in normalized for part in TEST_PATH_PARTS)
            ):
                out.append(p)
    return out


files = client_files()
if not files:
    failures.append("no client Kotlin sources found; the measurement has nothing to read")
    print("FAIL: P04-058/059 fork detection")
    for f in failures:
        print(f"  - {f}")
    sys.exit(1)

sources = {p: p.read_text(encoding="utf-8", errors="ignore") for p in files}
combined = "\n".join(sources.values())


# --- 1. fingerprint access exists, but no production echo/compare -------------

native_send = NATIVE_SEND.read_text(encoding="utf-8", errors="ignore") if NATIVE_SEND.is_file() else ""
coordinator = COORDINATOR.read_text(encoding="utf-8", errors="ignore") if COORDINATOR.is_file() else ""
native_reads = len(re.findall(r"\.epoch_authenticator\(\)", native_send))
native_exports = len(re.findall(r"(?m)^\s*pub fn group_epoch_authenticator_fingerprint\(", native_send))
probe_reads = len(re.findall(r"native\.currentEpochAuthenticatorFingerprint\(", coordinator))
if not NATIVE_ECHO.is_file():
    failures.append("native group-state echo primitive is missing")
else:
    native_echo = NATIVE_ECHO.read_text(encoding="utf-8", errors="ignore")
    if not re.search(
        r"echo\.epoch_authenticator_fingerprint\s*!=\s*expected_epoch_authenticator_fingerprint",
        native_echo,
    ):
        failures.append("native echo verification is not bound to the expected authenticator fingerprint")
if not re.search(
    r"pub fn verify_group_state_echo\([\s\S]*?expected_epoch_authenticator_fingerprint:\s*Vec<u8>",
    native_send,
):
    failures.append("native processor verify_group_state_echo omits the expected authenticator fingerprint")
if native_reads != NATIVE_AUTHENTICATOR_READS:
    failures.append(
        f"native epoch_authenticator reads: measured {native_reads}, pins {NATIVE_AUTHENTICATOR_READS}"
    )
if native_exports != NATIVE_FINGERPRINT_EXPORTS:
    failures.append(
        f"native epoch-authenticator fingerprint exports: measured {native_exports}, pins {NATIVE_FINGERPRINT_EXPORTS}"
    )
if probe_reads != AUTHENTICATOR_PROBE_READS:
    failures.append(
        f"debug-probe authenticator reads: measured {probe_reads}, pins {DEBUG_PROBE_READS}"
    )
client_authenticator_literals = len(re.findall(r"\bepoch_authenticator\b", combined))
if client_authenticator_literals != CLIENT_AUTHENTICATOR_LITERALS:
    failures.append(
        f"raw epoch_authenticator names in client sources: measured {client_authenticator_literals}, "
        f"pins {CLIENT_AUTHENTICATOR_LITERALS}; keep raw authenticator material native-only"
    )

echo_publishers = len(re.findall(r"(?i)publish\w*(?:EpochAuthenticator|GroupStateEcho)", combined))
comparator_definitions = len(
    re.findall(r"(?m)^\s*internal\s+object\s+MlsGroupStateEchoComparator\b", combined)
)
if comparator_definitions != COMPARATOR_DEFINITIONS:
    failures.append(
        f"pure echo comparator definitions: measured {comparator_definitions}, pins {COMPARATOR_DEFINITIONS}"
    )
if echo_publishers != AUTHENTICATOR_ECHO_PUBLISHERS:
    failures.append(
        f"authenticator echo publishers: measured {echo_publishers}, pins {AUTHENTICATOR_ECHO_PUBLISHERS}"
    )
echo_comparisons = len(
    re.findall(r"\bMlsGroupStateEchoComparator\s*\.\s*compare\s*\(", combined)
)
if echo_comparisons != AUTHENTICATOR_ECHO_COMPARISONS:
    failures.append(
        f"production echo-comparator calls: measured {echo_comparisons}, pins {AUTHENTICATOR_ECHO_COMPARISONS}"
    )
fail_closed = len(re.findall(r"\bis\s+MlsAcceptedGroupCommitResult\.ForkSuspected\b", coordinator))
if fail_closed != FORK_SUSPECTED_FAIL_CLOSED:
    failures.append(
        f"catch-up arms failing closed on ForkSuspected: measured {fail_closed}, pins {FORK_SUSPECTED_FAIL_CLOSED}"
    )


# --- 2. the two recovery helpers -------------------------------------------

helper_sites = 0
for text in sources.values():
    for line in text.splitlines():
        if DOC_COMMENT.match(line):
            continue
        if re.search(r"\.(readd|reboot)\s*\(", line):
            helper_sites += 1
if helper_sites != FORK_HELPERS:
    failures.append(
        f"`readd`/`reboot` call sites: measured {helper_sites}, pins {FORK_HELPERS}. "
        "ADR 0078 §2 names these as the recovery procedure."
    )


# --- 3. does any client read the DS commit log? ----------------------------

# The log IS read - but only to catch up. `get_mls_group_commit_events` is a real
# RPC (MlsDeviceDirectorySource.kt:515) and `loadGroupCommitEventPage` calls it. That
# is P03-049's catch-up path: read the log, apply what you missed, advance the cursor.
#
# P04-058 asks for something else: compare the local epoch/confirmation state against
# that log to notice that two devices merged DIFFERENT commits at the same epoch.
# Reading the log to advance is not comparing it to detect a fork.
log_reads = sum(
    1
    for text in sources.values()
    for line in text.splitlines()
    if line.strip().startswith('"get_mls_group_commit_events"')
)
if log_reads != COMMIT_LOG_RPC_CALLS:
    failures.append(
        f"`get_mls_group_commit_events` RPC call sites: measured {log_reads}, "
        f"pins {COMMIT_LOG_RPC_CALLS} (the catch-up path, P03-049)."
    )

# There is exactly one place that compares the local epoch to a log event's claimed
# prior epoch: MlsDeviceLifecycleCoordinator.kt:920. It is a staleness skip inside the
# catch-up loop - a later event in the same page that claims an epoch behind local is
# stepped over so the cursor can advance. The surrounding comment says plainly that
# "advancing this DS cursor does not advance MLS". It never reports a disagreement.
stale_skips = sum(
    1
    for text in sources.values()
    for line in text.splitlines()
    if re.search(r"claimedPriorEpoch\s*[<>]=?\s*localEpoch", line)
)
if stale_skips != STALE_CURSOR_SKIPS:
    failures.append(
        f"stale-cursor skips: measured {stale_skips}, pins {STALE_CURSOR_SKIPS}. "
        "This is the closest thing in the tree to a divergence check; if it grew a "
        "second site, re-read both before trusting this gate."
    )

# The page quotes this line verbatim to argue that it is a skip and not a report, so
# the exact operator is part of the claim. `<=` would mean "an event claiming the
# epoch I already hold is also stale", which is a different (and wrong) rule.
STALE_EXACT = "claimedPriorEpoch < localEpoch"
exact = sum(1 for text in sources.values() for line in text.splitlines() if STALE_EXACT in line)
if exact != 1:
    failures.append(
        f"`{STALE_EXACT}` appears {exact} times; the page quotes it verbatim as the one "
        "staleness skip. If the operator changed, the page is now misquoting the tree."
    )

# Surfacing means the verdict outlives the call that found it and reaches a person: a durable
# record, entry points that refuse on it, and a screen that renders it. Vocabulary alone counts
# for nothing - each figure is a call site, not a type name.
records = len(re.findall(r"\bforkSuspicions\.record\(", coordinator))
if records != FORK_SUSPICION_RECORDS:
    failures.append(f"durable fork-suspicion writes: measured {records}, pins {FORK_SUSPICION_RECORDS}")
gates = len(re.findall(r"(?<!fun )\bforkSuspectedFor\(", coordinator))
if gates != FORK_SUSPICION_GATES:
    failures.append(f"entry points refusing on a recorded fork: measured {gates}, pins {FORK_SUSPICION_GATES}")
screen = DEVICES_SCREEN.read_text(encoding="utf-8", errors="ignore") if DEVICES_SCREEN.is_file() else ""
surfaced = len(re.findall(r"(?<!fun )\bDeviceForkNotice\(", screen))
if surfaced != DIVERGENCE_SURFACED:
    failures.append(
        f"Devices screen fork-notice renders: measured {surfaced}, pins {DIVERGENCE_SURFACED}"
    )


# --- 4. the 2-attempt bound ------------------------------------------------

# The bound only counts when it is the ADR's number, durable, and reserved before the helper runs:
# a limit constant without the reservation, or a reservation after the call, would not bound a crash.
recovery = RECOVERY.read_text(encoding="utf-8", errors="ignore") if RECOVERY.is_file() else ""
limit_defined = len(re.findall(r"(?m)^internal const val MlsForkRecoveryAttemptLimit = 2$", recovery))
reserve_at = recovery.find("reserveRecoveryAttempt(")
first_helper = min(
    (i for i in (recovery.find("executor.readd("), recovery.find("executor.reboot(")) if i >= 0),
    default=-1,
)
bound_sites = 1 if limit_defined == 1 and reserve_at >= 0 and (first_helper < 0 or reserve_at < first_helper) else 0
if bound_sites != RETRY_BOUND:
    failures.append(
        f"fork-recovery attempt counters: measured {bound_sites}, pins {RETRY_BOUND}. "
        "ADR 0078 §2 stops after 2 failed attempts and never loops; the attempt must be reserved durably first."
    )
native_src = ROOT / "native/mls-core/src"
native_text = "\n".join(
    p.read_text(encoding="utf-8", errors="ignore") for p in (native_src.rglob("*.rs") if native_src.is_dir() else [])
)
native_readd = len(re.findall(r"\.recover_fork_by_readding\s*\(", native_text))
if native_readd != NATIVE_READD_STAGING:
    failures.append(f"native readd staging calls: measured {native_readd}, pins {NATIVE_READD_STAGING}")
native_reboot = len(re.findall(r"\.reboot\s*\(", native_text))
if native_reboot != NATIVE_REBOOT:
    failures.append(f"native reboot calls: measured {native_reboot}, pins {NATIVE_REBOOT}")
# The replacing join only counts when OpenMLS is told to replace and only the explicit fork mode
# reaches it; an ordinary join that silently overwrote state would be a rollback hole.
native_rejoin = min(
    len(re.findall(r"\.replace_old_group\(\)", native_text)),
    len(re.findall(r"JoinMode::ReplaceForkedState,\s*\n\s*\)", native_text)),
)
if native_rejoin != NATIVE_FORK_REJOIN:
    failures.append(f"native forked-state rejoin paths: measured {native_rejoin}, pins {NATIVE_FORK_REJOIN}")
available_executors = len(re.findall(r"override\s+val\s+available\s*:\s*Boolean\s*=\s*true", combined))
if available_executors != AVAILABLE_EXECUTORS:
    failures.append(
        f"production fork-recovery executors reporting available: measured {available_executors}, "
        f"pins {AVAILABLE_EXECUTORS}"
    )


# --- 5. the capability itself is present -----------------------------------

cargo = ROOT / "native/mls-core/Cargo.toml"
if not cargo.is_file():
    failures.append("native/mls-core/Cargo.toml is missing; cannot check the fork-resolution feature")
else:
    cargo_text = cargo.read_text(encoding="utf-8")
    enabled = 1 if "fork-resolution" in cargo_text else 0
    if enabled != FORK_FEATURE_ENABLED:
        failures.append(
            f"`fork-resolution` feature enabled: measured {enabled}, pins {FORK_FEATURE_ENABLED}. "
            "This is the one part of the ADR that IS in place, and it is what makes the "
            "gap worth writing down: the capability is available and unused."
        )


# --- 6. the runbook must not schedule this as verification work ------------

runbook = ROOT / "docs/qa/p04-manual-device-runbook.md"
if runbook.is_file():
    text = runbook.read_text(encoding="utf-8")
    for box in ("P04-058", "P04-059"):
        m = re.search(rf"`?{box}`?[^|\n]*\|[^|\n]*\|", text)
        if m and "OPEN" not in m.group(0):
            failures.append(
                f"{box} is not classified OPEN in the runbook; partial implementation is not acceptance"
            )


# --- 7. the page must carry the figures it claims --------------------------

PAGE = ROOT / "docs/security/fork-detection-and-recovery-not-built.md"
if not PAGE.is_file():
    failures.append("docs/security/fork-detection-and-recovery-not-built.md is missing")
else:
    page = PAGE.read_text(encoding="utf-8")
    if "MEASURED:" not in page:
        failures.append("the page carries no MEASURED: block")
    for claim in (
        "native authenticator reads = **1**",
        "fingerprint exports = **1**",
        "native authenticator preflight reads = **2**",
        "pure Kotlin comparator definitions = **1**",
        "production echo-comparator calls = **1**",
        "catch-up arms failing closed on `ForkSuspected` = **2**",
        "durable fork-suspicion writes = **1**",
        "entry points refusing on a recorded fork = **2**",
        "Devices screen fork-notice renders = **1**",
        "Kotlin `readd`/`reboot` executor calls = **2**",
        "native `readd` staging = **1**",
        "native `reboot` staging = **1**",
        "native forked-state rejoin = **1**",
        "durable 2-attempt bound = **1**",
    ):
        if claim not in page:
            failures.append(f"the page omits current partial-measurement claim: {claim}")
    # The one figure the page states that this gate can cross-check from another file.
    commit_hash_count = len(
        re.findall(r"accepted_commit_hash", (ROOT / "native/mls-core/src/lifecycle.rs").read_text(encoding="utf-8"))
    ) if (ROOT / "native/mls-core/src/lifecycle.rs").is_file() else -1
    m = re.search(r"`accepted_commit_hash` appears \*\*(\d+)\*\*", page)
    if m is None:
        failures.append("the page no longer states how often `accepted_commit_hash` appears")
    elif int(m.group(1)) != commit_hash_count:
        failures.append(
            f"the page says `accepted_commit_hash` appears {m.group(1)} times, "
            f"lifecycle.rs has {commit_hash_count}"
        )
    # Every box the page is about must be named in its header, which is what tells a
    # reader which boxes they are looking at. Naming them only in the body would let one
    # be dropped from the header while the page still mentioned it obliquely.
    header = re.search(r"^\*\*Boxes:\*\*(.+)$", page, re.M)
    if header is None:
        failures.append("the page has no **Boxes:** line naming what it is about")
    else:
        for box in ("P04-058", "P04-059"):
            if box not in header.group(1):
                failures.append(f"the page's **Boxes:** line does not name {box}")


if failures:
    print("FAIL: P04-058/059 fork detection")
    for f in failures:
        print(f"  - {f}")
    sys.exit(1)

print(
    "PASS: P04-058/059 remain OPEN / PARTIAL - "
    f"native fingerprint accessor {NATIVE_FINGERPRINT_EXPORTS}, authenticator preflight reads {AUTHENTICATOR_PROBE_READS}, "
    f"echo publish/production compare {AUTHENTICATOR_ECHO_PUBLISHERS}/{AUTHENTICATOR_ECHO_COMPARISONS}, "
    f"fail-closed arms {FORK_SUSPECTED_FAIL_CLOSED}, records/gates {FORK_SUSPICION_RECORDS}/{FORK_SUSPICION_GATES}, "
    f"pure comparator definitions {COMPARATOR_DEFINITIONS}, "
    f"readd/reboot kotlin {FORK_HELPERS}, native readd/reboot/rejoin {NATIVE_READD_STAGING}/{NATIVE_REBOOT}/{NATIVE_FORK_REJOIN}, "
    f"available executors {AVAILABLE_EXECUTORS}, "
    f"commit-log RPC {COMMIT_LOG_RPC_CALLS} (catch-up), "
    f"stale skips {STALE_CURSOR_SKIPS}, divergence surfaced {DIVERGENCE_SURFACED}, "
    f"retry bound {RETRY_BOUND}"
)
