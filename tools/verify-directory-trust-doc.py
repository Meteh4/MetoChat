#!/usr/bin/env python3
"""Guard the admin-facing MLS directory boundary in `supabase/README.md` (P02-040).

WHY THIS EXISTS. The box is a documentation box with a sharp acceptance: "administrators can distinguish RLS
authorization from key authenticity." Before this change, the file an administrator actually reads did not contain
the string "MLS" once (measured: 0 occurrences in its 810 lines), so the E2EE directory was invisible there while
`20270118123900_mls_device_registration.sql` was stating in its own header that the server cannot verify a
signature. A doc-only close is worth exactly as much as the check that keeps it true, and the failure mode is
specific: a later migration grants `authenticated` write access on `mls_key_packages`, or turns a trigger function
into a plain function, the README keeps describing the old boundary, and every code path still compiles.

WHAT IT CHECKS, and where each rule comes from:

  D1 PRESENCE   the subsection names the four directory objects and every MLS function that `authenticated` may
                execute. The name list is produced by replaying the shipped migrations, not by a hand-picked
                tuple, so a new `*_mls_*` RPC that grants itself to `authenticated` shows up as an unnamed row.
  D2 NUMBERS    every count the subsection quotes — policies per table, RLS state, client-role privileges, CHECK
                constraints, the callable/platform-only split — is re-derived from `supabase/migrations/`.
                `--report` prints the derived table, so the README's numbers are generated rather than asserted.
                A number that drifts is a sentence that became false, and the fix is the sentence.
  D3 NO-OVERCLAIM  no sentence may assert that the server verifies a credential. Phrases are banned *unless the
                same sentence negates them*, the way `verify-mls-revoke-claims.py` R3 works: "It **cannot** verify
                the signature" passes, "the signature is verified server-side" fails. A plain word ban would be
                satisfied by deleting the disclosure, which is the worse outcome.
  D4 QUOTES / RUNBOOK  the migration sentences the subsection quotes are re-read from those migrations each run,
                and the re-check query is still present, still catalog-only, still SELECT-only.
  D5 SEPARATION  the subsection still says revoking a device retires its directory row and does not evict it from
                a group. Not decoration: it is the one place where a grant table can quietly grow into a promise
                about protocol state.

It replays migrations and reads files; it connects to nothing. The live catalog was compared once, read-only, on
2026-11-16 (the subsection documents the query so anyone can re-run it), and this file re-derives the same numbers
from SQL so they stay checkable without credentials.
"""

from __future__ import annotations

import argparse
import importlib.util
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
README = Path("supabase/README.md")
REGISTRATION = Path("supabase/migrations/20270118123900_mls_device_registration.sql")
HEADING = "### The MLS device directory: what RLS decides, and what it cannot"

DIRECTORY_TABLES = (
    "mls_devices",
    "mls_device_key_history",
    "mls_key_packages",
    "mls_device_challenges",
)
NO_CLIENT_ACCESS = ("mls_key_packages", "mls_device_challenges")
WRITE_PRIVS = ("insert", "update", "delete", "truncate")
CLIENT_ROLES = ("anon", "authenticated")
NAME_FN = re.compile(r"create\s+(?:or\s+replace\s+)?function\s+public\.(\w+)\s*\(", re.I)

# Phrases that would hand the database an authority it does not have, each allowed inside a negation.
OVERCLAIM = (
    r"\b(?:the\s+)?(?:server|database|sql|rls|postgres|migration)\b[^.]{0,60}\b(?:verif\w+|validat\w+|confirms?|proves?)\b[^.]{0,44}\b(?:signature|credential|binding|key)\b",
    r"\b(?:signature|credential|binding)\b[^.]{0,44}\b(?:is|are|gets|becomes)\s+(?:verified|validated|checked|proven|confirmed)\b",
    r"\b(?:cryptographically|provably|guaranteed)\s+(?:authentic|valid|correct)\b",
    r"\bcannot\s+be\s+forged\b",
    r"\bkey\s+transparency\b",
)
NEGATION = r"\b(?:not|never|cannot|can't|without|only|refus\w*|unable|incapable|absent|invisible|nothing)\b"


