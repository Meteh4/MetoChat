#!/usr/bin/env python3
"""Static P03-049 guard: the MLS group-commit event read stays bounded, and stays honest about being bounded.

The response of ``get_mls_group_commit_events`` used to be as large as the conversation's history, because the
only predicate was ``epoch > p_after_epoch`` and the client asked once, from epoch 0, for a group it had just
joined. Four things now hold that together, and each is one edit away from being quietly undone:

    R1  the current definition caps one response by rows *and* by bytes, and keeps the first row of a page
        whatever its size — drop that clause and a member holding one oversized Commit can never advance;
    R2  exactly one overload of the function exists in the final schema, because a signature change without a
        ``drop function`` leaves two overloads and every named-parameter REST call then fails 42725;
    R3  an out-of-range page size is refused with a SQLSTATE, and both caps are named constants rather than
        numbers repeated at the call sites that read them;
    R4  the client reads pages in a loop that ends on an **empty** page and refuses when a page cannot advance
        its cursor — the only reading under which a capped response is not mistaken for a complete history;
    R5  the page mapper refuses on a row it cannot interpret instead of skipping it (the P03-021a rule, applied
        to epochs), and no whole-history ``loadGroupCommitEvents`` read survives anywhere;
    R6  the client's page size fits the server's ``max_page``, and ``EE029`` is attributed exactly once, on the
        RPC that raises it, to a code the enum defines.

Checked against the current text of each object, never against a filename: the live database is what a client
actually calls, and a guard that passes while the RPC is unbounded is worse than no guard.
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

MIGRATIONS = "supabase/migrations"
RPC = "get_mls_group_commit_events"
SOURCE = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/MlsDeviceDirectorySource.kt"
COORDINATOR = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt"
REJECTION = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsRemoteRejection.kt"
DIAGNOSTICS = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsFailureDiagnostics.kt"
CODE = "EE029"
SQL_REFUSAL = "group_commit_page_invalid"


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


def read(root: Path, relative: str) -> str:
    path = root / relative
    if not path.is_file():
        fail(f"missing audited file: {relative}")
    return path.read_text(encoding="utf-8")


def definitions(root: Path, pattern: str) -> list[tuple[str, str, str]]:
    """Every migration definition of `pattern`, oldest first: (file, argument list, body), comments removed.

    The whole statement is returned rather than the text after the match, because the clauses a rule needs
    (``drop function``, the predicate, the raise) live on both sides of the signature.
    """
    tag = re.compile(pattern, re.IGNORECASE | re.DOTALL)
    found: list[tuple[str, str, str]] = []
    for path in sorted((root / MIGRATIONS).glob("*.sql")):
        text = strip_comments(path.read_text(encoding="utf-8"))
        for match in tag.finditer(text):
            stop = re.search(r"\n(?=(?:create|alter|grant|revoke|comment|notify|drop)\b)", text[match.end():], re.IGNORECASE)
            body = text[match.end(): match.end() + (stop.start() if stop else len(text))]
            args = re.search(r"\((.*?)\)", text[match.start(): match.end() + 4000], re.DOTALL)
            found.append((path.name, squash(args.group(1)) if args else "", squash(body)))
    return found


def current_definition(root: Path) -> tuple[str, str, str]:
    found = definitions(root, rf"create\s+(?:or replace\s+)?function\s+public\.{RPC}\s*\(")
    if not found:
        fail(f"nothing defines public.{RPC} — the group-commit paging guard has no object to read")
    return found[-1]


def signature_types(args: str) -> list[str]:
    """The parameter types of a signature, in order, defaults stripped."""
    types: list[str] = []
    for part in re.split(r",(?![^()]*\))", args):
        match = re.search(r"\b(uuid|bigint|integer|text|boolean|timestamptz)\b", part, re.IGNORECASE)
        if match:
            types.append(match.group(1).lower())
    return types


def check_bounded_response(root: Path) -> None:
    name, args, body = current_definition(root)
    if "p_limit" not in args:
        fail(f"public.{RPC} in {name} takes no p_limit, so a caller cannot ask for less than the whole history")
    if "page_row <= p_limit" not in body:
        fail(f"the {name} definition of public.{RPC} has no `p_limit` row cap — a response is again as long as "
             f"the group's history, however the limit is spelled")
    if "running_bytes <=" not in body:
        fail(f"the {name} definition of public.{RPC} caps rows but not bytes; an event carries a Commit and a "
             f"Welcome, so a row cap alone is not a bound on one response")
    if "or o.page_row = 1" not in body and "or page_row = 1" not in body:
        fail(f"the {name} definition of public.{RPC} dropped the first-row exception: if the oldest unread event "
             f"is itself over the byte budget, an empty page now means 'caught up' to a client that is stuck")
    for clause in ("conversation_participants", "group_e2ee_enabled"):
        if clause not in body:
            fail(f"the {name} rewrite of public.{RPC} lost its `{clause}` gate while adding the cap")
    if "security definer" not in squash(args + body) and "security definer" not in body:
        fail(f"public.{RPC} in {name} is no longer security definer, so the capped read cannot pass the "
             f"deny-by-default table it exists to read")


def check_single_overload(root: Path) -> None:
    found = definitions(root, rf"create\s+(?:or replace\s+)?function\s+public\.{RPC}\s*\(")
    current_types = signature_types(found[-1][1])
    dropped: list[list[str]] = []
    for path in sorted((root / MIGRATIONS).glob("*.sql")):
        text = strip_comments(path.read_text(encoding="utf-8"))
        for match in re.finditer(rf"drop\s+function\s+(?:if exists\s+)?public\.{RPC}\s*\(([^)]*)\)", text, re.IGNORECASE):
            dropped.append(signature_types(match.group(1)))
    for name, args, _ in found[:-1]:
        older = signature_types(args)
        if older == current_types:
            continue  # a redefinition of the same signature is what `create or replace` is for
        if older not in dropped:
            fail(f"{name} added an overload of public.{RPC} with types ({', '.join(older)}) that no later "
                 f"migration drops, and two overloads make a named-parameter call ambiguous (42725)")


def check_coded_refusal(root: Path) -> None:
    name, _, body = current_definition(root)
    if SQL_REFUSAL not in body:
        fail(f"the {name} definition of public.{RPC} clamps or ignores a bad p_limit instead of refusing it")
    if f"errcode = '{CODE}'" not in body:
        fail(f"the {name} page-size refusal is not coded: a client that sees only a generic 400 cannot tell "
             f"its own bug from a server condition it should wait out")
    for cap, pattern in (("max_page", r"max_page\s+constant\s+integer\s*:=\s*(\d+)"),
                         ("max_response_bytes", r"max_response_bytes\s+constant\s+bigint\s*:=\s*(\d+)")):
        match = re.search(pattern, body)
        if not match:
            fail(f"the {name} definition sets {cap} as a literal in the predicate rather than a named constant")
        elif cap == "max_page" and int(match.group(1)) < 1:
            fail(f"{name} declares max_page {match.group(1)}, which cannot hold a page at all")


def client_page_size(root: Path) -> int:
    text = strip_comments(read(root, SOURCE))
    match = re.search(r"MlsGroupCommitEventPageSize\s*(?::\s*Int)?\s*=\s*(\d+)", text)
    if not match:
        fail(f"{SOURCE} sends no bounded page size to {RPC}")
    return int(match.group(1))


def check_client_loop(root: Path) -> None:
    text = squash(strip_comments(read(root, COORDINATOR)))
    if f"loadGroupCommitEvents(" in text:
        fail(f"{COORDINATOR} still calls the unbounded loadGroupCommitEvents; the whole-history read was the defect")
    if "while (true) {" not in text:
        fail(f"{COORDINATOR} reads group commit events without a loop, so a capped page is a truncated history")
    # P04-014 tightened the empty-page arm: the loop now returns `!hasUnresolvedRejectedCandidate`, so an empty
    # page stops *and* admits a preceding rejection it never resolved. Accept either shape, but require that an
    # empty page is what ends the read — a loop that only exits on a non-empty page would spin forever, and one
    # that returns a bare `true` would report a rejected candidate as caught up.
    if "page.isEmpty()" not in text:
        fail(f"{COORDINATOR} does not stop on an empty page — the only response that may be read as 'caught up'")
    elif "page.isEmpty()) return true" in text:
        fail(f"{COORDINATOR} treats an empty page as an unconditional success; after P04-014 an empty page is "
             "caught up only when no rejected candidate was left unresolved")
    elif "return !hasUnresolvedRejectedCandidate" not in text:
        fail(f"{COORDINATOR} stops on an empty page without consulting `hasUnresolvedRejectedCandidate`, so a "
             "rejected Commit that no later candidate replaced is reported as caught up")
    # P04-014 moved the page call to named arguments (`afterEpoch = …`, `afterSequence = …`), so the old
    # positional `loadGroupCommitEventPage(conversationId, 0` needle stopped matching while the hazard it names —
    # asking from epoch zero — is still expressible. Read the argument, not the call shape.
    if re.search(r"afterEpoch\s*=\s*0L?\b", text):
        fail(f"{COORDINATOR} asks for a page starting at epoch 0, which is the whole-history read wearing a cap")
    if "GroupCommitCatchUpStalled" not in text:
        fail(f"{COORDINATOR} cannot tell a page that advanced its cursor from one that did not, so a stuck "
             f"member retries forever and logs nothing")


def check_mapper_refuses(root: Path) -> None:
    text = strip_comments(read(root, SOURCE))
    block = re.search(rf'"{RPC}"(.*?)\.fold\(', text, re.DOTALL)
    if not block:
        fail(f"{SOURCE} no longer reads {RPC} through a typed page call")
    body = block.group(1)
    if "mapNotNull" in body or "?: continue" in body or body.count("toGroupCommitEvent") < body.count("events +="):
        fail(f"{SOURCE} still drops {RPC} rows it cannot parse: an event that disappears makes the shortened "
             f"list look like a caught-up sync, and `mapNotNull`/`?: continue` are exactly that shape")
    if "GroupCommitRowUnrecognized" not in body or "AppResult.Failure" not in body:
        fail(f"{SOURCE} does not report an unreadable {RPC} row as a typed refusal")


def check_client_bounds(root: Path) -> None:
    _, _, body = current_definition(root)
    cap = int(re.search(r"max_page\s+constant\s+integer\s*:=\s*(\d+)", body).group(1))
    sent = client_page_size(root)
    if sent > cap:
        fail(f"{SOURCE} asks for {sent} events per page but the server caps {cap}, so every call would be refused")
    source = squash(strip_comments(read(root, SOURCE)))
    call = re.search(rf'"{RPC}".*?put\( *"p_limit", *MlsGroupCommitEventPageSize *\)', source)
    if not call:
        fail(f"{SOURCE} calls {RPC} without sending p_limit from the page-size constant, leaving the server's "
             f"default and this build's page size to drift apart")


def check_refusal_attribution(root: Path) -> None:
    arms = re.findall(rf'\("{RPC}", "{CODE}"', strip_comments(read(root, REJECTION)))
    if len(arms) != 1:
        fail(f"{REJECTION} attributes {CODE} on {RPC} {len(arms)} times; the refusal must be named exactly once")
    if not re.search(rf'MlsFailureCode\.\w+,\s*(?:false|true)\)', strip_comments(read(root, REJECTION))):
        fail(f"{REJECTION} has no typed {CODE} arm to attribute it to")
    enum = read(root, DIAGNOSTICS)
    for code in re.findall(rf"{RPC}\", \"{CODE}\", MlsFailureCode\.(\w+)", strip_comments(read(root, REJECTION))):
        if not re.search(rf"^\s*{code}\(\"", enum, re.MULTILINE):
            fail(f"the {CODE} arm names MlsFailureCode.{code}, which MlsFailureDiagnostics.kt does not define")
    for needed in ("GroupCommitRowUnrecognized", "GroupCommitCatchUpStalled", "GroupCommitPageInvalid"):
        if not re.search(rf"^\s*{needed}\(\"", strip_comments(enum), re.MULTILINE):
            fail(f"MlsFailureDiagnostics.kt has no {needed} code, so this refusal has nothing to be logged as")


def check_projection_resolves(root: Path) -> None:
    """R7 — the outer projection may name only columns the inner select list actually produces.

    A rewrite that edits the inner list and forgets the outer one is invisible at `create or replace` time: plpgsql
    does not resolve the SQL inside the body until the function runs, so the deploy is green and every call fails
    42703. This happened while writing P03-096, which is why the rule exists.
    """
    _, _, body = current_definition(root)
    inner = re.search(
        r"from\s*\(\s*select(.*?)from\s+public\.mls_group_commit_events\s+e\s+where\s+e\.conversation_id\s*=",
        body,
        re.IGNORECASE | re.DOTALL,
    )
    outer = re.search(r"return\s+query\s+select(.*?)from\s*\(", body, re.IGNORECASE | re.DOTALL)
    if not inner or not outer:
        fail(f"the {RPC} body no longer has the inner-select/outer-projection shape R7 reads; update the rule "
             f"deliberately, never by letting it go vacuous")
    produced = set()
    for token in re.findall(r"\b(?:e|o)\.([a-z_]+)\b|\bas\s+([a-z_]+)\b", inner.group(1)):
        produced.update(x for x in token if x)
    named = set(re.findall(r"\bo\.([a-z_]+)\b", outer.group(1)))
    return_shape = re.search(r"returns\s+table\s*\((.*?)\)\s*language", body, re.IGNORECASE | re.DOTALL)
    if return_shape and re.search(r"\bsuperseded_by_seq\s+bigint\b", return_shape.group(1), re.IGNORECASE):
        if "superseded_by_seq" not in named:
            fail(f"public.{RPC} declares superseded_by_seq but omits it from the outer result projection")
    # The sequence reader's superseded_by_seq is a correlated scalar subquery, so the simple inner-select
    # tokenizer above stops at that nested FROM. Count the marker only when the complete expression preserves
    # its same-group and same-conversation link to the later supersedes_seq pointer.
    marker = re.search(
        r"\(\s*select\s+max\(e2\.commit_seq\)\s+from\s+public\.mls_group_commit_events\s+e2\s+"
        r"where\s+e2\.conversation_id\s*=\s*e\.conversation_id\s+"
        r"and\s+e2\.group_id\s*=\s*e\.group_id\s+"
        r"and\s+e2\.supersedes_seq\s*=\s*e\.commit_seq\s*\)\s+as\s+superseded_by_seq",
        body,
        re.IGNORECASE | re.DOTALL,
    )
    if marker:
        produced.add("superseded_by_seq")
    elif "superseded_by_seq" in named:
        fail(f"public.{RPC} no longer derives superseded_by_seq from its same-group successor pointer")
    missing = sorted(named - produced)
    if missing:
        fail(f"public.{RPC} projects o.{', o.'.join(missing)} but the inner select does not produce it — the "
             f"function will be created and then fail every call with 42703")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=Path.cwd(), help="repository root to audit")
    args = parser.parse_args()
    root = args.root.resolve()
    for check in (check_bounded_response, check_single_overload, check_coded_refusal, check_projection_resolves,
                  check_client_loop,
                  check_mapper_refuses, check_client_bounds, check_refusal_attribution):
        check(root)
    print(f"PASS: {RPC} returns bounded pages, keeps one overload, refuses a bad page size as {CODE}, "
          f"and its client loops to an empty page instead of reading a cap as a complete history")
    return 0


if __name__ == "__main__":
    sys.exit(main())
