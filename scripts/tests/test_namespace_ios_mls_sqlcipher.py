#!/usr/bin/env python3
"""Check iOS SQLCipher symbol isolation without an Apple or Rust toolchain."""

import struct
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import namespace_ios_mls_sqlcipher as isolate  # noqa: E402


def object_file(names: list[tuple[bytes, int]]) -> bytes:
    header_size = 32
    command_size = 24
    symoff = header_size + command_size
    strings = bytearray(b"\0")
    symbols = bytearray()
    for name, symbol_type in names:
        offset = len(strings)
        strings += name + b"\0"
        symbols += struct.pack("<IBBHQ", offset, symbol_type, 0, 0, 0)
    stroff = symoff + len(symbols)
    header = struct.pack("<IiiIIIII", 0xFEEDFACF, 0x0100000C, 0, 1, 1, command_size, 0, 0)
    symtab = struct.pack("<IIIIII", 2, command_size, symoff, len(names), stroff, len(strings))
    return header + symtab + symbols + strings


def archive(*objects: tuple[bytes, bytes]) -> bytes:
    data = bytearray(isolate.ARCHIVE_MAGIC)
    for name, body in objects:
        if len(name) > 15:
            header_name = f"#1/{len(name)}".encode()
            body = name + body
        else:
            header_name = name + b"/"
        header = (header_name.ljust(16) + b"0".ljust(12) + b"0".ljust(6) +
                  b"0".ljust(6) + b"100644".ljust(8) + str(len(body)).encode().ljust(10) + b"`\n")
        assert len(header) == 60
        data += header + body + (b"\n" if len(body) % 2 else b"")
    return bytes(data)


DEFINITIONS = [(name, 0x0F) for name in isolate.REQUIRED_DEFINITIONS]
REFERENCES = [(name, 0x01) for name in isolate.REQUIRED_REFERENCES]


class NamespacedSqlcipherTest(unittest.TestCase):
    def test_rewrites_definitions_and_references_without_touching_regular_sqlite(self) -> None:
        source_data = archive(
            (b"__.SYMDEF", b"old ar index"),
            (b"sqlite3.o", object_file(DEFINITIONS + [(b"_sqlite3OsInit", 0x0F)])),
            (b"metochat-rust-ffi.o", object_file(REFERENCES + [(b"_metochat_mls_v1_create", 0x0F)])),
        )
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            source, dest = root / "liboriginal.a", root / "libisolated.a"
            source.write_bytes(source_data)
            objects, symbols = isolate.namespace_archive(source, dest)
            self.assertEqual(objects, 2)
            self.assertEqual(symbols, 4)
            self.assertEqual(source.read_bytes(), source_data)  # never mutate the Cargo archive
            rewritten = dest.read_bytes()
            self.assertEqual(len(rewritten), len(source_data))
            self.assertIn(b"_mtcsql3OsInit", rewritten)
            self.assertIn(b"_mtcsql3_key", rewritten)
            self.assertIn(b"_metochat_mls_v1_create", rewritten)
            self.assertIn(b"old ar index", rewritten)  # Xcode ranlib refreshes this later
            self.assertEqual(rewritten.count(b"_mtcsql3_key"), 2)
            with self.assertRaisesRegex(isolate.ArchiveError, "Never overwrite"):
                isolate.namespace_archive(source, source)

    def test_refuses_non_cipher_archive_instead_of_linking_plain_sqlite(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            source, dest = root / "bad.a", root / "output.a"
            source.write_bytes(archive((b"sqlite3.o", object_file(REFERENCES))))
            with self.assertRaisesRegex(isolate.ArchiveError, "Vendored SQLCipher"):
                isolate.namespace_archive(source, dest)
            self.assertFalse(dest.exists())
            source.write_bytes(b"not an ar archive")
            with self.assertRaisesRegex(isolate.ArchiveError, "normal ar"):
                isolate.namespace_archive(source, dest)

    def test_rejects_corrupt_macho_tables(self) -> None:
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            source, dest = root / "bad.a", root / "output.a"
            obj = bytearray(object_file(DEFINITIONS + REFERENCES))
            struct.pack_into("<I", obj, 32 + 16, 0xFFFFFFF0)  # invalid string-table offset
            source.write_bytes(archive((b"corrupt.o", bytes(obj))))
            with self.assertRaisesRegex(isolate.ArchiveError, "Truncated Mach-O"):
                isolate.namespace_archive(source, dest)
            self.assertFalse(dest.exists())


if __name__ == "__main__":
    unittest.main()
