#!/usr/bin/env python3
"""Static P02-029 guard: normal logout stays a current-session act, in code and in copy.

The box's acceptance is a prohibition with two halves -- normal logout "does not accidentally invoke GLOBAL
Auth logout or claim historical erasure". Measured on the tree before this guard existed: the first half holds
(`SignOutScope` appears in exactly one production file, only as `SignOutScope.LOCAL`, and the local session is
cleared even when the remote call fails), and the second half holds in the shipped English copy
(`profile_sign_out_body` promises only that signing in again is needed to see chats *on this device`; the
sticker notice says data "stays on this device only"). Both halves are one careless line away from false,
and the careless line looks like an improvement: "logout should end the other sessions too", or copy that
reassures the user by claiming their history is gone. So the guard holds each half where it is actually
decided -- the call site for the scope, the interface split for the three operations, the string files for
the claim -- and not in prose.

Rules
    S1  the logout call site names its scope and it is `LOCAL`; a bare `auth.signOut()` is refused whatever
        the client library defaults to, because a normal logout must not inherit a scope; and the local clear
        stays on the failure path, so an offline logout still ends the session on this device;
    S2  the three operations stay three things: `SessionRepository.signOut()` takes no parameter and owns no
        revoke member, `DeviceSessionRepository` keeps `revoke(deviceSessionId:)` and `revokeOthers()` apart
        from it, and the cryptographic revocation stays on `DeviceSecurityCenter`;
    S3  no sign-out string in any locale claims that history, messages or other devices were destroyed, and
        the English body keeps saying *this device* -- the one phrase that makes the copy local rather than
        global.
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

DATA = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data"
AUTH_DIR = f"{DATA}/auth"
REPOSITORY = f"{AUTH_DIR}/SupabaseAuthRepository.kt"
SESSION_REPOSITORY = "core/domain/src/commonMain/kotlin/com/metoly/metochat/core/domain/auth/repository/SessionRepository.kt"
DEVICE_SESSIONS = "core/domain/src/commonMain/kotlin/com/metoly/metochat/core/domain/user/repository/DeviceSessionRepository.kt"
SECURITY_CENTER = "core/domain/src/commonMain/kotlin/com/metoly/metochat/core/domain/device/DeviceSecurityCenter.kt"

#: A file ships copy if it sits in a `values*` resource dir under a Compose `composeResources` tree or an
#: Android `res` tree. Matched on path *structure* rather than a fixed depth, so a new module or a new locale
#: directory is covered the day it appears -- and `build/` is skipped, since it mirrors sources back at us.
def is_resource_file(path: Path) -> bool:
    parts = [p for p in path.parts]
    if "build" in parts or path.name not in {"strings.xml", "plurals.xml"}:
        return False
    return any(p.startswith("values") for p in parts) and (
        "composeResources" in parts or "res" in parts
    )

#: Key names that mark copy a user reads while ending a session.
SIGN_OUT_KEY = re.compile(r"(sign_out|logout|log_out)", re.IGNORECASE)

#: A sign-out claim that something was destroyed. Written to survive a translation pass: verbs of deletion,
#: not the honest disclosure that unsynced sticker edits stay on the device and are lost with it.
ERASURE_CLAIM = re.compile(
    r"(history|messages?|chats?|keys?|devices?|sessions?)"
    r"[^.<]{0,60}\b(deleted|erased|wiped|destroyed|removed|permanently gone)\b"
    r"|\b(deleted|erased|wiped|destroyed)\b[^.<]{0,60}(history|messages?|chats?|keys?)",
    re.IGNORECASE,
)
#: P02-031's prohibition, phrased the way copy actually overreaches: a completed *global* end of sessions. The
#: Devices screen is exempt from this rule because ending another session is the operation it performs (P02-029
#: and P02-054 keep the two lists apart); what must stay impossible is the auth path claiming it.
GLOBAL_REVOCATION_CLAIM = re.compile(
    r"(sign(?:ed|ing)? ?out|log(?:ged|ging)? ?out|revoked|ended|terminated)[^.<]{0,44}"
    r"(everywhere|every device|all (other )?(devices|sessions|accounts)|every session)",
    re.IGNORECASE,
)
#: Keys whose copy belongs to the Devices screen rather than the auth path.
DEVICES_KEY_PREFIX = "profile_devices_"

#: Past-tense completion in a locale that uses suffixes rather than auxiliaries (Turkish ships).
ERASURE_CLAIM_TR = re.compile(r"(geçmiş|mesaj|sohbet|anahtar|cihaz)[^.<]{0,40}(silindi|kaldırıldı|yok edildi|temizlendi)", re.IGNORECASE)

LINE_COMMENT = re.compile(r"//[^\n]*")
BLOCK_COMMENT = re.compile(r"/\*.*?\*/", re.DOTALL)


def code_only(text: str) -> str:
    """Source with comments stripped: a file may document a danger without taking it."""
    return BLOCK_COMMENT.sub(" ", LINE_COMMENT.sub(" ", text))


def function_body(text: str, opening: str) -> str:
    """The balanced braces of the first function whose signature contains `opening`."""
    at = text.find(opening)
    if at < 0:
        return ""
    start = text.find("{", at)
    if start < 0:
        return ""
    depth = 0
    for index in range(start, len(text)):
        if text[index] == "{":
            depth += 1
        elif text[index] == "}":
            depth -= 1
            if depth == 0:
                return text[start : index + 1]
    return ""


def string_entries(root: Path) -> list[tuple[str, str, str]]:
    """(file, key, value) for every `<string>`/`<plurals><item>` the resource trees ship."""
    found: list[tuple[str, str, str]] = []
    for path in sorted(p for p in root.rglob("*.xml") if is_resource_file(p)):
        body = path.read_text(encoding="utf-8")
        for key, value in re.findall(r"<string name=\"([^\"]+)\"[^>]*>(.*?)</string>", body, re.DOTALL):
            found.append((path.name, key, value))
        for plural, block in re.findall(r"<plurals name=\"([^\"]+)\">(.*?)</plurals>", body, re.DOTALL):
            for value in re.findall(r"<item[^>]*>(.*?)</item>", block, re.DOTALL):
                found.append((path.name, plural, value))
    return found


def check(root: Path) -> tuple[list[str], list[str]]:
    errors: list[str] = []
    notes: list[str] = []

    repository = (root / REPOSITORY).read_text(encoding="utf-8")
    auth_code = code_only("\n".join(p.read_text(encoding="utf-8") for p in sorted((root / AUTH_DIR).rglob("*.kt"))))

    # --- S1: the scope is named, local, and the device is cleared either way ------------------------------
    scopes = re.findall(r"SignOutScope\.([A-Z_]+)", auth_code)
    if not scopes:
        errors.append("S1: no explicit SignOutScope on the auth path -- a normal logout must name its scope")
    else:
        wider = sorted({s for s in scopes if s != "LOCAL"})
        if wider:
            errors.append(f"S1: the auth path references a wider scope than LOCAL: {', '.join(wider)}")
        notes.append(f"S1 scopes named on the auth path: {len(scopes)} ({', '.join(sorted(set(scopes)))})")
    if re.search(r"auth\.signOut\(\s*\)", auth_code):
        errors.append("S1: a bare auth.signOut() inherits its scope instead of stating it; pass SignOutScope.LOCAL")

    logout = function_body(repository, "private suspend fun signOutLocally")
    if not logout or "auth.clearSession()" not in logout:
        errors.append("S1: signOutLocally no longer clears the local session, so an offline logout keeps the device signed in")
    if "signOut(SignOutScope.LOCAL)" not in logout:
        errors.append("S1: the local logout path no longer calls auth.signOut with the LOCAL scope spelled out")

    # --- S2: three operations, three owners ----------------------------------------------------------------
    session_repository = (root / SESSION_REPOSITORY).read_text(encoding="utf-8")
    device_sessions = (root / DEVICE_SESSIONS).read_text(encoding="utf-8")
    security_center = (root / SECURITY_CENTER).read_text(encoding="utf-8")

    if not re.search(r"suspend fun signOut\(\s*\):", session_repository):
        errors.append("S2: SessionRepository.signOut gained a parameter -- ending a session is not configurable per call")
    for collapsed in ("revokeOthers", "revokeAll", "signOutEverywhere", "global"):
        if collapsed in session_repository:
            errors.append(f"S2: SessionRepository now carries {collapsed} -- current-session logout absorbed another operation")
    for member in ("fun revoke(", "fun revokeOthers("):
        if member not in device_sessions:
            errors.append(f"S2: DeviceSessionRepository lost {member} -- other-session end and logout are one act again")
    if "fun signOut(" in device_sessions:
        errors.append("S2: DeviceSessionRepository declares signOut -- the current session moved into the remote list")
    revocation = re.search(r"suspend fun (revoke\w*)\(([^)]*)\):\s*(\w+)", security_center)
    if revocation is None:
        errors.append("S2: DeviceSecurityCenter lost its revocation member -- MLS device revocation needs an owner")
    elif revocation.group(3) == "EmptyResult":
        errors.append(
            "S2: DeviceSecurityCenter." + revocation.group(1) + " answers EmptyResult, so a server-side change and a "
            "refused attempt are one answer again -- the outcome type is the precedent P02-031 asks logout to follow"
        )

    # --- S3: the copy cannot claim a destruction it does not perform ---------------------------------------
    entries = string_entries(root)
    sign_out_copy = [(name, key, value) for name, key, value in entries if SIGN_OUT_KEY.search(key)]
    if not sign_out_copy:
        errors.append("S3: no sign-out copy found to check -- the guard's key pattern stopped matching the tree")
    for name, key, value in sign_out_copy:
        for pattern, label in ((ERASURE_CLAIM, "an erasure claim"), (ERASURE_CLAIM_TR, "an erasure claim (tr)")):
            if pattern.search(value):
                errors.append(f"S3: {name} {key} makes {label} on logout: {value.strip()[:88]!r}")
    english_body = [value for _, key, value in sign_out_copy if key == "profile_sign_out_body"]
    if not english_body:
        errors.append("S3: profile_sign_out_body is gone; the log-out sheet has no scoped explanation to hold")
    elif not re.search(r"this device", english_body[0], re.IGNORECASE):
        errors.append("S3: profile_sign_out_body no longer says 'this device', so it reads as a global logout")
    notes.append(f"S3 sign-out strings scanned: {len(sign_out_copy)} across {len({n for n, _, _ in sign_out_copy})} file(s)")

    # --- S4: P02-031 -- an offline logout never reports that the server session was revoked -----------------
    auth_copy = [(name, key, value) for name, key, value in sign_out_copy if not key.startswith(DEVICES_KEY_PREFIX)]
    if not auth_copy:
        errors.append("S4: no auth-path sign-out copy left to check -- the exemption swallowed the rule")
    for name, key, value in auth_copy:
        if GLOBAL_REVOCATION_CLAIM.search(value):
            errors.append(
                f"S4: {name} {key} reports a completed global logout, which the auth path cannot know: "
                f"{value.strip()[:88]!r}"
            )
    error_copy = {key: value for _, key, value in entries if key == "profile_error_sign_out"}
    if error_copy:
        # The local clear is unconditional, so copy that says the *logout itself* failed is false about the half
        # the app did complete. It is allowed to say the device is out and that the rest is unknown -- nothing more.
        wording = next(iter(error_copy.values())).strip()
        if re.match(r"^(couldn'?t|could not|failed to)\s+(log|sign)\s*out", wording, re.IGNORECASE):
            errors.append(
                f"S4: profile_error_sign_out says the logout failed ({wording[:64]!r}) while the local clear is "
                "unconditional; it must state the local half as done and the remote half as unknown"
            )
    contract = re.search(r"/\*\*(?:(?!\*/).)*\*/\s*(?:@\w+\s*)*public suspend fun signOut\(\)", session_repository, re.DOTALL)
    if contract is None:
        errors.append(
            "S4: SessionRepository.signOut() lost its contract comment -- the type alone reads as a fallible "
            "global logout, which is the misunderstanding P02-031 is about"
        )
    else:
        block = contract.group(0)
        for required, why in (
            ("local clear is unconditional", "the certain half"),
            ("must not report that the server session was revoked", "the forbidden claim"),
        ):
            if required not in block:
                errors.append(f"S4: signOut()'s contract no longer states {why}: {required!r}")

    # Reachability, derived from the code rather than asserted: while the repository flattens its result, no
    # failure can reach profile_error_sign_out. Un-flattening is allowed -- it is what the Devices screen's
    # outcome type already does -- but then the copy has to be honest about both halves, which is checked above.
    flattening = re.search(
        r"override suspend fun signOut\(\):[^{]*\{[^}]*Success\(Unit\)", code_only(repository), re.DOTALL
    )
    if flattening and error_copy:
        notes.append(
            "note: profile_error_sign_out ships while signOut() returns Success unconditionally, so no logout "
            "failure can reach it -- the unreachable-copy half of P02-031; do not delete the string to fix it"
        )
    elif not flattening:
        errors.append(
            "S4: signOut() no longer flattens its result, so P02-031's unreachable-copy note is stale -- re-read "
            "the failure path, make the message reachable, and record the new measurement"
        )
    notes.append(f"S4 auth-path sign-out strings held to the no-global-claim rule: {len(auth_copy)}")
    return errors, notes


def main() -> int:
    parser = argparse.ArgumentParser(
        description="P02-029: normal logout ends this session only, and neither the API nor the copy claims more"
    )
    parser.add_argument("--root", type=Path, default=Path("."), help="repository root to check")
    parser.add_argument("--quiet", action="store_true", help="print only the verdict line")
    args = parser.parse_args()

    errors, notes = check(args.root)
    for note in notes:
        if not args.quiet and not note.startswith("note:"):
            print(f"note: {note}")
        elif not args.quiet:
            print(note)
    if errors:
        for error in errors:
            print(f"FAIL: {error}", file=sys.stderr)
        return 1
    print(
        "PASS: the logout call site names SignOutScope.LOCAL and clears the local session even when the remote "
        "call fails, the three operations keep three separate owners, and no sign-out string in any shipped "
        "locale claims that history, messages or other devices were destroyed."
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
