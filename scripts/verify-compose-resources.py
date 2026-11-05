#!/usr/bin/env python3
"""Check Compose 1.12.x value resources against generated accessors and an iOS app.

Run without arguments to validate source XML. After a local Xcode build, pass --bundle
/path/to/MetoChat.app to detect stale or damaged .cvr files before launching the app.
This is a local diagnostic, not an iOS runtime test or a CI step.
"""

from __future__ import annotations

import argparse
import base64
import binascii
import re
import sys
from dataclasses import dataclass
from pathlib import Path

from xml.etree import ElementTree as ET


ROOT = Path(__file__).resolve().parents[1]
GENERATED = Path("build/generated/compose/resourceGenerator")
IOS_SOURCE_SETS = {
    "commonMain", "nativeMain", "appleMain", "iosMain", "skikoMain",
    "iosSimulatorArm64Main", "iosArm64Main",
}
TYPE_NAMES = {"string": "string", "string-array": "string-array", "plurals": "plurals"}
ACCESSOR_TYPES = {
    "StringResource": "string",
    "StringArrayResource": "string-array",
    "PluralStringResource": "plurals",
}
MD_RE = re.compile(r'private const val MD(?:\s*:\s*String)?\s*=\s*"([^"]+)"')
DECL_RE = re.compile(
    r'\b(StringResource|StringArrayResource|PluralStringResource)\(\s*'
    r'"(string|string-array|plurals):([^"]+)"\s*,\s*"([^"]+)"\s*,\s*setOf\(',
    re.DOTALL,
)
ITEM_RE = re.compile(
    r'\bResourceItem\(\s*setOf\(.*?\)\s*,\s*"\$\{MD\}([^"]+\.cvr)"\s*,'
    r'\s*(\d+)L?\s*,\s*(\d+)L?\s*\)',
    re.DOTALL,
)
SPECIAL_RE = re.compile(r"\\u[a-fA-F0-9]{4}|\\n|\\t")
DOUBLE_SLASH_RE = re.compile(r"\\\\")


@dataclass(frozen=True)
class SourceFile:
    xml: Path
    module: Path
    source_set: str
    relative: Path
    encoded: bytes
    records: frozenset[tuple[str, str]]


@dataclass(frozen=True)
class AccessorItem:
    relative: Path  # Relative to the Compose resources root in the iOS bundle.
    type: str
    key: str
    offset: int
    size: int
    file: Path


def text_content(node: ET.Element) -> str:
    return "".join(node.itertext())


def handle_special_characters(value: str) -> str:
    """Mirror Compose's XmlValuesConverterTask.handleSpecialCharacters."""
    escaped_backslashes = {match.start() for match in DOUBLE_SLASH_RE.finditer(value)}

    def replace(match: re.Match[str]) -> str:
        if match.start() - 1 in escaped_backslashes:
            return match.group()
        if match.group() == r"\n":
            return "\n"
        if match.group() == r"\t":
            return "\t"
        return chr(int(match.group()[2:], 16))

    value = SPECIAL_RE.sub(replace, value).replace("\\\\", "\\")
    # Java combines adjacent UTF-16 surrogate escapes before encoding to UTF-8.
    return value.encode("utf-16", "surrogatepass").decode("utf-16")


def encoded_string(value: str) -> str:
    return base64.b64encode(handle_special_characters(value).encode("utf-8")).decode("ascii")


