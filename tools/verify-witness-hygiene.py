#!/usr/bin/env python3
"""Gate: the PGlite witnesses exit with a status that means what their printed summary claims.

    python3 tools/verify-witness-hygiene.py [--report]

Why this exists, measured rather than imagined (2026-11-16): the P02-038 witness printed
`directory fetch bound: 11 groups of assertions passed` and I recorded that as a pass. Running the same file
straight gave exit status **99**; `npm test` gave **100**. PGlite leaves its WASM instance running after the last
query, and a Node process that exits around it returns non-zero *with no error message*. Four of the five witness
directories had that defect until this gate was written — every assertion passing, every `npm test` red. `docs/qa/static-verification-baseline.md` §5 already warns
about capturing status through a pipe; this is the same trap from the other side, where the *stdout* was believed
and the status was never asked.

So the harness convention gets enforced instead of remembered:

* **A witness settles its own exit status** — either `await <handle>.close()` (after its last query, on the
  variable the file actually constructed, so a `db.close()` copied into a file that names its handle `pg` does not
  satisfy the rule) or a top-level `process.exit(...)`, which is what six older retention witnesses already do.
* **Every test file in the directory is wired into `npm test`** — an unwired file is a file that never runs, which
  is how a second witness can sit next to a green one and prove nothing.
* **The applied migration chain is documented per directory** — every `supabase/migrations/<timestamp>_*.sql` a
  test replays has to appear in that directory's README. This is the direct antidote to the AUDIT-038/374 error:
  a read-back expectation measured on a three-file chain was handed to the owner as though it were measured on the
  six files that touch the table, and live Postgres answered `1` where the note said `0`. A reader who can see
  which files a witness applies can see which facts it cannot possibly have measured.

What this does NOT check, admitted rather than hidden: that the assertions in a witness are true, that a chain
documented in a README is the *complete* set of migrations the schema needs (a directory may legitimately apply four
of a table's six files — the rule makes that visible, it does not call it wrong), or that Node is even installed.
It is a static check on harness hygiene, run with `python3`, no build, no device, no database.
"""

from __future__ import annotations

import json
import re
import sys
from pathlib import Path

# Two forms a witness uses: the full `../../supabase/migrations/NNNN_name.sql` path, and a bare quoted filename
# handed to a loop that builds the path itself (tools/mls-group-lifecycle-tests does that). Matching only the first
# would let a directory dodge the documented-chain rule by styling its list differently, which is the same blind
# spot as a rule that can never match.
MIGRATION_RE = re.compile(r"(?:migrations/[\w./-]*|['\"])(\d{14})_([a-z0-9_]+)\.sql['\"]?")
PGlite_CONSTRUCT = re.compile(r"const\s+([A-Za-z_$][\w$]*)\s*=\s*new\s+PGlite\s*\(")


def witnesses(root: Path) -> list[Path]:
    """Every `*.test.mjs` under a tools/*-tests directory that has a package.json with a test script."""
    found: list[Path] = []
    for pkg in sorted(root.glob("tools/*-tests/package.json")):
        try:
            data = json.loads(pkg.read_text(encoding="utf-8"))
        except json.JSONDecodeError:
            continue
        if (data.get("scripts") or {}).get("test"):
            found.extend(sorted(pkg.parent.glob("*.test.mjs")))
    return found


def _script_of(test_file: Path) -> tuple[dict, str, list[str]]:
    pkg = test_file.parent / "package.json"
    data = json.loads(pkg.read_text(encoding="utf-8"))
    return data, (data.get("scripts") or {}).get("test", ""), sorted(pkg.parent.glob("*.test.mjs"))


def runnable_dirs(root: Path) -> list[Path]:
    """Every `tools/*-tests` directory holding witness files, whether or not it can be run."""
    return sorted({p.parent for p in root.glob("tools/*-tests/*.test.mjs")})