def load_reader():
    """Reuse the migration tokenizer that `verify-mls-key-history-ledger.py` already tests.

    Two SQL parsers in one repository would disagree about dollar quotes, and the disagreement would read as a
    schema change. That guard's `statements()` survived two documented parse bugs; this file inherits the fix.
    """
    path = ROOT / "tools/verify-mls-key-history-ledger.py"
    spec = importlib.util.spec_from_file_location("verify_mls_key_history_ledger", path)
    if spec is None or spec.loader is None:  # pragma: no cover - only reachable if the file is gone
        raise SystemExit(f"cannot load the shared SQL reader from {path}")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def section_of(text: str) -> tuple[str, int]:
    """The subsection's text and its starting line. A missing subsection is a refusal, never a pass.

    Ends at the next heading of *any* level, skipping fenced blocks: the sibling subsections here are `###`, so
    stopping only at `##` handed the checker the rest of section 4 as if it were this subsection's text -- a
    `section_of` that wide reports on prose it does not own, and the first symptom is its code-fence scan
    counting 12 blocks where this subsection has one.
    """
    lines = text.splitlines()
    for i, line in enumerate(lines):
        if line.startswith(HEADING):
            out = [line]
            fenced = False
            for nxt in lines[i + 1 :]:
                if nxt.startswith("```"):
                    fenced = not fenced
                elif not fenced and nxt.startswith("#"):
                    break
                out.append(nxt)
            return "\n".join(out), i + 1
    return "", 0


def sentences(text: str) -> list[str]:
    flat = re.sub(r"\s+", " ", re.sub(r"`|\*\*?", "", text))
    return [s.strip() for s in re.split(r"(?<=[.!?])\s+", flat) if s.strip()]


