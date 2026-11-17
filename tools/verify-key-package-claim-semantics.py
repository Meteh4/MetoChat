#!/usr/bin/env python3
"""Ratchet P03-017: a KeyPackage claim is irrevocable consumption, and nothing may ever soften that.

WHY THIS EXISTS (all of the numbers below were measured in AUDIT-321, not assumed). ADR 0078 §1 states the rule
flatly: **"A claim is irrevocable consumption. Claimed KeyPackages are never returned to stock."** Its reason is a
credential one, not a hygiene one: a lease that hands an unused KeyPackage back to the pool lets a second committer
add the same leaf under the same `init_key`, which silently forks an MLS tree.

The semantics turned out to be *already correct* in 132 migrations — which is precisely why this file exists rather
than a feature. Across the whole history, `claimed_at` is written in exactly four places and every one of them sets
`now()`: `20261114143539` (the claim RPC), `20261114143610` and `20261114144144` (the per-package claim inside
`accept_mls_group_commit`), and `20270118130000` (the lifetime-filtered redefinition of the claim RPC). No path
restores one. "Correct today" is not a property the repository protects, and a future migration that adds a
`release`/`restore` "fix" for a stuck add would look reasonable in review while breaking the protocol.

RULES
  R1  Every write to `mls_key_packages.claimed_at` assigns `now()`. No `= null`, no literal, no expression that
      could read as an un-claim.
  R2  Every statement that claims carries a `claimed_at is null` guard in the same statement, so a consumed row can
      never be re-consumed (and a claim never silently overwrites another committer's).
  R3  Every claim site asserts its own effect: the enclosing function must raise `EE024` after the claim, either via
      `get diagnostics … / if updated <> 1` (the commit path) or `returning … / if claimed is null` (the claim RPC).
      Without it a 0-row claim is invisible, the event row is inserted anyway, and a peer is promised a Welcome for
      a package nobody burned — the exact "committer that never delivers a Welcome" failure this box names.
  R4  No `insert into public.mls_key_packages` may name `claimed_at` in its column list. Delete-and-reinsert-as-
      unclaimed is the one restore route an R1-only check would miss.
  R5  No lease-shaped or restore-shaped function may exist for this table. The ADR allows a lease only as
      observability, so the enforceable form of that is: nothing in the schema may be named as a release/restore.

Because migrations are immutable, a rule about what a *function does* is evaluated against the LAST definition of that
function in file order — flagging a superseded old file would be unfixable except by editing history, which is not a
thing a repository can do. R1-R4 stay whole-history on purpose: they forbid a restore anywhere, and any new restore
must arrive in a new file, where it is caught.

R6  Every function that inserts into the mailbox derives `user_id` from `auth.uid()` and never from a caller
    parameter, so a client cannot publish a package onto another account (P03-015: "rejects KeyPackages for another
    account").
R7  The same function must gate the device row on a lifecycle list that excludes every terminal state
    (`revoked`, `replaced`, `legacy_only`) — that is P03-015's "or a revoked credential", and it is the only shape of
    that check SQL can actually perform, since the KeyPackage bytes are opaque base64 to the DS.
R9  Every MLS refusal must arrive as a code. A `raise exception 'EExxx name';` carries the SQLSTATE
    inside the message and reaches PostgREST as `P0001`, which no client can classify; P03-034
    forbids reading the message as the workaround, so the code has to be in `using errcode`.
R10 The standalone claim RPC must bound itself. `get_mls_key_packages` shows any member of a shared
    conversation the peer's unclaimed packages, so presenting the package text is not a limit and the
    claim is irrevocable consumption: without a floor one member can empty a device's mailbox (P03-023).

R8  The offer read and the claim must gate on the *same* lifetime expression. This session added `expires_at` to both
    and the pair is what makes "expired packages are not claimed" true; drift between them is silent and restores the
    original bug (a stale package offered, then destroyed by a claim that failed).

NOT COVERED, deliberately (so the next reader is not misled): whether each claim site sits inside a
`security definer` function with a pinned `search_path`, and whether `EE024` is the *right* refusal for a client.
Those are reviewable facts about specific functions, not invariants that stay true under editing, and a ratchet that
checks the former would be indistinguishable from the schema lints that already exist.
"""

