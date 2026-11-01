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
BUILD_FILE = ROOT / "core/database/build.gradle.kts"


def current_version(source: str) -> int:
    matches = re.findall(r"\bconst val VERSION:\s*Int\s*=\s*([1-9][0-9]*)\b", source)
    if len(matches) != 1 or "exportSchema = true" not in source:
        raise ValueError("MetoDatabase must declare one VERSION and exportSchema = true")
    return int(matches[0])


def validate_exports(
    schema_root: Path,
    versions: range,
    tracked: set[Path] | None = None,
) -> list[str]:
    errors: list[str] = []
    for version in versions:
        path = schema_root / f"{version}.json"
        if not path.is_file():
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
    errors = validate_exports(SCHEMA_ROOT, versions, tracked)
    if errors:
        print("\n".join(errors), file=sys.stderr)
        print(
            f"Room schema check failed: {len(errors)} issue(s). Export with Room, "
            "git add the JSON files, and rerun this check.",
            file=sys.stderr,
        )
        return 1
    print(f"Room schema exports verified for version(s) {versions.start}..{versions.stop - 1}.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
