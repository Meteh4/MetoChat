#!/usr/bin/env python3
"""Enforce docs/security/product-claims-policy.md on user-facing surfaces (P09-080).

The policy has a prohibited-claims table (§5) and a mandatory assurance disclosure (§6a), but
until now nothing checked them. P09-022 and P09-079 corrected specific wording by hand; this
gate keeps this corrected wording from silently regressing and stops new violations.

Surfaces checked:
  * every `strings.xml` (Android + Compose resources, all locales)
  * `README.md`

Two properties are essential and are covered by tests:

1. **XML comments are not claims.** `feature/profile/.../strings.xml` carries a comment saying
   `Do not restore "permanently deleted" for uploaded files`. A naive text scan reports the
   repository's own guard rail as a violation. Only element text is examined.

2. **Turkish is covered too.** No non-English locale ships today (R-LANG-3 is English-only;
   the ad-hoc Turkish share strings were removed when `verify-language-policy.py` landed), but
   the `*-tr` rules stay so a future locale is covered from the day it appears. An end-to-end
   probe caught that an English-only rule set passed a Turkish overclaim sitting in the same
   file as a failing English one, so `*-tr` rules were added. Turkish negation is
   partly morphological ("denetlenmemiştir"), so those rules match affirmative inflections
   explicitly; copular negation instead FOLLOWS the phrase ("kuantum güvenli değildir"), so a
   trailing-negation check is applied. Both directions were found by probe, not by inspection.

3. **Negated statements are disclosures, not claims.** README says messages are
   "**not** end-to-end encrypted", that the implementation "has **not** been independently
   audited", and that deleting an account "does **not** erase uploaded files". Those are the
   *required* disclosures (ADR 0087 plaintext era, policy §6a). A substring gate would flag the exact
   wording the policy mandates, so a negation window is applied per rule.

This is a LINT, NOT A LEGAL OR SECURITY REVIEW. It matches known phrasings; a novel or paraphrased
overclaim will pass. A green run means "no known prohibited phrasing was found", never "the
product's claims are accurate". Human review under P09-047/P09-076 is still required.

No third-party dependency, no Gradle integration, no CI job.

Usage:
    python3 tools/verify-product-claims.py
    python3 tools/verify-product-claims.py --list-rules
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path
from xml.etree import ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
POLICY = "docs/security/product-claims-policy.md"

# A negation cue immediately before a matched phrase turns a claim into a disclosure.
# Deliberately narrow: "never" is NOT a cue, because "never stored"/"never logged" are themselves
# prohibited claims. Rules that contain their own negation set negatable=False.
NEGATION = re.compile(
    r"(?:\bnot\b|\bno\b|\bwithout\b|\bcannot\b|\bcan't\b|\bisn't\b|\baren't\b|"
    r"\bdoesn't\b|\bdon't\b|\bhasn't\b|\bhaven't\b|\bun-?)"
    r"[^.;!?]{0,40}$",
    re.IGNORECASE,
)

# Sentence-scoped negation: the prefix form above is anchored to the end of the slice it is given, which is
# what makes it safe behind a match. Inside a sentence there is text on both sides, so the anchor would never
# hold; this form is unanchored and is only used by rules that ask for it explicitly.
NEGATION_ANY = re.compile(
    r"\b(?:not|no|never|without|cannot|can't|isn't|aren't|doesn't|don't|hasn't|haven't)\b", re.IGNORECASE
)

# Words that make an erasure statement about FILES rather than about the account row.
FILE_NOUN = re.compile(
    r"\b(?:file|files|photo|photos|picture|pictures|image|images|video|videos|"
    r"voice\s+note|voice\s+notes|sticker|stickers|upload|uploads|uploaded|media|"
    r"attachment|attachments)\b",
    re.IGNORECASE,
)


class Rule:
    def __init__(
        self,
        identifier: str,
        pattern: str,
        reason: str,
        *,
        negatable: bool = True,
        requires_file_noun: bool = False,
        negation_scope: str = "prefix",
    ) -> None:
        self.identifier = identifier
        self.regex = re.compile(pattern, re.IGNORECASE)
        self.reason = reason
        self.negatable = negatable
        self.requires_file_noun = requires_file_noun
        # "prefix" looks behind the match (the original behaviour). "sentence" also accepts a negation
        # inside the sentence, which is how the media-FS claim is actually negated: "deleting epoch
        # secrets does not erase media access".
        self.negation_scope = negation_scope


RULES: tuple[Rule, ...] = (
    Rule(
        "e2ee-claim",
        r"\b(?:end[- ]to[- ]end (?:encrypt\w*|e2ee)|e2ee)\b"
        r"|\bzero[- ]knowledge\b"
        r"|\bonly (?:you|your devices?|the devices?)\b[^.;!?]{0,40}\bcan read\b",
        "ADR 0087: there is no end-to-end encryption — content is stored plaintext server-side. "
        "The negated form is MANDATORY (§6a).",
        # Sentence scope, accepted knowingly (same trade as key-transparency): the honest
        # sentences negate after the phrase ("End-to-end encryption is not planned for now"),
        # which a prefix window cannot see.
        negation_scope="sentence",
    ),
    Rule(
        "equivalence",
        r"\bas secure as (?:signal|whatsapp|telegram)\b"
        r"|\b(?:whatsapp|signal)[- ](?:level|grade) (?:security|encryption)\b"
        r"|\bmilitary[- ]grade\b",
        "Product equivalence is prohibited: different protocol, metadata posture, and audit history.",
    ),
    Rule(
        "quantum",
        r"\bquantum[- ](?:safe|secure|proof|resistant)\b|\bpost[- ]quantum (?:protected|secure|safe)\b",
        "ADR 0087: no content encryption exists to be quantum-safe; plaintext is stored server-side.",
        negatable=False,
    ),
    Rule(
        "audit",
        r"\bindependently audited\b|\baudited encryption\b|\bsecurity[- ]reviewed\b"
        r"|\b(?:security[- ])?certified\b|\bprofessionally audited\b",
        "P00-018: no independent review is planned. The negated form is MANDATORY (§6a).",
    ),
    Rule(
        "metadata",
        r"\bmetadata[- ]free\b|\bno metadata\b|\bcompletely anonymous\b"
        r"|\bno one can see who you (?:talk|message) (?:to|with)\b",
        "Contradicts the residual-metadata disclosure in §4.",
    ),
    Rule(
        "never-stored",
        r"\b(?:messages?|data|plaintext)\s+(?:are|is)\s+never stored\b|\bnever stored on\b",
        "Plaintext messages are stored server-side until deleted (ADR 0087); that is how sync works.",
        negatable=False,
    ),
    Rule(
        "never-logged",
        r"\b(?:is|are)\s+never logged\b|\bnever (?:written to|sent to) (?:any )?logs?\b",
        "Evidence-gated by P09-015…P09-017/P09-043; not reviewed yet.",
        negatable=False,
    ),
    Rule(
        "operator-recovery",
        r"\bwe can (?:recover|restore|reset)\b[^.;!?]{0,40}\b(?:account|key|keys|history|messages)\b"
        r"|\bsupport can recover\b",
        "ADR 0087: there are no message keys; support cannot recover history beyond what the server holds.",
    ),
    Rule(
        "recipient-erasure",
        r"\bdeleted for everyone\b[^.;!?]{0,40}\b(?:gone|erased|removed from)\b"
        r"|\bgone from (?:their|the recipient'?s|all) devices?\b",
        "Recipient devices may hold plaintext, exports, screenshots, or OS copies (ADR 0080 §1).",
    ),
    Rule(
        "file-erasure",
        r"\bpermanently (?:delet\w*|eras\w*|remov\w*)\b"
        r"|\b(?:eras\w*|wip\w*) (?:all )?your (?:data|files|photos|uploads)\b"
        r"|\bfiles? (?:are|will be) permanently deleted\b",
        "INC-002: SQL deletion orphans the physical object. Requires a file noun nearby; "
        "deleting the ACCOUNT row really is permanent, so that alone is not a violation.",
        requires_file_noun=True,
    ),
    Rule(
        "backup-parity",
        r"\bencrypted backups?,? (?:just )?like (?:whatsapp|signal)\b",
        "ADR 0087: there is no encrypted backup; history re-syncs as plaintext from the server.",
    ),
)

# --------------------------------------------------------------------------------------
# Turkish (values-tr). No tr locale ships today (R-LANG-3), but the rules stay: a future
# locale must not reopen the hole an English-only lint would leave.
# Found by an end-to-end probe: a tr violation passed while the en one in the SAME file
# failed. Turkish negation is morphological (-me/-ma), so the English negation window does
# not apply; instead the affirmative and negative inflections are distinct words and are
# matched explicitly ("denetlenmiştir" vs "denetlenmemiştir").
# --------------------------------------------------------------------------------------
# Turkish copular negation follows the phrase ("kuantum güvenli değildir"), unlike English,
# where the cue precedes it. Checked AFTER the match for -tr rules.
TR_NEGATION_AFTER = re.compile(r"^\W*(?:değil\w*|yoktur|sayılmaz\w*|kabul edilmez\w*)", re.IGNORECASE)

TR_FILE_NOUN = re.compile(
    r"\b(?:dosya\w*|fotoğraf\w*|resim\w*|video\w*|sesli\s+not\w*|sticker\w*|"
    r"medya\w*|ek(?:ler|leri|lerimiz)?|yüklen\w*)\b",
    re.IGNORECASE,
)

RULES += (
    Rule(
        "e2ee-claim-tr",
        r"\buçtan uca şifrel\w*\b|\bsıfır bilgi\b",
        "ADR 0087: mesajlar uçtan uca şifreli değildir; içerik sunucuda düz metin saklanır. "
        "Olumsuz biçimi zorunludur (§6a).",
        negatable=False,
    ),
    Rule(
        "equivalence-tr",
        r"\b(?:signal|whatsapp|telegram) kadar güvenli\b"
        r"|\b(?:signal|whatsapp) (?:düzeyinde|seviyesinde) (?:güvenlik|şifreleme)\b",
        "Product equivalence is prohibited (§5).",
        negatable=False,
    ),
    Rule(
        "quantum-tr",
        r"\bkuantum (?:güvenli|güvenlidir|dayanıklı)\b|\bkuantum sonrası korun\w*\b",
        "ADR 0087: içerik şifresi yoktur; mesajlar sunucuda düz metin saklanır (§5).",
        negatable=False,
    ),
    Rule(
        "audit-tr",
        r"\bbağımsız (?:olarak )?denetlenmiştir\b|\bdenetlenmiş şifreleme\b"
        r"|\bsertifikalı güvenlik\b",
        "P00-018: no independent review. The negative form 'denetlenmemiştir' is required, "
        "and is a different word, so it does not match.",
        negatable=False,
    ),
    Rule(
        "metadata-tr",
        r"\bmetadatasız\b|\bmetadata içermez\b|\btamamen anonim\b",
        "Contradicts the residual-metadata disclosure (§4).",
        negatable=False,
    ),
    Rule(
        "file-erasure-tr",
        r"\bkalıcı olarak (?:silinir|silinmiştir|silinecek|siliniyor|sileriz|siliyoruz)\b"
        r"|\bkendiliğinden yok olur\b",
        "INC-002: catalog deletion orphans the file. Requires a Turkish file noun nearby; "
        "deleting the account itself really is permanent.",
        negatable=False,
        requires_file_noun=True,
    ),
)

RULES += (
    Rule(
        "media-fs",
        r"\b(?:delet\w+|rotat\w+|destro\w+|purg\w+|expir\w+)[^.]{0,60}\b(?:epoch|key)s?\b"
        r"[^.]{0,60}\b(?:erases?|removes?|deletes?|wipes?|revokes?)\b[^.]{0,40}"
        r"\b(?:media|attachments?|photos?|videos?|documents?|files?)\b"
        r"|\b(?:media|attachments?|photos?|files?)\b[^.]{0,40}\bforward[- ]secret\b",
        "ADR 0078 §3: attachment keys are random per object, not epoch-derived, so deleting past-epoch "
        "secrets does not remove media access (P06-065, docs/security/media-forward-secrecy.md). The negated "
        "form is the required one.",
        negation_scope="sentence",
    ),
    # P04-039: the self-update/commit path exists and P04-068 is closed, but neither the self-update evidence nor
    # the epoch fingerprint establishes PCS against a different compromised leaf. No leaf-evicting Remove path
    # exists (P04-010), and a copy line saying groups "recover" from a compromised device would exceed the evidence.
    # Keep requiring the negated form, as `docs/security/group-fs-pcs-limits.md` does.
    Rule(
        "group-pcs",
        r"\b(?:groups?|group chats?|chats?)\b[^.]{0,60}\b(?:post[- ]compromise\b|PCS\b)",
        "ADR 0087: there are no epoch secrets and no post-compromise recovery mechanism; "
        "no copy may promise PCS or key rotation recovery for groups. The negated form is required.",
        negation_scope="sentence",
    ),
    # P06-018: avatars are public profile metadata and group photos are server-readable objects in a private
    # bucket. Neither is end-to-end encrypted, so user-facing copy may not pair either with an encryption word.
    # The negated form is legitimate and expected ("your profile photo is not end-to-end encrypted"), which is why
    # these rules are negatable.
    Rule(
        "avatar-secret",
        r"\b(?:avatars?|profile (?:photos?|pictures?|images?))\b[^.]{0,40}"
        r"\b(?:encrypt\w*|end[- ]to[- ]end|e2ee|secret)\b"
        r"|\b(?:encrypt\w*|end[- ]to[- ]end|e2ee|secret)\b[^.]{0,40}"
        r"\b(?:avatars?|profile (?:photos?|pictures?|images?))\b",
        "Avatars live in a public bucket and are deliberately visible; they are not E2EE content "
        "(ADR 0087: the server stores content plaintext; avatars are public profile metadata). ",
        negation_scope="sentence",
    ),
    Rule(
        "group-photo-secret",
        r"\bgroup (?:photos?|pictures?|images?)\b[^.]{0,40}"
        r"\b(?:encrypt\w*|end[- ]to[- ]end|e2ee|secret)\b"
        r"|\b(?:encrypt\w*|end[- ]to[- ]end|e2ee|secret)\b[^.]{0,40}"
        r"\bgroup (?:photos?|pictures?|images?)\b",
        "Group photos are uploaded as plain JPEG into the private, participant-scoped chat-media bucket: access "
        "controlled, but server-readable (P06-018).",
        negation_scope="sentence",
    ),
    Rule(
        "avatar-secret-tr",
        r"\b(?:avatar|profil foto(?:\w+)?)\b[^.]{0,40}\b(?:şifreli|şifrele\w*|uçtan uca|gizli)\b"
        r"|\b(?:şifreli|şifrele\w*|uçtan uca|gizli)\b[^.]{0,40}\b(?:avatar|profil foto(?:\w+)?)\b",
        "Avatars are public profile metadata, not E2EE content (P06-018).",
        negatable=False,
    ),
    Rule(
        "group-photo-secret-tr",
        r"\b(?:grup fotoğraf\w*|grup resmi)\b[^.]{0,40}\b(?:şifreli|şifrele\w*|uçtan uca|gizli)\b"
        r"|\b(?:şifreli|şifrele\w*|uçtan uca|gizli)\b[^.]{0,40}\b(?:grup fotoğraf\w*|grup resmi)\b",
        "Group photos are plain JPEG in a private bucket, not E2EE content (P06-018).",
        negatable=False,
    ),
    Rule(
        "media-fs-tr",
        r"\b(?:anahtar|dönem|epoch)\w*\s+(?:sil\w*|yenile\w*)[^.]{0,60}\b(?:medya\w*|ek(?:ler)?\b|foto\w*|dosya\w*)"
        r"[^.]{0,40}\b(?:erişim\w*|okunamaz|açılamaz)\b",
        "ADR 0078 §3: deleting epoch secrets does not remove media access (P06-065). State the conjunction: "
        "local record deletion plus the remote object lifecycle.",
        negatable=False,
    ),
    Rule(
        # P02-053 (owner decision, 2026-11-16) chose option A: this app keeps a client-checkpoint tamper-evident
        # key history and nothing more. The rule is on the noun phrase, not on the word "transparent" -- the sticker
        # editor's "becomes transparent" is shipped copy and must stay untouched. Negation is left enabled because
        # the *required* sentence is a disclaimer: "this is not independent key transparency".
        "key-transparency",
        r"\b(?:key|keys|device[- ]key|identity[- ]key|membership)\s+(?:transparency|transparence)\b"
        r"|\btransparency\s+(?:log|ledger|tree|monitor|authority|service)\w*\b"
        r"|\bindependent\s+(?:key\s+)?transparency\b",
        "ADR 0087: there are no keys and no transparency log; append-only server tables are "
        "operator-controlled and independently unverifiable. Must not be implied by product copy.",
        # Sentence scope, accepted knowingly: the honest statement of the level usually negates *after* the phrase
        # ("Key transparency level: client-checkpoint history only. Operator tables are not independent
        # transparency"), which a 60-char lookbehind would miss, and flagging honest copy is how gates get
        # disabled. The cost is that "We do not store messages, and we provide key transparency" self-exempts; the
        # same trade the media-fs rule makes. Kept visible by a case in test_verify_product_claims.py.
        negation_scope="sentence",
    ),
)

STRING_GLOBS = ("**/src/**/res/values*/strings.xml", "**/src/**/composeResources/values*/strings.xml")
IGNORED_PARTS = ("/build/", "/node_modules/", "/.git/")


def sentence_around(text: str, start: int, end: int) -> str:
    left = max(text.rfind(".", 0, start), text.rfind("!", 0, start), text.rfind("?", 0, start))
    right_candidates = [p for p in (text.find(".", end), text.find("!", end), text.find("?", end)) if p >= 0]
    right = min(right_candidates) if right_candidates else len(text)
    return text[left + 1 : right]


def check_text(text: str, origin: str) -> list[str]:
    findings: list[str] = []
    for rule in RULES:
        for match in rule.regex.finditer(text):
            prefix = text[max(0, match.start() - 60) : match.start()]
            if rule.negatable and NEGATION.search(prefix):
                continue
            if rule.negation_scope == "sentence" and NEGATION_ANY.search(
                sentence_around(text, match.start(), match.end())
            ):
                continue
            if rule.identifier.endswith("-tr") and TR_NEGATION_AFTER.match(text[match.end() :]):
                continue
            if rule.requires_file_noun:
                scope = sentence_around(text, match.start(), match.end())
                nouns = TR_FILE_NOUN if rule.identifier.endswith("-tr") else FILE_NOUN
                if not nouns.search(scope):
                    continue
            snippet = " ".join(match.group(0).split())
            findings.append(f"{origin}: [{rule.identifier}] {snippet!r} — {rule.reason} ({POLICY} §5)")
    return findings


def strip_markdown_code(text: str) -> str:
    """Remove fenced code blocks; sample commands are not product claims.

    Markdown link destinations are blanked too: a file name such as
    `0087-remove-e2ee-plaintext-messaging.md` is a path, not a claim, and flagging it would
    force every honest ADR link to be renamed. Link text stays scanned.
    """
    out: list[str] = []
    fenced = False
    for line in text.splitlines():
        if line.lstrip().startswith("```"):
            fenced = not fenced
            out.append("")
            continue
        out.append("" if fenced else line)
    return re.sub(r"\]\([^)]*\)", "]()", "\n".join(out))


def string_sources(root: Path) -> list[Path]:
    found: set[Path] = set()
    for pattern in STRING_GLOBS:
        for path in root.glob(pattern):
            posix = "/" + path.as_posix()
            if any(part in posix for part in IGNORED_PARTS):
                continue
            if path.is_file():
                found.add(path)
    return sorted(found)


def scan(root: Path) -> list[str]:
    findings: list[str] = []
    for path in string_sources(root):
        try:
            tree = ET.parse(path)
        except (ET.ParseError, OSError) as error:
            findings.append(f"{path.relative_to(root)}: unreadable XML: {error}")
            continue
        # itertext() excludes comments by default — the guard-rail comment must not be scanned.
        for element in tree.getroot().iter("string"):
            name = element.get("name", "<unnamed>")
            text = "".join(element.itertext())
            findings.extend(check_text(text, f"{path.relative_to(root)}:{name}"))

    readme = root / "README.md"
    if readme.is_file():
        text = strip_markdown_code(readme.read_text(encoding="utf-8"))
        findings.extend(check_text(text, "README.md"))

    return findings


def check_mandatory_disclosure(root: Path) -> list[str]:
    """§6a: a security-describing surface must carry both plaintext-era disclosures, not just the policy."""
    readme = root / "README.md"
    if not readme.is_file():
        return []
    text = readme.read_text(encoding="utf-8")
    if "## Security status" not in text:
        return [f"README.md: missing '## Security status' section required by {POLICY} §6a"]
    section = text.split("## Security status", 1)[1].split("\n## ", 1)[0]
    missing: list[str] = []
    if not re.search(r"\bnot\b[^.;]{0,40}\b(?:end[- ]to[- ]end encrypt\w*|e2ee)\b", section, re.IGNORECASE):
        missing.append(
            f"README.md: 'Security status' must state that messages are NOT end-to-end encrypted "
            f"({POLICY} §6a, ADR 0087)"
        )
    if not re.search(r"\bstored\b[^.;]{0,40}\bplaintext\b", section, re.IGNORECASE):
        missing.append(
            f"README.md: 'Security status' must state that message content is stored as plaintext "
            f"on the server ({POLICY} §6a, ADR 0087)"
        )
    if not re.search(r"\bnot\b[^.;]{0,40}\bindependently audited\b", section, re.IGNORECASE):
        missing.append(
            f"README.md: 'Security status' must state that the implementation has NOT been "
            f"independently audited ({POLICY} §6a)"
        )
    return missing


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=ROOT)
    parser.add_argument("--list-rules", action="store_true")
    args = parser.parse_args(argv)

    if args.list_rules:
        for rule in RULES:
            print(f"{rule.identifier:<18} negatable={rule.negatable!s:<5} {rule.reason}")
        return 0

    findings = scan(args.root) + check_mandatory_disclosure(args.root)
    if findings:
        print("Product claims lint: FAIL", file=sys.stderr)
        for finding in findings:
            print(f"  - {finding}", file=sys.stderr)
        return 1
    count = len(string_sources(args.root))
    print(
        f"Product claims lint: OK ({count} string files + README, {len(RULES)} rules; "
        "§6a disclosures present). This is a phrasing lint, NOT a review of claim accuracy."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