import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
MIGRATIONS = ROOT / "supabase" / "migrations"

TABLE = "mls_key_packages"
CLAIM_ASSIGN = re.compile(r"set\s+claimed_at\s*=\s*([^;\n]+)", re.IGNORECASE)
CLAIM_TARGET = re.compile(r"update\s+public\." + TABLE + r"\b", re.IGNORECASE)
GUARD = re.compile(r"claimed_at\s+is\s+null", re.IGNORECASE)
REFUSAL = re.compile(r"errcode\s*=\s*'EE024'", re.IGNORECASE)
INSERT_COLS = re.compile(r"insert\s+into\s+public\." + TABLE + r"\s*\(([^)]*)\)", re.IGNORECASE)
BAD_FUNCTION = re.compile(
    r"create\s+(?:or\s+replace\s+)?function\s+(?:public\.)?([a-z_0-9]+)", re.IGNORECASE
)
RESTORE_SHAPE = re.compile(r"^(?:release|restore|unclaim|reclaim|revert|return|free|reset)_mls_key_package", re.IGNORECASE)


CODE_IN_MESSAGE = re.compile(r"raise\s+exception\s+'(E[EM]\d{3})\s", re.IGNORECASE)


def strip_comments(text: str) -> str:
    """Drop `--` line comments so a commented-out claim cannot satisfy or fake a rule."""
    return "\n".join(line.split("--", 1)[0] for line in text.split("\n"))


def function_bounds(text: str, offset: int) -> tuple[int, int]:
    """(start, end) of the `create … function` body containing `offset`, end excluded."""
    start = max(
        text.lower().rfind("create or replace function", 0, offset),
        text.lower().rfind("create function", 0, offset),
    )
    if start < 0:
        return 0, len(text)
    tail = text[offset:]
    terminators = [m.start() for m in re.finditer(r"\$\$;", tail)]
    return start, (offset + terminators[0]) if terminators else len(text)


def statement_span(text: str, offset: int) -> tuple[int, int]:
    """The UPDATE statement containing `offset`, bounded by the preceding `update public.<table>` and the `;`."""
    starts = [m.start() for m in CLAIM_TARGET.finditer(text) if m.start() <= offset]
    start = starts[-1] if starts else max(offset - 400, 0)
    end = text.find(";", offset)
    return start, len(text) if end < 0 else end


DEFINITION = re.compile(r"create\s+(?:or\s+replace\s+)?function\s+public\.([a-z_0-9]+)\s*\(", re.IGNORECASE)
TERMINAL_STATES = ("revoked", "replaced", "legacy_only")


def latest_definitions(files: list[tuple[str, str]]) -> dict[str, tuple[str, str]]:
    """`{function name: (file, body)}` for the LAST definition in file order, since migrations are immutable."""
    found: dict[str, tuple[str, str]] = {}
    for name, raw in files:
        text = strip_comments(raw)
        positions = [(match.group(1), match.start()) for match in DEFINITION.finditer(text)]
        for index, (fn, start) in enumerate(positions):
            ends = [m.start() for m in re.finditer(r"\$\$;", text[start:]) if m.start() > 10]
            boundary = start + ends[0] if ends else (
                positions[index + 1][1] if index + 1 < len(positions) else len(text)
            )
            found[fn] = (name, text[start:boundary])
    return found


