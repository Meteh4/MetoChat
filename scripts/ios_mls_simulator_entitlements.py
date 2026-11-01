#!/usr/bin/env python3
"""Build/verify the disposable iOS test executable's simulator Keychain entitlements.

On the simulator, Xcode links restricted entitlements into __TEXT,__entitlements and
__TEXT,__ents_der, then ad-hoc signs the app WITHOUT an entitlement blob in the code
signature. Putting keychain-access-groups in an ad-hoc signature can prevent launch.
This is for core:data's DEBUG TEST executable only, never the production app/device.
"""

import plistlib
import struct
import sys
from pathlib import Path

BUNDLE_ID = "com.metoly.metochat.mls.signedtests"
EXPECTED = {
    "application-identifier": BUNDLE_ID,
    "keychain-access-groups": [BUNDLE_ID],
}


def entitlements(path: Path) -> bytes:
    xml = path.read_bytes()
    if plistlib.loads(xml) != EXPECTED:
        raise ValueError(f"Unexpected test-only Keychain entitlements in {path}")
    return xml


def element(tag: int, body: bytes) -> bytes:
    size = len(body)
    if size < 128:
        length = bytes([size])
    else:
        encoded = size.to_bytes((size.bit_length() + 7) // 8, "big")
        length = bytes([0x80 | len(encoded)]) + encoded
    return bytes([tag]) + length + body


def encode_value(value: object) -> bytes:
    if isinstance(value, bool):
        return element(0x01, b"\xff" if value else b"\x00")
    if isinstance(value, int):
        size = max(1, (value.bit_length() + 8) // 8)
        encoded = value.to_bytes(size, "big", signed=True)
        while len(encoded) > 1 and (
            (encoded[0] == 0 and encoded[1] < 128)
            or (encoded[0] == 255 and encoded[1] >= 128)
        ):
            encoded = encoded[1:]
        return element(0x02, encoded)
    if isinstance(value, str):
        return element(0x0C, value.encode("utf-8"))
    if isinstance(value, list):
        return element(0x30, b"".join(encode_value(item) for item in value))
    if isinstance(value, dict) and all(isinstance(key, str) for key in value):
        entries = (
            element(0x30, encode_value(key) + encode_value(item))
            for key, item in sorted(value.items(), key=lambda entry: entry[0].encode("utf-8"))
        )
        return element(0xB0, b"".join(entries))
    raise TypeError(f"Unsupported entitlement value: {type(value).__name__}")


def encode_der(xml: bytes) -> bytes:
    # [APPLICATION 16] { version INTEGER 1, [CONTEXT 16] { sorted key/value pairs } }
    # This matches codesign --generate-entitlement-der (verified against its output).
    return element(0x70, b"\x02\x01\x01" + encode_value(plistlib.loads(xml)))


def macho_sections(binary: Path) -> dict[str, bytes]:
    data = binary.read_bytes()
    # iosSimulatorArm64/debugTest is one little-endian 64-bit Mach-O, NOT a fat binary.
    if len(data) < 32 or data[:4] != b"\xcf\xfa\xed\xfe":
        raise ValueError(f"Expected a thin, 64-bit little-endian Mach-O: {binary}")
    ncmds, sizeofcmds = struct.unpack_from("<II", data, 16)
    if sizeofcmds > len(data) - 32:
        raise ValueError(f"Truncated Mach-O load commands: {binary}")
    end = 32 + sizeofcmds
    cursor = 32
    sections = {}
    for _ in range(ncmds):
        if cursor + 8 > end:
            raise ValueError(f"Truncated Mach-O load command: {binary}")
        cmd, size = struct.unpack_from("<II", data, cursor)
        if size < 8 or cursor + size > end:
            raise ValueError(f"Invalid Mach-O load command: {binary}")
        if cmd == 0x19:  # LC_SEGMENT_64
            if size < 72:
                raise ValueError(f"Invalid 64-bit segment: {binary}")
            nsects = struct.unpack_from("<I", data, cursor + 64)[0]
            if 72 + nsects * 80 > size:
                raise ValueError(f"Truncated 64-bit sections: {binary}")
            for i in range(nsects):
                section = cursor + 72 + 80 * i
                name = data[section:section + 16].split(b"\0", 1)[0]
                segment = data[section + 16:section + 32].split(b"\0", 1)[0]
                if segment == b"__TEXT" and name in (b"__entitlements", b"__ents_der"):
                    length, offset = struct.unpack_from("<QI", data, section + 40)
                    if offset > len(data) or length > len(data) - offset:
                        raise ValueError(f"Invalid entitlement section range: {binary}")
                    label = name.decode("ascii")
                    if label in sections:
                        raise ValueError(f"Duplicate {label} section: {binary}")
                    sections[label] = data[offset:offset + length]
        cursor += size
    return sections


def verify(binary: Path, xml_path: Path, der_path: Path) -> None:
    xml = entitlements(xml_path)
    der = encode_der(xml)
    if der_path.read_bytes() != der:
        raise ValueError(f"Stale DER entitlements in {der_path}; relink the test executable")
    sections = macho_sections(binary)
    if sections.get("__entitlements") != xml or sections.get("__ents_der") != der:
        raise ValueError(
            f"Missing/stale __TEXT,__entitlements or __TEXT,__ents_der in {binary}; "
            "run ./gradlew :core:data:linkDebugTestIosSimulatorArm64 again"
        )
    print(f"Verified test-only {BUNDLE_ID} XML and DER Mach-O sections in {binary}")


def main() -> None:
    if len(sys.argv) == 4 and sys.argv[1] == "write":
        xml = entitlements(Path(sys.argv[2]))
        output = Path(sys.argv[3])
        output.parent.mkdir(parents=True, exist_ok=True)
        output.write_bytes(encode_der(xml))
    elif len(sys.argv) == 5 and sys.argv[1] == "verify":
        verify(Path(sys.argv[2]), Path(sys.argv[3]), Path(sys.argv[4]))
    else:
        raise SystemExit(f"Usage: {sys.argv[0]} write <xml> <der> | verify <binary> <xml> <der>")


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, TypeError, plistlib.InvalidFileException) as error:
        raise SystemExit(f"iOS test entitlements: {error}") from error