def source_file(xml: Path) -> SourceFile:
    root = ET.parse(xml).getroot()
    if root.tag != "resources":
        raise ValueError(f"{xml}: expected <resources> root")

    records: list[str] = []
    seen: set[tuple[str, str]] = set()
    for node in root:
        if not node.attrib:  # Compose's converter skips nodes without attributes.
            continue
        kind = TYPE_NAMES.get(node.tag)
        if kind is None:
            raise ValueError(f"{xml}: unsupported value resource type {node.tag!r}")
        key = node.get("name")
        if not key or "|" in key or "\n" in key:
            raise ValueError(f"{xml}: missing or invalid resource name {key!r}")
        if (kind, key) in seen:
            raise ValueError(f"{xml}: duplicate {kind}:{key}")
        seen.add((kind, key))
        if kind == "string":
            payload = encoded_string(text_content(node))
        elif kind == "string-array":
            payload = ",".join(encoded_string(text_content(item)) for item in node if item.tag == "item")
        else:
            payload = ",".join(
                f"{item.attrib['quantity'].upper()}:{encoded_string(text_content(item))}"
                for item in node if item.tag == "item"
            )
        records.append(f"{kind}|{key}|{payload}")

    encoded = ("version:0\n" + "".join(record + "\n" for record in sorted(records))).encode("utf-8")
    source_set = xml.parents[2].name
    return SourceFile(
        xml=xml,
        module=xml.parents[4],
        source_set=source_set,
        relative=Path(xml.parent.name) / f"{xml.stem}.{source_set}.cvr",
        encoded=encoded,
        records=frozenset(seen),
    )


def decode_payload(kind: str, data: bytes) -> None:
    if kind == "string":
        values = [data]
    elif kind == "string-array":
        values = data.split(b",") if data else []
    else:
        values = []
        for item in data.split(b",") if data else []:
            category, separator, value = item.partition(b":")
            if not separator or not category:
                raise ValueError("invalid plural category")
            values.append(value)
    for value in values:
        try:
            decoded = base64.b64decode(value, validate=True)
            if base64.b64encode(decoded) != value:
                raise ValueError("non-canonical Base64 padding")
            decoded.decode("utf-8")
        except (binascii.Error, UnicodeError) as error:
            raise ValueError(f"invalid Base64/UTF-8: {error}") from error


def resource_identifier(key: str) -> str:
    """Match Compose's asUnderscoredIdentifier for XML resource names."""
    name = key.replace("-", "_")
    return "_" + name if name and name[0].isdigit() else name


def check_record(data: bytes, item: AccessorItem) -> str | None:
    if item.offset < 0 or item.size < 0 or item.offset + item.size > len(data):
        return "offset/size outside the .cvr file"
    record = data[item.offset:item.offset + item.size]
    parts = record.split(b"|")
    if len(parts) != 3:
        return "offset/size does not select a whole value record"
    try:
        kind, key = (part.decode("utf-8") for part in parts[:2])
    except UnicodeError:
        return "offset/size selects an invalid record header"
    if kind != item.type or resource_identifier(key) != item.key:
        return f"offset/size selects {kind}:{key} instead of {item.type}:{item.key}"
    try:
        decode_payload(kind, parts[2])
    except ValueError as error:
        return str(error)
    return None


def accessors(module: Path, source_set: str) -> list[AccessorItem]:
    folder = module / GENERATED / "kotlin" / f"{source_set}ResourceAccessors"
    files = sorted(folder.rglob("*.kt"))
    if not files:
        raise ValueError(f"{folder}: no generated accessors; build the iOS app first")
    result: list[AccessorItem] = []
    for file in files:
        content = file.read_text(encoding="utf-8")
        declarations = list(DECL_RE.finditer(content))
        if not declarations:
            continue  # e.g. a drawable or font accessor.
        module_dir = MD_RE.search(content)
        if not module_dir:
            raise ValueError(f"{file}: missing Compose module resource path")
        for index, declaration in enumerate(declarations):
            end = declarations[index + 1].start() if index + 1 < len(declarations) else len(content)
            section = content[declaration.end():end]
            kind = declaration.group(2)
            key = declaration.group(4).replace("${'$'}", "$")
            declared_id = declaration.group(3).replace("${'$'}", "$")
            if ACCESSOR_TYPES[declaration.group(1)] != kind or declared_id != key:
                raise ValueError(f"{file}: inconsistent resource declaration for {kind}:{key}")
            found = list(ITEM_RE.finditer(section))
            if not found:
                raise ValueError(f"{file}: cannot read generated items for {kind}:{key}")
            for match in found:
                relative = Path(module_dir.group(1)) / match.group(1)
                if relative.is_absolute() or ".." in relative.parts:
                    raise ValueError(f"{file}: invalid generated resource path {relative}")
                result.append(AccessorItem(relative, kind, key, int(match.group(2)), int(match.group(3)), file))
    return result


