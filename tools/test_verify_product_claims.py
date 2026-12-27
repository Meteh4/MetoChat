"""Regression tests for the product-claims lint (no Gradle, no third-party dependency)."""

import importlib.util
import tempfile
import unittest
from pathlib import Path

MODULE_PATH = Path(__file__).with_name("verify-product-claims.py")
SPEC = importlib.util.spec_from_file_location("verify_product_claims", MODULE_PATH)
assert SPEC is not None and SPEC.loader is not None
lint = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(lint)


def ids(findings):
    return {f.split("[", 1)[1].split("]", 1)[0] for f in findings}


class ProhibitedClaimTest(unittest.TestCase):
    CASES = (
        ("equivalence", "MetoChat is as secure as Signal."),
        ("equivalence", "Enjoy WhatsApp-level security."),
        ("equivalence", "Protected with military-grade encryption."),
        ("quantum", "Your chats are quantum-safe."),
        ("quantum", "This is post-quantum protected."),
        ("audit", "Our audited encryption keeps you safe."),
        ("audit", "Independently audited by experts."),
        ("metadata", "MetoChat is metadata-free."),
        ("metadata", "No one can see who you talk to."),
        ("never-stored", "Your messages are never stored."),
        ("never-logged", "Plaintext is never logged."),
        ("operator-recovery", "We can recover your account if you lose your key."),
        ("recipient-erasure", "Deleted for everyone means it is gone from their device."),
        ("file-erasure", "Your uploaded photos are permanently deleted."),
        ("file-erasure", "We permanently delete your files."),
        ("backup-parity", "Encrypted backups, like WhatsApp."),
        ("e2ee-claim", "Our messages are end-to-end encrypted."),
        ("e2ee-claim", "MetoChat offers E2EE chats."),
        ("e2ee-claim", "Zero-knowledge messaging for everyone."),
        ("e2ee-claim", "Only your devices can read your messages."),
        ("avatar-secret", "Your profile photo is end-to-end encrypted."),
        ("avatar-secret", "Avatars stay secret."),
        ("group-photo-secret", "The group photo is end-to-end encrypted."),
        ("avatar-secret-tr", "Profil fotoğrafınız uçtan uca şifreli."),
        ("group-photo-secret-tr", "Grup fotoğrafı uçtan uca şifreli."),
        ("key-transparency", "MetoChat provides independent key transparency for every device."),
        ("key-transparency", "We publish a transparency log you can audit."),
        ("key-transparency", "Your device-key transparency is verifiable by third parties."),
        # Deliberate, documented behaviour rather than a bug: a policy label that states the level without a
        # negation in its own sentence trips the rule, and the fix is to write copy that negates in-sentence.
        ("key-transparency", "Key transparency level: client-checkpoint tamper-evident history only."),
        # P04-039: post-compromise recovery is a property of an update round trip the client cannot yet perform.
        ("group-pcs", "Group chats recover post-compromise security when a member rotates their keys."),
        ("group-pcs", "Your group is PCS-ready: a stolen device stops working right away."),
    )

    def test_each_prohibited_phrasing_is_detected(self):
        for expected, text in self.CASES:
            with self.subTest(rule=expected, text=text):
                self.assertIn(expected, ids(lint.check_text(text, "probe")))