class Boundary:
    """The directory's grants, policies and function ACLs, replayed from the shipped migration history."""

    def __init__(self, root: Path) -> None:
        self.reader = load_reader()
        self.history = self.reader.read_history(root)
        if not self.history:
            raise SystemExit(f"no migrations under {root / 'supabase/migrations'}; refusing to certify a boundary")
        self._stmts = [(n, s) for n, sql in self.history for s in self.reader.statements(sql)]
        if not self._stmts:
            raise SystemExit("the migration history parsed to zero statements; refusing to certify a boundary")

    def tables(self) -> dict[str, dict]:
        out: dict[str, dict] = {}
        for table in DIRECTORY_TABLES:
            full = f"public.{table}"
            state = {
                "rls": False,
                "forced": False,
                "policies": {},
                "privs": {role: set(self.reader.PRIV_WORDS) for role in CLIENT_ROLES},
            }
            for _name, stmt in self._stmts:
                m = re.match(
                    rf"\s*(grant|revoke)\s+(.*?)\s+(?:on\s+table\s+)?{re.escape(full)}\s+(?:from|to)\s+(.*)",
                    stmt,
                    re.I | re.S,
                )
                if m:
                    verb, found = m.group(1).lower(), self.reader.priv_list(m.group(2))
                    for role in self.reader.role_names(m.group(3)):
                        targets = CLIENT_ROLES if re.fullmatch(r"public", role, re.I) else (role,)
                        for t in targets:
                            if t in state["privs"]:
                                if verb == "grant":
                                    state["privs"][t] |= found
                                else:
                                    state["privs"][t] -= found
                if re.search(rf"alter\s+table\s+(?:only\s+)?{re.escape(full)}\s+enable\s+row\s+level\s+security", stmt, re.I):
                    state["rls"] = True
                if re.search(rf"alter\s+table\s+(?:only\s+)?{re.escape(full)}\s+force\s+row\s+level\s+security", stmt, re.I):
                    state["forced"] = True
                if re.search(rf"alter\s+table\s+(?:only\s+)?{re.escape(full)}\s+disable\s+row\s+level\s+security", stmt, re.I):
                    state["rls"] = state["forced"] = False
                p = re.search(
                    r'create\s+(?:or\s+replace\s+)?policy\s+(?:"([^"]+)"|(\w+))\s+on\s+(?:only\s+)?'
                    + re.escape(full)
                    + r"\b(.*?)(?:$|;)",
                    stmt,
                    re.I | re.S,
                )
                if p:
                    rest = p.group(3)
                    cmd = re.search(r"\bfor\s+(all|select|insert|update|delete|truncate)\b", rest, re.I)
                    roles = re.search(r"\bto\s+([a-z_][a-z_,\s]*?)(?:\s+using|\s+with\s+check|$)", rest, re.I)
                    state["policies"][p.group(1) or p.group(2)] = (
                        (cmd.group(1) if cmd else "all").lower(),
                        self.reader.role_names(roles.group(1)) if roles else ["PUBLIC"],
                    )
                    continue
                d = re.search(
                    r'drop\s+policy\s+(?:if\s+exists\s+)?(?:"([^"]+)"|(\w+))\s+on\s+(?:only\s+)?' + re.escape(full),
                    stmt,
                    re.I,
                )
                if d:
                    state["policies"].pop(d.group(1) or d.group(2), None)
            out[table] = state
        if not any(s["policies"] for s in out.values()):
            raise SystemExit("no policy parsed on any directory table; the parse went blind, so no result here is trustworthy")
        return out

    def functions(self) -> dict[str, dict]:
        """`*mls*` functions in public, with the client roles that may execute them after replay.

        EXECUTE starts granted to PUBLIC because that is what Postgres hands a new function. Starting from
        "forbidden" would make every forgotten `revoke` look like a boundary, which is the wrong direction to err in.
        """
        state: dict[str, dict] = {}
        for name, stmt in self._stmts:
            m = NAME_FN.search(stmt)
            if not m or "mls" not in m.group(1).lower():
                continue
            fn = m.group(1)
            tag_m = re.search(r"\$(\w*)\$", stmt)
            if not tag_m:
                raise SystemExit(f"{name}: public.{fn} has no dollar-quoted body; refusing to bound it")
            tag = tag_m.group(0)
            start = stmt.find(tag)
            end = stmt.find(tag, start + len(tag))
            if end == -1:
                raise SystemExit(f"{name}: public.{fn} dollar-quote {tag} never closes; refusing to guess")
            header = stmt[:start]
            entry = state.setdefault(
                fn,
                {
                    "definer": False,
                    "search_path": False,
                    "pinned_to": "",
                    "trigger": False,
                    "anon": True,
                    "authenticated": True,
                },
            )
            entry["definer"] = bool(re.search(r"security\s+definer", header, re.I))
            pinned = re.search(r"set\s+search_path\s*=\s*(?:'([^']*)'|\"([^\"]*)\"|([^\s;]+))", header, re.I)
            entry["search_path"] = bool(pinned)
            entry["pinned_to"] = re.sub(r"\s+", " ", next((g for g in pinned.groups() if g), "")) if pinned else None
            entry["trigger"] = bool(re.search(r"returns\s+trigger", header, re.I))
        for name, stmt in self._stmts:
            if not re.match(r"\s*(grant|revoke)\b", stmt, re.I) or "function" not in stmt.lower():
                continue
            edge = re.search(r"\b(to|from)\s+([^;]+?)\s*;?\s*$", stmt, re.I | re.S)
            if not edge:
                continue
            verb = "grant" if re.match(r"\s*grant\b", stmt, re.I) else "revoke"
            names = re.findall(r"public\.(\w+)\s*\(", stmt, re.I)
            if not names:
                continue
            roles = self.reader.role_names(edge.group(2))
            for fn in names:
                if fn not in state:
                    continue
                for role in roles:
                    targets = CLIENT_ROLES if re.fullmatch(r"public", role, re.I) else (role,)
                    for t in targets:
                        if t in CLIENT_ROLES:
                            state[fn][t] = verb == "grant"
        if not state:
            raise SystemExit("no MLS function parsed from the migrations; refusing to certify a boundary")
        return state

    def check_constraints(self, table: str) -> list[str]:
        names: list[str] = []
        for _name, stmt in self._stmts:
            if not re.search(rf"create\s+table(?:\s+if\s+not\s+exists)?\s+public\.{table}\b", stmt, re.I):
                continue
            names.extend(c.group(1) for c in re.finditer(r"constraint\s+(\w+)\s+check\s*\(", stmt, re.I))
        return names

    def rows(self) -> list[str]:
        """The lines the README must carry verbatim, generated from the replay.

        The table and the three lists are generated rather than transcribed: this subsection's whole value is that
        its numbers describe the SQL, and a hand-copied number is a number nobody re-measured.
        """
        tables = self.tables()
        functions = self.functions()
        calls = sorted(f for f, s in functions.items() if s["authenticated"] and not s["trigger"])
        platform = sorted(f for f, s in functions.items() if not s["authenticated"] and not s["trigger"])
        trigger = sorted(f for f, s in functions.items() if s["trigger"])
        anon = sorted(f for f, s in functions.items() if s["anon"])
        checks = self.check_constraints("mls_devices")
        out = []
        for table in DIRECTORY_TABLES:
            s = tables[table]
            n = len(s["policies"])
            pol = f"{n} SELECT-only policies" if n else f"{n} policies (RLS denies by default)"
            auth = sorted(s["privs"]["authenticated"])
            an = sorted(s["privs"]["anon"])
            out.append(
                f"| `{table}` | {'on' if s['rls'] else 'OFF'}, {'forced' if s['forced'] else 'not forced'} | {pol} "
                f"| `authenticated`: {', '.join(auth) if auth else 'nothing'}; `anon`: {', '.join(an) if an else 'nothing'} |"
            )
        out.append(f"- Client-callable MLS functions ({len(calls)} of {len(functions)}): " + "; ".join(calls))
        out.append(f"- Not callable from a client token ({len(platform)}): " + "; ".join(platform))
        out.append(f"- Trigger functions ({len(trigger)}): " + "; ".join(trigger))
        out.append(
            f"- MLS functions whose ACL still lists `anon` ({len(anon)}): " + ("; ".join(anon) if anon else "none")
        )
        unpinned = sorted(f for f, s in functions.items() if not s["search_path"])
        loose = sorted(f for f, s in functions.items() if s["search_path"] and s["pinned_to"])
        invoker = sorted(f for f, s in functions.items() if not s["definer"])
        out.append(
            f"- `security definer` ({len(functions) - len(invoker)} of {len(functions)}); "
            + (f"not definer: " + "; ".join(invoker) if invoker else "every MLS function is a definer")
        )
        out.append(
            f"- search_path: {len(functions) - len(unpinned) - len(loose)} of {len(functions)} pin it to the empty "
            f"schema; {len(loose)} pin it to something wider"
            + (f" ({'; '.join(loose)})" if loose else " (none)")
            + f"; {len(unpinned)} pin it nowhere"
            + (f" ({'; '.join(unpinned)})" if unpinned else " (none)")
        )
        out.append(f"- `mls_devices` CHECK constraints ({len(checks)}): " + "; ".join(checks))
        return out

    def summary(self) -> str:
        tables = self.tables()
        functions = self.functions()
        return (
            f"{len(functions)} MLS functions ({sum(1 for s in functions.values() if s['authenticated'] and not s['trigger'])} "
            f"client-callable, {sum(1 for s in functions.values() if s['trigger'])} trigger), policies "
            + "/".join(str(len(tables[t]["policies"])) for t in DIRECTORY_TABLES)
            + f", {len(self.check_constraints('mls_devices'))} CHECK constraints on mls_devices"
        )


