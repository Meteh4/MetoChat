#!/usr/bin/env python3
"""P04-068 - the self-update round trip is not built, and the obvious API is feature-gated.

The box asks for a native self_update plus a Kotlin caller plus a 7-day cadence.
None of the three exists. What makes this gate worth having is the second finding:
on OpenMLS 0.9.2 the *named* methods for a self-update sit behind `test-utils`,
which this crate does not enable - so the version that reads most naturally is
the version that cannot build.

Figures pinned here (all verified against the tree, production regions only):
  SELF_UPDATE_CALLS      0  - self_update / propose_self_update in src/
  PROPOSE_CALLS          0  - any propose(...) in src/
  REMOVE_MEMBER_CALLS    0  - remove_members in src/
  EPOCH_AUTH_SITES       0  - epoch_authenticator in src/
  SELF_UPDATE_INTENT     1  - MlsProposalIntent.SelfUpdate declarations
  SELF_UPDATE_CALLERS    0  - places that construct it
  CADENCE_SITES          0  - 7-day timer / last-update state
  PROD_ADD_MEMBERS       1  - production add_members (the feature-gate suspect)
  TEST_UTILS_ENABLED     0  - test-utils anywhere in Cargo.toml

Exit code is non-zero when a self-update appears (the box may now be closable),
when the intent gains a caller, or when the page stops recording the feature-gate
question the build has to answer.
"""

from __future__ import annotations

import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent

NATIVE_SRC = ROOT / "native/mls-core/src"
CARGO = ROOT / "native/mls-core/Cargo.toml"
LIFECYCLE = NATIVE_SRC / "lifecycle.rs"
ADAPTER = ROOT / "core/crypto/src/commonMain/kotlin/com/metoly/metochat/core/crypto/MlsConversationAdapter.kt"
PAGE = ROOT / "docs/security/mls-self-update-round-trip.md"
ROADMAP = ROOT / "MetoChat_E2EE_Remediation_Roadmap.md"

SELF_UPDATE_CALLS = 0
PROPOSE_CALLS = 0
REMOVE_MEMBER_CALLS = 0
EPOCH_AUTH_SITES = 0
SELF_UPDATE_INTENT = 1
SELF_UPDATE_CALLERS = 0
CADENCE_SITES = 0
PROD_ADD_MEMBERS = 1
TEST_UTILS_ENABLED = 0

GAP_MARK = "it is a feature flag the crate does not enable"
CFG_TEST = re.compile(r"\s*#\[cfg\(test\)\]")

failures: list[str] = []


def read(path: pathlib.Path) -> str:
    if not path.is_file():
        failures.append(f"missing file: {path.relative_to(ROOT)}")
        return ""
    return path.read_text(encoding="utf-8")


def production_only(path: pathlib.Path) -> str:
    """Lines before the first #[cfg(test)], so a test fixture cannot satisfy a pin."""
    lines = path.read_text(encoding="utf-8", errors="ignore").splitlines()
    cut = next((i for i, line in enumerate(lines) if CFG_TEST.match(line)), len(lines))
    return "\n".join(lines[:cut])


if not NATIVE_SRC.is_dir():
    failures.append("native/mls-core/src is missing; the measurement has nothing to read")
    rust_sources: list[pathlib.Path] = []
else:
    rust_sources = sorted(NATIVE_SRC.rglob("*.rs"))
if not rust_sources:
    failures.append("no Rust sources under native/mls-core/src")

production = "\n".join(production_only(p) for p in rust_sources)


# --- 1. nothing in the crate performs a self-update -----------------------

for name, pattern, pin in (
    ("self_update", r"\bpropose_self_update\b|\bself_update\b", SELF_UPDATE_CALLS),
    ("propose", r"\.propose\s*\(", PROPOSE_CALLS),
    ("remove_members", r"\.remove_members\s*\(", REMOVE_MEMBER_CALLS),
    ("epoch_authenticator", r"\bepoch_authenticator\b", EPOCH_AUTH_SITES),
):
    measured = len(re.findall(pattern, production))
    if measured != pin:
        failures.append(
            f"{name} in production Rust: measured {measured}, pins {pin}. "
            "If a self-update was added, the box may be closable - re-measure first."
        )


# --- 2. the Kotlin intent exists and has no caller -----------------------

adapter = read(ADAPTER)
declarations = len(re.findall(r"data object SelfUpdate", adapter))
if declarations != SELF_UPDATE_INTENT:
    failures.append(
        f"MlsProposalIntent.SelfUpdate declarations: measured {declarations}, "
        f"pins {SELF_UPDATE_INTENT}"
    )

