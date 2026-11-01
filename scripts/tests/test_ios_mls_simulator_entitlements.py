#!/usr/bin/env python3
"""Host-only regression checks for the isolated iOS simulator test entitlement layout."""

import plistlib
import struct
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import ios_mls_simulator_entitlements as ios  # noqa: E402


# DER captured from codesign --generate-entitlement-der in xtool-org/xtool PR #309.
# This is a format fixture, NOT evidence that the MetoChat test app works on a Mac.
DER_FIXTURE = bytes.fromhex(
    "7081e4020101b081de30220c1d636f6d2e6170706c652e646576656c6f7065722e6865616c74686b69740101ff30190c13636f6d2e"
    "6578616d706c652e696e74656765720202012c30190c14636f6d2e6578616d706c652e6e656761746976650201ff30270c12636f6d"
    "2e6578616d706c652e6e6573746564b01130050c0161300030080c01620c0374776f30140c0f636f6d2e6578616d706c652e6f6e65"
    "02010130130c0e6765742d7461736b2d616c6c6f77010100302e0c166b6579636861696e2d6163636573732d67726f75707330140c"
    "12636f6d2e6578616d706c652e736861726564"
)


def mock_macho(sections: dict[str, bytes]) -> bytes:
    # A minimal thin arm64 Mach-O with one LC_SEGMENT_64 and the requested sections.
    size = 72 + 80 * len(sections)
    header = struct.pack("<IiiIIIII", 0xFEEDFACF, 0x0100000C, 0, 2, 1, size, 0, 0)
    segment = struct.pack("<II16sQQQQiiII", 0x19, size, b"__TEXT", 0, 0, 0, 0, 0, 0, len(sections), 0)
    records = b""
    payload = b""
    for name, body in sections.items():
        offset = len(header) + size + len(payload)
        records += struct.pack("<16s16sQQIIIIIIII", name.encode(), b"__TEXT", 0, len(body), offset,
                               0, 0, 0, 0, 0, 0, 0)
        payload += body
    return header + segment + records + payload


class IosSimulatorEntitlementsTest(unittest.TestCase):
    def test_der_matches_codesign_reference(self) -> None:
        values = {
            "keychain-access-groups": ["com.example.shared"],
            "com.apple.developer.healthkit": True,
            "get-task-allow": False,
            "com.example.integer": 300,
            "com.example.one": 1,
            "com.example.negative": -1,
            "com.example.nested": {"b": "two", "a": []},
        }
        self.assertEqual(ios.encode_der(plistlib.dumps(values)), DER_FIXTURE)

    def test_only_disposable_keychain_group_is_accepted(self) -> None:
        source = Path(__file__).resolve().parents[1] / "ios-mls-signed-tests.entitlements"
        self.assertEqual(plistlib.loads(ios.entitlements(source)), ios.EXPECTED)
        with tempfile.TemporaryDirectory() as temp:
            bad = Path(temp) / "wrong.entitlements"
            bad.write_bytes(plistlib.dumps({**ios.EXPECTED, "get-task-allow": True}))
            with self.assertRaisesRegex(ValueError, "Unexpected test-only"):
                ios.entitlements(bad)

    def test_verifies_both_actual_binary_sections_not_just_signature(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            xml = root / "test.entitlements"
            der = root / "test.entitlements.der"
            binary = root / "tests.kexe"
            xml.write_bytes(plistlib.dumps(ios.EXPECTED))
            der.write_bytes(ios.encode_der(ios.entitlements(xml)))
            binary.write_bytes(mock_macho({"__entitlements": xml.read_bytes(), "__ents_der": der.read_bytes()}))
            ios.verify(binary, xml, der)

            binary.write_bytes(mock_macho({"__entitlements": xml.read_bytes()}))
            with self.assertRaisesRegex(ValueError, "Missing/stale"):
                ios.verify(binary, xml, der)
            binary.write_bytes(mock_macho({"__entitlements": b"wrong", "__ents_der": der.read_bytes()}))
            with self.assertRaisesRegex(ValueError, "Missing/stale"):
                ios.verify(binary, xml, der)
            binary.write_bytes(b"not a Mach-O")
            with self.assertRaisesRegex(ValueError, "thin, 64-bit"):
                ios.verify(binary, xml, der)

    def test_stale_generated_der_is_rejected(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            xml, der, binary = (root / name for name in ("test.entitlements", "test.der", "tests.kexe"))
            xml.write_bytes(plistlib.dumps(ios.EXPECTED))
            der.write_bytes(b"stale")
            binary.write_bytes(mock_macho({"__entitlements": xml.read_bytes(), "__ents_der": b"stale"}))
            with self.assertRaisesRegex(ValueError, "Stale DER"):
                ios.verify(binary, xml, der)


if __name__ == "__main__":
    unittest.main()