def check(root: Path) -> tuple[list[str], list[str]]:
    errors: list[str] = []
    notes: list[str] = []
    readme = (root / README).read_text(encoding="utf-8")
    body, start_line = section_of(readme)
    if not body:
        return (
            [f"{README}: the subsection {HEADING!r} is missing, so nothing in the admin-facing doc describes the directory boundary"],
            notes,
        )
    boundary = Boundary(root)
    tables = boundary.tables()
    functions = boundary.functions()
    callable_fns = sorted(f for f, s in functions.items() if s["authenticated"] and not s["trigger"])
    checks = boundary.check_constraints("mls_devices")

    if "MLS" not in readme:
        errors.append("D1: the README no longer contains the string 'MLS' at all, which is the gap this box was opened for")

    # D1 -- the objects, and every RPC that crosses them, are named.
    missing_objects = [t for t in DIRECTORY_TABLES if f"`{t}`" not in body]
    if missing_objects:
        errors.append("D1: the subsection stopped naming: " + ", ".join(missing_objects))
    unnamed = [f for f in callable_fns if f not in body]
    if not callable_fns:
        errors.append("D1: the replay found no client-callable MLS function; the parse went blind, so this cannot pass")
    elif unnamed:
        errors.append(
            "D1: `authenticated` may execute " + ", ".join(unnamed) + ", which the subsection does not name "
            "-- either the row belongs in the table or the grant should not exist"
        )

    # D2 -- quoted numbers and states, re-derived.
    # The table itself is generated (`--report`), so the subsection has to carry it verbatim: a hand-copied table
    # with the counts right and the privileges wrong is exactly how this kind of doc rots.
    for row in boundary.rows():
        if row not in body:
            errors.append(
                "D2: this generated row is not in the subsection verbatim -- regenerate the table with "
                f"`python3 tools/verify-directory-trust-doc.py --report` instead of editing it: {row[:96]}"
            )
    for table, s in tables.items():
        # Only table rows carry the privilege state; a prose sentence that happens to name the table must not be
        # mistaken for one (it was, and the "missing count" it reported was a row that was never meant to hold it).
        row = next((line for line in body.splitlines() if line.startswith("| `") and f"`{table}`" in line), "")
        if not row:
            errors.append(f"D2: no table row mentions {table}")
            continue
        n = len(s["policies"])
        cells = [c.strip() for c in row.strip().strip("|").split("|")] if row else []
        # Read the cells rather than grepping the line: "2 SELECT-only policies" is the honest phrasing and a
        # substring test for "2 polic" would refuse it. The number is what is being certified, not the wording.
        if len(cells) < 3 or not cells[2].startswith(f"{n} ") or "polic" not in cells[2]:
            errors.append(
                f"D2: the {table} row must state {n} as its policy count (policies found: {sorted(s['policies'])}); "
                "rewrite the row from --report, do not delete the check"
            )
        if len(cells) >= 2 and s["rls"] != cells[1].startswith("on"):
            errors.append(f"D2: the {table} row says RLS is {cells[1]!r} while the migrations leave it enabled={s['rls']}")
        if not s["rls"]:
            errors.append(f"D2: {table} no longer has RLS enabled in the migrations, so the row's 'on' is false")
        writes = {r: sorted(p & set(WRITE_PRIVS)) for r, p in s["privs"].items()}
        if any(writes.values()):
            errors.append(
                f"D2: a client role can write {table} directly ({writes}); the subsection describes a definer-only "
                "directory, and both sentences cannot be true"
            )
        if table in NO_CLIENT_ACCESS and any(s["privs"].values()):
            errors.append(
                f"D2: {table} now grants client roles {({r: sorted(p) for r, p in s['privs'].items()})}; the "
                "subsection says it grants them nothing, which is the point of the mailbox design"
            )
        if s["policies"]:
            cmds = sorted({c for c, _r in s["policies"].values()})
            if cmds != ["select"]:
                errors.append(f"D2: {table} policies are {cmds}, not SELECT-only, so the row's wording is stale")
    # A definer function that is client-callable and pins no search_path is a search_path hijack waiting for a
    # role that can create public.foo(). Trigger functions are exempt: Postgres refuses the direct call.
    loose = sorted(
        f
        for f, s in functions.items()
        if s["authenticated"] and not s["trigger"] and (not s["search_path"] or (s["definer"] and "," in s["pinned_to"]))
    )
    if loose:
        errors.append(
            "D2: client-callable definer functions without a pinned search_path: " + ", ".join(loose)
            + " -- the subsection's promise that the RPCs are the boundary only holds if they resolve to one schema"
        )
    if f"MLS functions ({len(callable_fns)} of {len(functions)})" not in body:
        errors.append(
            f"D2: the subsection must carry the generated count line 'MLS functions ({len(callable_fns)} of "
            f"{len(functions)})'; regenerate it rather than editing the number"
        )
    checks_named = f"CHECK constraints ({len(checks)})"
    if checks and checks_named not in body:
        errors.append(
            f"D2: `mls_devices` carries {len(checks)} CHECK constraints in the shipped DDL, so the subsection must "
            f"read '{checks_named}'; regenerate the line instead of typing a number"
        )

    # D3 -- the boundary is authorization, not proof.
    for pattern in OVERCLAIM:
        for s in sentences(body):
            if re.search(pattern, s, re.I) and not re.search(NEGATION, s, re.I):
                errors.append(
                    f"D3: the subsection hands the database an authority it does not have: {s[:120]!r}. "
                    "Say what RLS and the grants decide instead."
                )
                break

    # D4 -- quoted sentences still exist; the runbook is still a read-only catalog query.
    for quote, origin in (
        ("it may not write the directory", REGISTRATION),
        ("pgcrypto has no Ed25519 verifier", REGISTRATION),
    ):
        text = re.sub(r"\s+", " ", (root / origin).read_text(encoding="utf-8")).lower()
        if quote.lower() not in text:
            errors.append(f"D4: the README quotes {quote!r} from {origin.name}, which no longer says it")
    if "```sql" not in body:
        errors.append("D4: the subsection lost its re-check query, so an administrator has nothing to run")
    else:
        block = body.split("```sql", 1)[1].split("```", 1)[0]
        # A privilege name inside a quoted literal is not a statement, and the catalog query has to name the
        # privileges it filters on. Strip literals before asking whether the block writes anything.
        block = re.sub(r"'[^']*'", "''", block)
        if "pg_policies" not in block and "pg_class" not in block and "pg_proc" not in block:
            errors.append("D4: the re-check block no longer reads a catalog view, so it is not a catalog check")
        if re.search(r"\b(insert|update|delete|truncate|alter|create|drop|grant|revoke|copy)\b", block, re.I):
            errors.append("D4: the re-check block contains a writing statement; it must stay SELECT-only")
        if re.search(r"\bfrom\s+(?:only\s+)?public\.mls_\w+", block, re.I):
            errors.append("D4: the re-check block reads directory rows; catalog views only")

    # D5 -- a directory act is not a group act.
    if not re.search(r"revoke_mls_device[\s\S]{0,420}?\b(?:does not|cannot|never)\b[^.|]{0,90}\b(?:evict|group|member)", body, re.I):
        errors.append(
            "D5: the subsection no longer states that `revoke_mls_device` retires a directory row without evicting "
            "the device from an MLS group"
        )

    notes.append(f"subsection at line {start_line}; derived from migrations: {boundary.summary()}")
    return errors, notes


def main() -> int:
    ap = argparse.ArgumentParser(description="Verify the README's MLS directory trust section against the migrations")
    ap.add_argument("--quiet", action="store_true")
    ap.add_argument("--report", action="store_true", help="print the generated README table body and exit")
    ap.add_argument("--root", type=Path, default=ROOT)
    args = ap.parse_args()
    if args.report:
        for line in Boundary(args.root).rows():
            print(line)
        return 0
    errors, notes = check(args.root)
    for e in errors:
        print(f"FAIL: {e}")
    if not args.quiet:
        for note in notes:
            print(note)
    if errors:
        return 1
    if not args.quiet:
        print("PASS: the admin-facing directory boundary is documented, its numbers are re-derived from the "
              "migrations, and no sentence hands the database a verification it does not perform")
    return 0


if __name__ == "__main__":
    sys.exit(main())