def bundle_resource_roots(bundle: Path) -> list[Path]:
    # Compose 1.12.x checks Frameworks/*.framework/composeResources first, then
    # falls back to <app>/compose-resources for static frameworks (this project).
    framework_roots = sorted(
        framework for framework in (bundle / "Frameworks").glob("*.framework")
        if (framework / "composeResources").is_dir()
    )
    return framework_roots or [bundle / "compose-resources"]


def first_difference(expected: bytes, actual: bytes) -> str:
    expected_lines = expected.splitlines()
    actual_lines = actual.splitlines()
    for index in range(max(len(expected_lines), len(actual_lines))):
        before = expected_lines[index] if index < len(expected_lines) else b""
        after = actual_lines[index] if index < len(actual_lines) else b""
        if before != after:
            header = before.split(b"|", 2)[:2]
            label = ":".join(part.decode("utf-8", "replace") for part in header)
            return f"record {index + 1} ({label}) differs from source XML"
    return "file bytes differ from source XML"


def verify(repo: Path, bundle: Path | None = None, target: str = "simulator") -> tuple[int, list[str]]:
    errors: list[str] = []
    source_files: list[SourceFile] = []
    for xml in sorted(repo.glob("**/src/*/composeResources/values*/*.xml")):
        try:
            source_files.append(source_file(xml))
        except (ET.ParseError, ValueError, KeyError, UnicodeError) as error:
            errors.append(f"{xml}: {error}")
    if not source_files:
        errors.append(f"{repo}: no Compose value XML files found")
    count = sum(len(source.records) for source in source_files)
    if bundle is None or errors:
        return count, errors
    if not bundle.is_dir():
        return count, [f"{bundle}: iOS .app directory not found"]

    allowed = IOS_SOURCE_SETS - ({"iosArm64Main"} if target == "simulator" else {"iosSimulatorArm64Main"})
    roots = bundle_resource_roots(bundle)
    generated: dict[tuple[Path, str], list[AccessorItem]] = {}
    for source in source_files:
        if source.source_set not in allowed:
            continue
        module_key = (source.module, source.source_set)
        if module_key not in generated:
            try:
                generated[module_key] = accessors(*module_key)
            except (OSError, ValueError) as error:
                errors.append(str(error))
                generated[module_key] = []
        items = [item for item in generated[module_key] if item.relative.parts[-2:] == source.relative.parts]
        if not items:
            errors.append(f"{source.xml}: no generated accessor points to this .cvr file")
            continue
        found = {(item.type, item.key) for item in items}
        expected = {(kind, resource_identifier(key)) for kind, key in source.records}
        if found != expected:
            errors.append(f"{source.xml}: generated accessor keys differ from source XML: "
                          f"missing={sorted(expected - found)}, extra={sorted(found - expected)}")

        prepared = source.module / GENERATED / "preparedResources" / source.source_set / "composeResources" / source.relative
        destinations = [("prepared", prepared)] + [
            ("iOS bundle", root / item.relative)
            for root in roots for item in items[:1]
        ]
        for label, path in destinations:
            try:
                data = path.read_bytes()
            except OSError as error:
                errors.append(f"{path}: {label} .cvr missing/unreadable: {error}")
                continue
            if data != source.encoded:
                errors.append(f"{path}: {label} {first_difference(source.encoded, data)}")
            for item in items:
                problem = check_record(data, item)
                if problem:
                    errors.append(f"{path}: {item.type}:{item.key} ({item.file.name}) {problem}")
    return count, errors


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--bundle", type=Path, help="Built iOS MetoChat.app directory (optional)")
    parser.add_argument("--target", choices=("simulator", "device"), default="simulator")
    args = parser.parse_args()
    count, errors = verify(ROOT, args.bundle, args.target)
    if errors:
        for error in errors[:20]:
            print(f"FAIL: {error}", file=sys.stderr)
        if len(errors) > 20:
            print(f"... and {len(errors) - 20} more errors", file=sys.stderr)
        return 1
    if args.bundle:
        print(f"OK: {count} XML values; generated accessors and packaged iOS .cvr files match.")
    else:
        print(f"OK: {count} XML values. No iOS bundle checked (pass --bundle after Xcode build).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
