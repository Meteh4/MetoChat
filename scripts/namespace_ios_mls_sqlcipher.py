#!/usr/bin/env python3
"""Isolate SQLCipher's SQLite symbols inside an iOS Rust static archive.

The Kotlin/Native process also uses unencrypted SQLite for Room. Linking two SQLite
implementations under the same sqlite3_* names can bind Rust's SQLCipher calls to the
wrong library. Rewrite *symbol table names only*, keeping names the same length so all
Mach-O offsets and relocations stay intact. Xcode ranlib rebuilds the archive index.
Android's JNI shared object and the original Rust archive are never modified.
"""

import struct
import sys
from pathlib import Path

ARCHIVE_MAGIC = b"!<arch>\n"
MACHO_MAGIC = b"\xcf\xfa\xed\xfe"  # arm64, little-endian, 64-bit
OLD = b"_sqlite3"
NEW = b"_mtcsql3"  # Equal length; handles both sqlite3_* and sqlite3OsInit.
REQUIRED_DEFINITIONS = {b"_sqlite3_key", b"_sqlite3_compileoption_used", b"_sqlite3_open_v2"}
REQUIRED_REFERENCES = {b"_sqlite3_key", b"_sqlite3_compileoption_used", b"_sqlite3_open_v2"}


class ArchiveError(ValueError):
    """Reject malformed or unexpected input instead of emitting an unsafe archive."""


def rename_macho_symbols(data: bytearray, start: int, end: int) -> tuple[set[bytes], set[bytes]]:
    if end - start < 32 or data[start:start + 4] != MACHO_MAGIC:
        raise ArchiveError("Expected a thin arm64 Mach-O object")
    if struct.unpack_from("<I", data, start + 4)[0] != 0x0100000C:
        raise ArchiveError("Unexpected Mach-O CPU (expected arm64)")
    if struct.unpack_from("<I", data, start + 12)[0] != 1:
        raise ArchiveError("Expected a relocatable Mach-O object")
    ncmds, sizeofcmds = struct.unpack_from("<II", data, start + 16)
    if sizeofcmds > end - start - 32:
        raise ArchiveError("Truncated Mach-O load commands")
    cursor = start + 32
    load_end = cursor + sizeofcmds
    symtab = None
    for _ in range(ncmds):
        if cursor + 8 > load_end:
            raise ArchiveError("Truncated Mach-O load command")
        cmd, cmdsize = struct.unpack_from("<II", data, cursor)
        if cmdsize < 8 or cursor + cmdsize > load_end:
            raise ArchiveError("Invalid Mach-O load command")
        if cmd == 2:  # LC_SYMTAB
            if symtab is not None or cmdsize < 24:
                raise ArchiveError("Invalid Mach-O symbol table command")
            symtab = struct.unpack_from("<IIII", data, cursor + 8)
        cursor += cmdsize
    if symtab is None:
        raise ArchiveError("Missing Mach-O symbol table")
    symoff, nsyms, stroff, strsize = symtab
    if symoff > end - start or nsyms > (end - start - symoff) // 16 or \
            stroff > end - start or strsize > end - start - stroff:
        raise ArchiveError("Truncated Mach-O symbol or string table")
    defined, referenced = set(), set()
    for index in range(nsyms):
        symbol = start + symoff + index * 16  # nlist_64
        strx, n_type = struct.unpack_from("<IB", data, symbol)
        if strx >= strsize:
            raise ArchiveError("Invalid Mach-O string table index")
        name_start = start + stroff + strx
        name_end = data.find(b"\0", name_start, start + stroff + strsize)
        if name_end < 0:
            raise ArchiveError("Unterminated Mach-O symbol name")
        name = bytes(data[name_start:name_end])
        if not name.startswith(OLD):
            continue
        if n_type & 0xE0 == 0 and (n_type & 0x0E) == 0x0E:  # N_SECT: bundled SQLCipher
            defined.add(name)
        elif n_type & 0xE0 == 0 and (n_type & 0x0E) == 0:  # N_UNDF: Rust SQLite FFI
            referenced.add(name)
        data[name_start:name_start + len(OLD)] = NEW
    return defined, referenced


def namespace_archive(source: Path, destination: Path) -> tuple[int, int]:
    if source.resolve() == destination.resolve():
        raise ArchiveError("Never overwrite the original Rust static archive")
    data = bytearray(source.read_bytes())
    if not data.startswith(ARCHIVE_MAGIC):
        raise ArchiveError("Expected a normal ar static archive")
    position = len(ARCHIVE_MAGIC)
    defined, referenced = set(), set()
    objects = 0
    while position < len(data):
        if len(data) - position < 60 or data[position + 58:position + 60] != b"`\n":
            raise ArchiveError("Invalid ar member header")
        try:
            size = int(data[position + 48:position + 58].strip())
        except ValueError as error:
            raise ArchiveError("Invalid ar member length") from error
        name = bytes(data[position:position + 16]).strip()
        body = position + 60
        end = body + size
        if size < 0 or end > len(data):
            raise ArchiveError("Truncated ar member")
        # BSD extended names occupy the first N bytes of the member body.
        if name.startswith(b"#1/"):
            try:
                body += int(name[3:])
            except ValueError as error:
                raise ArchiveError("Invalid extended ar name") from error
            if body > end:
                raise ArchiveError("Invalid extended ar member")
        if data[body:body + 4] == MACHO_MAGIC:
            object_defs, object_refs = rename_macho_symbols(data, body, end)
            defined.update(object_defs)
            referenced.update(object_refs)
            objects += 1
        position = end + (size % 2)
    if position != len(data):
        raise ArchiveError("Invalid ar member alignment")
    if not REQUIRED_DEFINITIONS <= defined or not REQUIRED_REFERENCES <= referenced:
        raise ArchiveError(
            "Vendored SQLCipher definitions or Rust references missing from static archive; "
            "do not link against the system SQLite"
        )
    destination.parent.mkdir(parents=True, exist_ok=True)
    destination.write_bytes(data)
    return objects, len(defined)


def main() -> None:
    if len(sys.argv) != 3:
        raise SystemExit(f"Usage: {sys.argv[0]} <original-Rust.a> <namespaced-iOS.a>")
    source, destination = map(Path, sys.argv[1:])
    try:
        objects, symbols = namespace_archive(source, destination)
    except (OSError, ArchiveError) as error:
        if destination.resolve() != source.resolve():
            destination.unlink(missing_ok=True)
        raise SystemExit(f"iOS SQLCipher isolation: {error}") from error
    print(f"Isolated {symbols} SQLCipher symbols in {objects} Mach-O objects: {destination}")
    print("Rebuild the archive index with Xcode ranlib before linking.")


if __name__ == "__main__":
    main()