class RequiredDisclosureTest(unittest.TestCase):
    """The policy MANDATES these negated statements; flagging them would invert the policy."""

    REQUIRED = (
        "MetoChat's encryption has not been independently audited.",
        "The implementation has not been independently audited.",
        "Deleting your account does not erase uploaded files from server storage today.",
        "There is no E2EE.",
        "MetoChat messages are not end-to-end encrypted.",
        "Message content is stored on the server as plaintext.",
        "This is not metadata-free.",
        "MetoChat is not as secure as Signal.",
        "Uploaded files may remain in server storage after deletion.",
        "Group chats do not yet recover post-compromise security on their own; that needs an update the group "
        "cannot require today.",
        "MLS gives groups forward secrecy; post-compromise recovery is not claimed.",
    )

    def test_required_disclosures_are_not_flagged(self):
        for text in self.REQUIRED:
            with self.subTest(text=text):
                self.assertEqual(lint.check_text(text, "probe"), [])

    def test_account_only_deletion_is_not_a_file_erasure_claim(self):
        # Deleting the auth row genuinely is permanent; only file erasure is falsified by INC-002.
        for text in (
            "Enter the verification code we sent to permanently delete your account.",
            "Delete account permanently",
        ):
            with self.subTest(text=text):
                self.assertEqual(lint.check_text(text, "probe"), [])

    def test_file_erasure_in_same_sentence_as_account_is_still_caught(self):
        text = "This permanently deletes your account and all uploaded photos."
        self.assertIn("file-erasure", ids(lint.check_text(text, "probe")))

    def test_avatar_and_group_photo_disclosures_are_not_flagged(self):
        # The negation is the required statement: these classes are NOT E2EE and the product must say so.
        for text in (
            "Your profile photo is not end-to-end encrypted.",
            "Avatars are public; they are not encrypted.",
            "The group photo is not end-to-end encrypted.",
            "Grup fotoğrafı uçtan uca şifreli değildir.",
        ):
            with self.subTest(text=text):
                self.assertEqual(lint.check_text(text, "probe"), [])

    def test_key_transparency_disclosures_are_not_flagged(self) -> None:
        # Option A's whole cost is this sentence: saying the limit out loud must stay writable.
        for text in (
            "Operator-controlled append-only history is not independent key transparency.",
            "Key history is tamper-evident on this device only; it is not a transparency log.",
            "Trace around the subject. Everything outside your closed line becomes transparent.",
        ):
            with self.subTest(text=text):
                self.assertEqual(lint.check_text(text, "probe"), [])

    def test_key_transparency_known_gap_is_a_recorded_trade(self) -> None:
        # Sentence-scope negation lets an unrelated "not" in the same sentence excuse a real claim. Accepted for
        # P02-053 so that honest copy is never punished; pinned here so it stays a decision, not an accident.
        text = "We do not store messages, and we provide independent key transparency."
        self.assertEqual(lint.check_text(text, "probe"), [])

    def test_negation_window_does_not_cross_sentence_boundary(self):
        text = "This is not a toy. Our encryption is independently audited."
        self.assertIn("audit", ids(lint.check_text(text, "probe")))

    def test_never_is_not_treated_as_a_negation_cue(self):
        # "never stored" is itself prohibited; it must not self-exempt.
        self.assertIn("never-stored", ids(lint.check_text("Your data is never stored.", "probe")))


class XmlCommentTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.path = self.root / "feature/x/src/commonMain/composeResources/values/strings.xml"
        self.path.parent.mkdir(parents=True)

    def write(self, body: str) -> None:
        self.path.write_text(f"<resources>\n{body}\n</resources>\n", encoding="utf-8")

    def test_guard_rail_comment_is_not_a_violation(self):
        self.write(
            '<!-- Do not restore "permanently deleted" for uploaded files until P06 lands. -->\n'
            '<string name="ok">Delete account</string>'
        )
        self.assertEqual(lint.scan(self.root), [])

    def test_violation_in_element_text_is_reported_with_key(self):
        self.write('<string name="bad">Your files are permanently deleted.</string>')
        findings = lint.scan(self.root)
        self.assertEqual(len(findings), 1)
        self.assertIn("strings.xml:bad", findings[0])
        self.assertIn("file-erasure", findings[0])

    def test_malformed_xml_is_reported_not_skipped(self):
        self.path.write_text("<resources><string name='x'>text</resources>", encoding="utf-8")
        findings = lint.scan(self.root)
        self.assertTrue(any("unreadable XML" in f for f in findings))


class MandatoryDisclosureTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)

    def write_readme(self, text: str) -> None:
        (self.root / "README.md").write_text(text, encoding="utf-8")

    def test_missing_security_section_fails(self):
        self.write_readme("# MetoChat\n\n## Getting started\n")
        self.assertTrue(lint.check_mandatory_disclosure(self.root))

    def test_positive_audit_claim_does_not_satisfy_the_requirement(self):
        self.write_readme(
            "# MetoChat\n\n## Security status\n\nOur encryption is independently audited.\n"
        )
        self.assertTrue(lint.check_mandatory_disclosure(self.root))

    def test_required_negated_disclosure_satisfies_it(self):
        self.write_readme(
            "# MetoChat\n\n## Security status\n\n"
            "MetoChat messages are not end-to-end encrypted. Message content is stored on the "
            "server as plaintext. MetoChat has not been independently audited.\n"
        )
        self.assertEqual(lint.check_mandatory_disclosure(self.root), [])

    def test_audit_disclosure_alone_no_longer_satisfies_it(self):
        # ADR 0087: the not-audited sentence is necessary but no longer sufficient on its own.
        self.write_readme(
            "# MetoChat\n\n## Security status\n\n"
            "MetoChat's encryption has not been independently audited.\n"
        )
        self.assertTrue(lint.check_mandatory_disclosure(self.root))


