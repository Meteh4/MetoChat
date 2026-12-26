#!/usr/bin/env python3
"""P03-088: every value crossing the native MLS UniFFI boundary is inventoried and classified.

`docs/security/mls-ffi-crossing-inventory.md` lists each exported method, foreign callback and
record with its classification. This gate re-derives that surface from the Rust source and fails
when the tree and the inventory disagree, when a crossing uses a type outside the approved set, or
when the 34-byte fence-marker checks that keep `serialized_group_state` from carrying real group
state disappear.

Figures pinned here:
  EXPORTED_METHODS   31  - methods in #[uniffi::export] impl blocks
  FOREIGN_CALLBACKS   7  - methods on #[uniffi::export(rust, foreign)] traits
  RECORDS             3  - #[derive(uniffi::Record)] structs
"""

from __future__ import annotations

import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / "native/mls-core/src"
PAGE = ROOT / "docs/security/mls-ffi-crossing-inventory.md"

EXPORTED_METHODS = 31
FOREIGN_CALLBACKS = 7
RECORDS = 3

ALLOWED_TYPES = {
    "String",
    "Vec<u8>",
    "Vec<Vec<u8>>",
    "i64",
    "u32",
    "bool",
    "Arc<dyn MlsStorageBackendBridge>",
    "Arc<dyn MlsRecoveryStateBackend>",
}

failures: list[str] = []


def strip_comments(text: str) -> str:
    text = re.sub(r"/\*.*?\*/", "", text, flags=re.S)
    return re.sub(r"//[^\n]*", "", text)


def balanced(text: str, open_index: int) -> int:
    depth = 0
    for i in range(open_index, len(text)):
        if text[i] == "{":
            depth += 1
        elif text[i] == "}":
            depth -= 1
            if depth == 0:
                return i + 1
    raise ValueError("unbalanced braces")


def norm(value: str) -> str:
    return re.sub(r"\s+", " ", value).strip().rstrip(",").strip()


def split_params(params: str) -> list[str]:
    out, depth, current = [], 0, ""
    for ch in params:
        if ch == "<":
            depth += 1
        elif ch == ">":
            depth -= 1
        if ch == "," and depth == 0:
            out.append(current)
            current = ""
        else:
            current += ch
    out.append(current)
    return [norm(p) for p in out if norm(p)]


sources = {p.name: strip_comments(p.read_text(encoding="utf-8")) for p in sorted(SRC.glob("*.rs"))}
records: dict[str, list[tuple[str, str]]] = {}
errors: set[str] = set()
for text in sources.values():
    for match in re.finditer(r"#\[derive\(([^)]*)\)\]\s*pub (struct|enum) (\w+)", text):
        derives, kind, name = match.groups()
        if "uniffi::Error" in derives:
            errors.add(name)
        if "uniffi::Record" in derives and kind == "struct":
            body = text[match.end() : balanced(text, text.index("{", match.end()))]
            records[name] = [(f, norm(t)) for f, t in re.findall(r"pub (\w+):\s*([^,\n]+),", body)]

exports: dict[str, str] = {}
callbacks: dict[str, str] = {}
crossing_types: list[tuple[str, str]] = []
for text in sources.values():
    for block in re.finditer(r"#\[uniffi::export(\([^)]*\))?\]\s*(impl|pub trait)\s+(\w+)[^{]*\{", text):
        foreign = bool(block.group(1) and "foreign" in block.group(1))
        owner = block.group(3)
        body = text[block.end() : balanced(text, block.end() - 1) - 1]
        for method in re.finditer(r"\b(?:pub )?fn (\w+)\s*\(([^)]*)\)\s*(?:->\s*([^{;]+))?", body):
            name = f"{owner}::{method.group(1)}"
            returns = norm(method.group(3) or "()")
            (callbacks if foreign else exports)[name] = returns
            for param in split_params(method.group(2)):
                if param in ("&self", "self"):
                    continue
                crossing_types.append((name, norm(param.split(":", 1)[1])))
            inner = re.fullmatch(r"Result<(.+), (\w+)>", returns)
            if inner:
                if inner.group(2) not in errors:
                    failures.append(f"{name} returns an error type that is not a uniffi::Error: {inner.group(2)}")
                ok = inner.group(1)
            else:
                ok = returns
            ok = re.sub(r"^Option<(.+)>$", r"\1", ok)
            if ok not in ("()", "Arc<Self>") and ok not in records:
                crossing_types.append((name, ok))

