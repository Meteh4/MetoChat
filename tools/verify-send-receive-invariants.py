#!/usr/bin/env python3
"""Static P03-056 guard: an unknown RPC result is never permission to serialize new ciphertext.

The box asks for "the exact atomicity, epoch, and retry invariants" in the send/receive documentation, with
the acceptance phrased as a prohibition: *future changes cannot treat an unknown RPC result as permission to
serialize new ciphertext*. Measured first, the tree already refuses that accident in five places, each with
its own reason written down: `submit()` accepts no authority but the capability `prepareAndCommit` issues
after the native fence and throws `MessageError.ConfirmationUnknown` otherwise; a durable outbox row must
match its rebuilt transport byte-for-byte before the fence is consulted; after a restart only
`confirmCommitted` may authorize the retry; a staged candidate handed to the pending map must remain exact
rather than be re-prepared (native source refuses replay after an attempted flush); and `GroupUnresolved` / `CredentialChangeBlocked` are typed separately so a security
refusal cannot be read as an ordinary encryption error that resets the prepared plan. On the receiving side
the position is read from `native.currentGroupEpoch` and a page that cannot advance the cursor is refused as
`GroupCommitCatchUpStalled` rather than reported as caught up.

Prose alone cannot hold that: the change that breaks it is exactly the kind that looks like a fix ("the send
timed out, let's try again with fresh bytes"). So the invariant is enforced in both directions — the section
must keep saying it, and the code must keep refusing it.

Rules
    C1  ADR 0048 §2.3.2 exists and states every named invariant, cites both source files it rests on, and
        keeps the "Recorded limits" clause naming P03-038 — a section that quietly upgrades a pending witness
        to a passed one is worse than no section;
    C2  the submission function itself cannot serialize: no `prepare`/`commit`/`prepareAndCommit`/envelope
        construction inside `submit(...)`, because that is the one place an unobserved result could be turned
        into a new encryption;
    C3  the refusal vocabulary is alive: `ConfirmationUnknown` still guards every way the capability can be
        absent or mismatched, the four typed outcomes still exist, and the row-vs-transport and restart fences
        are still consulted;
    C4  the receive-side counterpart holds: the page loop still starts from the derived cursor and its
        non-advancing branch still refuses — a `return true` there is the same class of accident, one epoch
        later.
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

DATA = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data"
SENDER = f"{DATA}/e2ee/MlsOutgoingMessageSender.kt"
COORDINATOR = f"{DATA}/e2ee/MlsDeviceLifecycleCoordinator.kt"
ADR = "docs/adr/0048-e2ee-messaging.md"
SECTION = "### 2.3.2 The MLS path: atomicity, epoch, and retry invariants"

#: What the documentation section must keep saying. Each string is a claim a reader acts on, not a phrase.
REQUIRED_CLAIMS = (
    "Serialization happens once, before the fence",
    "An unknown RPC result is not permission to serialize new ciphertext",
    "An unknown result revokes the capability rather than renewing it",
    "A durable row is never proof that provider state was flushed",
    "One client id owns one staged operation",
    "Security refusals keep their own type",
    "The position is read, never stored",
    "Only an empty page means caught up",
    "Separate message-page and MLS event boundaries",
    "Recorded limits",
)

#: Files the section must keep citing, so its line numbers stay checkable instead of folkloric.
REQUIRED_CITATIONS = ("MlsOutgoingMessageSender.kt", "MlsDeviceLifecycleCoordinator.kt")

#: Anything that would create fresh ciphertext inside the submission step. `submit` may only hand over bytes
#: that were already prepared, fenced and journaled — re-entering that vocabulary here is the accident.
SERIALIZING = re.compile(
    r"native\.prepare\(|\.prepare\(|native\.commit\(|prepareAndCommit\(|encryptSession\(|SealedContent\("
)

#: Comments are stripped before C2 scans, because the shipped file *documents* the recovery route inside
#: `submit` ("Recovery must come back through prepareAndCommit(existingEnvelope)", :1025) and that prose is
#: the rule, not a violation of it. An unquoted `//` ends the line; a `//` inside a string literal does not.
LINE_COMMENT = re.compile(r"""(?P<keep>"[^"\n]*")|//[^\n]*""", re.M)
BLOCK_COMMENT = re.compile(r"/\*.*?\*/", re.S)


