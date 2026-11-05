#!/usr/bin/env python3
"""Reject APK inputs missing the current Rust MLS and JNI exports (no NDK needed).

Run by Android's preBuild, not by the app. A symbol check cannot prove its implementation is
correct or that an already-installed APK was replaced; the runtime exact-version check remains.
"""

import argparse
import struct
import sys
from pathlib import Path
from typing import Optional


REPO = Path(__file__).resolve().parents[1]
JNI = b"Java_com_metoly_metochat_core_data_e2ee_MlsNativeJni_operationSetVersion"
RUST = b"metochat_mls_v2_operation_set_version"
ARCHITECTURES = {"arm64-v8a": 183, "armeabi-v7a": 40, "x86_64": 62, "x86": 3}


class InvalidNativeLibrary(ValueError):
    pass


def exported_symbols(path: Path, machine: int) -> set[bytes]:
    """Read defined, externally visible ELF dynamic symbols, not debug-only/undefined strings."""
    data = path.read_bytes()
    if len(data) < 52 or data[:4] != b"\x7fELF" or data[4] not in (1, 2) or data[5] != 1:
        raise InvalidNativeLibrary(f"{path.name}: not an Android little-endian ELF library")
    is_64 = data[4] == 2
    if struct.unpack_from("<H", data, 16)[0] != 3 or struct.unpack_from("<H", data, 18)[0] != machine:
        raise InvalidNativeLibrary(f"{path.name}: wrong ELF type or Android architecture")
    offset, entry_size, count = (
        struct.unpack_from("<Q", data, 40)[0], *struct.unpack_from("<HH", data, 58)
    ) if is_64 else (
        struct.unpack_from("<I", data, 32)[0], *struct.unpack_from("<HH", data, 46)
    )
    section_format = "<IIQQQQIIQQ" if is_64 else "<IIIIIIIIII"
    if not 0 < count <= 8192 or entry_size < struct.calcsize(section_format) or \
            offset + entry_size * count > len(data):
        raise InvalidNativeLibrary(f"{path.name}: invalid ELF section table")
    sections = [struct.unpack_from(section_format, data, offset + index * entry_size)
                for index in range(count)]
    exports: set[bytes] = set()
    symbol_format = "<IBBHQQ" if is_64 else "<IIIBBH"
    symbol_size = struct.calcsize(symbol_format)
    for section in sections:
        if section[1] != 11:  # SHT_DYNSYM, not SHT_SYMTAB/debug strings.
            continue
        start, size, link, stride = section[4], section[5], section[6], section[9]
        if link >= count or stride < symbol_size or size % stride or start + size > len(data):
            raise InvalidNativeLibrary(f"{path.name}: invalid dynamic symbol table")
        string_section = sections[link]
        strings_start, strings_size = string_section[4], string_section[5]
        if string_section[1] != 3 or strings_start + strings_size > len(data):
            raise InvalidNativeLibrary(f"{path.name}: invalid dynamic string table")
        strings = data[strings_start:strings_start + strings_size]
        for entry in range(start, start + size, stride):
            symbol = struct.unpack_from(symbol_format, data, entry)
            name, info, visibility, defined = (symbol[0], symbol[1], symbol[2], symbol[3]) \
                if is_64 else (symbol[0], symbol[3], symbol[4], symbol[5])
            if (name >= len(strings) or defined == 0 or info >> 4 not in (1, 2) or
                    visibility & 3 not in (0, 3)):
                continue
            end = strings.find(b"\x00", name)
            if end < 0:
                raise InvalidNativeLibrary(f"{path.name}: unterminated dynamic symbol")
            exports.add(strings[name:end])
    return exports


def verify(root: Path, only_abi: Optional[str] = None) -> list[str]:
    library_root = root / "core/data/src/androidMain/jniLibs"
    selected = [abi for abi in ARCHITECTURES if (only_abi is None or abi == only_abi) and
                (library_root / abi).is_dir()]
    if not selected:
        raise InvalidNativeLibrary("no Android MLS native libraries were packaged")
    for abi in selected:
        folder = library_root / abi
        for name, symbol in (("libmetochat_mls_native.so", RUST),
                             ("libmetochat_mls_jni.so", JNI)):
            path = folder / name
            if not path.is_file() or symbol not in exported_symbols(path, ARCHITECTURES[abi]):
                raise InvalidNativeLibrary(f"{abi}/{name}: missing current MLS export")
    return selected


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=REPO)
    parser.add_argument("--abi", choices=ARCHITECTURES)
    args = parser.parse_args()
    try:
        selected = verify(args.root, args.abi)
    except (InvalidNativeLibrary, OSError, struct.error) as error:
        print(f"Android MLS native packaging is incompatible: {error}. "
              "Run scripts/build-android-mls-native.sh for the target ABI and rebuild the APK. "
              "Do not uninstall the app or delete its MLS data.", file=sys.stderr)
        return 1
    print("Verified Android MLS native exports for " + ", ".join(selected))
    return 0


if __name__ == "__main__":
    sys.exit(main())
