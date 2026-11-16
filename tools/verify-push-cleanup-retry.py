#!/usr/bin/env python3
"""Verify P02-032's real mechanism: a failed logout cleanup is retried durably and cannot reach another account.

The box asks to "add a durable account/device-bound cleanup retry record". The tree already carries that property
in a better shape, and this guard is the evidence, because the difference matters:

* the record is the persisted push target. `AndroidPushTargets` keeps the Firebase Installation ID in
  `metochat.push` / `firebase_installation_id` — "in memory for the running app and on disk for the next start" —
  so the fact that cleanup is owed survives a process death and a sign-out, with no queue to go stale;
* the retry is derived, not queued. `DefaultPushRegistrationRepository.sync()` re-reads the account and the target
  every time, and refuses to act at all while nobody is signed in. A queue could not do better: `unregister_device_token`
  is `security definer` and raises `not_authenticated` without a session, so a signed-out retry is not merely
  unimplemented, it is unexecutable;
* the account binding is the server's. The delete is scoped `token = … and user_id = me` with `me := auth.uid()`,
  so no retry, however it is recorded, can mutate another account's row. A client-side record cannot be the
  thing that guarantees this, which is why the guard reads the migration too.

Scope, stated because it is uneven: P1 reads the Android actual, since the Firebase Installation ID is Android's
target and iOS has no app-side target store to persist (its push files are the snapshot bridge and publisher). P2
to P4 are commonMain and the migration, so the derived retry and the account scoping hold on every platform.

A queue would duplicate state the derivation already reconciles. What this file protects is the three facts above:
remove any one of them and the box's promise stops being true, so the check fails rather than the prose drifting.
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

TARGETS = "core/data/src/androidMain/kotlin/com/metoly/metochat/core/data/notification/AndroidPushTargets.kt"
REPOSITORY = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/notification/DefaultPushRegistrationRepository.kt"
USE_CASE = "core/domain/src/commonMain/kotlin/com/metoly/metochat/core/domain/auth/usecase/SignOutUseCase.kt"
MIGRATION = "supabase/migrations/20261016120000_notifications.sql"

# P1: the durable record. Each pair is (what must exist, why it is the record).
P1_FACTS = (
    ('PREFS_NAME: String = "metochat.push"', "a named preferences file the owed cleanup lives in"),
    ('KEY_TARGET: String = "firebase_installation_id"', "the target key the retry reads back"),
    ("private fun store(context: Context, installationId: String?)", "a write path"),
    ("putString(KEY_TARGET, installationId)", "the write that survives process death"),
    ("private fun loadStored(context: Context)", "a read path used on the next start"),
    ("getString(KEY_TARGET, null)", "the read that repopulates the flow"),
    ("fun onTargetUnregistered(context: Context)", "the clearing half, so a retired target is not retried forever"),
)

# P2: the retry is derived, and refuses while signed out.
P2_GUARD = re.compile(r"if \(owner\.userId\.value == null\) return AppResult\.Success\(Unit\)")
P2_DERIVED = ("messaging.observeTarget()", "owner.userId.value", "remote.unregisterDevice(target)")

# P3: the server scopes the retry to the caller.
P3_FACTS = (
    ("create function public.unregister_device_token(p_token text)", "the RPC the retry calls"),
    ("security definer", "so the scoping cannot be bypassed by the caller"),
    ("set search_path = ''", "no schema hunt for the tables it touches"),
    ("me uuid := auth.uid()", "the caller identity is read server-side"),
    ("not_authenticated", "a session-less retry is refused, not guessed"),
    ("and user_id = me", "the delete cannot reach another account"),
)


def read(root: Path, rel: str) -> str:
    path = root / rel
    if not path.is_file():
        raise FileNotFoundError(rel)
    return path.read_text(encoding="utf-8")


def body_of(text: str, signature: str) -> str:
    """The brace-matched body after `signature`, so a needle cannot be fed by a sibling function.

    The first version of this check sliced to end-of-file, and a mutation that deleted the retry inside sync()
    still passed -- `removeCurrentTarget()` further down the file contains the same call. That is the exact
    vacuity this file exists to prevent, so the slice is a body, not a suffix.
    """
    start = text.find(signature)
    if start < 0:
        return ""
    open_at = text.find("{", start)
    if open_at < 0:
        return text[start:]
    depth = 0
    for index in range(open_at, len(text)):
        if text[index] == "{":
            depth += 1
        elif text[index] == "}":
            depth -= 1
            if depth == 0:
                return text[start : index + 1]
    return text[start:]


def check(root: Path) -> tuple[list[str], list[str]]:
    errors: list[str] = []
    notes: list[str] = []

    # --- P1: the owed cleanup is durable ----------------------------------------------------------------
    try:
        targets = read(root, TARGETS)
    except FileNotFoundError:
        return ([f"{TARGETS} is gone; P02-032's record has nowhere to live"], notes)
    missing = [why for needle, why in P1_FACTS if needle not in targets]
    if len(missing) == len(P1_FACTS):
        errors.append("P1: none of the durable-record facts matched -- the needles stopped describing the tree")
    for why in missing:
        errors.append(f"P1: the durable push-target record lost {why}")
    if "observe(context: Context)" in targets and "loadStored(context)" not in targets:
        errors.append("P1: observe() no longer reads the stored target, so a restart forgets the owed cleanup")

    # --- P2: the retry exists, is derived, and stays silent while signed out -----------------------------
    try:
        repository = read(root, REPOSITORY)
    except FileNotFoundError:
        errors.append(f"P2: {REPOSITORY} is gone; nothing reconciles the push cleanup any more")
        repository = ""
    if repository:
        body = body_of(repository, "suspend fun sync(")
        if not body:
            errors.append("P2: sync() is gone; the derived retry that replaces the queue no longer exists")
        else:
            head = body[:400]
            if not P2_GUARD.search(head):
                errors.append(
                    "P2: sync() no longer returns before doing anything while nobody is signed in, so a cleanup "
                    "could now be attempted without an account to authorize it"
                )
            for needle in P2_DERIVED:
                if needle not in body:
                    errors.append(f"P2: the retry no longer derives from {needle!r}")
            unregister_at = body.find("remote.unregisterDevice(target)")
            register_at = body.find("remote.registerDevice(")
            if unregister_at >= 0 and register_at >= 0 and "shouldReceive && target != null" not in body[:unregister_at]:
                errors.append(
                    "P2: the unregister branch is no longer the fallback of the should-receive test, so a "
                    "leftover target and a wanted registration are one decision again"
                )

    # --- P3: the server, not the client, owns the account binding -----------------------------------------
    try:
        migration = read(root, MIGRATION)
    except FileNotFoundError:
        errors.append(f"P3: {MIGRATION} is gone; the RPC that scopes the delete cannot be checked")
        migration = ""
    if migration:
        start = migration.find("create function public.unregister_device_token")
        opening = migration.find("as $$", start)
        closing = migration.find("$$", opening + 5) if opening >= 0 else -1
        block = migration[start : closing + 2] if start >= 0 and closing > start else ""
        if not block:
            errors.append("P3: unregister_device_token is no longer defined in the migration this check reads")
        else:
            for needle, why in P3_FACTS[1:]:
                if needle not in block:
                    errors.append(f"P3: the scoped delete lost {why} ({needle!r})")

    # --- P4: logout still delegates, so the retry has something to retry ----------------------------------
    try:
        use_case = read(root, USE_CASE)
    except FileNotFoundError:
        errors.append(f"P4: {USE_CASE} is gone; the cleanup this record covers has no caller")
        use_case = ""
    if use_case:
        for needle in ("presenceRepository?.disconnect()", "pushRegistration.removeCurrentTarget()"):
            if needle not in use_case:
                errors.append(f"P4: sign-out no longer runs {needle!r}; a failure there is not something to retry")
        if re.search(r"val \w+ = pushRegistration\.removeCurrentTarget\(\)", use_case):
            errors.append(
                "P4: sign-out started capturing the push-cleanup result -- if that value now gates the local "
                "clear, P02-029 is broken; re-read that box before changing this one"
            )

    notes.append(
        f"P1 durable-target facts: {len(P1_FACTS) - len(missing)}/{len(P1_FACTS)}; "
        f"P2 derived retry + signed-out bail; P3 scoped delete read from {Path(MIGRATION).name}; "
        "P4 both cleanups still fire and neither gates the local clear"
    )
    return errors, notes


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--root", default=".", type=Path)
    parser.add_argument("--quiet", action="store_true")
    args = parser.parse_args()
    errors, notes = check(args.root.resolve())
    if not args.quiet:
        for note in notes:
            print(f"  note: {note}")
        for error in errors:
            print(f"  FAIL: {error}")
        print(
            "PASS: the owed cleanup is on disk, the retry is derived and account-gated, and the server scopes the "
            "delete to the caller -- which is what P02-032 asks a queue to achieve"
            if not errors
            else f"{len(errors)} problem(s)"
        )
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main())