def findings(root: Path) -> list[str]:
    out: list[str] = []
    # A directory of witnesses with no manifest is invisible to every rule below: `witnesses()` walks package.json
    # because that is what makes a file runnable, and three directories (p03-097, p03-098, p03-100) had been sitting
    # in that blind spot — cited by the roadmap as evidence, unrunnable from a fresh clone, since node_modules is
    # gitignored. Checked first, so the rest of the gate cannot be satisfied by hiding a directory from it.
    for d in runnable_dirs(root):
        if not (d / "package.json").exists():
            out.append(f"{d.relative_to(root)}: witness files with no package.json — nothing can run them, so "
                       f"nothing re-measures what they assert (add the manifest the sibling directories have)")
            continue
        try:
            script = (json.loads((d / "package.json").read_text(encoding="utf-8")).get("scripts") or {}).get("test", "")
        except json.JSONDecodeError:
            out.append(f"{d.relative_to(root)}/package.json: not valid JSON — every rule for this directory is skipped")
            continue
        if not script:
            out.append(f"{d.relative_to(root)}: a manifest with no `scripts.test` — the witnesses exist but no "
                       f"command runs them, which is the same defect as a missing manifest wearing a costume")

    files = witnesses(root)
    if not files:
        # Appended, not returned: the directory-level checks above are the ones that explain *why* nothing was
        # found — a broken or missing manifest hides every witness — and returning here would replace that
        # diagnosis with a message that reads like the witnesses were deleted.
        out.append(f"no runnable PGlite witness found under {root}/tools/*-tests — the manifest glob is what this "
                   f"gate trusts, so a renamed directory or an unparseable package.json silently disables every "
                   f"rule below")

    seen_dirs: set[Path] = set()
    for test in files:
        text = test.read_text(encoding="utf-8")
        rel = test.relative_to(root)

        # 1. the handle name is whatever the file constructed; a hardcoded `db` would pass a file that cannot work.
        handles = PGlite_CONSTRUCT.findall(text)
        if not handles:
            out.append(f"{rel}: no `const x = new PGlite(...)` — this gate cannot tell which handle must be closed")
            handles = []
        # `process.exit(...)` settles the status the same way, and six retention witnesses take that route; it is
        # accepted but reported, because `process.exitCode = 1` is *not* an immediate exit and saves nothing.
        exits_now = bool(re.search(r"^\s*process\.exit\(", text, flags=re.MULTILINE))
        for handle in handles:
            closes = re.findall(rf"^await {re.escape(handle)}\.close\(\);$", text, flags=re.MULTILINE)
            if not closes and exits_now:
                continue
            if not closes:
                out.append(f"{rel}: `{handle}` is never closed and the file never calls `process.exit()` — a witness "
                           f"that exits around PGlite's live WASM instance returns a non-zero status with no "
                           f"message, so a passing summary is not a passing run (measured: rc=99 and rc=100 on "
                           f"three files under tools/retention-tests/, all printing PASS)")
            elif len(closes) > 1:
                out.append(f"{rel}: {len(closes)} top-level `await {handle}.close();` calls — the second one runs "
                           f"against a closed database and raises `PGlite is closed`")
            else:
                close_at = text.rindex(f"await {handle}.close();")
                last_query = max((text.rindex(call) for call in (f"{handle}.query(", f"{handle}.exec(")
                                  if call in text), default=-1)
                if last_query > close_at:
                    out.append(f"{rel}: a `{handle}.query()`/`{handle}.exec()` follows the close — that statement "
                               f"throws `PGlite is closed` after the summary has already been printed")

        if test.parent in seen_dirs:
            continue
        seen_dirs.add(test.parent)

        # 2. a file that no script runs is a file that never ran
        _, script, siblings = _script_of(test)
        missing = [s.name for s in siblings if s.name not in script]
        if missing:
            out.append(f"{test.parent.relative_to(root)}: `npm test` does not run "
                       f"{', '.join(missing)} — an unwired witness asserts nothing and reports success")

        # 3. the chain a witness applies has to be readable from its own directory
        readme = test.parent / "README.md"
        if not readme.exists():
            out.append(f"{test.parent.relative_to(root)}: no README.md — the applied migration chain is the one fact "
                       f"a reader needs to know which claims this witness cannot make")
            continue
        doc = readme.read_text(encoding="utf-8")
        applied: dict[str, str] = {}
        for other in siblings:
            for stamp, name in MIGRATION_RE.findall(other.read_text(encoding="utf-8")):
                applied[stamp] = name
        undocumented = sorted(f"{stamp}_{applied[stamp]}.sql" for stamp in applied if stamp not in doc)
        if undocumented:
            out.append(f"{readme.relative_to(root)}: this directory replays {', '.join(undocumented)} but the "
                       f"README names none of them — a number measured on this chain is only trustworthy to the "
                       f"extent the reader can see the chain (AUDIT-374: a three-file fixture was quoted as if it "
                       f"were the deployed six)")
        if "npm test" not in doc:
            out.append(f"{readme.relative_to(root)}: no `npm test` line — the exit status is part of the result, so "
                       f"the README has to give the command that produces it")
    return out


def facts(root: Path) -> dict:
    files = witnesses(root)
    applied: dict[str, set[str]] = {}
    closed = 0
    for test in files:
        text = test.read_text(encoding="utf-8")
        handles = PGlite_CONSTRUCT.findall(text)
        if handles and (re.search(rf"^await {handles[0]}\.close\(\);$", text, flags=re.MULTILINE)
                        or re.search(r"^\s*process\.exit\(", text, flags=re.MULTILINE)):
            closed += 1
        for stamp in MIGRATION_RE.findall(text):
            applied.setdefault(test.parent.name, set()).add(stamp[0])
    return {
        "witness directories": len(applied),
        "witness test files": len(files),
        "files settling their exit status": closed,
        "distinct migrations replayed": sorted({s for v in applied.values() for s in v}),
        "admitted limit": "nothing here runs node; the exit-code behaviour this gate enforces is measured by "
                         "`npm test` in each directory, and this file only proves the conditions that make it 0",
    }


def main(argv: list[str]) -> int:
    root = Path(__file__).resolve().parent.parent
    if "--report" in argv:
        for key, value in facts(root).items():
            print(f"  {key}: {value}")
        return 0
    found = findings(root)
    for finding in found:
        print(f"FINDING: {finding}")
    if found:
        print(f"FAIL: witness hygiene — {len(found)} finding(s)")
        return 1
    info = facts(root)
    print(f"PASS: witness hygiene — {info['witness test files']} PGlite witness files in "
          f"{info['witness directories']} directories all settle their exit status (handle closed after the last "
          f"query, or `process.exit`), all run under `npm test`, and all document the migration chain they replay, "
          f"so a green summary and a green exit code mean the same thing")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