def _code_only(text: str) -> str:
    """The text with comments removed, leaving string literals intact so URLs survive."""
    text = BLOCK_COMMENT.sub("", text)
    return LINE_COMMENT.sub(lambda m: m.group("keep") or "", text)

#: How many absent/mismatched capability paths must still throw. Measured in the shipped `submit`: eight, for
#: a missing capability, a mismatched kind/quote/envelope, an owner or device identity that vanished
#: mid-flight, and each fence recheck. The floor is deliberately below the measurement — a guard pinned to an
#: exact count punishes every refactor — but far above the one that would leave the function able to send.
REQUIRED_CONFIRMATION_UNKNOWN = 3

#: How many of `submit`'s rejection paths revoke the capability before throwing. Measured at fourteen; the
#: rule is that losing the send must never leave a reusable fenced capability behind, so a collapse toward
#: "throw only" is what this catches.
REQUIRED_CAPABILITY_REVOCATIONS = 10


def _function_body(text: str, header: str) -> str | None:
    """The braces-balanced body after `header`, or None when the header is gone.

    A header that already ends in `{` (block anchors used by `_block`) opens the body
    itself. Otherwise the first `{` *outside the parameter list* is the body: a default
    value like `onRejectedCandidate: … = {}` would otherwise be mistaken for it and the
    extracted "body" would be those two characters.
    """
    at = text.find(header)
    if at < 0:
        return None
    if header.rstrip().endswith("{"):
        open_at = at + header.rfind("{")
    else:
        depth_paren = header.count("(") - header.count(")")
        open_at = -1
        for index in range(at + len(header), len(text)):
            char = text[index]
            if char == "(":
                depth_paren += 1
            elif char == ")":
                depth_paren -= 1
            elif char == "{" and depth_paren <= 0:
                open_at = index
                break
        if open_at < 0:
            return None
    depth = 0
    for index in range(open_at, len(text)):
        char = text[index]
        if char == "{":
            depth += 1
        elif char == "}":
            depth -= 1
            if depth == 0:
                return text[open_at : index + 1]
    return text[open_at:]


def _block(text: str, anchor: str) -> str | None:
    """The `{ ... }` block that `anchor` opens — small enough to reason about exactly."""
    at = text.find(anchor)
    if at < 0:
        return None
    return _function_body(text, anchor)


