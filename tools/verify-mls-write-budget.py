#!/usr/bin/env python3
"""Static P03-055 guard: the per-conversation MLS write budget stays enforced, not decorative.

The bound is only real if four things stay true at once: the counters are unreachable from a client, the
charge happens for every durable write to ``public.mls_messages``, the refusal arrives as a SQLSTATE, and the
charged size comes from the stored row rather than from anything the caller declared. Each of those is a
one-line edit away from being quietly undone, and a budget that is wrong in any of the four ways still looks
like a budget in review — so they are checked here, against the *current* definition of each object.

Rules
    Q1  the budget table is RLS-enabled, revoked from ``anon``/``authenticated``, and never granted to them;
    Q2  the charge is an ``after insert`` trigger on ``public.mls_messages`` — BEFORE would also charge rows
        that ``on conflict do nothing`` discards, billing an idempotent retry for quota it never used;
    Q3  the refusal carries ``using errcode``, and both caps are named constants inside the enforcement
        function rather than numbers repeated at call sites;
    Q4  the client attributes ``EE028`` exactly once, on ``commit_mls_message``, as retryable;
    Q5  the charged byte count is derived from ``NEW.`` — a caller-supplied length would let a writer
        report zero and keep the ceiling for itself;
    Q6  the table cascades with ``conversations``, which is the whole erasure story for these rows.
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

MIGRATIONS = "supabase/migrations"
TABLE = "mls_conversation_write_budget"
ENFORCER = "consume_mls_write_budget"
TRIGGER_FN = "charge_mls_message_write_budget"
REJECTION = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsRemoteRejection.kt"
DIAGNOSTICS = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsFailureDiagnostics.kt"
CODE = "EE028"


def fail(message: str) -> None:
    print(f"FAIL: {message}", file=sys.stderr)
    raise SystemExit(1)


def strip_comments(text: str) -> str:
    text = re.sub(r"/\*.*?\*/", " ", text, flags=re.DOTALL)
    text = re.sub(r"--[^\n]*", "", text)
    return re.sub(r"//[^\n]*", "", text)


def squash(text: str) -> str:
    """Collapse whitespace so a rule matches a statement's structure, not its formatting."""
    return " ".join(text.split())


def definitions(root: Path, pattern: str) -> list[tuple[str, str]]:
    """Every migration whose text defines `pattern`, oldest first, with comments already removed."""
    tag = re.compile(pattern, re.IGNORECASE)
    found: list[tuple[str, str]] = []
    for path in sorted((root / MIGRATIONS).glob("*.sql")):
        text = strip_comments(path.read_text(encoding="utf-8"))
        for match in tag.finditer(text):
            tail = text[match.end():]
            stop = re.search(r"\n(?=(?:create|alter|grant|revoke|comment|notify|drop)\b)", tail, re.IGNORECASE)
            found.append((path.name, tail[: stop.start()] if stop else tail))
    return found


def latest(root: Path, pattern: str, what: str) -> tuple[str, str]:
    found = definitions(root, pattern)
    if not found:
        fail(f"nothing defines {what} — the write-budget guard has no object to read")
    return found[-1]


def check_table(root: Path) -> None:
    name, body = latest(root, rf"create\s+table\s+(?:if not exists\s+)?public\.{TABLE}\b", f"public.{TABLE}")
    flat = squash(body)
    if "enable row level security" not in squash(
        " ".join(b for _, b in definitions(root, rf"alter\s+table\s+public\.{TABLE}\b"))
    ):
        fail(f"public.{TABLE} is not RLS-enabled, so any table grant would read the counters directly")
    revokes = squash(
        " ".join(b for n, b in definitions(root, rf"revoke\s+all\s+on\s+public\.{TABLE}\b"))
    )
    if "authenticated" not in revokes or "anon" not in revokes:
        fail(
            f"public.{TABLE} is not revoked from anon/authenticated (found: {revokes or 'no revoke'}), "
            "which would let a writer reset its own budget"
        )
    grants = definitions(root, rf"grant\s+[^;]*\bon\s+public\.{TABLE}\b\s+to\s+(?:public|anon|authenticated)")
    if grants:
        fail(f"public.{TABLE} is granted to a client role — the budget must be server-only")
    if "references public.conversations (id) on delete cascade" not in flat:
        fail(
            f"{name}: public.{TABLE} does not cascade with conversations, so its counters would outlive the "
            "conversation they belong to (Q6)"
        )


def trigger_statements(root: Path) -> list[tuple[str, str]]:
    """Every `create trigger` statement on public.mls_messages, oldest migration first."""
    tag = re.compile(r"create\s+trigger\s+\w+\b[^;]*?\bon\s+public\.mls_messages\b[^;]*;", re.IGNORECASE)
    found: list[tuple[str, str]] = []
    for path in sorted((root / MIGRATIONS).glob("*.sql")):
        text = strip_comments(path.read_text(encoding="utf-8"))
        for match in tag.finditer(text):
            found.append((path.name, match.group(0)))
    return found