callers = 0
for base_name in ("core", "feature", "shared", "androidApp", "desktopApp", "iosApp"):
    base = ROOT / base_name
    if not base.is_dir():
        continue
    for path in base.rglob("*.kt"):
        if any(part in ("commonTest", "jvmTest", "androidTest", "iosTest") for part in path.parts):
            continue
        callers += len(re.findall(r"MlsProposalIntent\.SelfUpdate", path.read_text(encoding="utf-8", errors="ignore")))

if callers != SELF_UPDATE_CALLERS:
    failures.append(
        f"production callers of MlsProposalIntent.SelfUpdate: measured {callers}, "
        f"pins {SELF_UPDATE_CALLERS}. A caller is half of this box's acceptance."
    )


# --- 3. no cadence state exists -----------------------------------------

cadence = 0
for base_name in ("core", "feature", "shared", "androidApp", "desktopApp", "iosApp"):
    base = ROOT / base_name
    if not base.is_dir():
        continue
    for path in base.rglob("*.kt"):
        if any(part in ("commonTest", "jvmTest", "androidTest", "iosTest") for part in path.parts):
            continue
        text = path.read_text(encoding="utf-8", errors="ignore")
        cadence += len(re.findall(r"\bSELF_UPDATE_\w*|\blastSelfUpdate\b|\bselfUpdateDue\b", text))
if cadence != CADENCE_SITES:
    failures.append(
        f"cadence state sites: measured {cadence}, pins {CADENCE_SITES}. "
        "The box asks for a 7-day cadence; a timer appearing means it moved."
    )


# --- 4. the feature-gate question must stay visible ---------------------

cargo = read(CARGO)
if cargo:
    enabled = len(re.findall(r"test-utils", cargo))
    if enabled != TEST_UTILS_ENABLED:
        failures.append(
            f"test-utils in Cargo.toml: measured {enabled}, pins {TEST_UTILS_ENABLED}. "
            "If it was enabled to make add_members compile, a test-only feature is now "
            "in the production dependency graph - re-read the page before closing anything."
        )

lifecycle = read(LIFECYCLE)
if lifecycle:
    lines = lifecycle.splitlines()
    cut = next((i for i, line in enumerate(lines) if CFG_TEST.match(line)), len(lines))
    prod_lifecycle = "\n".join(lines[:cut])
    adds = len(re.findall(r"\.add_members\s*\(", prod_lifecycle))
    if adds != PROD_ADD_MEMBERS:
        failures.append(
            f"production add_members in lifecycle.rs: measured {adds}, pins {PROD_ADD_MEMBERS}. "
            "This call is the one the docs place behind test-utils; if it moved to "
            "commit_builder the page's open question is answered."
        )


# --- 5. the page must keep recording what it could not settle -----------

page = read(PAGE)
if page:
    flat = re.sub(r"\s+", " ", page)
    if GAP_MARK not in flat:
        failures.append(f"page does not record the gap: expected marker {GAP_MARK!r}")

    if "cargo check --all-targets" not in flat:
        failures.append("page no longer names the command that settles the feature-gate question")

    if re.search(r"\bP04-068\b[^\n]*\bCLOSED\b", page):
        failures.append("page claims P04-068 is CLOSED while nothing performs a self-update")

    for figure in (SELF_UPDATE_CALLS, PROD_ADD_MEMBERS, SELF_UPDATE_CALLERS):
        if f"**{figure}**" not in page:
            failures.append(f"page never states the measured figure {figure}")

roadmap = read(ROADMAP)
if roadmap and not re.search(r"^- \[ \] \*\*P04-068", roadmap, re.M):
    failures.append("roadmap no longer has P04-068 open; if it closed, delete this gate")


if failures:
    print("FAIL: P04-068 self-update round trip")
    for f in failures:
        print(f"  - {f}")
    sys.exit(1)

print(
    "PASS: P04-068 self-update round trip - "
    f"{SELF_UPDATE_CALLS} self-update calls, {PROPOSE_CALLS} propose calls, "
    f"{CADENCE_SITES} cadence sites, {SELF_UPDATE_CALLERS} intent callers; "
    f"{PROD_ADD_MEMBERS} production add_members against {TEST_UTILS_ENABLED} test-utils "
    "(nothing rotates a leaf, and the obvious API is feature-gated)"
)
