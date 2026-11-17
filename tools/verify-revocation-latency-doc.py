#!/usr/bin/env python3
"""P02-035 gate: the revocation-latency document keeps its promises inside what the backend provides.

    python3 tools/verify-revocation-latency-doc.py [--report]

The roadmap box asks for a document, and a document is easy to satisfy with prose that no one checks against
anything. So this gate checks three artifacts at once, and the middle direction is the one that matters:

  - **the document cites live numbers, not defaults** — the bound on how long a retired device's access token stays
    acceptable comes from the project's auth configuration, which no migration file contains. The doc must name the
    settings it read, the project, the date, and where a reader re-checks them. A stale number in a dated sentence is
    honest; an undated one is a claim about a deployment nobody measured.
  - **the measured facts behind its sentences are re-measured here** — the doc's sharpest claim is that nothing in
    the chain terminates a session on the revocation path: `public.require_auth_session()` is mentioned by exactly
    one migration, its own definition, and called by none. The moment a future migration starts calling it from a
    device-revoke path, the doc's copy rule in §4 becomes wrong (the promise it forbids would have become possible),
    so the gate fails and says "update the document". A doc that can only ever be green is not a gate.
  - **no shipped string promises what the backend cannot do** — the box's acceptance is phrased as "the product does
    not promise instantaneous global invalidation", which is a rule about user-facing copy, not about docs. Every
    shipped `strings*.xml` string whose name says revoke/logout/sign-out is scanned for the promise vocabulary.
    Today all twelve of them pass, and the copy is already better than the box asked
    ("This device was signed out. Other sessions may still be active."), which is exactly why this should stay a
    check rather than a one-off review: the tempting "improved" wording is the one that would be a lie.

Run from the repository root.
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

DOC = "docs/security/revocation-latency.md"
MIG_DIR = "supabase/migrations"
SESSION_HELPER = "require_auth_session"

# The functions the document claims do NOT check the caller's session, and the ones it claims DO. Both halves are
# measured from the latest body of each function in the chain, so the gate can tell a stale sentence from a stale
# schema — and so a migration that adds the check to the MLS path turns this red instead of leaving the doc pretty.
MLS_DEVICE_PATH = ("register_mls_device", "revoke_mls_device", "get_mls_conversation_devices")
# The acknowledgement token a maintainer writes into the document when the chain moves out from under §3.2. A free-
# form escape hatch would not survive contact with this file: the first draft keyed on the word "update" appearing
# anywhere, and the sentence "after that UPDATE, the audit record is inserted" silenced the whole rule. A token that
# is only meaningful when the measurement disagrees is checkable in both directions.
DRIFT_MARKER = "p02-035: schema moved"
# Alone on its line, or not at all. The first draft matched the substring and the document's own maintenance section —
# which has to name the marker to explain it — satisfied the rule on sight. A line-anchored token can be *described*
# in prose without being *declared*.
DRIFT_MARKER_RE = re.compile(rf"^[ \t]*{DRIFT_MARKER}[ \t]*$", re.M)

SESSION_PATH = ("register_device_session", "touch_device_session", "list_device_sessions",
                "revoke_device_session", "revoke_other_device_sessions")

# The sentences this document has to keep, and the substring that keeps them. Deliberately quoted from the file:
# if a rewrite drops one of these claims, that is a real edit to review, not a cosmetic one.
REQUIRED_DOC_PHRASES = (
    ("names the setting that bounds token life", "jwt_exp"),
    ("names the two session settings that do not shorten it", "sessions_timebox"),
    ("says the values are project configuration, not schema", "not schema"),
    ("states that a signed token is not itself revoked", "is not revoked"),
    ("states that no MLS function checks its session still exists", "require_auth_session"),
    ("declares which functions do, in a machine-readable line", "> session-checks:"),
    ("carries the outbox residual instead of inventing a new one", "outbox"),
    ("names the self-revocation exception, which is not a cache", "structural exception"),
    ("admits the Realtime number it does not have", "not measured"),
    ("lists what the document is not", "What this document is not"),
)

# Promise vocabulary in revocation/logout user copy: "the backend just did X everywhere, instantly". Turkish
# "anlık"/"derhal" and their English counterparts are the shape this box exists to keep out, because the deployed
# system bounds that window at `jwt_exp` and has no token revocation list. Scoped to the copy that claims it, so
# `anlık bildirim` (an instant notification, an unrelated feature) is not a finding.
PROMISE_WORDS = (
    r"instant(?:ly)?",
    r"immediate(?:ly)?",
    r"anl[iı]k(?:\s+olarak)?",
    r"an[ıi]nda",
    r"derhal",
    r"hemen",
    r"he[yw]an?da",
    # A completed-global-result claim. Naming the *object* of an action is not a promise — "Sign out all other
    # devices" is a button — so this asks for the verb that says the whole account's sessions are already gone.
    r"(?:all|every)\s+(?:other\s+)?(?:sessions|devices)\s+(?:are|have been|have|get)\b",
    r"t[üu]m\s+oturum\w*.{0,24}?(?:kapat|iptal|sonland)",
)
COPY_NAME = re.compile(r"(?:revoke|sign_out|signout|logout)", re.I)
STRING_TAG = re.compile(r'<string name="([^"]+)">(.*?)</string>', re.S)


class Findings:
    """Plain class rather than a dataclass on purpose: this module is imported by path from
    `tools/test_verify_revocation_latency_doc.py`, and a dataclass whose annotations are resolved against
    `sys.modules[cls.__module__]` raises AttributeError when the importer did not register the module name.
    """

    def __init__(self) -> None:
        self.red: list[str] = []
        self.notes: list[str] = []


def migration_files(root: Path) -> list[Path]:
    return sorted((root / MIG_DIR).glob("*.sql"))


def latest_bodies(root: Path) -> dict[str, str]:
    """``name -> body text`` for the last definition of each function in the chain.

    Splitting on `create or replace function` and taking the first dollar-quoted chunk is enough here and is
    deliberately not a general parser: the grant/revoke/comment statements that follow a definition must not be
    mistaken for calls inside it, which is exactly what a file-wide grep for `require_auth_session(` would do.
    """
    bodies: dict[str, str] = {}
    for f in migration_files(root):
        text = f.read_text(encoding="utf-8", errors="replace")
        for chunk in re.split(r"(?m)^(?=create or replace function)", text)[1:]:
            head = re.match(r"create or replace function\s+([\w.]+)", chunk, re.I)
            if not head:
                continue
            parts = chunk.split("$$")
            if len(parts) < 2:
                continue
            name = head.group(1).split(".")[-1]
            bodies[name] = parts[1]
    return bodies


def session_check_audit(root: Path) -> dict:
    bodies = latest_bodies(root)
    call_re = re.compile(rf"{SESSION_HELPER}\s*\(\s*\)")
    checked = sorted(n for n, b in bodies.items() if call_re.search(b))
    mls_checked = [n for n in MLS_DEVICE_PATH if n in checked]
    session_unchecked = [n for n in SESSION_PATH if n not in checked]
    return {"functions": len(bodies), "checked": checked, "mls_checked": mls_checked,
            "session_unchecked": session_unchecked}


def scanned_strings(root: Path) -> list[tuple[str, str, str]]:
    out = []
    for f in sorted(root.glob("**/src/*Main/composeResources/**/strings*.xml")):
        for name, value in STRING_TAG.findall(f.read_text(encoding="utf-8", errors="replace")):
            if COPY_NAME.search(name):
                out.append((f.name, name, " ".join(value.split())))
    return out


def facts(root: Path) -> dict:
    doc_path = root / DOC
    doc = doc_path.read_text(encoding="utf-8", errors="replace") if doc_path.exists() else None
    return {
        "doc": doc,
        "doc_exists": doc_path.exists(),
        "migration_files": len(migration_files(root)),
        **session_check_audit(root),
        "revocation_copy": len(scanned_strings(root)),
        "strings": scanned_strings(root),
    }


def check(root: Path) -> Findings:
    fx = facts(root)
    f = Findings()
    if not fx["doc_exists"]:
        f.red.append(f"{DOC} does not exist — the box is not closed without it.")
        return f

    doc = fx["doc"]
    for what, needle in REQUIRED_DOC_PHRASES:
        if needle not in doc:
            f.red.append(f"the document {what}, but the string {needle!r} is gone from it.")

    # A dated, sourced number: the sentences that carry a bound must say where the bound came from. The date has to
    # sit on the marker that introduces the table, not merely somewhere in the file — a document that mentions 2026
    # in a changelog line while the numbers drift is the failure this rule is against.
    if not re.search(r"\b3600\b", doc) or not re.search(r"\*\*measured\*\*\s+\d{4}-\d{2}-\d{2}", doc):
        f.red.append("the document must carry the measured value AND the date it was measured, on the "
                     "**measured** marker in its header — an undated number here reads as a promise about a "
                     "deployment nobody has looked at since.")
    if not re.search(r"config/auth|Dashboard → Authentication", doc):
        f.red.append("the document must leave the reader a route to re-check the live values — the Management API "
                     "path or the dashboard screen. Without one, this file becomes the only place the numbers "
                     "exist, which is precisely the authority it denies having.")
    if "wflcfgmqwymgqnuuxwqc" not in doc:
        f.red.append("the document must name which project the numbers came from.")

    # The contrast, re-derived rather than keyword-matched. A required *name* can be satisfied by any mention of
    # that name — this project found that out when the document grew a second paragraph about
    # `revoke_other_device_sessions` in the push-cleanup context and the "is the contrast still stated" check went
    # quietly green on an unrelated sentence. What has to hold is that every function the chain measured as a
    # session-checking one is named: the set, not a substring.
    # The contrast, declared rather than keyword-matched. Two drafts of this rule failed before it was written this
    # way: a required *name* is satisfied by any mention of that name (the file names `revoke_other_device_sessions`
    # in the push item too), and scoping the search to §3.2's paragraph still passed once `revoke_mls_device` was
    # added to the chain as a checker — because the paragraph lists the functions that do *not* check, in the same
    # breath. What can be compared is a declaration, so the document makes one: a line of the form
    # `> session-checks: a, b, c` whose set must equal the set this gate measures. Reword the prose freely; the
    # claim has to move with the schema.
    decl = re.search(r"(?m)^>[ \t]*session-checks:[ \t]*(?P<names>[^\n]+)$", doc)
    if decl:
        declared = {n.strip().strip("`") for n in decl.group("names").split(",") if n.strip()}
        measured = set(fx["checked"])
        if declared != measured:
            missing, extra = sorted(measured - declared), sorted(declared - measured)
            if missing:
                f.red.append("the chain measures " + ", ".join(missing) + f" as calling {SESSION_HELPER}(), but the "
                             "document's `> session-checks:` line does not declare it. The claim and the schema have "
                             "parted; update the declaration and the sentence above it together.")
            if extra:
                f.red.append("the `> session-checks:` line declares " + ", ".join(extra) + ", which no longer calls "
                             f"{SESSION_HELPER}() anywhere in the chain ({fx['migration_files']} migrations read). "
                             "Either the check was removed from those functions or the declaration was written "
                             "ahead of a change that did not land.")
    else:
        f.red.append("the `> session-checks:` declaration line is gone, so nothing in this document can be compared "
                     f"against the {len(fx['checked'])} function(s) the chain measures as calling {SESSION_HELPER}().")

    # The re-measured claim, both halves: the MLS device path checks nothing, the session path checks everything.
    drifted = bool(fx["mls_checked"])
    declared = bool(DRIFT_MARKER_RE.search(doc))
    if drifted and not declared:
        f.red.append(f"{', '.join(fx['mls_checked'])} now call {SESSION_HELPER}() in the deployed chain, so the "
                     "revocation path does terminate access the way §3.2 says it does not. Rewrite §3.2 and the copy "
                     f"rule in §4 for the stronger behaviour, then declare {DRIFT_MARKER!r} on a line of its own in "
                     "this document, so the change is visible in the prose instead of hidden in a passing test.")
    if drifted and declared:
        f.notes.append(f"§3.2 carries the drift marker: {len(fx['mls_checked'])} MLS-path function(s) now check the "
                       "session, and the document says so")
    if not drifted and declared:
        f.red.append(f"{DRIFT_MARKER!r} is declared on its own line but no MLS device-path function calls "
                     f"{SESSION_HELPER}() in the chain ({fx['migration_files']} migrations read). Either the schema "
                     "moved back or the marker was left behind — delete it.")
    if fx["session_unchecked"]:
        f.red.append(f"{', '.join(fx['session_unchecked'])} no longer call {SESSION_HELPER}(), and the document "
                     "still names them as the path that does. That contrast is the point of §3.2.")
    if not fx["checked"]:
        f.red.append(f"no function in the chain calls {SESSION_HELPER}() at all — either the helper was retired "
                     "or it is now inlined; either way §3.2 describes a schema that no longer exists.")

    # The acceptance, applied where a user would read it.
    promise = re.compile(r"(?:" + "|".join(PROMISE_WORDS) + r")", re.I)
    for fname, name, value in fx["strings"]:
        hit = promise.search(value)
        if hit:
            f.red.append(f"{fname}:{name} promises {hit.group(0)!r} to the user. The retired device's access token "
                         "stays acceptable until `jwt_exp` and nothing here closes a Realtime socket; say what the "
                         f"server actually did. ({DOC} §4 lists the accepted phrasings.)")
    f.notes.append(f"{fx['revocation_copy']} revocation/logout strings scanned for promise vocabulary")
    f.notes.append(f"{fx['migration_files']} migrations, {fx['functions']} function definitions read at body level; "
                   f"{len(fx['checked'])} of them call {SESSION_HELPER}(), {len(fx['mls_checked'])} on the MLS "
                   "device path")
    return f


def main(argv: list[str]) -> int:
    root = Path(__file__).resolve().parent.parent
    if "--report" in argv:
        fx = facts(root)
        print(f"# {DOC} — generated from the repository; see the module docstring for what each line means.")
        print(f"#")
        print(f"# migrations scanned:      {fx['migration_files']}")
        print(f"# functions read at body level: {fx['functions']}; calling {SESSION_HELPER}(): "
              f"{len(fx['checked'])} ({', '.join(fx['checked'])})")
        print(f"# MLS device path calling it:  {len(fx['mls_checked'])}"
              + (f" -> {', '.join(fx['mls_checked'])}" if fx["mls_checked"] else ""))
        print(f"# revocation copy checked: {fx['revocation_copy']} strings across every shipped values file")
        print(f"#")
        print(f"# The three auth-config numbers the document quotes are deliberately NOT re-read from here:")
        print(f"# they live outside the repository. A reader re-checks them in the project dashboard.")
        return 0

    f = check(root)
    for line in f.notes:
        print(f"  · {line}")
    if f.red:
        for line in f.red:
            print(f"FAIL: P02-035 — {line}", file=sys.stderr)
        return 1
    print("PASS: P02-035 — the revocation-latency document cites its live numbers with a date and a re-check "
          "route, the no-session-termination claim behind it is still true in the chain, and no shipped "
          "revocation string promises instant invalidation")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
