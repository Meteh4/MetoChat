#!/usr/bin/env python3
"""Cross-check Room migration SQL against the committed schema exports (P00-109).

The owner's export (`2b6411e`) made a new check possible: for a migration that only adds columns,
the delta between schema N and schema N+1 must be exactly what the migration's SQL declares.
Nothing in the repository checked this before. `MetoDatabaseMigrationTest.kt` exercises a subset of
migration SQL and checks the chain has no gaps; it does not compare against complete Room schemas.

For every `Migration(N, N+1)` whose body contains no table rebuild, this compares:

  * the set of added `table.column` pairs (both directions — an undeclared schema column is a finding),
  * column affinity (SQL type vs Room's resolved affinity),
  * NOT NULL,
  * DEFAULT.

**Coverage is partial and reported as such.** Three outcomes are distinguished, never merged into
a single "pass":

  * VERIFIED — ALTER-only migration, both schemas present, delta matches.
  * SKIPPED  — table rebuild (CREATE/DROP/RENAME). Column-set arithmetic does not model a
               copy-and-drop rebuild; claiming it verified would be false.
  * BLOCKED  — a schema export is missing (currently `15.json`, P00-107).

**This is not a migration test.** It never opens SQLite, never runs the migration, and cannot
validate data preservation, index/trigger equivalence, or foreign-key behaviour. A green run means
the declared column deltas agree with the compiler exports — nothing more. `MigrationTestHelper`
on a real toolchain is still required.

No third-party dependency, no database, no Gradle integration.

Usage:
    python3 tools/verify-migration-schemas.py
    python3 tools/verify-migration-schemas.py --verbose
"""

from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DATABASE = "com.metoly.metochat.core.database.MetoDatabase"
SCHEMA_ROOT = ROOT / "core/database/schemas" / DATABASE
MIGRATIONS = (
    ROOT / "core/database/src/commonMain/kotlin/com/metoly/metochat/core/database/MetoDatabaseMigrations.kt"
)

MIGRATION_START = re.compile(r"Migration\((\d+),\s*(\d+)\)\s*\{")
REBUILD = re.compile(r"\b(?:CREATE\s+TABLE|DROP\s+TABLE|RENAME\s+TO)\b", re.IGNORECASE)
ADD_COLUMN = re.compile(
    r"ALTER\s+TABLE\s+`?(\w+)`?\s+ADD\s+COLUMN\s+`?(\w+)`?\s+([A-Za-z]+)([^\"\\]*)",
    re.IGNORECASE,
)
ADD_COLUMN_COUNT = re.compile(r"\bADD\s+COLUMN\b", re.IGNORECASE)
DEFAULT_VALUE = re.compile(r"DEFAULT\s+('(?:[^']|'')*'|[^\s]+)", re.IGNORECASE)


def strip_kotlin_comments(source: str) -> str:
    """Remove // and /* */ comments so prose mentioning SQL is not parsed as a statement."""
    out: list[str] = []
    i = 0
    n = len(source)
    in_string = False
    while i < n:
        char = source[i]
        if in_string:
            out.append(char)
            if char == "\\":
                if i + 1 < n:
                    out.append(source[i + 1])
                    i += 2
                    continue
            elif char == '"':
                in_string = False
            i += 1
            continue
        if char == '"':
            in_string = True
            out.append(char)
            i += 1
            continue
        if source.startswith("//", i):
            end = source.find("\n", i)
            i = n if end < 0 else end
            continue
        if source.startswith("/*", i):
            end = source.find("*/", i + 2)
            i = n if end < 0 else end + 2
            out.append(" ")
            continue
        out.append(char)
        i += 1
    return "".join(out)


def migration_bodies(source: str) -> dict[tuple[int, int], str]:
    """Split each Migration(a, b) { ... } block, bounded by the next one or the ALL array."""
    code = strip_kotlin_comments(source)
    marks = [(int(m.group(1)), int(m.group(2)), m.start()) for m in MIGRATION_START.finditer(code)]
    cap = code.find("val ALL")
    if cap < 0:
        cap = len(code)
    bodies: dict[tuple[int, int], str] = {}
    for index, (start_version, end_version, position) in enumerate(marks):
        end = marks[index + 1][2] if index + 1 < len(marks) else cap
        bodies[(start_version, end_version)] = code[position:end]
    return bodies


def load_schema(schema_root: Path, version: int) -> dict[str, dict[str, dict]] | None:
    path = schema_root / f"{version}.json"
    if not path.is_file():
        return None
    database = json.loads(path.read_text(encoding="utf-8"))["database"]
    return {
        entity["tableName"]: {field["columnName"]: field for field in entity["fields"]}
        for entity in database["entities"]
    }


def normalise_default(raw: str | None) -> str | None:
    if raw is None:
        return None
    text = raw.strip().rstrip(",").strip("`")
    if text.startswith("'") and text.endswith("'"):
        text = text[1:-1].replace("''", "'")
    return text


