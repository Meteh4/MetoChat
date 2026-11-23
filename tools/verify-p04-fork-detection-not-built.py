#!/usr/bin/env python3
"""P04-058 / P04-059: measure partial echo integration without claiming completion.

ADR 0078 §2 decides a fork-recovery policy: compare epoch state out of band, then
`readd` for a small known divergent set or `reboot` otherwise, stopping after 2 failed
attempts. OpenMLS's `fork-resolution` feature is enabled.

The native echo primitive is now wired to publish a signature after a device applies an
exact DS-accepted Commit. A participant-scoped echo-read RPC and a local pinned-key
verification helper now exist, but neither is called by the production coordinator. This is not
fork detection: the comparator has no production caller, and no divergence is surfaced or
recovered from. The DS commit log remains a catch-up stream.

Figures pinned here:
  NATIVE_AUTHENTICATOR_READS       1  - used by the native fingerprint accessor
  NATIVE_FINGERPRINT_EXPORTS       1
  AUTHENTICATOR_PROBE_READS        2  - debug probe plus publication preflight
  AUTHENTICATOR_ECHO_PUBLISHERS    6  - declarations/call sites; one production path
  COMPARATOR_DEFINITIONS           1  - pure logic; not a production call path
  AUTHENTICATOR_ECHO_COMPARISONS   0  - production calls to the comparison helper
  FORK_HELPERS                     0  - readd/reboot call sites
  COMMIT_LOG_RPC_CALLS             1  - get_mls_group_commit_events, the catch-up read
  STALE_CURSOR_SKIPS               1  - skips a stale event; does NOT surface divergence
  DIVERGENCE_SURFACED              0  - production reports (not the unconsumed comparator verdict type)
  RETRY_BOUND                      0  - fork-recovery attempt counters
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
AUTHENTICATOR_ECHO_COMPARISONS = 0
FORK_HELPERS = 0
COMMIT_LOG_RPC_CALLS = 1
STALE_CURSOR_SKIPS = 1
DIVERGENCE_SURFACED = 0
RETRY_BOUND = 0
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

# Surfacing means a production call path reporting that the local view and DS disagree.
# The pure comparator's verdict type is an unconsumed primitive, so exclude that definition;
# otherwise merely adding a vocabulary would falsely count as reporting a fork.
surfacing_sources = "\n".join(
    text for path, text in sources.items() if path.name != "MlsGroupStateEchoComparison.kt"
)
surfaced = len(re.findall(r"\b(?:Divergen|ForkDetected|EpochMismatch)\w*", surfacing_sources))
if surfaced != DIVERGENCE_SURFACED:
    failures.append(
        f"divergence-surfacing symbols: measured {surfaced}, pins {DIVERGENCE_SURFACED}. "
        "If one exists, P04-058 may be closer than NOT BUILT - re-measure."
    )


# --- 4. the 2-attempt bound ------------------------------------------------

bound_sites = len(re.findall(r"(?:fork|recover)\w*[Aa]ttempts?\s*[<>=]|MAX_FORK_ATTEMPTS", combined))
if bound_sites != RETRY_BOUND:
    failures.append(
        f"fork-recovery attempt counters: measured {bound_sites}, pins {RETRY_BOUND}. "
        "ADR 0078 §2 stops after 2 failed attempts and never loops."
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
        "pure Kotlin comparator definitions = **1** (unwired)",
        "production echo-comparator calls = **0**",
        "`readd`/`reboot` call sites = **0**",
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
    f"pure comparator definitions {COMPARATOR_DEFINITIONS}, "
    f"readd/reboot {FORK_HELPERS}, commit-log RPC {COMMIT_LOG_RPC_CALLS} (catch-up), "
    f"stale skips {STALE_CURSOR_SKIPS}, divergence surfaced {DIVERGENCE_SURFACED}, "
    f"retry bound {RETRY_BOUND}"
)
