#!/usr/bin/env python3
"""Guard the device-revocation path (P03-098): wired end to end, and worded no bigger than it is.

WHY THIS EXISTS. P03-098 was opened by measurement, not by taste: the account-level RPC that retires an MLS
device was deployed and complete, the client knew how to read its refusal codes, and nothing called it. The
third acceptance clause is the one that cannot be satisfied by shipping a feature once — "no UI label claims
an eviction the protocol has not performed" — because the next commit that rewords a toast can re-break it. A
review note does not survive that; this file does.

WHAT IT CHECKS, and where each rule comes from:

  R1 WIRING        every hop of the path exists, in the file that owns it. Derived from the shape of the
                   existing registerDeviceAttempt path, not invented: an RPC that is only referenced by error
                   codes is exactly the state the box was opened in, so "the client knows the codes" must never
                   count as "the client calls the function".
  R2 RESOURCES     every revoke string the Kotlin references is defined in strings.xml, and every defined
                   revoke key is referenced. This is the class of mistake a Gradle-less reviewer cannot see.
  R3 WORDING       no revoke-path sentence may claim group eviction or loss of access to material the device
                   already holds. Phrases are banned *unless the same sentence negates them*, so the honest
                   "It is not removed from encrypted conversations" passes and the confident "has been removed
                   from all groups" fails. That distinction is the whole rule; a plain word ban would be
                   satisfied by deleting the disclosure, which is worse than the over-claim.
  R4 ELIGIBILITY   the client's predicate must equal the server's, read out of the migration that defines
                   `revoke_mls_device` plus the current-device exclusion. Widening it offers a button that only gets
                   refused; narrowing it hides a revoke the user is entitled to. Since P02-039 the server states the
                   set twice (the locking read and the UPDATE) and this rule reads the *union* of the occurrences —
                   deliberately, because the client offers revoke per row, not per statement. A body whose two
                   statements disagree is therefore invisible here and visible in A5 of
                   tools/verify-revocation-audit.py, which requires them to be identical.
  R5 SCOPE         the deployed RPC must not write MLS *group* state. If a future migration makes it, this rule
                   fails on purpose: the copy that says "this does not remove the device from a group" would then
                   be the lie, and it must be rewritten in the same change. It is a check on the target of the
                   write, not on the count of them: `P02-039` added a second write (the `mls_device_revocation_audit`
                   record) and R5 does not and should not refuse it — a revocation leaving an audit row does not
                   make "it does not evict you from the group" false. What the *combination* of the two writes
                   guarantees is guarded by tools/verify-revocation-audit.py instead: the record has to be written
                   after the retirement, in the definition that wins the chain, with the eligibility set stated
                   identically in both statements of that body.

Static only. It does not compile Kotlin and does not run the SQL; the behaviour of the RPC is witnessed in
tools/p03-098-tests/.
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

REVOKE_KEYS = (
    "profile_devices_security_revoke",
    "profile_devices_security_revoke_title",
    "profile_devices_security_revoke_confirm",
    "profile_devices_security_revoke_body",
    "profile_devices_security_revoked_toast",
    "profile_devices_security_revoke_not_eligible_toast",
    "profile_devices_security_revoke_unavailable_toast",
    "profile_devices_security_revoke_unauthenticated_toast",
)

SRC = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/MlsDeviceDirectorySource.kt"
DOM = "core/domain/src/commonMain/kotlin/com/metoly/metochat/core/domain/device/DeviceSecurityCenter.kt"
CTR = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/DefaultDeviceSecurityCenter.kt"
CON = "feature/profile/impl/src/commonMain/kotlin/com/metoly/metochat/feature/profile/impl/ui/devices/DevicesContract.kt"
VIE = "feature/profile/impl/src/commonMain/kotlin/com/metoly/metochat/feature/profile/impl/ui/devices/DevicesViewModel.kt"
SCR = "feature/profile/impl/src/commonMain/kotlin/com/metoly/metochat/feature/profile/impl/ui/devices/DevicesScreen.kt"
STR = "feature/profile/impl/src/commonMain/composeResources/values/strings.xml"
REJ = "core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsRemoteRejection.kt"
ALL_FILES = (SRC, DOM, CTR, CON, VIE, SCR, STR, REJ)

# Sentences that promise more than the write does. Each is a claim about *groups* or about material the device
# legitimately still holds; none of them is what `revoke_mls_device` does.
OVERCLAIM_PHRASES = (
    r"removed from (?:all )?(?:the )?(?:encrypted )?(?:group|conversation|chat)",
    r"remov(?:e|es|ed|ing) (?:it|the device|that device) from (?:a|the|any) (?:group|conversation)",
    r"evict\w*",
    r"(?:left|leaves|leaving) the group",
    r"(?:can|may|will)? ?no longer (?:read|decrypt|access)",
    r"los(?:es|ing|t) access",
    r"(?:no|can ?not) longer receive (?:new )?messages",  # true for new sends only; the phrase is how it drifts
    r"erased from",
    # Turkish, in case the resources ever grow a values-tr.
    r"(?:gruptan|sohbetten) (?:çıkarıldı|çıkarıldı|silindi)",
    r"artık erişem\w+",
)

NEGATION = re.compile(r"\b(?:not|never|n\u2019t|don\u2019t|does not|cannot|nor|without|no)\b", re.I)

# Kotlin standing -> the lifecycle names the server filters on. Kept next to the code it describes so a drift
# in either direction is a failure rather than a silent narrowing.
STANDING_TO_LIFECYCLE = {
    "Active": {"active"},
    "AwaitingApproval": {"pending_approval"},
    "Blocked": {"revoked", "replaced", "legacy_only"},
}


def read(root: Path, rel: str) -> str:
    path = root / rel
    if not path.is_file():
        raise FileNotFoundError(f"expected to exist for the revoke-path guard: {rel}")
    return path.read_text(encoding="utf-8")


def latest_rpc_body(root: Path) -> tuple[str, str]:
    """The text of the most recent migration definition of revoke_mls_device, comments removed, plus its filename.

    Latest, not first: the function was created, then replaced (the EE-code pass), and a guard that read the
    original would be checking a body nobody runs.

    Comments are stripped before any rule looks at the body, because P02-039 made the body carry a lot of prose
    and three rules read it with regexes that cannot tell code from a sentence: R4's `lifecycle in (...)` union,
    R5's `GROUP_WRITES` list (which contains the bare word `welcome`), and the SET-column extraction that fills
    `rpc writes`. A comment that merely *mentions* a group table would have made R5 refuse a correct migration,
    and a comment that quotes the eligibility predicate would have made R4 report a server scope the server does
    not have. Prose must not be able to move a verdict in either direction, so it is removed first.
    """
    bodies: list[tuple[str, str]] = []
    for path in sorted(root.glob("supabase/migrations/*.sql")):
        text = path.read_text(encoding="utf-8", errors="replace")
        for m in re.finditer(
            r"create(?: or replace)? function public\.revoke_mls_device\s*\([^)]*\)[^;]*?\$\$\s*(.*?)\s*\$\$",
            text,
            re.S | re.I,
        ):
            bodies.append((path.name, SQL_COMMENT.sub("", m.group(1))))
    if not bodies:
        raise FileNotFoundError("no migration defines public.revoke_mls_device")
    return bodies[-1]


def sentences(text: str) -> list[str]:
    # A literal newline in the XML is a paragraph break, so it ends a sentence too.
    flat = re.sub(r"\s+", " ", text.replace("\\n", "\n"))
    out: list[str] = []
    for chunk in flat.split("\n"):
        for piece in re.split(r"(?<=[.!?])\s+", chunk.strip()):
            if piece:
                out.append(piece)
    return out


def revoke_string_values(strings_xml: str) -> dict[str, str]:
    values: dict[str, str] = {}
    for key in REVOKE_KEYS:
        m = re.search(rf"<string name=\"{key}\">(.*?)</string>", strings_xml, re.S)
        if m:
            values[key] = m.group(1).strip()
    return values


# ---------------------------------------------------------------------------------------------
# R1 wiring
# ---------------------------------------------------------------------------------------------

HOPS = (
    (SRC, r"suspend fun revokeDeviceAttempt\(", "directory source declares the attempt"),
    (SRC, r"override suspend fun revokeDeviceAttempt\(", "Supabase source implements it"),
    (SRC, r"rpc\(\s*\n?\s*\"revoke_mls_device\"", "the call names the deployed RPC"),
    (DOM, r"public suspend fun revoke\(", "the domain surface offers revoke"),
    (DOM, r"public enum class DeviceRevokeOutcome", "the outcome is typed, not a Boolean"),
    (CTR, r"override suspend fun revoke\(", "the center maps refusals to outcomes"),
    (CON, r"data class RevokeDeviceClicked\(", "the contract has the action"),
    (CON, r"data class KeyDistributionStopped\(", "the success effect exists"),
    (CON, r"data class RevokeUnchanged\(", "the non-success effect exists"),
    (VIE, r"DevicesAction\.RevokeDeviceClicked -> askToRevokeKeys", "the view model routes the tap"),
    (VIE, r"DeviceRevocationConfirmation\.KeyPackage -> revokeKeys", "confirmation reaches the write"),
    (VIE, r"refreshSecurityDirectory\(\)", "the list is re-read after the attempt"),
    (SCR, r"DevicesAction\.RevokeDeviceClicked\(device\)", "the screen sends the action"),
    (SCR, r"profile_devices_security_revoke_title", "the screen asks before it acts"),
)


def r1_wiring(files: dict[str, str]) -> list[str]:
    errors = []
    for rel, pattern, label in HOPS:
        if not re.search(pattern, files[rel]):
            errors.append(f"R1 {label}: no match for /{pattern}/ in {rel}")
    # The outcome enum must stay mapped: an unmapped case would silently fall into Unavailable and tell the
    # user the server did not answer when it in fact refused.
    mapped = set(re.findall(r"MlsRemoteRejection\.(Revoke\w+)", files[CTR]))
    # Keyed by rpc name: the history reuses SQLSTATEs across functions, so only entries that name
    # revoke_mls_device are this path's business.
    declared = set(re.findall(r"^\s{4}(Revoke\w+)\(\"revoke_mls_device\"", files[REJ], re.M))
    missing = declared - mapped
    if missing:
        errors.append(
            "R1 the center does not map these revoke refusals: " + ", ".join(sorted(missing))
            + " — an unmapped code is reported as Unavailable, which tells the user the server never answered."
        )
    return errors


# ---------------------------------------------------------------------------------------------
# R2 resources
# ---------------------------------------------------------------------------------------------

def r2_resources(files: dict[str, str]) -> list[str]:
    defined = set(re.findall(r"<string name=\"(profile_devices_security_\w+)\"", files[STR]))
    used: set[str] = set()
    for rel in (SCR, VIE, CON):
        used |= set(re.findall(r"Res\.string\.(profile_devices_security_\w+)", files[rel]))
    errors = []
    for missing in sorted(used - defined):
        errors.append(f"R2 {missing} is referenced in Kotlin but not defined in {STR}")
    for orphan in sorted(k for k in defined - used if "revoke" in k):
        errors.append(f"R2 {orphan} is defined but never referenced — the copy it discloses has been dropped")
    for key in REVOKE_KEYS:
        if key not in defined:
            errors.append(f"R2 {key} is missing from {STR}; the revoke path cannot render its own disclosure")
    return errors


# ---------------------------------------------------------------------------------------------
# R3 wording
# ---------------------------------------------------------------------------------------------

def r3_wording(files: dict[str, str]) -> list[str]:
    errors = []
    values = revoke_string_values(files[STR])
    for key, text in sorted(values.items()):
        for sentence in sentences(text):
            for phrase in OVERCLAIM_PHRASES:
                m = re.search(phrase, sentence, re.I)
                if not m:
                    continue
                before = sentence[: m.start()]
                if NEGATION.search(before):
                    continue  # the sentence is the disclosure itself
                errors.append(
                    f"R3 {key} claims more than the write does: \u201c{sentence.strip()}\u201d matches "
                    f"/{phrase}/ with no negation. The RPC sets the directory row only; group eviction is "
                    "P03-102. Say what happens instead of asserting what does not."
                )
    # The confirmation must not be only a label. A one-line "Revoke keys?" without a body is how the
    # over-claim returns: the dialog is the only place a person learns the limit.
    body = values.get("profile_devices_security_revoke_body", "")
    if not re.search(r"not removed|does not remove|not.*removed from", body, re.I | re.S):
        errors.append(
            "R3 profile_devices_security_revoke_body no longer states that the device is NOT removed from its "
            "groups. That sentence is P03-098's third clause in shipping form; deleting it silently reopens "
            "the box."
        )
    return errors


# ---------------------------------------------------------------------------------------------
# R4 eligibility
# ---------------------------------------------------------------------------------------------

def r4_eligibility(files: dict[str, str], rpc_body: str) -> tuple[list[str], dict[str, object]]:
    sql = {m.lower() for m in re.findall(r"lifecycle\s+in\s*\((.*?)\)", rpc_body, re.S | re.I)}
    server: set[str] = set()
    for group in sql:
        server |= {v.strip(" '\u201c\u201d") for v in re.findall(r"'([^']+)'", group)}
    predicate = re.search(r"canBeRevoked\s*=\s*(.*?),\n", files[CTR], re.S)
    errors: list[str] = []
    client: set[str] = set()
    mentions: set[str] = set()
    if not predicate:
        errors.append(f"R4 no canBeRevoked computation found in {CTR} — the row stopped carrying its own eligibility")
    else:
        text = predicate.group(1)
        mentions = set(re.findall(r"DeviceStanding\.(\w+)", text))
        for name in mentions:
            if name not in STANDING_TO_LIFECYCLE:
                errors.append(f"R4 unknown DeviceStanding.{name} in canBeRevoked; extend the mapping deliberately")
            client |= STANDING_TO_LIFECYCLE.get(name, set())
        if "isCurrentDevice" not in text:
            errors.append(
                "R4 canBeRevoked dropped the !isCurrentDevice exclusion: the screen would then offer to retire "
                "the keys of the installation the person is typing on"
            )
    if server and client and server != client:
        errors.append(
            f"R4 the client offers revoke for {sorted(client)} but the server accepts {sorted(server)} — "
            "one side is now guessing about the other"
        )
    if server and not client:
        errors.append("R4 the client offers revoke for no lifecycle at all; the server's set is " + str(sorted(server)))
    detail = {
        "server lifecycle (from the migration)": sorted(server),
        "client standings (from canBeRevoked)": sorted(mentions),
        "client lifecycle equivalent": sorted(client),
        "current device excluded": bool(predicate and "isCurrentDevice" in predicate.group(1)),
    }
    return errors, detail


# ---------------------------------------------------------------------------------------------
# R5 scope
# ---------------------------------------------------------------------------------------------

SQL_COMMENT = re.compile(r"/\*.*?\*/|--[^\n]*", re.S)

GROUP_WRITES = (r"insert into public\.mls_group", r"update public\.mls_group", r"mls_group_commits", r"remove_member", r"welcome")


def r5_scope(rpc_body: str, rpc_file: str) -> list[str]:
    hits = [p for p in GROUP_WRITES if re.search(p, rpc_body, re.I)]
    if not hits:
        return []
    return [
        f"R5 {rpc_file}: revoke_mls_device now writes group state ({', '.join(hits)}). The client copy still "
        "says it does not remove the device from a group, so either revert this or rewrite "
        "profile_devices_security_revoke_body, the P03-098 copy, and P03-102 in the same change."
    ]


def check(root: Path) -> tuple[list[str], dict[str, object]]:
    files = {rel: read(root, rel) for rel in ALL_FILES}
    rpc_file, rpc_body = latest_rpc_body(root)
    errors: list[str] = []
    errors += r1_wiring(files)
    errors += r2_resources(files)
    errors += r3_wording(files)
    r4_errors, detail = r4_eligibility(files, rpc_body)
    errors += r4_errors
    errors += r5_scope(rpc_body, rpc_file)
    detail["rpc definition"] = f"{rpc_file} (latest of the definitions found)"
    # The whole SET list, not just the first column: R5's promise is about what the write touches, and a
    # parser that saw only `lifecycle` would miss a group write added on the following line.
    set_clause = re.search(r"\bset\s+(.*?)\s*\n\s*where\b", rpc_body, re.S | re.I)
    columns = re.findall(r"([a-z_][a-z0-9_]*)\s*=", set_clause.group(1), re.I) if set_clause else []
    detail["rpc writes"] = columns
    detail["revoke strings"] = sorted(revoke_string_values(files[STR]))
    detail["hops verified"] = len(HOPS)
    return errors, detail


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--measure", action="store_true", help="print what the guard sees, not just its verdict")
    args = ap.parse_args()

    try:
        errors, detail = check(ROOT)
    except (FileNotFoundError, RuntimeError) as failure:
        print(f"BLOCKED: {failure}", file=sys.stderr)
        return 2

    if args.measure:
        for key, value in detail.items():
            print(f"  {key}: {value}")

    if errors:
        for error in errors:
            print(f"  {error}", file=sys.stderr)
        print(f"FAIL: {len(errors)} revoke-path problem(s).", file=sys.stderr)
        return 1
    print(
        "PASS: the device revoke path is wired from the RPC to the confirmation dialog, its copy states the "
        "limit it respects, and its eligibility predicate matches the server's WHERE clause."
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