def check(root: Path) -> tuple[list[str], list[str]]:
    errors: list[str] = []
    notes: list[str] = []

    missing = [rel for rel in (ADR, SENDER, COORDINATOR) if not (root / rel).is_file()]
    if missing:
        return [
            f"C0 required file is missing, so the invariant cannot be checked (`{rel}`). This guard fails "
            "rather than passing on an empty scan — a renamed file is exactly how an enforced rule becomes "
            " decoration."
            for rel in missing
        ], notes

    adr = (root / ADR).read_text(encoding="utf-8")
    sender = (root / SENDER).read_text(encoding="utf-8")
    coordinator = (root / COORDINATOR).read_text(encoding="utf-8")

    # ---- C1: the documentation keeps the invariant, and keeps it anchored ---------------------
    at = adr.find(SECTION)
    if at < 0:
        errors.append(
            f"C1 {ADR} lost its §2.3.2 heading `{SECTION}`. The acceptance is that a future change *cannot* "
            "read an unknown RPC result as permission to re-encrypt, and it cannot be refused in a document a "
            "reader never meets."
        )
        section = ""
    else:
        nxt = re.search(r"\n#{2,3} ", adr[at + len(SECTION) :])
        section = adr[at : at + len(SECTION) + (nxt.start() if nxt else len(adr))]
        for claim in REQUIRED_CLAIMS:
            if claim not in section:
                errors.append(
                    f"C1 §2.3.2 no longer states `{claim}`. Each claim is one of the refusals the code "
                    "performs; dropping the sentence is how the next author is talked into 'simplifying' it."
                )
        for citation in REQUIRED_CITATIONS:
            if citation not in section:
                errors.append(
                    f"C1 §2.3.2 no longer cites `{citation}`, so its line anchors cannot be checked against "
                    "the code that enforces the rule."
                )
        for boundary in (
            "No all-or-nothing transaction for an entire MLS Commit page is established here",
            "not that it equals\n  the real MLS current epoch",
        ):
            if boundary not in section:
                errors.append(f"C1 §2.3.2 lost its receive-side limit `{boundary}`")
        # Verify the one outcome-type citation refreshed in AUDIT-440, not all historical
        # line anchors in this section. A filename alone previously let a stale range pass.
        outcome_cites = re.findall(r"`MlsOutgoingMessageSender\.kt:(\d+)-(\d+)`", section)
        if len(outcome_cites) != 1:
            errors.append("C1 outcome-type citation must name exactly one sender line range")
        else:
            start, end = map(int, outcome_cites[0])
            lines = sender.splitlines()
            if start < 1 or end < start or end > len(lines) or end - start > 30:
                errors.append("C1 outcome-type citation is invalid or too broad")
            else:
                cited = "\n".join(lines[start - 1:end])
                if any(token not in cited for token in (
                    "internal sealed interface MlsOutgoingCommitResult",
                    "data class Committed(",
                    "data class ProviderPending(",
                    "data object Refused",
                    "data object GroupUnresolved",
                    "data object CredentialChangeBlocked",
                )):
                    errors.append("C1 outcome-type citation does not span the current sender declarations")
        if "P03-038" not in section:
            errors.append(
                "C1 §2.3.2 dropped its limit clause naming P03-038. The restart witness (same bytes, same "
                "epoch, after a process death) is still pending; a section that reads as fully witnessed "
                "invites the very retry this rule forbids to be 'finished' without the run."
            )

    # ---- C2: the submission step cannot serialize ---------------------------------------------
    submit = _function_body(sender, "suspend fun submit(")
    if submit is None:
        errors.append(
            f"C2 {SENDER} no longer has a `suspend fun submit(` to inspect. The rule lives in that function: "
            "it takes no authority but the fenced capability, so if it is renamed or inlined the guard has to "
            "be moved with it deliberately, not by silence."
        )
    else:
        hits = sorted({m.group(0) for m in SERIALIZING.finditer(_code_only(submit))})
        if hits:
            errors.append(
                f"C2 `submit(...)` now reaches for new ciphertext (`{', '.join(hits)}`). That is the accident "
                "the box names: an unobserved response is a reason to re-send the *same* fenced bytes, never "
                "to serialize again — re-encrypting under the same client id can put a message the server may "
                "already hold next to different bytes, and advances the epoch on a guess."
            )
        revoked = submit.count("ready.remove(clientMessageId)")
        if revoked < REQUIRED_CAPABILITY_REVOCATIONS:
            errors.append(
                f"C2 `submit(...)` revokes the fenced capability in {revoked} path(s), below the "
                f"{REQUIRED_CAPABILITY_REVOCATIONS} shipped ones. A rejection that leaves the capability "
                "reusable is how an unknown result turns into a second send of bytes nobody authorized: the "
                "code's own words are \"never leave a reusable capability behind after a send whose result is "
                "unknown\" (`:1024`)."
            )
        else:
            notes.append(f"C2 {revoked} rejection paths in `submit` revoke the capability")
        if "DeliveryUnknownException" not in submit:
            errors.append(
                "C2 `submit(...)` no longer surfaces a timeout as `DeliveryUnknownException`. A result that "
                "was not observed has to stay typed as unknown: flattening it into an ordinary failure is what "
                "invites the caller to encrypt again instead of re-sending the same bytes."
            )
        found = submit.count("MessageError.ConfirmationUnknown")
        if found < REQUIRED_CONFIRMATION_UNKNOWN:
            errors.append(
                f"C3 `submit(...)` refuses with `MessageError.ConfirmationUnknown` in {found} place(s), below "
                f"the {REQUIRED_CONFIRMATION_UNKNOWN} shipped paths (absent capability, mismatched "
                "kind/quote/envelope, identity gone mid-flight). A replaced refusal that resolves the send "
                "'for free' is how an unknown result starts looking like a fresh attempt."
            )
        else:
            notes.append(f"C3 {found} `ConfirmationUnknown` refusals still guard the submission step")

    # ---- C3: the fences and the typed outcomes are still consulted ------------------------------
    for needle, label, why in (
        ("if (!matchesExactTransport(", "row-vs-transport comparison",
         "a durable outbox row must be matched against its rebuilt route projection byte-for-byte before any "
         "retry is authorized, or a reused client id can be paired with different bytes"),
        ("native.confirmCommitted(", "restart fence",
         "after a process restart only the exact native post-state may authorize the network retry; an "
         "outbox row alone is not proof provider state was flushed"),
        ("data class ProviderPending(", "durable-but-unflushed outcome",
         "the retry it names is the provider flush; folding it into success would hand the caller a reason to "
         "re-prepare"),
        ("data object GroupUnresolved", "security refusal keeps its own type",
         "a caller must be able to keep a message blocked without re-encrypting it, which needs a type that is "
         "not 'encryption failed'"),
        ("data object CredentialChangeBlocked", "credential-review refusal",
         "an unapproved credential change blocks the send; treating it as a generic failure resets the "
         "prepared plan and re-encrypts"),
    ):
        if needle not in sender:
            errors.append(f"C3 {SENDER} lost `{needle}` ({label}): {why}.")

    # ---- C4: the receive side keeps the epoch and DS sequence cursors independent ----------------
    sync = _function_body(coordinator, "private suspend fun synchronizeAcceptedEventsLocked(")
    if sync is None:
        errors.append(f"C4 {COORDINATOR} no longer has the sequence catch-up function to inspect.")
    else:
        stalled = _block(sync, "if (event.commitSeq <= lastSequence) {")
        if stalled is None:
            errors.append(
                f"C4 {COORDINATOR} lost the non-advancing sequence branch `if (event.commitSeq <= lastSequence) {{`. "
                "A page that cannot move the DS cursor must be refused, not reported as caught up."
            )
        else:
            if "return false" not in stalled:
                errors.append(
                    "C4 the non-advancing sequence branch no longer returns a refusal. A cursor that cannot "
                    "move is not evidence that the group is synchronized."
                )
            if "GroupCommitCatchUpStalled" not in stalled:
                errors.append(
                    "C4 the sequence-stall refusal no longer names `GroupCommitCatchUpStalled`, so diagnostics "
                    "cannot distinguish it from an unrelated failure."
                )
        for needle, label in (
            ("var afterSequence = 0L", "in-call sequence cursor initialization"),
            ("afterEpoch = localEpoch ?: 0L", "native-epoch page filter"),
            ("MlsAcceptedGroupCommitResult.Rejected ->", "typed native rejection branch"),
            ("hasUnresolvedRejectedCandidate = true", "unresolved rejection tracking"),
            ("return !hasUnresolvedRejectedCandidate", "empty-page refusal after an unresolved rejection"),
        ):
            if needle not in sync:
                errors.append(f"C4 catch-up lost its {label} (`{needle}`).")
        if not re.search(
            r"afterEpoch\s*=\s*localEpoch\s*\?:\s*0L,\s*afterSequence\s*=\s*afterSequence",
            sync,
        ):
            errors.append("C4 sequence page cursor forwarding no longer uses the in-call derived cursor.")
    return errors, notes


def main() -> int:
    parser = argparse.ArgumentParser(
        description="P03-056: an unknown RPC result never authorizes new ciphertext, in doc and code both"
    )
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
        "PASS: ADR 0048 §2.3.2 states the selected boundaries, outcome citation and retry invariants; the "
        "submission step can only hand over already-fenced bytes, every fence and typed refusal it depends on "
        "is still consulted, and the receive side still refuses a page that cannot advance its derived cursor."
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
