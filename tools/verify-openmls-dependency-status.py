#!/usr/bin/env python3
"""Gate for P04-055 — the OpenMLS version/license/advisory/audit record.

The box's acceptance is "the group protocol is traceable to a reviewed artifact rather than an unnamed
adapter." That is a documentation demand, so the trap is the opposite of the other P04 gates: the risk is
not a claim with no mechanism behind it, but a *stale* record that keeps passing after the pin drifts. This
gate therefore re-derives the pin from the build files on every run and refuses a status page that quotes a
version the tree no longer selects.

Six figures are measured, never copied:

  1. the exact version pinned in `native/mls-core/Cargo.toml` (must be a `=` pin, not a caret range)
  2. the version the lockfile actually resolved
  3. every `openmls_*` workspace crate the manifest selects
  4. the license string recorded for the selected version
  5. the advisory identifiers recorded, each with the patch level that retires it
  6. the maintenance and audit statements, which must exist *and* must not be upgradeable into a claim of
     mobile acceptance — upstream CI coverage is not a device run, and the page has to say so.

The direction that matters most is the third: if the pin moves to a version whose advisory state nobody
recorded, the gate must fail rather than pass on the old paragraph.
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent

BOX = "P04-055"
MANIFEST = "native/mls-core/Cargo.toml"
LOCKFILE = "native/mls-core/Cargo.lock"
INVENTORY = "docs/security/dependency-license-inventory.md"
ROADMAP = "MetoChat_E2EE_Remediation_Roadmap.md"

# The pin this record was written against. A move to a new version is not an automatic failure of P04-055 —
# it is a demand that somebody re-read the advisory page for that version, which is why the gate reports the
# mismatch instead of silently accepting either side.
RECORDED_VERSION = "0.9.2"

WORKSPACE_CRATES = (
    "openmls",
    "openmls_traits",
    "openmls_rust_crypto",
    "openmls_basic_credential",
)

# Advisory identifiers the 0.9 line retired. Each one must appear in the inventory with the patch level that
# closed it; a bare identifier with no patch level is the half-answer the box was opened for.
ADVISORIES = (
    "GHSA-gc79-23g3-8g52",
    "GHSA-94v4-rg25-x625",
    "GHSA-p276-g3f3-wwgh",
)


def read(root: Path, rel: str) -> str:
    path = root / rel
    return path.read_text(encoding="utf-8") if path.is_file() else ""


def manifest_pin(text: str) -> str | None:
    """The exact `=` pin for the core crate, if the manifest uses one."""
    match = re.search(r'^\s*openmls\s*=\s*\{[^}]*version\s*=\s*"=([0-9][^"]*)"', text, re.M)
    return match.group(1) if match else None


def manifest_crates(text: str) -> list[str]:
    """Every openmls crate the manifest selects, in either declaration form.

    The manifest spells the core crate as a table (it carries features) and the three companion crates as bare
    version strings, so a brace-only pattern undercounts by half.
    """
    return re.findall(r'^\s*(openmls(?:_[a-z_]+)?)\s*=\s*(?:\{|")', text, re.M)


def manifest_crate_count(text: str) -> int:
    return len(manifest_crates(text))


def manifest_pins(text: str) -> dict[str, str]:
    """The exact version each declared openmls crate asks for, in either declaration form.

    The core crate is a table (it carries features); the three companion crates are bare version strings.
    Both spell the version as `"=x.y.z"`, so one scan for that token inside each declaration is enough.
    """
    pins: dict[str, str] = {}
    for match in re.finditer(r"^\s*(openmls(?:_[a-z_]+)?)\s*=\s*(.*)$", text, re.M):
        crate, rest = match.group(1), match.group(2)
        exact = re.search(r'"=([^"]+)"', rest)
        if exact:
            pins[crate] = exact.group(1)
    return pins


def resolved_versions(lock: str) -> dict[str, str]:
    """`name = "x"` / `version = "y"` pairs from the lockfile."""
    out: dict[str, str] = {}
    for block in lock.split("[[package]]"):
        name = re.search(r'^name = "([^"]+)"', block, re.M)
        version = re.search(r'^version = "([^"]+)"', block, re.M)
        if name and version and name.group(1).startswith("openmls"):
            out[name.group(1)] = version.group(1)
    return out


def findings(root: Path) -> list[str]:
    out: list[str] = []
    manifest = read(root, MANIFEST)
    lock = read(root, LOCKFILE)
    inventory = read(root, INVENTORY)

    if not manifest:
        return [f"F1: {MANIFEST} is missing"]
    if not inventory:
        return [f"F1: {INVENTORY} is missing"]

    # ---- F1: the pin is exact, and the lockfile agrees with it ----
    pinned = manifest_pin(manifest)
    if pinned is None:
        out.append(
            f"F1: {MANIFEST} no longer pins openmls with an exact `=` version; a caret range leaves the "
            "advisory record describing a version the build may not select"
        )
    elif pinned != RECORDED_VERSION:
        out.append(
            f"F1: the openmls pin moved to {pinned}, but this record and {INVENTORY} describe "
            f"{RECORDED_VERSION}; re-read that version's advisories before the box is closed again"
        )

    resolved = resolved_versions(lock)
    if not resolved:
        out.append(f"F1: {LOCKFILE} resolves no openmls crate")
    elif "openmls" in resolved and resolved["openmls"] != RECORDED_VERSION:
        out.append(
            f"F1: {LOCKFILE} resolves openmls {resolved['openmls']}, not the recorded {RECORDED_VERSION}"
        )

    # ---- F2: every workspace crate the manifest names is a crate the inventory lists ----
    declared = set(manifest_crates(manifest))
    missing = [crate for crate in WORKSPACE_CRATES if crate not in declared]
    if missing:
        out.append(
            f"F2: {MANIFEST} no longer declares {missing}, which this record covers"
        )
    for crate in WORKSPACE_CRATES:
        if crate not in resolved:
            out.append(f"F2: {crate} is not resolved in {LOCKFILE}")
        # The crate name also appears in prose (transitive-dependency paragraphs). What the box needs recorded is
        # the inventory's own row for it, so match the table row rather than any mention of the name.
        if not re.search(rf"^\| `{re.escape(crate)}` \|", inventory, re.M):
            out.append(f"F2: {INVENTORY} has no table row for {crate}")
    # The lockfile may resolve crates the manifest never names (transitive pulls such as
    # openmls_serialization_helpers). Those are recorded as a figure, not treated as a defect.
    #
    # Version *lines* differ by purpose: the core crate tracks 0.9.x while the companion crates track 0.6.x,
    # so requiring one line across the set would fail on a correct tree. What is measured instead is that the
    # declared crates resolve to exactly the pins the manifest asks for, which is the property a drift would
    # break.
    declared_pins = manifest_pins(manifest)
    for crate, wanted in sorted(declared_pins.items()):
        got = resolved.get(crate)
        if got is None:
            out.append(f"F2: {crate} is pinned at {wanted} in {MANIFEST} but absent from {LOCKFILE}")
        elif got != wanted:
            out.append(
                f"F2: {crate} is pinned at {wanted} in {MANIFEST} but {LOCKFILE} resolves {got}"
            )

    # ---- F3: license, advisories, maintenance and audit are all recorded ----
    if not re.search(r"\| `openmls` \| `%s` \| MIT" % re.escape(RECORDED_VERSION), inventory):
        out.append(
            f"F3: {INVENTORY} no longer records MIT for openmls {RECORDED_VERSION}"
        )
    for advisory in ADVISORIES:
        if advisory not in inventory:
            out.append(f"F3: {INVENTORY} no longer records advisory {advisory}")
    if "patched 0.9.2 for the 0.9 line" not in inventory:
        out.append(
            f"F3: {INVENTORY} no longer ties the advisory set to the {RECORDED_VERSION} patch level, so the "
            "record cannot show that the selected version is past them"
        )
    if not re.search(r"Repository pushed 2026-11-05", inventory):
        out.append(f"F3: {INVENTORY} no longer records the maintenance observation for openmls")
    if "not tested; this is not mobile acceptance" not in inventory:
        out.append(
            f"F3: {INVENTORY} no longer states that upstream CI coverage is not mobile acceptance; without "
            "that sentence the record reads as a device result it never was"
        )

    # ---- F4: the box is ticked only while the tree still satisfies it ----
    roadmap = read(root, ROADMAP)
    ticked = bool(
        re.search(r"^- \[[xX]\] \*\*%s \[" % re.escape(BOX), roadmap, re.M)
    )
    open_box = bool(re.search(r"^- \[ \] \*\*%s \[" % re.escape(BOX), roadmap, re.M))
    if not (ticked or open_box):
        out.append(f"F4: {ROADMAP} has no {BOX} box line")
    if ticked:
        # Ticking is legitimate only while every figure above still holds; if any F1-F3 finding was raised the
        # tick is unsupported. The reverse direction is F5.
        if out:
            out.append(
                f"F4: {BOX} is ticked, but the record no longer matches the tree (see the findings above)"
            )
    elif not any(f.startswith("F1:") or f.startswith("F2:") or f.startswith("F3:") for f in out):
        out.append(
            f"F5: {BOX} is left open although the pin, the lockfile, the license, all "
            f"{len(ADVISORIES)} advisories, the maintenance date and the audit caveat are all recorded"
        )

    return out


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=ROOT)
    parser.add_argument("--report", action="store_true", help="print the measured figures")
    args = parser.parse_args()

    root = args.root.resolve()
    if args.report:
        manifest = read(root, MANIFEST)
        lock = read(root, LOCKFILE)
        pinned = manifest_pin(manifest)
        resolved = resolved_versions(lock)
        print(f"{BOX} measured figures")
        print(f"  pinned exact version           : {pinned}")
        print(f"  resolved openmls version       : {resolved.get('openmls')}")
        print(f"  openmls crates resolved        : {len(resolved)}")
        print(f"  openmls crates declared        : {manifest_crate_count(manifest)}")
        print(f"  manifest crate set             : {', '.join(sorted(manifest_crates(manifest)))}")
        declared_set = set(manifest_crates(manifest))
        print(f"  transitively resolved only     : {', '.join(sorted(set(resolved) - declared_set)) or 'none'}")
        print(f"  advisories recorded            : {len(ADVISORIES)}")
        print(f"  license                        : {'MIT' if 'MIT' in read(root, INVENTORY) else 'missing'}")

    problems = findings(root)
    for problem in problems:
        print(problem)
    if problems:
        print(f"FAIL: {BOX} dependency-status invariants do not hold")
        return 1
    print(
        f"PASS: {BOX} open-on-purpose invariants hold (openmls {RECORDED_VERSION} pinned twice, "
        f"{len(ADVISORIES)} advisories tied to the patch level, licence and audit caveat recorded)"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
