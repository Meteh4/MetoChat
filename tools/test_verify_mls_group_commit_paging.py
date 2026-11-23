#!/usr/bin/env python3
"""Companion tests for tools/verify-mls-group-commit-paging.py (P03-049).

A guard that only ever passes proves nothing, so every rule is exercised against the shape it exists to catch: an
unbounded read, a row cap without a byte cap, a first-row exception that strands a member, a second overload nobody
dropped, a clamped instead of refused page size, an uncoded raise, a literal cap, a single-shot page read, a
truncated page read as a complete sync, and a mapper that swallows an epoch.

Every case is staged by copying the shipped SQL and Kotlin into a scratch root and applying an edit whose
occurrence count the test asserts first — a rule that starts passing because the text it reads moved is a silent
guard, which is the failure mode this repo has been bitten by before.
"""

from __future__ import annotations

import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
GUARD = REPO / "tools" / "verify-mls-group-commit-paging.py"
MIGRATIONS = "supabase/migrations"
LIFECYCLE = "20261114143610_mls_group_lifecycle.sql"
PAGING = "20270118130700_mls_group_commit_event_paging.sql"
SEQUENCE = "20270118131700_mls_group_commit_sequence.sql"
SOURCE = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/MlsDeviceDirectorySource.kt"
COORDINATOR = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt"
REJECTION = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsRemoteRejection.kt"
DIAGNOSTICS = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsFailureDiagnostics.kt"
FILES = [
    f"{MIGRATIONS}/{LIFECYCLE}",
    f"{MIGRATIONS}/{PAGING}",
    f"{MIGRATIONS}/{SEQUENCE}",
    SOURCE,
    COORDINATOR,
    REJECTION,
    DIAGNOSTICS,
]

# (file, old, new) — each `old` must occur exactly once in the shipped tree.
EDITS: dict[str, tuple[str, str, str]] = {
    "no_row_cap": (SEQUENCE, "where o.page_row <= p_limit", "where true"),
    "no_byte_cap": (SEQUENCE, "and (o.running_bytes <= max_response_bytes or o.page_row = 1)", ""),
    "no_first_row_exception": (SEQUENCE, " or o.page_row = 1", ""),
    "gate_lost": (SEQUENCE, "and c.group_e2ee_enabled", "and 1 = 1", 2),
    # P03-096: a rewrite that edits the inner select list and forgets the outer projection. plpgsql creates the
    # function happily; every call then fails 42703. This is the edit that bug class, and it is a real one.
    "projection_dropped": (
        SEQUENCE,
        "o.superseded_by_seq, o.commit, o.commit_hash",
        "o.commit, o.commit_hash",
    ),
    "superseded_marker_broken": (
        SEQUENCE,
        "and e2.supersedes_seq = e.commit_seq) as superseded_by_seq,",
        "and e2.supersedes_seq = e.commit_seq) as successor_seq,",
    ),
    "not_definer": (SEQUENCE, "security definer\nset search_path = ''\n", "set search_path = ''\n", 3),
    "drop_missing": (
        SEQUENCE,
        "drop function if exists public.get_mls_group_commit_events(uuid, bigint, integer), public.get_mls_group_commit_events(uuid, bigint, integer, bigint);",
        "",
    ),
    "clamped": (SEQUENCE, "raise exception 'group_commit_page_invalid' using errcode = 'EE029';", "p_limit := 64;"),
    "uncoded": (SEQUENCE, " using errcode = 'EE029'", ""),
    "literal_cap": (SEQUENCE, "max_page constant integer := 64;", ""),
    "literal_in_predicate": (SEQUENCE, "o.page_row <= p_limit", "o.page_row <= 64"),
    # P04-014 replaced the single epoch-cursor loop with a DS sequence cursor plus a second bounded loop that
    # walks staged Welcome receipts. Both loops are the client's paging; the catch-up loop is the one F3 reads.
    "single_shot_read": (
        COORDINATOR,
        "        var afterSequence = 0L\n        var hasUnresolvedRejectedCandidate = false\n        while (true) {",
        "        var afterSequence = 0L\n        var hasUnresolvedRejectedCandidate = false\n        if (true) {",
    ),
    "no_empty_page_stop": (
        COORDINATOR,
        "                return !hasUnresolvedRejectedCandidate",
        "                return true",
    ),
    "epoch_zero_page": (
        COORDINATOR,
        "                    afterEpoch = localEpoch ?: 0L,",
        "                    afterEpoch = 0L,",
    ),
    # The staged-receipt loop has the same shape and must not be the one that reads epoch 0 either.
    "epoch_zero_page_staged": (
        COORDINATOR,
        "                            afterEpoch = staged.epoch - 1,",
        "                            afterEpoch = 0L,",
    ),
    "unbounded_call_back": (
        COORDINATOR,
        "                val result = source.loadGroupCommitEventPage(\n                    conversationId = conversationId,",
        "                val result = source.loadGroupCommitEvents(\n                    conversationId = conversationId,",
    ),
    # Three catch-up arms now log GroupCommitCatchUpStalled (empty page after a rejection, a non-advancing
    # sequence, and a stalled page cursor); blanking every one is the mutation that matters.
    "stall_unmeasured": (
        COORDINATOR,
        "MlsFailureCode.GroupCommitCatchUpStalled.value",
        "MlsFailureCode.UnexpectedFailure.value",
        3,
    ),
    "silent_skip": (
        SOURCE,
        """                        val event = toGroupCommitEvent(rows[index])
                        if (
                            event == null ||
                            event.commitSeq <= afterSequence ||
                            event.claimedPriorEpoch < afterEpoch.coerceAtLeast(0) ||
                            events.lastOrNull()?.commitSeq?.let { event.commitSeq <= it } == true
                        ) {
                            return@let AppResult.Failure(
                                "MLS group commit event row $index unrecognized code=" +
                                    MlsFailureCode.GroupCommitRowUnrecognized.value,
                            )
                        }
""",
        # P04-014 widened the refusal from "unparseable" to "unparseable *or* out of sequence", so dropping the
        # whole guard is the mutation; skipping just the null case would leave the ordering checks in place.
        "                        val event = toGroupCommitEvent(rows[index]) ?: continue\n",
    ),
    "oversized_page": (SOURCE, "MlsGroupCommitEventPageSize: Int = 32", "MlsGroupCommitEventPageSize: Int = 65"),
    "no_page_size_sent": (SOURCE, 'put("p_limit", MlsGroupCommitEventPageSize)', 'put("p_other", 1)'),
    "double_attribution": (
        REJECTION,
        '    GroupCommitPageInvalid("get_mls_group_commit_events", "EE029", MlsFailureCode.GroupCommitPageInvalid, false),',
        '    GroupCommitPageInvalid("get_mls_group_commit_events", "EE029", MlsFailureCode.GroupCommitPageInvalid, false),\n'
        '    GroupCommitPageAgain("get_mls_group_commit_events", "EE029", MlsFailureCode.GroupCommitPageInvalid, false),',
    ),
    "wrong_rpc_keyed": (
        REJECTION,
        'GroupCommitPageInvalid("get_mls_group_commit_events", "EE029"',
        'GroupCommitPageInvalid("accept_mls_group_commit", "EE029"',
    ),
    "enum_entry_gone": (DIAGNOSTICS, '    GroupCommitPageInvalid("group_commit_page_invalid"),', ""),
}

