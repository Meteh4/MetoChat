#!/usr/bin/env python3
"""Check that committed Room schema exports match MetoDatabase's version history.

This validates the shape and Git presence of compiler-produced exports. It does not
recreate Room identity hashes or certify that a JSON file came from the compiler.
"""

from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DATABASE = "com.metoly.metochat.core.database.MetoDatabase"
SCHEMA_ROOT = ROOT / "core/database/schemas" / DATABASE
SOURCE = ROOT / "core/database/src/commonMain/kotlin/com/metoly/metochat/core/database/MetoDatabase.kt"

# Historical exports the owner has decided will never be produced. Per-version on purpose, and each entry has to
# cite a dated decision: flipping `exportSchema = false` would have "fixed" this by stopping the check for every
# future version too, which is not what was decided and is not reviewable as a diff.
WAIVED_EXPORTS: dict[int, str] = {
    15: (
        "owner decision 2026-11-16, repeating the P00-107 N/A of 2026-11-09: the export will never be produced, "
        "because version 15 was a pre-release intermediate and no installed client upgrades through it, so there "
        "is no trusted artifact or build to recover the original compiler output from. Accepted residual, named "
        "rather than hidden: the two adjacent steps in tools/verify-migration-schemas.py stay blocked and are "
        "reported as `14->15 (missing export 15.json)` and `15->16 (missing export 15.json)`, so the column "
        "deltas those Room migrations declare are never compared against a compiled schema. The migration SQL "
        "itself is unchanged and still validated in place."
    ),
}
BUILD_FILE = ROOT / "core/database/build.gradle.kts"


def current_version(source: str) -> int:
    matches = re.findall(r"\bconst val VERSION:\s*Int\s*=\s*([1-9][0-9]*)\b", source)
    if len(matches) != 1 or "exportSchema = true" not in source:
        raise ValueError("MetoDatabase must declare one VERSION and exportSchema = true")
    return int(matches[0])


def waiver_errors(version: int, waived: dict[int, str]) -> list[str]:
    """A waiver is only valid as a recorded, dated, historical decision.

    Two things make an exemption rot silently, and both are refused here: an entry that cites nobody, and an
    entry covering the current version. The second is the important one -- waiving a historical gap costs the two
    cross-checks beside it, while waiving the *current* export would mean entity changes stop being reviewed
    indefinitely, which is a different decision than the one on record.
    """
    errors: list[str] = []
    for waived_version, reason in sorted(waived.items()):
        if not isinstance(reason, str) or not re.search(r"\d{4}-\d{2}-\d{2}", reason):
            errors.append(
                f"Room export {waived_version}.json is waived without a dated owner decision. Name who decided it "
                "and when, in this file, so the exemption can be traced instead of inherited."
            )
        if waived_version == version:
            errors.append(
                f"Room export {waived_version}.json is the CURRENT version and cannot be waived. Skipping a "
                "historical export is a scope decision; skipping the current one stops reviewing entity changes "
                "from now on. Export it, or change the compiler setting deliberately."
            )
    return errors


def validate_exports(
    schema_root: Path,
    versions: range,
    tracked: set[Path] | None = None,
    waived: dict[int, str] | None = None,
) -> list[str]:
    waived = WAIVED_EXPORTS if waived is None else waived
    errors: list[str] = []
    for version in versions:
        path = schema_root / f"{version}.json"
        if not path.is_file():
            # A waived version is excused only for being absent; if it ever shows up it is still validated,
            # because a file that exists has no business being wrong.
            if version in waived:
                continue
            errors.append(f"Missing Room export: {path}")
            continue
        if tracked is not None and path.resolve() not in tracked:
            errors.append(f"Room export is not tracked by Git: {path}")
        try:
            bundle = json.loads(path.read_text(encoding="utf-8"))
        except (UnicodeError, OSError, json.JSONDecodeError) as error:
            errors.append(f"Unreadable Room export {path}: {error}")
            continue
        if not isinstance(bundle, dict) or not isinstance(bundle.get("formatVersion"), int):
            errors.append(f"Invalid Room formatVersion in {path}")
            continue
        database = bundle.get("database")
        if not isinstance(database, dict) or database.get("version") != version:
            errors.append(f"Room database.version must be {version} in {path}")
            continue
        if not isinstance(database.get("identityHash"), str) or not database["identityHash"].strip():
            errors.append(f"Room identityHash is missing in {path}")
        entities = database.get("entities")
        if not isinstance(entities, list) or not entities:
            errors.append(f"Room entities are missing in {path}")
        elif any(
            not isinstance(entity, dict)
            or not isinstance(entity.get("tableName"), str)
            or not isinstance(entity.get("createSql"), str)
            for entity in entities
        ):
            errors.append(f"Room entity definitions are incomplete in {path}")
    return errors


def unexpected_exports(schema_root: Path, version: int) -> list[str]:
    """Report exports whose version is outside 1..VERSION (P00-106).

    The historical check only walked range(1, VERSION + 1), so an export for a version the
    source never declared was invisible. Such a file cannot be validated against this commit:
    it was produced from some other source state. It is not deleted here -- provenance is an
    owner decision -- but it must not pass silently.
    """
    errors: list[str] = []
    if not schema_root.is_dir():
        return errors
    for path in sorted(schema_root.glob("*.json")):
        stem = path.stem
        if not stem.isdigit():
            errors.append(f"Unrecognised Room export filename (expected <version>.json): {path}")
            continue
        number = int(stem)
        if number < 1 or number > version:
            errors.append(
                f"Room export {path.name} declares version {number}, outside the source history "
                f"1..{version}. It cannot be validated against this commit; record its provenance "
                "or remove it deliberately. Do not renumber it to make the check pass."
            )
    return errors


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--current-only",
        action="store_true",
        help="Check only the current version; the default requires the full 1..VERSION history.",
    )
    args = parser.parse_args()
    try:
        version = current_version(SOURCE.read_text(encoding="utf-8"))
        if 'schemaDirectory("$projectDir/schemas")' not in BUILD_FILE.read_text(encoding="utf-8"):
            raise ValueError("Room schemaDirectory must point to core/database/schemas")
        tracked = {
            (ROOT / relative).resolve()
            for relative in subprocess.check_output(["git", "ls-files", "-z"], cwd=ROOT).decode("utf-8").split("\0")
            if relative
        }
    except (OSError, UnicodeError, subprocess.CalledProcessError, ValueError) as error:
        print(f"Room schema check cannot start: {error}", file=sys.stderr)
        return 1
    versions = range(version, version + 1) if args.current_only else range(1, version + 1)
    errors = validate_exports(SCHEMA_ROOT, versions, tracked) + waiver_errors(version, WAIVED_EXPORTS)
    unexpected = unexpected_exports(SCHEMA_ROOT, version)
    if args.current_only:
        # --current-only answers "is the current version exported and well-formed". An
        # out-of-range file does not change that answer, but it must still be visible.
        for message in unexpected:
            print(f"WARNING: {message}", file=sys.stderr)
    else:
        errors = errors + unexpected
    if errors:
        print("\n".join(errors), file=sys.stderr)
        print(
            f"Room schema check failed: {len(errors)} issue(s). Export with Room, "
            "git add the JSON files, and rerun this check.",
            file=sys.stderr,
        )
        return 1
    excused = [v for v in versions if v in WAIVED_EXPORTS and not (SCHEMA_ROOT / f"{v}.json").is_file()]
    extra = f" ({len(excused)} waived: {', '.join(str(v) for v in excused)})" if excused else ""
    print(f"Room schema exports verified for version(s) {versions.start}..{versions.stop - 1}{extra}.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
