#!/usr/bin/env python3
"""Verify P02-054: signing out a session, revoking a device's keys, and deleting local data stay three acts.

The acceptance is a presentation rule — "revoking an Auth session, revoking a crypto device, and deleting local
data are not presented as the same operation" — and presentation is copy plus documentation, both of which are
readable here. What the code does was already pinned by P02-029's guard; what this file adds is the words and the
call-site ownership, because that is where the merge would happen first. A table can stay separate while a
Snackbar quietly starts saying "your keys were revoked" for a session action.

Three checks read the shipped resource files, one reads ADR 0038, one reads Kotlin:

* the cryptographic family may not use session vocabulary, and the session family may not use key vocabulary;
* deletion verbs may appear in either family only inside a negation, because the honest statement is a limit
  ("Signing it out cannot erase a key copy already transferred to that device", "It is not removed from encrypted
  conversations it has already joined") and those two sentences must not be edited into promises;
* every `values*` tree is walked structurally, so a second locale cannot smuggle a crossover past a check that
  only reads `values/`;
* ADR 0038 must keep the section that states all three, in the same words this file cites;
* the two RPC families must stay in disjoint files, since that separation is what makes them two operations
  rather than two names for one act.
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

STRINGS_NAME = "strings.xml"
ADR = "docs/adr/0038-device-sessions.md"

#: The two families P02-054 names. Deliberately narrow: the backup/restore copy in the same file
#: (`profile_e2ee_backup_*`, `profile_e2ee_restore_*`) talks about passwords and deleting a backup because it
#: belongs to recovery (P08), not to these two lists -- folding it in here made the guard fire at correct copy.
#: The one non-devices-screen string kept is the link-flow warning, because it is the sentence that tells a
#: person what signing a linked device out does *not* undo.
CRYPTO_KEY = re.compile(r"^profile_devices_security_|^profile_e2ee_link_security_warning$")
SESSION_KEY = re.compile(r"^profile_devices_")

#: Words that belong to ending a session. Finding one in the cryptographic family merges the two acts.
SESSION_VOCAB = re.compile(r"\bsign(ed|ing)? ?out\b|\blog(ged)? ?out\b|\bsession\b|\bpassword\b", re.IGNORECASE)
#: Words that belong to key material. Finding one in the session family does the same in the other direction.
CRYPTO_VOCAB = re.compile(r"\bkeys?\b|\bkey package\b|\brecipient\b|\brevok\w*\b|\bfingerprint\b", re.IGNORECASE)
#: Anything that reads like local data was destroyed.
DELETION = re.compile(r"\b(?:delet\w*|eras\w*|wip\w*|remov\w*|clear\w*)\b", re.IGNORECASE)
NEGATION = re.compile(r"\b(?:not|cannot|can't|never|without)\b", re.IGNORECASE)

#: Each RPC name and the files that may own it. A name moving into the other family's file is the crossover.
FAMILIES = {
    "session": ("revoke_device_session", "revoke_other_device_sessions", "list_device_sessions"),
    "crypto": ("revoke_mls_device", "get_mls_conversation_devices"),
}
SESSION_FILES = ("SupabaseDeviceSessionRemoteDataSource.kt", "DeviceSessionMapper.kt", "DeviceSessionDto.kt")
CRYPTO_FILES = ("DefaultDeviceSecurityCenter.kt", "MlsDeviceDirectorySource.kt", "RemoteErrorCodes.kt")

ADR_ROWS = (
    "## The three operations the Devices screen offers (P02-054)",
    "Sign out on this device",
    "Sign out a listed session",
    "Revoke a device's keys",
    "Delete local data",
    "The verbs do not cross",
    "The RPC families do not cross either",
)


def is_resource_file(path: Path) -> bool:
    parts = path.parts
    if "build" in parts or "node_modules" in parts:
        return False
    return path.name == STRINGS_NAME and any(
        part.startswith("values") for part in parts
    ) and ("composeResources" in parts or "res" in parts)


def string_entries(root: Path) -> list[tuple[str, str, str]]:
    found: list[tuple[str, str, str]] = []
    for path in sorted(p for p in root.rglob("*.xml") if is_resource_file(p)):
        body = path.read_text(encoding="utf-8")
        for key, value in re.findall(r"<string name=\"([^\"]+)\"[^>]*>(.*?)</string>", body, re.DOTALL):
            found.append((f"{path.parent.name}/{path.name}", key, value.strip()))
    return found


def kt_root(root: Path) -> list[Path]:
    return [p for p in root.rglob("*.kt") if "build" not in p.parts]


def check(root: Path) -> tuple[list[str], list[str]]:
    errors: list[str] = []
    notes: list[str] = []

    entries = string_entries(root)
    devices = [(n, k, v) for n, k, v in entries if CRYPTO_KEY.match(k) or SESSION_KEY.match(k)]
    crypto = [(n, k, v) for n, k, v in devices if CRYPTO_KEY.search(k)]
    session = [(n, k, v) for n, k, v in devices if not CRYPTO_KEY.search(k) and SESSION_KEY.search(k)]

    # --- C1: the families have to be there at all ---------------------------------------------------------
    if not entries:
        return (["no shipped `<string>` resources were found at all; this guard's glob stopped matching the tree"], notes)
    for name, family, floor in (("cryptographic", crypto, 8), ("session", session, 8)):
        if len(family) < floor:
            errors.append(
                f"C1: only {len(family)} {name} device-screen strings found (floor {floor}) — the classification "
                "changed, not the wording, so no crossover rule is being checked"
            )

    # --- C2: the verbs stay in their own family -----------------------------------------------------------
    for label, family, banned, why in (
        ("crypto", crypto, SESSION_VOCAB, "a session word in the key-revocation copy"),
        ("session", session, CRYPTO_VOCAB, "a key word in the session sign-out copy"),
    ):
        for origin, key, value in family:
            hit = banned.search(value)
            if hit:
                errors.append(
                    f"C2: {origin} {key} presents the two acts as one ({why}): ...{value[max(0, hit.start()-24):hit.end()+28]!r}"
                )

    # --- C3: deletion verbs only inside a negation ---------------------------------------------------------
    deletion_hits = 0
    for origin, key, value in crypto + session:
        for match in DELETION.finditer(value):
            deletion_hits += 1
            before = value[max(0, match.start() - 70): match.start()]
            after = value[match.end(): match.end() + 40]
            if not (NEGATION.search(before) or NEGATION.search(after)):
                errors.append(
                    f"C3: {origin} {key} claims local data is destroyed by this action, unqualified: {value[:88]!r}"
                )
    if deletion_hits == 0:
        errors.append(
            "C3: no deletion verb appears in either family — the honest limit sentences were removed, and the "
            "screen now stays silent about what these actions do not erase"
        )

    # --- C4: the documentation states all three, in the cited words ----------------------------------------
    adr = root / ADR
    if not adr.is_file():
        errors.append(f"C4: {ADR} is gone; the reconciliation P02-054 asks for has no document")
    else:
        text = adr.read_text(encoding="utf-8")
        for needle in ADR_ROWS:
            if needle not in text:
                errors.append(f"C4: {ADR} lost the sentence {needle!r}")

    # --- C5: the RPC families keep disjoint owners ---------------------------------------------------------
    texts = {p.name: p.read_text(encoding="utf-8") for p in kt_root(root)}
    owners: dict[str, set[str]] = {}
    for names in FAMILIES.values():
        for name in names:
            owners[name] = {f for f, body in texts.items() if re.search(rf"\b{name}\b", body)}
    for family, names in FAMILIES.items():
        foreign = set(SESSION_FILES if family == "crypto" else CRYPTO_FILES)
        for name in names:
            found = owners.get(name, set())
            if not found:
                errors.append(f"C5: no Kotlin references {name} -- the check went blind, the wiring did not improve")
                continue
            strays = found & foreign
            if strays:
                errors.append(
                    f"C5: {name} is now referenced from the other family's files {sorted(strays)} -- revoking a "
                    "key and signing out a session became one call path, which is what P02-054 forbids"
                )

    notes.append(
        f"C1 crypto {len(crypto)} / session {len(session)} strings across {len({o for o, _, _ in devices})} locale "
        f"tree(s); C3 deletion sentences held to negation: {deletion_hits}; "
        f"C5 owners: {', '.join(f'{n}={len(owners.get(n, set()))}' for names in FAMILIES.values() for n in names)}"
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
            "PASS: three operations, three vocabularies, two disjoint RPC families, and the document that says so"
            if not errors
            else f"{len(errors)} problem(s)"
        )
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main())