# The pre-fix shape of the page mapper, restored between two unique markers.
OLD_MAPPER = """                .let { rows ->
                    // An unreadable event used to be `mapNotNull`-ed away and the shortened list returned as
                    // Success, so a sync round could report a group as caught up while an epoch in the middle of
                    // it was never joined. Refusing puts the hole where it can be acted on (P03-049).
                    val events = ArrayList<MlsGroupCommitEvent>(rows.size)
                    for (index in rows.indices) {
                        val event = toGroupCommitEvent(rows[index])
                        if (
                            event == null ||
                            event.commitSeq <= afterSequence ||
                            event.claimedPriorEpoch < afterEpoch.coerceAtLeast(0) ||
                            events.lastOrNull()?.commitSeq?.let { event.commitSeq <= it } == true
                        ) {
                            return@let AppResult.Failure(
                                "MLS group commit event row $index unrecognized code=" +
                                    MlsFailureCode.GroupCommitRowUnrecognized.value,
                            )
                        }
                        events += event
                    }
                    AppResult.Success(events)
                }"""
PRE_FIX_MAPPER = """                .mapNotNull { row ->
                    if (
                        row.groupId.isBlank() || row.commit.isBlank() || row.commitHash.length != 64 ||
                        row.welcome.isBlank() || row.senderDeviceId.isBlank() || row.senderUserId.isBlank() ||
                        row.receiptId.isBlank()
                    ) {
                        log.w { "invalid MLS group commit event skipped code=${MlsFailureCode.InvalidInput.value}" }
                        null
                    } else {
                        MlsGroupCommitEvent(
                            receiptId = row.receiptId, groupId = row.groupId, epoch = row.epoch,
                            commit = row.commit, commitHash = row.commitHash, welcome = row.welcome,
                            senderAccountId = row.senderUserId, senderDeviceId = row.senderDeviceId,
                            recipientDeviceIds = emptyList(), acceptedAt = row.acceptedAt,
                        )
                    }
                }.let { AppResult.Success(it) }"""


def stage(root: Path, edits: list[str]) -> None:
    """Copy the shipped files into `root`, then apply `edits`, asserting each landed exactly once."""
    for relative in FILES:
        target = root / relative
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(REPO / relative, target)
    for name in edits:
        entry = EDITS[name]
        relative, old, new = entry[0], entry[1], entry[2]
        # A few rules are enforced at more than one live site (P04-014 split the catch-up loop into three
        # refusing arms). Blanking only one of them would leave the rule passing and the mutation meaningless,
        # so those entries carry the count they require and every occurrence is rewritten.
        expected = entry[3] if len(entry) > 3 else 1
        # Migration edits are keyed by filename for readability; the scratch root needs the directory too.
        relative = f"{MIGRATIONS}/{relative}" if relative.endswith(".sql") else relative
        path = root / relative
        text = path.read_text(encoding="utf-8")
        if text.count(old) != expected:
            raise AssertionError(
                f"edit {name} would apply {text.count(old)} times in {relative}, expected {expected}"
            )
        path.write_text(text.replace(old, new), encoding="utf-8")


