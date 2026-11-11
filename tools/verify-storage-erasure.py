#!/usr/bin/env python3
"""Ratchet gate against the direct-SQL Storage deletion anti-pattern (INC-001 / INC-002).

Supabase documents that deleting rows from `storage.objects` with SQL does NOT remove the
object from the bucket; it orphans the bytes while destroying the path index that made them
findable. INC-001 lost an unknown number of objects this way. INC-002 found the same pattern
in the live erasure paths, where it silently defeats the right-to-erasure claim.

This gate is a RATCHET, not a clean-bill-of-health. Every function that ever carried the
pattern has been retired, so KNOWN_UNSAFE is now EMPTY. It stays a ratchet: the gate fails when:

  * a NEW function introduces the pattern,
  * a known-unsafe function's count INCREASES,
  * a listed function disappears or is renamed (the entry must be updated deliberately),
  * a listed function becomes safe but is still listed (the ratchet must tighten).

It therefore cannot be used to claim erasure works. It only prevents silent backsliding.

Latest-definition-wins: migrations are immutable and replayed in filename order, so an old
file containing the pattern is history, not a live defect. Only each function's most recent
definition is judged. Comments are stripped first, because several files mention the pattern
in prose that explicitly forbids it.

It also guards the non-SQL surface (P00-104): PostgREST exposes `storage.objects` as a table,
so Kotlin or an Edge Function could orphan objects without writing a line of SQL. That surface
is verified clean, so any production access to the catalog table fails outright.

No database connection, no third-party dependency, no Gradle integration.

Usage:
    python3 tools/verify-storage-erasure.py
    python3 tools/verify-storage-erasure.py --list
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
MIGRATIONS = ROOT / "supabase" / "migrations"

# The live inventory verified against the project catalog on 2026-11-09 (INC-002).
# Counts are (storage_delete_statements, allow_delete_query_bypasses).
# Retiring an entry REQUIRES the fixing task to be named in the commit.
#
# RETIRED 2026-11-11 by P06-036: `public.delete_account` was (2, 1) — it deleted catalog rows after
# lifting `storage.protect_delete`. Migration 20270118122100_account_deletion_registry_queue.sql
# removed both statements and the bypass and routes the account's objects through the registry queue
# instead, so the entry was removed from this list rather than loosened, and the gate above now
# requires the function to stay clean. That is the only legitimate way an entry leaves this list:
# the latest definition stops matching the pattern. Editing a count would hide the defect instead.
#
# RETIRED 2026-11-11 by P06-038: `public.reconcile_user_data_export_jobs` was (1, 1) — it expired DSAR
# export archives by deleting their catalog rows after lifting `storage.protect_delete`. Migration
# 20270118122200_dsar_export_cleanup_registry_queue.sql releases the job's reference and queues the
# archive as `deletion_eligible`, so the P06-024 worker erases it through the Storage API and
# `record_attachment_deletion_outcome` writes the result. Entry removed, the function must stay clean.
#
# RETIRED 2026-11-11 by P06-061 — the list is now empty, which is a different claim from "erasure works".
# `public.purge_expired_link_previews` was (1, 1): it expired link-preview cache rows and then deleted the
# thumbnails' catalog rows after lifting `storage.protect_delete`. Migration
# 20270118122300_link_preview_cleanup_registry_queue.sql derives each thumbnail's path with
# `attachment_path_from_public_url`, releases the cache reference explicitly, and queues the thumbnails
# nothing references as `deletion_eligible`. An empty baseline means no SQL path in the repository erases a
# Storage object any more. It does NOT mean any object has been erased: that is the P06-024 worker's job, and
# until it is scheduled and its knob opened, queued rows keep their bytes. Read the summary line as
# "no offenders left to baseline", never as "erasure verified" — the line itself still says so.
KNOWN_UNSAFE: dict[str, tuple[int, int, str]] = {
}

FUNCTION_START = re.compile(
    r"create\s+(?:or\s+replace\s+)?function\s+([a-zA-Z_][\w.]*)\s*\(", re.IGNORECASE
)
STORAGE_DELETE = re.compile(r"delete\s+from\s+storage\.objects\b", re.IGNORECASE)
BYPASS = re.compile(r"set_config\(\s*'storage\.allow_delete_query'", re.IGNORECASE)
DOLLAR_TAG = re.compile(r"\$[a-zA-Z_]*\$")

# --------------------------------------------------------------------------------------
# Client / Edge Function surface (P00-104).
#
# The same anti-pattern is reachable without writing any SQL: PostgREST exposes
# `storage.objects` as a table, so `postgrest.from("objects").delete(...)` in Kotlin or
# `rest.delete("objects", ...)` in an Edge Function orphans bytes exactly like the SQL did.
# Verified clean on 2026-11-09: the client deletes through `BucketApi.delete` (Storage API)
# and the only Edge PostgREST delete targets `device_tokens`. Baseline is therefore ZERO --
# this is a prohibition, not an allowance.
# --------------------------------------------------------------------------------------
CATALOG_ACCESS = re.compile(
    r"""(?:postgrest\s*(?:\.from\(|\[)\s*['"]objects['"]"""      # Kotlin postgrest
    r"""|\.schema\(\s*['"]storage['"]\s*\)"""                    # switching to the storage schema
    r"""|(?:rest|client)\s*\.\s*(?:delete|read|from)\(\s*['"]objects['"]"""  # Edge RestClient
    r"""|/rest/v1/objects\b"""                                   # hand-rolled PostgREST URL
    r"""|['"]storage\.objects['"]"""                             # fully-qualified table name
    r""")""",
    re.IGNORECASE | re.VERBOSE,
)
CLIENT_GLOBS = (
    "core/**/*.kt",
    "feature/**/*.kt",
    "androidApp/**/*.kt",
    "supabase/functions/**/*.ts",
)
TEST_PATH_MARKERS = (
    "/commonTest/", "/androidUnitTest/", "/androidInstrumentedTest/",
    "/jvmTest/", "/iosTest/", "/test/", "_test.ts", ".test.ts",
)


def is_test_path(path: Path) -> bool:
    text = "/" + path.as_posix()
    return any(marker in text for marker in TEST_PATH_MARKERS) or path.name.endswith("Test.kt")


def scan_client_surface(root: Path) -> list[str]:
    """Fail on any production client/Edge access to the storage.objects catalog table.

    Test sources are skipped: a regression test may legitimately name the forbidden pattern.
    Comments are not stripped here -- these are Kotlin/TS files, and a commented-out violation
    is still worth a human look rather than silent passage.
    """
    errors: list[str] = []
    for pattern in CLIENT_GLOBS:
        for path in sorted(root.glob(pattern)):
            if not path.is_file() or is_test_path(path):
                continue
            if "build/" in path.as_posix() or "node_modules/" in path.as_posix():
                continue
            try:
                text = path.read_text(encoding="utf-8")
            except (OSError, UnicodeError):
                continue
            for number, line in enumerate(text.splitlines(), start=1):
                if CATALOG_ACCESS.search(line):
                    errors.append(
                        f"{path.relative_to(root)}:{number}: direct access to the storage.objects "
                        "catalog. Deleting rows there orphans the physical object. Use the Storage "
                        "API (BucketApi.delete / storage.from(bucket).remove)."
                    )
    return errors


def strip_comments(sql: str) -> str:
    """Remove -- and nested /* */ comments, preserving newlines and dollar-quoted bodies.

    A `--` inside a dollar-quoted body is still a plpgsql comment, so it is stripped too.
    String literals are preserved **and skipped as comment candidates**: a literal containing
    `--` or `/*` is data, so it neither hides nor fakes a finding. A literal that really does
    contain an executable `delete from storage.objects` would be missed by this gate, and none
    exists; the scan is a ratchet over real statements, not a SQL interpreter.
    """
    out: list[str] = []
    i = 0
    n = len(sql)
    while i < n:
        if sql.startswith("'", i):
            # A single-quoted literal is copied verbatim: a comment marker INSIDE a string is data, not
            # a comment. Without this, a legitimate literal such as '%/*' (matching a wildcard MIME
            # pattern like 'image/*') opens a block comment that never closes and silently swallows the
            # rest of the file, so every function after it goes unscanned. Found 2026-11-10 by
            # 20270118121100_upload_reservation.sql, whose wildcard-aware content-type check needs
            # exactly that literal. '' is the escaped quote inside a literal. A backslash is copied as
            # data, which is correct while standard_conforming_strings is on -- as it is by default and in
            # every migration here (20261018120000:80 builds '\' , '\\', '\%' literals and depends on
            # that). E-strings, which would give a backslash meaning, are not modelled and none exists in
            # this repository (checked 2026-11-10).
            out.append("'")
            i += 1
            while i < n:
                if sql[i] == "'":
                    if i + 1 < n and sql[i + 1] == "'":
                        out.append("''")
                        i += 2
                        continue
                    out.append("'")
                    i += 1
                    break
                out.append(sql[i])
                i += 1
        elif sql.startswith("--", i):
            end = sql.find("\n", i)
            i = n if end < 0 else end
        elif sql.startswith("/*", i):
            depth = 1
            i += 2
            while i < n and depth:
                if sql.startswith("/*", i):
                    depth += 1
                    i += 2
                elif sql.startswith("*/", i):
                    depth -= 1
                    i += 2
                else:
                    if sql[i] == "\n":
                        out.append("\n")
                    i += 1
            out.append(" ")
        else:
            out.append(sql[i])
            i += 1
    return "".join(out)


def function_bodies(sql: str) -> list[tuple[str, str]]:
    """Return (name, body) for each CREATE FUNCTION, using the dollar-quote tag to find the end.

    All bodies in this repository are dollar-quoted ($$, $job$, $retention$). A function whose
    body cannot be located is reported by the caller rather than silently treated as safe.
    """
    code = strip_comments(sql)
    results: list[tuple[str, str]] = []
    for match in FUNCTION_START.finditer(code):
        tag_match = DOLLAR_TAG.search(code, match.end())
        if tag_match is None:
            results.append((match.group(1).lower(), ""))
            continue
        tag = tag_match.group(0)
        close = code.find(tag, tag_match.end())
        if close < 0:
            results.append((match.group(1).lower(), ""))
            continue
        results.append((match.group(1).lower(), code[tag_match.end() : close]))
    return results


def scan(migration_dir: Path) -> tuple[dict[str, tuple[str, int, int]], list[str]]:
    """Latest definition per function -> (filename, delete_count, bypass_count)."""
    latest: dict[str, tuple[str, int, int]] = {}
    errors: list[str] = []
    files = sorted(migration_dir.glob("*.sql"))
    if not files:
        return latest, [f"No migrations found in {migration_dir}"]
    for path in files:
        try:
            sql = path.read_text(encoding="utf-8")
        except (OSError, UnicodeError) as error:
            errors.append(f"Unreadable migration {path.name}: {error}")
            continue
        for name, body in function_bodies(sql):
            if not body:
                # SQL-language or unparsed body: judge the whole statement conservatively.
                errors.append(
                    f"{path.name}: could not locate a dollar-quoted body for {name}; "
                    "review manually (this gate only understands dollar-quoted bodies)"
                )
                continue
            latest[name] = (
                path.name,
                len(STORAGE_DELETE.findall(body)),
                len(BYPASS.findall(body)),
            )
    return latest, errors


def evaluate(latest: dict[str, tuple[str, int, int]]) -> list[str]:
    errors: list[str] = []
    unsafe = {n: v for n, v in latest.items() if v[1] or v[2]}

    for name, (filename, deletes, bypasses) in sorted(unsafe.items()):
        if name not in KNOWN_UNSAFE:
            errors.append(
                f"NEW unsafe Storage deletion in {name} ({filename}): "
                f"{deletes} DELETE, {bypasses} bypass. SQL deletion orphans objects; "
                "use the Storage API. See docs/security/incident-storage-erasure-failure.md."
            )
            continue
        allowed_deletes, allowed_bypasses, task = KNOWN_UNSAFE[name]
        if deletes > allowed_deletes or bypasses > allowed_bypasses:
            errors.append(
                f"{name} ({filename}) grew beyond its recorded baseline: "
                f"DELETE {deletes} > {allowed_deletes} or bypass {bypasses} > {allowed_bypasses}. "
                f"{task} must reduce this, not extend it."
            )

    for name, (_, _, task) in sorted(KNOWN_UNSAFE.items()):
        if name not in latest:
            errors.append(
                f"{name} is listed in KNOWN_UNSAFE but no longer defined by any migration. "
                f"Update the baseline deliberately as part of {task}."
            )
        elif name not in unsafe:
            errors.append(
                f"{name} is now safe but still listed in KNOWN_UNSAFE. "
                f"Tighten the ratchet: remove the entry and cite {task}."
            )
    return errors


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--migrations", type=Path, default=MIGRATIONS)
    parser.add_argument("--list", action="store_true", help="print the live unsafe inventory")
    args = parser.parse_args(argv)

    latest, errors = scan(args.migrations)
    if args.list:
        unsafe = {n: v for n, v in latest.items() if v[1] or v[2]}
        print(f"Functions scanned: {len(latest)}")
        print(f"Still unsafe: {len(unsafe)} (baseline {len(KNOWN_UNSAFE)})")
        for name, (filename, deletes, bypasses) in sorted(unsafe.items()):
            task = KNOWN_UNSAFE.get(name, (0, 0, "UNTRACKED"))[2]
            print(f"  {name:<46} del={deletes} bypass={bypasses}  {task}  ({filename})")

    errors = errors + evaluate(latest) + scan_client_surface(ROOT)
    if errors:
        print("Storage erasure ratchet: FAIL", file=sys.stderr)
        for error in errors:
            print(f"  - {error}", file=sys.stderr)
        return 1
    if not args.list:
        print(
            f"Storage erasure ratchet: OK ({len(latest)} functions, "
            f"{len(KNOWN_UNSAFE)} known-unsafe baselined; client/Edge catalog access: none). "
            "This is NOT a claim that erasure works."
        )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