def declared_columns(body: str) -> tuple[dict[tuple[str, str], dict], list[str]]:
    """Parse ADD COLUMN statements; report any that could not be parsed rather than dropping them."""
    errors: list[str] = []
    columns: dict[tuple[str, str], dict] = {}
    for table, column, sql_type, rest in ADD_COLUMN.findall(body):
        found = DEFAULT_VALUE.search(rest)
        columns[(table, column)] = {
            "affinity": sql_type.upper(),
            "notNull": "NOT NULL" in rest.upper(),
            "default": normalise_default(found.group(1) if found else None),
        }
    occurrences = len(ADD_COLUMN_COUNT.findall(body))
    if occurrences != len(columns):
        errors.append(
            f"{occurrences} ADD COLUMN statement(s) but {len(columns)} parsed; "
            "the SQL shape is not understood by this check — review manually"
        )
    return columns, errors


def check_pair(
    bodies: dict[tuple[int, int], str],
    schema_root: Path,
) -> tuple[list[str], dict[str, list[str]], int]:
    errors: list[str] = []
    report: dict[str, list[str]] = {"verified": [], "skipped": [], "blocked": []}
    column_count = 0

    for (start, end), body in sorted(bodies.items()):
        label = f"{start}->{end}"
        if end != start + 1:
            errors.append(f"{label}: migration does not advance by exactly one version")
            continue
        if REBUILD.search(body):
            report["skipped"].append(f"{label} (table rebuild — column arithmetic does not apply)")
            continue
        before = load_schema(schema_root, start)
        after = load_schema(schema_root, end)
        if before is None or after is None:
            missing = start if before is None else end
            report["blocked"].append(f"{label} (missing export {missing}.json)")
            continue

        declared, parse_errors = declared_columns(body)
        for message in parse_errors:
            errors.append(f"{label}: {message}")
        actual = {
            (table, column)
            for table in after
            for column in set(after[table]) - set(before.get(table, {}))
        }
        for table, column in sorted(set(declared) - actual):
            errors.append(f"{label}: SQL adds {table}.{column} but schema {end} does not have it")
        for table, column in sorted(actual - set(declared)):
            errors.append(
                f"{label}: schema {end} has new column {table}.{column} that the migration never adds"
            )

        new_tables = set(after) - set(before)
        if new_tables:
            errors.append(f"{label}: schema {end} adds table(s) {sorted(new_tables)} in an ALTER-only migration")
        for table in sorted(set(before) - set(after)):
            errors.append(f"{label}: schema {end} drops table {table} in an ALTER-only migration")
        for table in sorted(set(before) & set(after)):
            removed = set(before[table]) - set(after[table])
            if removed:
                errors.append(f"{label}: schema {end} drops {table} column(s) {sorted(removed)}")

        for (table, column), expected in sorted(declared.items()):
            field = after.get(table, {}).get(column)
            if field is None:
                continue
            column_count += 1
            if field.get("affinity") != expected["affinity"]:
                errors.append(
                    f"{label}: {table}.{column} affinity SQL={expected['affinity']} "
                    f"schema={field.get('affinity')}"
                )
            if bool(field.get("notNull")) != expected["notNull"]:
                errors.append(
                    f"{label}: {table}.{column} NOT NULL SQL={expected['notNull']} "
                    f"schema={field.get('notNull')}"
                )
            schema_default = normalise_default(field.get("defaultValue"))
            if schema_default != expected["default"]:
                errors.append(
                    f"{label}: {table}.{column} DEFAULT SQL={expected['default']!r} "
                    f"schema={schema_default!r}"
                )
        report["verified"].append(f"{label} ({len(declared)} column(s))")

    return errors, report, column_count


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--migrations", type=Path, default=MIGRATIONS)
    parser.add_argument("--schemas", type=Path, default=SCHEMA_ROOT)
    parser.add_argument("--verbose", action="store_true")
    args = parser.parse_args(argv)

    try:
        bodies = migration_bodies(args.migrations.read_text(encoding="utf-8"))
    except (OSError, UnicodeError) as error:
        print(f"Migration/schema check cannot start: {error}", file=sys.stderr)
        return 1
    if not bodies:
        print("Migration/schema check cannot start: no Migration(a, b) blocks found", file=sys.stderr)
        return 1

    errors, report, columns = check_pair(bodies, args.schemas)
    if args.verbose:
        for outcome in ("verified", "skipped", "blocked"):
            print(f"{outcome.upper()} ({len(report[outcome])}):")
            for entry in report[outcome]:
                print(f"  {entry}")
    if errors:
        print("Migration/schema cross-check: FAIL", file=sys.stderr)
        for error in errors:
            print(f"  - {error}", file=sys.stderr)
        return 1
    print(
        f"Migration/schema cross-check: OK — {len(report['verified'])} ALTER-only migration(s), "
        f"{columns} column(s) matched; {len(report['skipped'])} rebuild(s) SKIPPED, "
        f"{len(report['blocked'])} BLOCKED by missing exports. "
        "Static comparison only; this does not run the migrations."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