def run(root: Path) -> subprocess.CompletedProcess[str]:
    return subprocess.run([sys.executable, str(GUARD), "--root", str(root)], capture_output=True, text=True)


def expect_fail(name: str, fragment: str, *, restore_mapper: bool = False) -> None:
    with tempfile.TemporaryDirectory() as raw:
        root = Path(raw) / "repo"
        stage(root, [name] if not restore_mapper else [])
        if restore_mapper:
            path = root / SOURCE
            text = path.read_text(encoding="utf-8")
            if text.count(OLD_MAPPER) != 1:
                raise AssertionError(f"the shipped mapper is not the one-line-anchor block this test restores: {text.count(OLD_MAPPER)}")
            path.write_text(text.replace(OLD_MAPPER, PRE_FIX_MAPPER, 1), encoding="utf-8")
        result = run(root)
    if result.returncode == 0:
        raise AssertionError(f"{name}: the guard passed, so the rule does not read what it claims to")
    if fragment.lower() not in result.stderr.lower():
        raise AssertionError(f"{name}: failed for the wrong reason\n{result.stderr.strip()}")
    print(f"  ok  {name:23s} → {result.stderr.strip().splitlines()[0][:92]}")


def main() -> int:
    # 0. the shipped tree is green
    result = run(REPO)
    if result.returncode != 0:
        raise AssertionError(f"the shipped tree must pass:\n{result.stderr}")
    print(f"  ok  {'shipped tree':23s} → {result.stdout.strip()[:92]}")

    # R1 — the bound on one response, clause by clause
    expect_fail("no_row_cap", "no `p_limit` row cap")
    expect_fail("no_byte_cap", "caps rows but not bytes")
    expect_fail("no_first_row_exception", "first-row exception")
    expect_fail("gate_lost", "group_e2ee_enabled")
    expect_fail("not_definer", "no longer security definer")

    # R2 — exactly one overload may exist for a named-parameter caller
    expect_fail("drop_missing", "no later migration drops")
    with tempfile.TemporaryDirectory() as raw:
        root = Path(raw) / "repo"
        stage(root, [])
        control = root / MIGRATIONS / "20279999000000_control.sql"
        shipped = (root / MIGRATIONS / SEQUENCE).read_text(encoding="utf-8")
        # Redefining the *same* signature is what `create or replace` exists for; R2 must not object.
        control.write_text(shipped.split("notify pgrst", 1)[0], encoding="utf-8")
        passed = run(root)
        if passed.returncode != 0:
            raise AssertionError(f"a same-signature redefinition was reported as an overload clash:\n{passed.stderr}")
        print("  ok  same-signature redefinition is not an overload clash")
        control.unlink()
        # And the guard must refuse to certify a schema in which the RPC does not exist at all.
        for relative in (LIFECYCLE, PAGING, SEQUENCE):
            (root / MIGRATIONS / relative).unlink()
        vacuous = run(root)
        if vacuous.returncode == 0 or "no object to read" not in vacuous.stderr:
            raise AssertionError(f"the guard certified an empty schema: {vacuous.stderr.strip()[:140]}")
        print("  ok  vacuous schema is refused")

    # R3 — a refusal that is coded, caps that are named
    # R7 — the projection must resolve against what the inner select produces
    expect_fail("projection_dropped", "omits it from the outer result projection")
    expect_fail("superseded_marker_broken", "no longer derives superseded_by_seq")

    expect_fail("clamped", "clamps or ignores")
    expect_fail("uncoded", "not coded")
    expect_fail("literal_cap", "named constant")
    expect_fail("literal_in_predicate", "no `p_limit` row cap")

    # R4 — the client loops to emptiness and notices a stalled cursor
    expect_fail("single_shot_read", "without a loop")
    expect_fail("no_empty_page_stop", "empty page")
    expect_fail("epoch_zero_page", "starting at epoch 0")
    expect_fail("unbounded_call_back", "unbounded loadGroupCommitEvents")
    expect_fail("stall_unmeasured", "cannot tell a page")

    # R5 — an unreadable row is a refusal, never a shorter list
    expect_fail("silent_skip", "drops")
    expect_fail("map_not_null", "drops", restore_mapper=True)

    # R6/R7 — the client's page size, and the refusal's single attribution
    expect_fail("oversized_page", "would be refused")
    expect_fail("no_page_size_sent", "without sending p_limit")
    expect_fail("double_attribution", "exactly once")
    expect_fail("wrong_rpc_keyed", "exactly once")
    expect_fail("enum_entry_gone", "GroupCommitPageInvalid")

    print(f"\nAll {len(EDITS) + 4} cases green for tools/verify-mls-group-commit-paging.py")
    return 0


if __name__ == "__main__":
    sys.exit(main())
