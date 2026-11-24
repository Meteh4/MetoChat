#!/usr/bin/env python3
"""Static P03-051 guard: the sync position is *derived from committed local state*, never stored ahead of it.

The box asked for "resumable per-device sync cursors that advance only after local commit", with the hazard
stated as: a crash before the commit must cause a safe refetch, not a permanent skip. Measured, the tree
already refuses that hazard in a stronger way than a durable cursor row could: the message pager's read position is
``rows.take(shown).lastOrNull()?.let(keyOf)`` — a function of what is already in Room — and the page is
applied inside ``transactions.write``. The group-commit stream starts from ``native.currentGroupEpoch(...)`` for the
held MLS epoch, then uses a separate in-call DS ``afterSequence`` to page ordered events. It refuses a non-advancing
sequence or an unresolved rejected candidate rather than persisting a skip. Nothing stores that sequence cursor:
no Room column, no preferences key, no second table to drift.

That is why a durable cursor row must not be "implemented" later as if the box were unfinished — a stored
position is a value somebody can advance before the data lands, which is exactly the bug this acceptance
fears. The decision is therefore enforced, per stream:

Rules
    C1  the pager still derives its position from stored rows and writes the page atomically in the same
        breath: derived-cursor line, fetch, and ``transactions.write { applyPageAfter(...) }`` adjacent, with
        no durable store named in the file;
    C2  no storage schema element carries a sync position — no ``cursor``/``syncPosition``/``lastEpoch``/
        ``readUpTo`` column or preference key anywhere in ``core/database`` (the set is scanned, not assumed);
    C3  the catch-up reads its starting MLS epoch from native state, keeps DS ``afterSequence`` in-call, advances
        only through strictly increasing pages, and refuses a stalled page or unresolved rejected candidate;
    C4  neither stream may gain a durable write (``preferences``/``DataStore``/``SharedPreferences``), because
        the failure mode is "position persisted, rows missing", and it is silent after a restore.
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

DATA = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data"
PAGER = f"{DATA}/paging/KeysetPager.kt"
COORDINATOR = f"{DATA}/e2ee/MlsDeviceLifecycleCoordinator.kt"
DATABASE_SRC = "core/database/src/commonMain"

#: Names that would mean a stored read position. Scanned case-insensitively against property declarations and
#: `@ColumnInfo` names; `endReached`/`limit` are deliberately absent — they are in-memory window state, and a
#: window that is wrong costs a refetch, not a skipped commit.
STORED_POSITION = re.compile(r"(sync_?cursor|read_?up_?to|last_?epoch|cursor_?position|sync_?position)", re.I)

#: The durable-write vocabulary. A pager that persists anything of its own has stopped deriving.
DURABLE_WRITES = re.compile(r"preferences|DataStore|SharedPreferences|edit \{")


def fail(message: str) -> None:
    print(f"FAIL: {message}", file=sys.stderr)
    raise SystemExit(1)


def read(root: Path, rel: str) -> str:
    path = root / rel
    if not path.is_file():
        fail(f"{rel} is missing — this guard reads it by name, so a rename is a finding, not a refactor")
    return path.read_text(encoding="utf-8")


def line_of(text: str, needle: str) -> int | None:
    return next((i for i, line in enumerate(text.splitlines()) if needle in line), None)


def named_function(text: str, header: str) -> str | None:
    """Return one named Kotlin function through the next class-level private function."""
    start = text.find(header)
    if start < 0:
        return None
    match = re.search(r"(?m)^    private\s+(?:suspend\s+)?fun\s+", text[start + len(header):])
    end = start + len(header) + match.start() if match else len(text)
    return text[start:end]


def check(root: Path) -> tuple[list[str], list[str]]:
    errors: list[str] = []
    notes: list[str] = []

    pager = read(root, PAGER)
    coord = read(root, COORDINATOR)

    # ---- C1: derived position, atomic write, nothing durable ------------------------------
    derived = "rows.take(shown).lastOrNull()?.let(keyOf)"
    applied = "transactions.write { applyPageAfter(cursor, page) }"
    if derived not in pager:
        errors.append(
            f"C1 {PAGER} no longer derives its read position from the rows it already holds (`{derived}`). "
            "A position that comes from anywhere else is a position that can be ahead of the data, and the "
            "box's whole hazard is a crash between the two."
        )
    if applied not in pager:
        errors.append(
            f"C1 {PAGER} no longer applies a fetched page inside `transactions.write` (`{applied}`). The "
            "transaction is what makes a crash *before* commit safe: rows roll back, so the derived position "
            "still points at the last row that actually landed."
        )
    idx = {name: line_of(pager, needle) for name, needle in (
        ("derive", derived),
        ("fetch", "val page = fetch(cursor, config.pageSize)"),
        ("apply", applied),
    )}
    if all(v is not None for v in idx.values()):
        # What has to hold is an order and a pairing, not a line distance: the position the fetch uses is the
        # one derived from committed rows, the write follows the fetch with nothing in between, and all three
        # stay in one function so no path can fetch on one cursor and store another.
        if not (idx["derive"] < idx["fetch"] < idx["apply"]):
            errors.append(
                f"C1 {PAGER}: the order derive({idx['derive']}) → fetch({idx['fetch']}) → apply({idx['apply']}) "
                "is broken. Anything else means the position sent to the server was not the one derived from "
                "the rows this device already holds."
            )
        if idx["apply"] - idx["fetch"] > 1:
            errors.append(
                f"C1 {PAGER}: `{applied}` sits {idx['apply'] - idx['fetch']} line(s) after the fetch, not on "
                "the next one. Every statement inserted between a fetch and its commit is a statement "
                "that can fail there — leaving the server having served a page this device will never refetch."
            )
        between = pager.splitlines()[idx["derive"]:idx["apply"]]
        if [l for l in between if re.match(r"\s*(private |internal |suspend |public )*fun \w+", l)]:
            errors.append(
                f"C1 {PAGER}: the derive → fetch → apply sequence now crosses a function boundary, so the "
                "atomicity of the commit is no longer visible where the position is chosen."
            )
    if DURABLE_WRITES.search(pager):
        errors.append(
            f"C1 {PAGER} now names a durable store (`{DURABLE_WRITES.search(pager).group(0).strip()}`). A pager "
            "that persists its own position has to be right about the commit order forever; deriving from the "
            "rows is right by construction, and it is why no `15.json`-style bookkeeping exists for this."
        )
    notes.append("C1 position derived from stored rows, page applied inside transactions.write, no durable store in the pager")

    # ---- C2: no sync position in the schema ------------------------------------------------
    scanned = 0
    for path in sorted((root / DATABASE_SRC).rglob("*.kt")):
        scanned += 1
        text = path.read_text(encoding="utf-8")
        reported: set[int] = set()
        for decl in re.finditer(r"\bval\s+(\w+)\s*:|@ColumnInfo\(\s*name\s*=\s*\"(\w+)\"", text):
            name = decl.group(1) or decl.group(2)
            # One declaration matches both patterns (`@ColumnInfo(name = "sync_cursor") val syncCursor: String`)
            # and is one finding, not two — a doubled message teaches nobody what the column was.
            line_no = text.count("\n", 0, decl.start())
            if line_no in reported or not STORED_POSITION.search(name):
                continue
            reported.add(line_no)
            errors.append(
                f"C2 {path.relative_to(root).as_posix()} stores a sync position in `{name}`. P03-051 "
                "deliberately has no such column: the read position is a query over committed rows, so a "
                "restore cannot land ahead of the data. If this is genuinely needed, the box reopens — add "
                "the column *and* the ordering proof, not just the column."
            )
    if scanned < 20:
        errors.append(
            f"C2 scanned only {scanned} file(s) under {DATABASE_SRC}; either the tree moved or the guard is "
            "passing on an empty set, and a lint that greps nothing is not a lint."
        )
    else:
        found = any(e.startswith("C2") for e in errors)
        notes.append(f"C2 {scanned} storage-layer files scanned for a stored position: "
                     + ("findings above" if found else "none exists"))

    # ---- C3 / C4: the commit stream --------------------------------------------------------
    sync = named_function(coord, "private suspend fun synchronizeAcceptedEventsLocked(")
    if sync is None:
        errors.append(f"C3 {COORDINATOR} no longer has synchronizeAcceptedEventsLocked to inspect.")
    else:
        for needle, label, why in (
            ("native.currentGroupEpoch(", "native-state epoch", "catch-up must resume from the group epoch the vault holds"),
            ("var afterSequence = 0L", "in-call sequence initialization", "a fresh run must not begin at a persisted DS position"),
            ("afterEpoch = localEpoch ?: 0L,\n                    afterSequence = afterSequence,", "independent page cursors", "the held MLS epoch and DS sequence must stay separate"),
            ("if (event.commitSeq <= lastSequence)", "strict sequence advance", "a non-advancing page must be refused, not treated as caught up"),
            ("GroupCommitCatchUpStalled", "stall refusal", "sequence stalls must remain diagnosable"),
            ("MlsAcceptedGroupCommitResult.Rejected ->", "typed native rejection", "a native rejection is not an applied event"),
            ("hasUnresolvedRejectedCandidate = true", "unresolved rejection tracking", "a rejected event cannot be durably skipped"),
            ("return !hasUnresolvedRejectedCandidate", "fail-closed empty page", "no replacement means catch-up must still fail"),
        ):
            if needle not in sync:
                errors.append(f"C3 {COORDINATOR} lost `{needle}` ({label}): {why}.")
        stall_start = sync.find("if (event.commitSeq <= lastSequence)")
        if stall_start >= 0 and "return false" not in sync[stall_start:stall_start + 500]:
            errors.append("C3 the non-advancing sequence branch no longer refuses a stalled page.")
    if DURABLE_WRITES.search(coord):
        errors.append(
            f"C4 {COORDINATOR} now names a durable store (`{DURABLE_WRITES.search(coord).group(0).strip()}`). "
            "The DS sequence is only an in-call page cursor; persisting a second copy creates two answers to "
            "'what have I applied', and after a restore they may not agree."
        )
    return errors, notes


def main() -> int:
    parser = argparse.ArgumentParser(description="P03-051: sync position derived from committed state, never stored ahead of it")
    parser.add_argument("--root", type=Path, default=Path("."), help="repository root to check")
    parser.add_argument("--quiet", action="store_true", help="print only the verdict line")
    args = parser.parse_args()
    errors, notes = check(args.root)
    for note in notes:
        if not args.quiet:
            print(f"note: {note}")
    if errors:
        for error in errors:
            print(f"FAIL: {error}", file=sys.stderr)
        return 1
    print(
        "PASS: the message cursor is derived from committed Room rows, the group stream reads its held MLS epoch "
        "from native state and uses a separate in-call DS sequence, rejected candidates fail closed, and no durable "
        "sync position can run ahead of the data."
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
