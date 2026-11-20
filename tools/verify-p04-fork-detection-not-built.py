#!/usr/bin/env python3
"""P04-058 / P04-059: fork detection and bounded recovery are not built.

ADR 0078 §2 decides a fork-recovery policy in a table: compare `epoch_authenticator`
out of band, then `readd` for a small known divergent set or `reboot` otherwise,
stopping after 2 failed attempts. Both helpers need the `fork-resolution` feature.

The feature is enabled. Nothing else is:

  - `epoch_authenticator`  - OpenMLS's post-merge authenticator, the value the ADR says
                            to compare out of band - appears 0 times outside the
                            vendored crate. `accepted_commit_hash` is a different thing:
                            it is the SHA-256 of the incoming commit, checked to prove
                            *the bytes you were handed* are the bytes you were told
                            about. It cannot detect that two devices merged *different*
                            commits at the same epoch, which is what a fork is.
  - `readd` / `reboot`     - the two helpers the ADR names - are never called.
  - DS commit log reads    - `mls_group_commit_events` is named in doc comments and in
                            the migration, but no client query reads it. A client that
                            never reads the log cannot compare its local view to it.
  - 2-attempt bound        - no fork-recovery attempt counter exists.

So P04-058 and P04-059 are NOT BUILT in the same sense as P04-062/P04-067: there is
no partially working path to test. That distinction is the reason this gate exists -
"open" alone would let someone schedule either box as verification work.

Figures pinned here:
  EPOCH_AUTHENTICATOR_SITES   0
  FORK_HELPERS                0  - readd/reboot call sites
  COMMIT_LOG_RPC_CALLS        1  - get_mls_group_commit_events, the catch-up read
  STALE_CURSOR_SKIPS          1  - skips a stale event; does NOT surface divergence
  DIVERGENCE_SURFACED         0  - nothing reports "my epoch disagrees with the DS"
  RETRY_BOUND                 0  - fork-recovery attempt counters
  FORK_FEATURE_ENABLED        1  - Cargo.toml, so the capability is not the blocker
"""

from __future__ import annotations

import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent

EPOCH_AUTHENTICATOR_SITES = 0
FORK_HELPERS = 0
COMMIT_LOG_RPC_CALLS = 1
STALE_CURSOR_SKIPS = 1
DIVERGENCE_SURFACED = 0
RETRY_BOUND = 0
FORK_FEATURE_ENABLED = 1

# `app/` does not exist in this tree. It was in this tuple from the start, which meant
# the scan skipped shared/, androidApp/, desktopApp/ and iosApp/ - four roots holding
# real UI code - and every "0" below rested on a partial read. Root list now matches
# the tree; a missing root is an error, not a silent skip.
CLIENT_ROOTS = ("core", "feature", "shared", "androidApp", "desktopApp", "iosApp")
APP_SUFFIXES = (".kt", ".java")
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
            if p.is_file() and p.suffix in APP_SUFFIXES:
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


# --- 1. the value the ADR says to compare ----------------------------------

epoch_sites = len(re.findall(r"\bepoch_authenticator\b", combined))
if epoch_sites != EPOCH_AUTHENTICATOR_SITES:
    failures.append(
        f"`epoch_authenticator` appears {epoch_sites} times in client sources, "
        f"pins {EPOCH_AUTHENTICATOR_SITES}. If fork detection was built, P04-058 "
        "may be closable - re-measure before trusting this gate."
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

# Surfacing means a typed result or a user-visible state that says the local view and
# the DS disagree. A skipped event does not. P04-058's acceptance is that divergence is
# "surfaced rather than producing silent undecryptable messages".
surfaced = len(re.findall(r"\b(?:Divergen|ForkDetected|EpochMismatch)\w*", combined))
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
        if m and "NOT BUILT" not in m.group(0):
            failures.append(
                f"{box} is not classified NOT BUILT in the runbook; it cannot be run"
            )


# --- 7. the page must carry the figures it claims --------------------------

PAGE = ROOT / "docs/security/fork-detection-and-recovery-not-built.md"
if not PAGE.is_file():
    failures.append("docs/security/fork-detection-and-recovery-not-built.md is missing")
else:
    page = PAGE.read_text(encoding="utf-8")
    if "MEASURED:" not in page:
        failures.append("the page carries no MEASURED: block")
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
    "PASS: P04-058/059 are NOT BUILT - "
    f"epoch_authenticator {EPOCH_AUTHENTICATOR_SITES} sites, "
    f"readd/reboot {FORK_HELPERS} sites, "
    f"commit-log RPC {COMMIT_LOG_RPC_CALLS} (catch-up), "
    f"stale-cursor skips {STALE_CURSOR_SKIPS}, divergence surfaced {DIVERGENCE_SURFACED}, "
    f"retry bound {RETRY_BOUND}, "
    "while the fork-resolution feature IS enabled"
)