def evaluate(files: list[tuple[str, str]]) -> list[str]:
    """Findings for a {(name, sql)} set. An empty list is a pass; nothing here is baselined."""
    findings: list[str] = []
    claim_sites = 0
    for name, raw in files:
        text = strip_comments(raw)
        lower = text.lower()

        for match in BAD_FUNCTION.finditer(text):
            fn = match.group(1)
            if RESTORE_SHAPE.match(fn):
                findings.append(
                    f"{name}: function `{fn}` is lease/restore-shaped for {TABLE}; ADR 0078 §1 allows a lease to "
                    "be observability-only, so no schema routine may hand a claimed KeyPackage back"
                )

        for columns in INSERT_COLS.finditer(text):
            if "claimed_at" in columns.group(1).lower():
                findings.append(
                    f"{name}: an insert into {TABLE} names `claimed_at`; consumed state must be created by the "
                    "guarded claim UPDATE (R2/R3), never written, because delete-and-reinsert-as-unclaimed evades R1"
                )

        for assign in CLAIM_ASSIGN.finditer(text):
            claim_sites += 1
            value = assign.group(1).strip().rstrip(",").lower()
            if not value.startswith("now()"):
                findings.append(
                    f"{name}: `set claimed_at = {assign.group(1).strip()}` — R1 requires `now()`; any other value "
                    "can read as an un-claim, and an un-claim lets a second committer add the same leaf under the "
                    "same init_key (ADR 0078 §1)"
                )

            start, end = statement_span(text, assign.start())
            statement = text[start:end]
            if not GUARD.search(statement):
                findings.append(
                    f"{name}: the claim near character {assign.start()} has no `claimed_at is null` guard in its own "
                    "statement (R2), so it can re-consume a package another committer already took"
                )

            _, fend = function_bounds(text, assign.start())
            if not REFUSAL.search(text[assign.start() : fend]):
                findings.append(
                    f"{name}: the claim near character {assign.start()} is not followed by an `EE024` refusal in "
                    "its function (R3), so a zero-row claim would commit the event and promise a Welcome nobody "
                    "burned a package for"
                )

    definitions = latest_definitions(files)

    for fn, (name, body) in sorted(definitions.items()):
        if f"insert into public.{TABLE}" not in body.lower():
            continue
        columns = INSERT_COLS.search(body)
        values = re.search(r"values\s*\(([^)]*)\)", body, re.IGNORECASE | re.DOTALL)
        if columns and values:
            pairs = list(zip([c.strip() for c in columns.group(1).split(",")],
                             [v.strip() for v in values.group(1).split(",")]))
            for column, value in pairs:
                if column.lower() == "user_id":
                    if "me" != value.lower():
                        findings.append(
                            f"{name}: `{fn}` writes {TABLE}.user_id from `{value}`; R6 requires the `auth.uid()` "
                            "variable, because a caller-supplied account is how a KeyPackage gets published onto "
                            "someone else's device"
                        )
        gate = re.search(r"lifecycle\s+in\s*\(([^)]*)\)", body, re.IGNORECASE)
        if not gate:
            findings.append(
                f"{name}: `{fn}` inserts into {TABLE} with no device-lifecycle gate (R7), so a package could be "
                "stocked for a credential the owner already revoked"
            )
        else:
            listed = [s.strip().strip("'") for s in gate.group(1).split(",")]
            banned = [s for s in listed if s in TERMINAL_STATES]
            if banned:
                findings.append(
                    f"{name}: `{fn}` admits terminal lifecycle state(s) {banned} to the mailbox (R7); revoked, "
                    "replaced and legacy_only credentials must not accumulate fresh KeyPackages"
                )

    # R8 is scoped to a history that actually introduced the column: a file set from before
    # `20270118130000` has no lifetime to keep consistent, and a checker that reports on it would be a false
    # alarm about a snapshot that was never wrong.
    lifetime_introduced = any(
        re.search(r"add\s+column[^;]*\bexpires_at\b", text, re.IGNORECASE) for _, text in files
    )
    offer = definitions.get("get_mls_key_packages")
    claim = definitions.get("claim_mls_key_package")
    if offer and claim and lifetime_introduced:
        def lifetime(source: tuple[str, str]) -> set[str]:
            # A set, not the first match: a function may repeat the lifetime expression for a second purpose
            # (`claim_mls_key_package` counts the target's live stock for the P03-023 floor) and that must not
            # read as drift. Drift is when the two sides share no lifetime expression at all.
            return {re.sub(r"\s+", " ", m.group(0)) for m in re.finditer(
                r"expires_at\s*\+\s*interval\s+'[^']*'\s*>\s*now\(\)", source[1], re.IGNORECASE)}

        offer_gates, claim_gates = lifetime(offer), lifetime(claim)
        offer_gate = ", ".join(sorted(offer_gates)) or None
        claim_gate = ", ".join(sorted(claim_gates)) or None
        if not offer_gates and not claim_gates:
            findings.append(
                f"{offer[0]}: neither the mailbox offer nor the claim gates on `expires_at`; the lifetime column "
                "exists, so both sides must filter it (R8)"
            )
        elif not (offer_gates & claim_gates):
            findings.append(
                f"R8 drift: the offer read and the claim do not share one lifetime predicate "
                f"(offer={offer_gate!r} in {offer[0]}, claim={claim_gate!r} in {claim[0]}); one-sided filtering "
                "recreates the bug where a stale package is offered and then destroyed by a failed claim"
            )

    # R9: a refusal must be a code, not prose. Four functions did this until P03-093 (`register_mls_device` and
    # friends), which is why the client could not classify an unsupported ciphersuite at all: the SQLSTATE was
    # only in the message, PostgREST reported P0001, and matching prose is forbidden by P03-034.
    # Scoped to the definition that is actually deployed, exactly like R8: the superseded text still sits in an
    # immutable migration file, and reporting on it would make the checker cry at history that was never wrong.
    for name, (source, body) in sorted(definitions.items()):
        for match in CODE_IN_MESSAGE.finditer(body):
            semi = body.find(";", match.end())
            statement = body[match.start(): semi + 1 if semi != -1 else len(body)]
            if not re.search(r"using\s+errcode", statement, re.IGNORECASE):
                findings.append(
                    f"{source}: `{name}` raises '{match.group(1)} …' with no "
                    "`using errcode` clause (R9), so PostgREST reports P0001 and no caller can distinguish this "
                    "refusal from any other failed statement"
                )

    # R10: the claim RPC must be bounded. The floor lives inside the same conditional UPDATE as the
    # `claimed_at is null` guard, and the refusal is attributed with its own code rather than folded into
    # EE024, because "the device is at its floor" and "that package is gone" need different replies.
    if claim:
        body = claim[1]
        floored = re.search(r"\)\s*>\s*10\b", body, re.IGNORECASE)
        attributed = "EE027" in body
        if not (floored and attributed):
            findings.append(
                f"{claim[0]}: `claim_mls_key_package` "
                + ("has no stock floor over the target device's unclaimed packages" if not floored
                   else "folds a floor refusal into EE024 instead of attributing it to EE027")
                + " (R10); an unbounded claim lets any conversation member drain a peer's KeyPackage stock, "
                  "one legal claim at a time, and consumption cannot be undone"
            )

    if claim_sites == 0:
        findings.append(
            f"no write to {TABLE}.claimed_at found in {len(files)} migrations: the claim path is gone, and this "
            "ratchet is the only guard on its single-use semantics"
        )
    return findings


def load_repository_files(directory: Path = MIGRATIONS) -> list[tuple[str, str]]:
    return sorted((path.name, path.read_text(encoding="utf-8")) for path in directory.glob("*.sql"))


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--migrations", type=Path, default=MIGRATIONS, help="directory of *.sql migrations")
    args = parser.parse_args(argv)
    files = load_repository_files(args.migrations)
    findings = evaluate(files)
    sites = sum(len(CLAIM_ASSIGN.findall(strip_comments(t))) for _, t in files)
    print(f"KeyPackage claim semantics: {len(files)} migrations scanned, {sites} claim site(s)")
    for finding in findings:
        print(f"  {finding}")
    if findings:
        print(f"FAIL — {len(findings)} finding(s); a claim is irrevocable consumption, so these rules are not soft.")
        return 1
    print("PASS — every claim marks now(), guards on unclaimed, refuses EE024 when it matches nothing, and no "
          "restore or lease path exists, every claim is floored, and every refusal carries a code.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
