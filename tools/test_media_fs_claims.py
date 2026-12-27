"""P06-065: the media forward-secrecy gate must actually reject the sentences it exists to reject.

A lint rule that never fires is decoration. These tests feed the rule the sentences it forbids and the
negated forms that are required, and they check the ADR guard by deleting the sentence from a copy.

The ADR-guard case was retired in the plaintext rewrite: `check_media_fs_statement` was
removed from the claims gate and ADR 0078 was superseded (ADR 0087) and deleted, so there
is no statement left for that guard to fire on. The four sentence-level rules remain.
"""
import importlib.util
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


if __name__ == "__main__":
    unittest.main()