for name, fields in records.items():
    for field, kind in fields:
        crossing_types.append((f"{name}.{field}", kind))
for where, kind in crossing_types:
    if kind not in ALLOWED_TYPES:
        failures.append(f"{where} crosses a type outside the approved set: {kind}")

page = PAGE.read_text(encoding="utf-8") if PAGE.is_file() else ""
if not page:
    failures.append("docs/security/mls-ffi-crossing-inventory.md is missing")


def table(heading: str) -> dict[str, str]:
    section = re.search(rf"## {re.escape(heading)}\n(.*?)(?:\n## |\Z)", page, re.S)
    rows: dict[str, str] = {}
    if section:
        for row in re.finditer(r"^\| `([\w:]+)` \| `([^`]+)` \|", section.group(1), re.M):
            rows[row.group(1)] = norm(row.group(2))
    return rows


for heading, actual in (
    ("Exported methods (Rust → host)", exports),
    ("Foreign callbacks (host implements, Rust calls)", callbacks),
):
    documented = table(heading)
    for name in sorted(set(actual) - set(documented)):
        failures.append(f"{name} crosses the FFI but is not classified in the inventory")
    for name in sorted(set(documented) - set(actual)):
        failures.append(f"the inventory lists {name}, which the tree no longer exports")
    for name in sorted(set(actual) & set(documented)):
        if actual[name] != documented[name]:
            failures.append(f"{name} returns `{actual[name]}` but the inventory says `{documented[name]}`")

record_section = re.search(r"## Records\n(.*?)(?:\n## |\Z)", page, re.S)
documented_records = {}
if record_section:
    for row in re.finditer(r"^\| `(\w+)` \| (.+) \|$", record_section.group(1), re.M):
        documented_records[row.group(1)] = re.findall(r"`(\w+)`", row.group(2))
for name, fields in records.items():
    if documented_records.get(name) != [f for f, _ in fields]:
        failures.append(f"record {name} fields {[f for f, _ in fields]} differ from the inventory")
for name in set(documented_records) - set(records):
    failures.append(f"the inventory lists record {name}, which the tree no longer defines")

if len(exports) != EXPORTED_METHODS:
    failures.append(f"exported methods: measured {len(exports)}, pins {EXPORTED_METHODS}")
if len(callbacks) != FOREIGN_CALLBACKS:
    failures.append(f"foreign callbacks: measured {len(callbacks)}, pins {FOREIGN_CALLBACKS}")
if len(records) != RECORDS:
    failures.append(f"records: measured {len(records)}, pins {RECORDS}")

send = sources.get("send.rs", "")
recovery = sources.get("recovery_state.rs", "")
if "serialized_group_state.0.len() != 2 + 32" not in send:
    failures.append("confirm_application_message no longer rejects anything but a 34-byte fence marker")
if not re.search(r"const STATE_DIGEST_BYTES: usize = 32;", recovery) or not re.search(
    r"serialized_state\.len\(\) != RECEIVE_FENCE_MARKER_BYTES", recovery
):
    failures.append("MlsRecoveryStateReader no longer pins the 34-byte fence marker")
if "fn the_outgoing_ffi_record_returns_no_provider_state_bytes" not in send:
    failures.append("the Rust test proving no provider record crosses in MlsNativeOutgoingResult is gone")
for marker in ("## Residual managed-copy limit", "P03-088 stays open"):
    if marker not in page:
        failures.append(f"the inventory page lost {marker!r}")

if failures:
    print("FAIL: P03-088 FFI crossing inventory")
    for failure in failures:
        print(f"  - {failure}")
    sys.exit(1)

print(
    f"PASS: P03-088 FFI crossing inventory - {len(exports)} exports, {len(callbacks)} callbacks, "
    f"{len(records)} records, every crossing type approved and classified (provider records cross only via callbacks)"
)
