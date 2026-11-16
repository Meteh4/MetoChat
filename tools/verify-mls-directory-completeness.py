#!/usr/bin/env python3
"""Static P03-021a guard: the MLS conversation directory read is complete or it refuses.

The commit path derives the recipient set for an Add from exactly one operation —
``loadConversationDevices``. That makes the difference between "the directory has no such device" and
"this build could not read the row" invisible once a row is filtered away, and the invisible version is
the dangerous one: the sender commits a group that quietly omits a live device and believes the group is
whole. So the read is allowed to be strict and it is not allowed to be tolerant.

Rules
    D1  the directory read decodes rows to entries without dropping any (no ``mapNotNull`` /
        ``filterNotNull`` on the decode), and refuses with an explicit unrecognized-row branch;
    D2  every refusal the read can produce names an MLS failure code, so a refused commit is diagnosable
        and not just "read failed";
    D3  the RPC backing the read answers the whole set in one deterministically ordered statement — no
        ``limit``, ``offset``, or ``fetch first`` on the answer. Since P02-038 the definition may also carry one
        ``limit`` *before* the answer: the overflow probe, whose ``limit ceiling + 1`` exists so that a read too
        large to be complete can be refused instead of trimmed. The exception is named, not open — the probe's
        text is matched exactly, it must bound the same predicate the answer reads, and it must be paired with the
        ``EE035`` refusal. A bound that silently shortens the answer is still the failure this rule was written
        for; a bound that makes the call fail loudly is the same guarantee at a different layer.
    D4  every caller of the read handles the failure branch, because a completeness guarantee is only as
        strong as the refusal it propagates to.
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

SOURCE = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/MlsDeviceDirectorySource.kt"
COORDINATOR = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt"
READER_FILE = "supabase/migrations"
RPC_NAME = "get_mls_conversation_devices"

TOLERANT = re.compile(r"\.(?:mapNotNull|filterNotNull)\s*\(")
READ_SIGNATURE = re.compile(r"suspend fun loadConversationDevices\(")
CALL_SITE = re.compile(r"\.loadConversationDevices\(")
NULL_BRANCH = "if (entry == null)"
FAILURE_CODE = "DirectoryRowUnrecognized"
ORDER_BY = re.compile(r"\border\s+by\b", re.IGNORECASE)
TRUNCATION = re.compile(r"\b(?:limit|offset|fetch\s+first)\b", re.IGNORECASE)
# P02-038's overflow probe, spelled out completely on purpose: a count of the answer's own rows, capped at the
# ceiling plus one, whose only permitted use is to raise. Naming `mls_directory_row_limit` here couples the two
# guards, and that coupling is the point — the allowance cannot be satisfied by any other `limit`.
OVERFLOW_PROBE = re.compile(
    r"select\s+count\(\*\)\s+into\s+\w+\s+from\s+\(\s*select\s+1\s+from\s+public\.conversation_participants"
    r"\s+\w+\s+join\s+public\.mls_devices\s+\w+\s+on[^)]*?where[^)]*?limit\s+public\.mls_directory_row_limit"
    r"\(\)\s*\+\s*1\s*\)",
    re.IGNORECASE | re.DOTALL,
)
PROBE_REFUSAL = re.compile(r"raise\s+exception\s+'mls_directory_too_large'\s+using\s+errcode\s*=\s*'EE035'", re.I)
SQL_COMMENT = re.compile(r"--[^\n]*")


def fail(message: str) -> None:
    print(f"FAIL: {message}", file=sys.stderr)
    raise SystemExit(1)


def strip_comments(text: str) -> str:
    """Remove Kotlin line and block comments so prose never satisfies or masks a code rule."""
    text = re.sub(r"/\*.*?\*/", " ", text, flags=re.DOTALL)
    return re.sub(r"//[^\n]*", "", text)


def read_body(text: str, signature_at: int) -> str:
    """The body of one member function: from its signature to the next top-level member."""
    nxt = re.search(r"\n    (?:override )?(?:suspend )?(?:internal )?(?:private )?fun ", text[signature_at + 1 :])
    end = signature_at + 1 + nxt.start() if nxt else len(text)
    return text[signature_at:end]


def latest_definition(root: Path) -> tuple[str, str] | None:
    """The newest migration definition of the RPC, as (path, body)."""
    best: tuple[str, str] | None = None
    tag = re.compile(rf"create\s+(?:or\s+replace\s+)?function\s+public\.{RPC_NAME}\b", re.IGNORECASE)
    for path in sorted((root / READER_FILE).glob("*.sql")):
        text = strip_comments(path.read_text(encoding="utf-8"))
        match = tag.search(text)
        if match is None:
            continue
        start = match.start()
        # Definitions end at the next top-level statement after the function body, or at EOF.
        tail = text[match.end():]
        stop = re.search(r"\n(?=(?:create|alter|grant|revoke|comment|notify|drop)\b)", tail, re.IGNORECASE)
        body = tail[: stop.start()] if stop else tail
        best = (path.name, body)
    return best


def check_reader(root: Path) -> None:
    path = root / SOURCE
    if not path.exists():
        fail(f"{SOURCE} is missing")
    text = strip_comments(path.read_text(encoding="utf-8"))
    signatures = list(READ_SIGNATURE.finditer(text))
    if not signatures:
        fail(f"{SOURCE} no longer declares loadConversationDevices — the guard needs re-anchoring")
    audited = 0
    for match in signatures:
        head = text[max(0, match.start() - 40) : match.start()]
        body = read_body(text, match.start())
        is_override = "override" in head
        # Quoted, so a sibling RPC whose name merely starts with this one does not read as audited.
        performs_read = f'"{RPC_NAME}"' in body
        if not performs_read:
            # A default interface member that only refuses is not a risk surface; a stub that quietly
            # returns an empty list would be, and that is what the refusal-wording check below catches.
            if is_override:
                fail(f"{SOURCE}: the override of loadConversationDevices no longer calls public.{RPC_NAME}")
            if "AppResult.Failure" not in body:
                fail(
                    f"{SOURCE}: the default loadConversationDevices body neither reads the directory nor "
                    "refuses, so an unimplemented source looks like an empty group"
                )
            continue
        audited += 1
        tolerant = TOLERANT.search(body)
        if tolerant is not None:
            fail(
                f"{SOURCE}: loadConversationDevices drops rows with {tolerant.group(0).strip()} — an unreadable "
                "row must fail the read, or a live device is silently omitted from an Add (P03-021a)"
            )
        if "if (entry == null)" not in body and "entries.indexOf(null)" not in body:
            fail(
                f"{SOURCE}: loadConversationDevices has no explicit branch for an undecodable row, so the row "
                "is either dropped or crashes the read (P03-021a)"
            )
        # The row-refusal exists only to make an unreadable directory row diagnosable, so it has to name
        # its code; a transport failure may stay generic because the throwable it wraps is logged instead.
        refusal_at = body.find(NULL_BRANCH)
        window = body[refusal_at : refusal_at + 400] if refusal_at >= 0 else ""
        if "code=" not in window or FAILURE_CODE not in window:
            fail(
                f"{SOURCE}: the undecodable-row refusal does not name {FAILURE_CODE}, so a refused Add "
                "cannot be told apart from any other directory read failure"
            )
        for log_call in re.finditer(r"log\.w\s*\{(.{0,240})", body):
            if "code=" not in log_call.group(1):
                fail(f"{SOURCE}: a loadConversationDevices log line carries no MLS failure code: {log_call.group(1).strip()!r}")
    if audited == 0:
        fail(f"{SOURCE}: no loadConversationDevices implementation calls public.{RPC_NAME} — nothing was audited")


def check_sql(root: Path) -> None:
    found = latest_definition(root)
    if found is None:
        fail(f"no migration defines public.{RPC_NAME} — the conversation directory read has no server")
    name, body = found
    # Prose must neither satisfy nor mask a code rule — the same reason check_reader strips Kotlin comments. A
    # migration comment that says "no limit here" is not a bound, and until this line existed it was also not
    # distinguishable from one: the P02-038 header comment's `limit ceiling + 1` tripped D3 by itself.
    body = SQL_COMMENT.sub(" ", body)
    cut = body.lower().find("return query")
    answer = body[cut:] if cut >= 0 else body
    probe = body[:cut] if cut >= 0 else ""
    if TRUNCATION.search(answer):
        fail(
            f"{name}: public.{RPC_NAME} truncates with "
            f"{TRUNCATION.search(answer).group(0)!r}, which makes a partial device set look complete (P03-021a)"
        )
    leftover = OVERFLOW_PROBE.sub(" ", probe)
    if TRUNCATION.search(leftover):
        fail(
            f"{name}: public.{RPC_NAME} carries {TRUNCATION.search(leftover).group(0)!r} outside the exact "
            "P02-038 overflow probe — an unrecognised bound cannot be shown to guard the answer's rows (P02-038)"
        )
    if OVERFLOW_PROBE.search(probe) and not PROBE_REFUSAL.search(probe):
        fail(
            f"{name}: the overflow probe counts rows but nothing refuses them, so the ceiling is decoration; a "
            "size bound has to end in `raise exception 'mls_directory_too_large'` (P02-038)"
        )
    if not ORDER_BY.search(body):
        fail(f"{name}: {RPC_NAME} returns rows without an order, so callers cannot detect a changed set")
    if "returns table" not in body.lower() and "returns setof" not in body.lower():
        fail(f"{name}: {RPC_NAME} no longer returns a table, so completeness cannot be reasoned about")


def check_callers(root: Path) -> None:
    path = root / COORDINATOR
    if not path.exists():
        fail(f"{COORDINATOR} is missing")
    text = strip_comments(path.read_text(encoding="utf-8"))
    sites = list(CALL_SITE.finditer(text))
    if not sites:
        fail(f"{COORDINATOR} no longer reads the conversation directory — the guard needs re-anchoring")
    for site in sites:
        window = text[site.end() : site.end() + 700]
        arm = re.search(r"\bAppResult\.Failure\s*->", window)
        if arm is None:
            line = text[: site.start()].count("\n") + 1
            fail(
                f"{COORDINATOR}:{line} ignores the failure branch of loadConversationDevices, so an "
                "incomplete directory read becomes an incomplete Add (P03-021a)"
            )
        if not re.search(r"\breturn\b", window[arm.start() : arm.start() + 220]):
            line = text[: site.start()].count("\n") + 1
            fail(
                f"{COORDINATOR}:{line} handles the failure branch without refusing, so a partial directory "
                "read still reaches the wire (P03-021a)"
            )


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--root", type=Path, default=Path(__file__).resolve().parents[1])
    args = parser.parse_args()
    root = args.root.resolve()
    check_reader(root)
    check_sql(root)
    check_callers(root)
    print(
        "PASS: MLS conversation directory read answers the whole set in one ordered statement, its only bound "
        "is P02-038's refusing overflow probe, it refuses instead of dropping rows, and every caller "
        "propagates the refusal"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
