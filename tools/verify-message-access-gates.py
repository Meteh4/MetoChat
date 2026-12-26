#!/usr/bin/env python3
"""P03-098 guard: every function a client can execute that touches the message tables carries its own access gate.

Why this shape. The deployed schema has 42 functions reading or writing ``messages`` / ``message_details`` /
``mls_messages``. Ten of them look ungated to a substring check — and are not: five delegate to
``lock_message_of_participant`` and one calls ``is_conversation_participant``, which is *the same expression the
RLS policy on ``public.messages`` uses*, so the gate is simply one call away from the text a grep reads. The rest
are owner-side (backfills, the retention sweep, trigger-only functions such as P03-097's
``require_mls_canonical_ledger_row``). A rule that ignores that shape cries at all sixteen, which is how the
ratchet proposed while closing P03-094 stayed unbuilt: "measured first, a name-based rule misfires". So this file
encodes the three forms as equally acceptable, and spends its strictness where strictness is cheap and real — the
owner-side exemption list is *named*, and a grant that moves a name out of it fails the run.

Rules
    G0  every function definition in the history has a ``$$``-bounded body. Without this the rest of the tool
        invents regressions: a body truncated at the first column-zero keyword loses whichever gate sat past the
        cut, and three false "dropped the membership check" findings were produced exactly that way before this
        file existed;
    G1  a function reachable from ``anon``/``authenticated`` (grant/revoke replayed over migration order) that
        touches a message table must be protected *by whatever its execution context actually relies on*: a
        ``security definer`` body bypasses RLS, so it must contain a gate — ``conversation_participants``,
        ``lock_message_of_participant(`` or ``is_conversation_participant(`` — while a ``security invoker`` body runs
        as the caller, so RLS on every table it touches must hold instead. Asking the second kind for a predicate
        would be wrong twice over: it fails a function that is covered, and it would pass a definer that merely
        mentions the table;
    G2  a name in ``OWNER_SIDE_ONLY`` must be unreachable from those roles in the replay, and any *newly*
        unreachable toucher must be added to the list deliberately rather than by silence;
    G4  a view over the message tables keeps its ``with (security_invoker = true)`` option, which is what makes
        G1's invoker branch mean anything at all;
    G3  across same-signature redefinitions of one name, the gate may not shrink: adding columns, ordering or
        features is fine, dropping the predicate that made a ``security definer`` safe is not — the definer
        bypasses RLS, so for those functions the body's predicate is the only control there is.
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

MIGRATIONS = "supabase/migrations"
MESSAGE_TABLES = ("messages", "message_details", "mls_messages")
# Only names the history actually created as tables count as policy-bearing relations. Without this filter the
# `from|join` scan picks up `lateral` (from `cross join lateral`), set-returning functions and CTE aliases, and a
# guard that asks "is RLS enabled on lateral?" is worse than no guard: it is confidently wrong.
CREATED_TABLE = re.compile(r"create\s+(?:temp\s+|unlogged\s+)?table\s+(?:if\s+not\s+exists\s+)?(?:public\.)?([a-z_]+)\b", re.I)
GATE_PATTERNS = {
    "conversation_participants": re.compile(r"public\.conversation_participants\b", re.I),
    "lock_message_of_participant": re.compile(r"public\.lock_message_of_participant\s*\(", re.I),
    "is_conversation_participant": re.compile(r"\bis_conversation_participant\s*\(", re.I),
}
DEFINITION = re.compile(
    r"create\s+(?:or\s+replace\s+)?function\s+public\.([a-z_]+)\s*\(([^)]*)\)", re.I
)
TOUCH = re.compile(
    r"(?:from|join|into|update|delete\s+from)\s*[^a-z0-9_]?public\.(" + "|".join(MESSAGE_TABLES) + r")\b",
    re.I,
)
# re.S because these statements are routinely wrapped across lines in this history (`…objects(integer)\nfrom
# public, anon, authenticated;`), and a grant that the replay cannot read reads as "never granted".
GRANT = re.compile(
    r"(grant|revoke)\s+(?:all\s+privileges|all|execute)\s+on\s+function\s+(.*?)\s+(?:from|to)\s*([^;]*);",
    re.I | re.S,
)
ROLES = re.compile(r"\b(anon|authenticated|public|service_role)\b", re.I)
CLIENT_ROLES = ("anon", "authenticated")

# Functions that touch message tables but are not reachable from a client role: owner-side maintenance, the
# retention sweep, and trigger-only guards. Every name here was read in the live catalog, where
# has_function_privilege('authenticated'|'anon', oid, 'execute') is false for all of them. If one becomes
# grantable, G2 fails and the gate has to be added rather than assumed away.
OWNER_SIDE_ONLY = {
    "attachment_conventional_media_gaps",
    "backfill_conventional_media_references",
    "backfill_message_attachment_objects",
    "backfill_remaining_media_class_objects",
    "capture_message_attachment_reference",
    "insert_group_membership_event",
    "remaining_media_class_backfill_status",
    "require_mls_canonical_ledger_row",
    "restore_message_attachment_rows",
    "retention_run",
    # Reads counts for an arbitrary p_user_id and is security definer, so it must never be client-grantable:
    # 20261016120000_notifications.sql revokes execute from public/anon/authenticated and grants only
    # service_role (the notification Edge Function). Verified against the live catalog: has_function_privilege is
    # false for both client roles.
    "get_unread_message_count",
    # The shared gate itself. Deliberately not client-grantable: it takes a bare message id and locks that row, so
    # an executable grant would hand any caller a lock-oracle over someone else's messages. 20261011120000
    # revokes execute from public/anon/authenticated; live has_function_privilege is false for both. Callers reach
    # it from inside their own definer bodies, which is why the other ten functions pass G1 by naming it.
    "lock_message_of_participant",
    # Trigger-only: `returns trigger`, wired to one trigger on public.messages, and 20261015120800 revokes execute
    # from public/anon (authenticated never held it directly, so dropping PUBLIC drops it — which is why the
    # replay must treat `public` as a baseline a role inherits rather than as a peer role name). Live:
    # has_function_privilege is false for anon and authenticated, true for service_role.
    "reject_reply_to_system_event",
}


def fail(message: str) -> None:
    print(f"FAIL: {message}", file=sys.stderr)
    raise SystemExit(1)


def strip_comments(text: str) -> str:
    text = re.sub(r"/\*.*?\*/", " ", text, flags=re.DOTALL)
    return re.sub(r"--[^\n]*", "", text)


def squash(text: str) -> str:
    return " ".join(text.split())


def signature(args: str) -> str:
    """Parameter types only: defaults and names are not part of an overload identity."""
    parts = []
    for arg in args.split(","):
        head = re.split(r"\bdefault\b", arg, flags=re.I)[0]
        tokens = [t for t in re.split(r"\s+", head.strip()) if t and re.match(r"^[a-z_]", t)]
        if len(tokens) >= 2:
            parts.append(tokens[-1])
        elif tokens:
            parts.append(tokens[0])
    return ",".join(parts)


def definitions(root: Path) -> list[dict]:
    """Every function definition in apply order, body bounded by its dollar quotes."""
    found: list[dict] = []
    for path in sorted((root / MIGRATIONS).glob("*.sql")):
        text = strip_comments(path.read_text(encoding="utf-8"))
        for match in DEFINITION.finditer(text):
            # The quote has to come before the statement's own `;`. Searching forward for any `$` instead would
            # happily grab the body of the *next* dollar-quoted function and certify a body nobody wrote.
            stop = text.find(";", match.end())
            start = text.find("$", match.end())
            if start < 0 or (0 <= stop < start):
                fail(
                    f"{path.name}: public.{match.group(1)} has no dollar-quoted body before its semicolon, so G0 "
                    "cannot bound it. "
                    "Read the body from `$$…$$` deliberately: a stop-at-next-statement heuristic truncates at any "
                    "column-zero keyword inside a plpgsql body and turns an intact gate into a phantom removal."
                )
            open_tag = re.match(r"(\$\w*)?\$\$", text[start:])
            if not open_tag:
                fail(f"{path.name}: public.{match.group(1)} body does not start with a dollar quote")
            tag = open_tag.group(0)
            end = text.find(tag, start + len(tag))
            if end < 0:
                fail(f"{path.name}: unterminated {tag} body for public.{match.group(1)}")
            head = text[match.end(): start]
            body = text[start + len(tag): end]
            found.append(
                dict(
                    name=match.group(1),
                    file=path.name,
                    sig=signature(match.group(2)),
                    body=body,
                    sql_head=squash(head),
                    definer=bool(re.search(r"\bsecurity\s+definer\b", head, re.I)),
                )
            )
    return found


def privileges(root: Path) -> dict[str, dict[str, bool]]:
    """name -> {anon: can_execute, authenticated: can_execute}, replayed in migration order.

    The starting position is *permitted*, not forbidden: Supabase's default privileges hand EXECUTE to PUBLIC for
    every function created in ``public``, so a function nobody wrote a grant for is reachable by both client
    roles. A tool that assumed the opposite would read ``get_encrypted_messages`` — the message read the app
    actually calls, with no grant statement anywhere — as owner-side, and the whole guard would then certify the
    functions nobody protected while ignoring the ones everybody can reach.
    """
    state: dict[str, dict[str, bool]] = {}

    def note(name: str) -> dict[str, bool]:
        return state.setdefault(name, dict.fromkeys(CLIENT_ROLES, True))

    for path in sorted((root / MIGRATIONS).glob("*.sql")):
        text = strip_comments(path.read_text(encoding="utf-8"))
        for match in GRANT.finditer(text):
            verb, targets, role_list = match.group(1).lower(), match.group(2), match.group(3)
            named = {r.lower() for r in ROLES.findall(role_list)}
            if not named:
                continue
            grants = verb == "grant"
            for fn in re.finditer(r"public\.([a-z_]+)\s*(\([^)]*\))?", targets, re.I):
                entry = note(fn.group(1))
                for role in CLIENT_ROLES:
                    # A statement naming `public` moves the baseline a role inherits; a statement naming the role
                    # itself wins over it. Revoking from PUBLIC does not withdraw a privilege granted directly to
                    # `authenticated`, so the two cases must not collapse into one.
                    if role in named or "public" in named:
                        entry[role] = grants
    return state


views_invoker: dict[str, bool] = {}


def created_tables(root: Path) -> set[str]:
    names: set[str] = set()
    for path in sorted((root / MIGRATIONS).glob("*.sql")):
        text = strip_comments(path.read_text(encoding="utf-8"))
        for match in CREATED_TABLE.finditer(text):
            names.add(match.group(1).lower())
    return names


def views(root: Path) -> dict[str, set[str]]:
    """view name -> base relations it reads, taken from its own `create view` body.

    The view's ``security_invoker`` option is recorded in ``views_invoker`` beside it, because that option is what
    makes "the base tables' policies apply" true for everyone reading through the view.

    ``public.message_details`` is a view, so it has no RLS flag of its own: Postgres evaluates the policies of the
    tables underneath it. A guard that asks "is RLS on for message_details?" gets a truthful ``no`` and would
    either shout at a covered read or, if softened, stop checking anything. Views are therefore expanded to their
    bases before the question is asked.
    """
    # `with (security_invoker = true)` sits between the name and `as` in this history, so a pattern demanding
    # them adjacent finds nothing — and "no views exist" is a silent pass, not a loud one.
    pattern = re.compile(
        r"create\s+(?:or\s+replace\s+)?(?:force\s+)?view\s+(?:public\.)?([a-z_]+)\b"
        r"((?:\s*with\s*\([^)]*\))?)\s*as\b"
        r"(.*?)(?=\n\s*(?:create|alter|grant|revoke|comment|notify|drop|do|set)\b|\Z)",
        re.I | re.S,
    )
    base_ref = re.compile(r"(?:from|join)\s+(?:only\s+)?(?:public\.)?([a-z_]+)\b", re.I)
    real_relations = created_tables(root)
    found: dict[str, set[str]] = {}
    for path in sorted((root / MIGRATIONS).glob("*.sql")):
        text = strip_comments(path.read_text(encoding="utf-8"))
        for match in pattern.finditer(text):
            name, options, body = match.group(1).lower(), match.group(2) or "", match.group(3)
            refs = {r.lower() for r in base_ref.findall(body) if r.lower() in real_relations}
            refs.discard(name)
            found[name] = found.get(name, set()) | refs
            views_invoker[name] = bool(re.search(r"security_invoker\s*=\s*true", options, re.I))
    return found


def rls_enabled(root: Path) -> dict[str, bool]:
    """table -> row level security on/off, replayed over migration order.

    Needed because the invoker half of G1 is a statement about RLS, not about the body: if a future migration
    disabled RLS on ``messages``, every invoker read would turn into a full-table read with no code change at the
    call site. Off is the default, which is what ``create table`` means in Postgres.
    """
    state: dict[str, bool] = {}
    pattern = re.compile(
        r"alter\s+table\s+(?:if\s+exists\s+)?(?:only\s+)?(?:public\.)?([a-z_]+)\s+"
        r"(no\s+force|force|enable|disable)\s+row\s+level\s+security",
        re.I,
    )
    for path in sorted((root / MIGRATIONS).glob("*.sql")):
        text = strip_comments(path.read_text(encoding="utf-8"))
        for match in pattern.finditer(text):
            table, verb = match.group(1).lower(), match.group(2).lower()
            state[table] = verb in {"enable", "force"}
    return state


def gates_in(body: str) -> set[str]:
    return {label for label, pattern in GATE_PATTERNS.items() if pattern.search(body)}


def run(root: Path, quiet: bool = False) -> int:
    """The whole check, as a function of a root, so a test can point it at a doctored copy of the history."""
    root = root.resolve()

    defs = definitions(root)
    if not defs:
        fail(f"no function definitions found under {MIGRATIONS} — this guard would pass on nothing")
    touched = [d for d in defs if TOUCH.search(d["body"])]
    if not touched:
        fail("no definition touches messages/message_details/mls_messages, so the guard has no subject")

    privs = privileges(root)

    # G1 + G2, on the definition each name ends with (last file wins, which is what a deploy produces).
    final: dict[str, dict] = {}
    for d in defs:
        final[(d["name"], d["sig"])] = d
    by_name: dict[str, list[dict]] = {}
    for d in final.values():
        by_name.setdefault(d["name"], []).append(d)

    rls = rls_enabled(root)
    view_of = views(root)
    message_relations = set(MESSAGE_TABLES) | created_tables(root)
    for view, is_invoker in sorted(views_invoker.items()):
        if is_invoker or not (view_of.get(view, set()) & set(MESSAGE_TABLES)):
            continue
        fail(
            f"public.{view} exposes {', '.join(MESSAGE_TABLES)} without `with (security_invoker = true)` in its "
            "latest definition: it would run as its owner, the base tables' policies would not apply, and every "
            "invoker read this guard certifies as RLS-covered turns into a full-table read"
        )

    def coverage(relation: str, seen: frozenset = frozenset()) -> list[str]:
        """Tables whose RLS must hold for a read of `relation`: itself, or the bases if it is a view."""
        if relation in view_of and relation not in seen:
            out: list[str] = []
            for base in sorted(view_of[relation]):
                out.extend(coverage(base, seen | {relation}))
            return out
        return [relation] if relation in message_relations else []

    violations, exempt = [], []
    for name, group in sorted(by_name.items()):
        entry = privs.get(name, dict.fromkeys(CLIENT_ROLES, True))
        roles = [r for r, can in sorted(entry.items()) if can]
        reachable = bool(roles)
        for d in group:
            touched_names = {m.group(1).lower() for m in TOUCH.finditer(d["body"])}
            if not touched_names:
                continue
            gate = gates_in(d["body"])
            if not reachable:
                if name not in OWNER_SIDE_ONLY:
                    violations.append((name, d["file"], d["definer"], ["unlisted-and-unreachable"]))
                else:
                    exempt.append(name)
                continue
            if d["definer"]:
                if not gate:
                    violations.append((name, d["file"], True, sorted(roles)))
            else:
                need = {b for rel in sorted(touched_names) for b in coverage(rel)}
                unprotected = sorted(r for r in need if not rls.get(r, False))
                if unprotected:
                    violations.append((name, d["file"], False, sorted(roles), unprotected))
    if violations:
        for item in violations:
            name, source, is_definer, roles = item[:4]
            if roles and roles[0] == "unlisted-and-unreachable":
                fail(
                    f"{source}: public.{name} touches {', '.join(MESSAGE_TABLES)} and the replay says no client "
                    "role can reach it, but it is not in OWNER_SIDE_ONLY — an exemption must be a decision, not an "
                    "accident of this run: list it (after proving has_function_privilege is false live) or gate it"
                )
            if is_definer:
                fail(
                    f"{source}: public.{name} is security definer, is reachable from {'/'.join(roles)}, and "
                    f"touches a message table with no gate ({' or '.join(GATE_PATTERNS)}). DEFINER skips RLS, so "
                    "the body's predicate is the only control — add it, or delegate to "
                    "public.lock_message_of_participant as the edit/star paths do"
                )
            fail(
                f"{source}: public.{name} is security invoker and reachable from {'/'.join(roles)}, but RLS is not "
                f"enabled on {', '.join(item[4])} per the migration replay — an invoker read relies on the policy, "
                "and with RLS off that read is the whole table"
            )

    stale = OWNER_SIDE_ONLY - set(exempt)
    if stale:
        fail(
            f"OWNER_SIDE_ONLY names nothing that still needs exempting: {sorted(stale)}. An exemption that outlives "
            "its function is how a future toucher slips in unexamined"
        )

    # G3: gate sets may not shrink across same-signature redefinitions.
    per_name: dict[str, dict[str, list[dict]]] = {}
    for d in defs:
        if TOUCH.search(d["body"]):
            per_name.setdefault(d["name"], {}).setdefault(d["sig"], []).append(d)
    for name, by_sig in sorted(per_name.items()):
        for sig, chain in by_sig.items():
            if len(chain) < 2:
                continue
            for earlier, later in zip(chain, chain[1:]):
                lost = gates_in(earlier["body"]) - gates_in(later["body"])
                if lost:
                    fail(
                        f"{later['file']}: public.{name}({sig}) drops the "
                        f"{' and '.join(sorted(lost))} gate that {earlier['file']} had. Redefining the same "
                        "signature silently replaces a deployed predicate, and for a definer there is no RLS "
                        "behind it — re-add the gate or change the signature so callers resolve deliberately"
                    )

    if not quiet:
        print(
            f"  {len(defs)} definitions ({len({d['name'] for d in touched})} distinct functions), "
            f"{len(touched)} touching the message tables; "
            f"{len(exempt)} owner-side exemptions all still present; "
            f"{len([1 for _, c in per_name.items() for s in c.values() if len(s) > 1])} redefinition chains checked"
        )
    print(
        f"PASS: every client-reachable function touching {'/'.join(MESSAGE_TABLES)} carries a gate "
        f"({'/'.join(GATE_PATTERNS)}), the {len(OWNER_SIDE_ONLY)} owner-side exemptions are each still "
        "unreachable and still real, and no same-signature redefinition dropped a predicate"
    )
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--root", type=Path, default=Path(__file__).resolve().parents[1])
    parser.add_argument("--quiet", action="store_true")
    args = parser.parse_args()
    return run(args.root, args.quiet)


if __name__ == "__main__":
    raise SystemExit(main())
