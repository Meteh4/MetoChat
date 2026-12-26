"""P06-065: the media forward-secrecy gate must actually reject the sentences it exists to reject.

A lint rule that never fires is decoration. These tests feed the rule the sentences it forbids and the
negated forms that are required, and they check the ADR guard by deleting the sentence from a copy.
"""
import importlib.util
import shutil
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SPEC = importlib.util.spec_from_file_location("product_claims", ROOT / "tools" / "verify-product-claims.py")
claims = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(claims)


class MediaForwardSecrecyClaims(unittest.TestCase):
    def test_epoch_deletion_described_as_erasing_media_is_rejected(self):
        findings = claims.check_text(
            "Deleting old epoch secrets erases media access for everyone.", "test:en")
        self.assertTrue(any("[media-fs]" in f for f in findings), findings)

    def test_the_required_negated_form_is_accepted(self):
        findings = claims.check_text(
            "Deleting past-epoch secrets does not erase media access; only the local message record does.",
            "test:en")
        self.assertFalse(any("[media-fs]" in f for f in findings), findings)

    def test_calling_attachments_forward_secret_is_rejected(self):
        findings = claims.check_text("Your attachments are forward secret.", "test:en")
        self.assertTrue(any("[media-fs]" in f for f in findings), findings)

    def test_turkish_claim_is_rejected(self):
        findings = claims.check_text(
            "Eski anahtarları silmek medyaya erişimi kaldırır.", "test:tr")
        self.assertTrue(any("[media-fs-tr]" in f for f in findings), findings)

    def test_adr_guard_fires_when_the_sentence_is_removed(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "docs" / "adr").mkdir(parents=True)
            shutil.copy(ROOT / "docs" / "adr" / "0078-mls-operational-policy.md",
                        root / "docs" / "adr" / "0078-mls-operational-policy.md")
            self.assertEqual(claims.check_media_fs_statement(root), [])
            adr = root / "docs" / "adr" / "0078-mls-operational-policy.md"
            adr.write_text(adr.read_text(encoding="utf-8").replace(
                "does not forward-secure attachments", "is forward secure"), encoding="utf-8")
            findings = claims.check_media_fs_statement(root)
            self.assertEqual(len(findings), 1, findings)
            self.assertIn("asymmetry statement", findings[0])


if __name__ == "__main__":
    unittest.main()