def check_trigger_timing(root: Path) -> None:
    statements = trigger_statements(root)
    ours = [(n, s) for n, s in statements if TRIGGER_FN in s]
    if not ours:
        fail(
            f"no trigger on public.mls_messages calls public.{TRIGGER_FN}, so writes can reach the table "
            "without being charged"
        )
    name, statement = ours[-1]
    flat = squash(statement)
    if re.search(r"\bbefore\s+insert\b", flat, re.IGNORECASE):
        fail(
            f"{name}: the budget trigger fires BEFORE insert — a row discarded by `on conflict do nothing` would "
            "then be charged, so a retried send pays quota it never used (measured on the development project; "
            "P03-055 is the reason AFTER is load-bearing, not style)"
        )
    if not re.search(r"\bafter\s+insert\b", flat, re.IGNORECASE):
        fail(f"{name}: the budget trigger is not an AFTER INSERT trigger: {flat[:120]}")
    if "for each row" not in flat.lower():
        fail(
            f"{name}: the budget trigger is not FOR EACH ROW, so a multi-row insert would be charged as one "
            "write and the byte total would be wrong"
        )
    if "update" in flat.lower() or "delete" in flat.lower():
        fail(
            f"{name}: the budget trigger also fires on UPDATE or DELETE, which would charge or credit rows that "
            "were never written"
        )


def check_enforcement(root: Path) -> None:
    name, body = latest(root, rf"create\s+(?:or\s+replace\s+)?function\s+public\.{ENFORCER}\b", f"public.{ENFORCER}")
    flat = squash(body)
    if "security definer" not in flat:
        fail(f"{name}: public.{ENFORCER} is not security definer, so a client-triggered write could not charge itself")
    if "set search_path = ''" not in flat:
        fail(f"{name}: public.{ENFORCER} runs without a locked search_path, so its table reference is hijackable")
    if not re.search(r"raise\s+exception\s+'[mls_write_quota_exceeded']*'\s+using\s+errcode\s*=\s*'EE028'", flat, re.I):
        fail(
            f"{name}: the budget refusal does not arrive as {CODE} with an errcode clause, so a client cannot "
            "tell a quota refusal from any other write failure"
        )
    for cap, value in (("max_writes", r"\d+"), ("max_bytes", r"\d+")):
        if not re.search(rf"{cap}\s+constant\s+(?:integer|bigint)\s*:=\s*{value}", flat):
            fail(f"{name}: {cap} is not a constant inside the enforcement function, so the caps can drift per caller")
        if f"used_{cap.split('_')[1]} > {cap}" not in flat:
            fail(f"{name}: the comparison for {cap} was removed or renamed, so the cap is no longer enforced")


def check_client(root: Path) -> None:
    path = root / REJECTION
    if not path.exists():
        fail(f"{REJECTION} is missing")
    text = strip_comments(path.read_text(encoding="utf-8"))
    arms = re.findall(rf"\w+\(\s*\"([^\"]*)\",\s*\"{CODE}\",\s*MlsFailureCode\.(\w+),\s*(true|false)\s*\)", text)
    if len(arms) != 1:
        fail(f"{REJECTION}: {len(arms)} arms attribute {CODE}; the client needs exactly one, or the code is ambiguous")
    rpc, failure_code, retryable = arms[0]
    if rpc != "commit_mls_message":
        fail(f"{REJECTION}: {CODE} is attributed to {rpc!r}, but the budget is raised on commit_mls_message")
    if failure_code != "ConversationWriteQuotaExceeded":
        fail(f"{REJECTION}: {CODE} maps to {failure_code}, which does not name the write budget")
    if retryable != "true":
        fail(
            f"{REJECTION}: the {CODE} arm is not retryable — this ceiling is a window that reopens by itself, "
            "so a permanent-looking refusal would drop sends that a minute later succeed"
        )
    diag = root / DIAGNOSTICS
    if not diag.exists():
        fail(f"{DIAGNOSTICS} is missing")
    if 'ConversationWriteQuotaExceeded("conversation_write_quota_exceeded")' not in diag.read_text(encoding="utf-8"):
        fail(f"{DIAGNOSTICS}: MlsFailureCode.ConversationWriteQuotaExceeded is not defined, so the arm cannot compile")


def check_charge_source(root: Path) -> None:
    name, body = latest(root, rf"create\s+(?:or\s+replace\s+)?function\s+public\.{TRIGGER_FN}\b", f"public.{TRIGGER_FN}")
    flat = squash(body)
    if "char_length(new." not in flat.lower():
        fail(
            f"{name}: public.{TRIGGER_FN} charges bytes that are not measured from NEW., so a writer chooses "
            "its own size and the ceiling stops bounding stored volume (Q5)"
        )
    if f"public.{ENFORCER}(" not in flat:
        fail(f"{name}: public.{TRIGGER_FN} no longer calls public.{ENFORCER}, so caps live in two places")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--root", type=Path, default=Path(__file__).resolve().parents[1])
    args = parser.parse_args()
    root = args.root.resolve()
    check_table(root)
    check_trigger_timing(root)
    check_enforcement(root)
    check_client(root)
    check_charge_source(root)
    print(
        f"PASS: MLS per-conversation write budget is server-only, charged on every durable mls_messages write, "
        f"refuses as {CODE}, and measures the row rather than the caller's claim"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