class MarkdownTest(unittest.TestCase):
    def test_fenced_code_is_not_scanned(self):
        text = "# Doc\n\n```bash\necho 'quantum-safe'\n```\n"
        self.assertEqual(lint.check_text(lint.strip_markdown_code(text), "probe"), [])

    def test_prose_outside_fence_is_still_scanned(self):
        text = "```bash\necho hi\n```\n\nWe are metadata-free.\n"
        self.assertIn("metadata", ids(lint.check_text(lint.strip_markdown_code(text), "probe")))


class TurkishClaimTest(unittest.TestCase):
    """A tr locale ships and the owner is Turkish-speaking; English-only rules missed it."""

    VIOLATIONS = (
        ("file-erasure-tr", "Dosyalarınız kalıcı olarak silinir."),
        ("file-erasure-tr", "Yüklenen fotoğraflarınız kalıcı olarak silinmiştir."),
        ("audit-tr", "Şifrelememiz bağımsız olarak denetlenmiştir."),
        ("quantum-tr", "Sohbetleriniz kuantum güvenli."),
        ("metadata-tr", "MetoChat metadatasız bir uygulamadır."),
        ("equivalence-tr", "MetoChat, Signal kadar güvenli."),
        ("e2ee-claim-tr", "Sohbetleriniz uçtan uca şifrelidir."),
    )
    REQUIRED_OR_BENIGN = (
        "Şifrelemesi bağımsız olarak denetlenmemiştir.",
        "Yüklenen dosyalar silme sonrasında sunucuda kalabilir.",
        "Hesabınızı kalıcı olarak silmek için kodu girin.",
        "Dosyalarınız kalıcı olarak silinmez.",
        "Bu uygulama kuantum güvenli değildir.",
        "MetoChat metadatasız değildir.",
        "Signal kadar güvenli değildir.",
        "Mesajlar uçtan uca şifreli değildir.",
    )

    def test_turkish_overclaims_are_detected(self):
        for expected, text in self.VIOLATIONS:
            with self.subTest(rule=expected, text=text):
                self.assertIn(expected, ids(lint.check_text(text, "probe")))

    def test_turkish_disclosures_and_account_deletion_are_not_flagged(self):
        for text in self.REQUIRED_OR_BENIGN:
            with self.subTest(text=text):
                self.assertEqual(lint.check_text(text, "probe"), [])

    def test_morphological_negation_is_a_distinct_word(self):
        self.assertEqual(lint.check_text("bağımsız olarak denetlenmemiştir", "probe"), [])
        self.assertTrue(lint.check_text("bağımsız olarak denetlenmiştir", "probe"))

    def test_copular_negation_follows_the_phrase(self):
        # Regression: the English window looks BACKWARD only; Turkish "değildir" comes AFTER.
        self.assertEqual(lint.check_text("kuantum güvenli değildir", "probe"), [])
        self.assertTrue(lint.check_text("kuantum güvenli", "probe"))


class LiveRepositoryTest(unittest.TestCase):
    def test_repository_passes(self):
        self.assertEqual(lint.scan(lint.ROOT), [])
        self.assertEqual(lint.check_mandatory_disclosure(lint.ROOT), [])

    def test_all_string_files_are_discovered(self):
        # Every strings.xml the globs can see must be scanned; a file discovery misses is a
        # file the policy does not cover. No non-English locale ships today (R-LANG-3), so
        # the expected set is the English files (see verify-language-policy.py).
        found = {p.as_posix() for p in lint.string_sources(lint.ROOT)}
        expected = {
            p.as_posix()
            for pattern in lint.STRING_GLOBS
            for p in lint.ROOT.glob(pattern)
            if not any(part in p.as_posix() for part in lint.IGNORED_PARTS)
        }
        self.assertEqual(found, expected)
        self.assertGreaterEqual(len(found), 11)

    def test_rule_patterns_contain_no_control_characters(self):
        for rule in lint.RULES:
            for char in rule.regex.pattern:
                self.assertFalse(ord(char) < 32 and char not in "\n\t", (rule.identifier, repr(char)))


if __name__ == "__main__":
    unittest.main()
