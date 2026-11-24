#!/usr/bin/env python3
"""P03-087: every exported UniFFI entry point must cross a `catch_unwind` boundary.

A Rust panic that unwinds into the JVM or Swift runtime aborts the app; the acceptance is that
an induced panic surfaces as a typed, payload-free error instead. This gate enumerates every
method in a `#[uniffi::export]` impl block and requires each one to either call one of the
crate's boundary helpers directly or delegate only to `crate::lifecycle` functions that do.

The single permitted exemption is an infallible constructor whose whole body is `Arc::new(Self
{ .. })`: it has no error type to map into and runs no code that can panic short of allocation
failure, which aborts regardless.

Figures pinned here:
  BOUNDARY_HELPERS     5  - ffi/recovery/outgoing/receive/lifecycle, each mapping panic to InternalFailure
  EXPORTED_METHODS    31  - methods in #[uniffi::export] impl blocks
  WRAPPED_METHODS     30  - methods that reach a boundary
  EXEMPT_CONSTRUCTORS  1  - infallible Arc::new(Self { .. }) constructors
  UNWIND_PROFILES      2  - Cargo dev/release profiles with panic = "unwind"
"""

from __future__ import annotations

import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
SRC = ROOT / "native/mls-core/src"
CARGO = ROOT / "native/mls-core/Cargo.toml"

BOUNDARY_HELPERS = 5
EXPORTED_METHODS = 31
WRAPPED_METHODS = 30
EXEMPT_CONSTRUCTORS = 1
UNWIND_PROFILES = 2

HELPERS = ("ffi_boundary", "recovery_boundary", "outgoing_boundary", "receive_boundary", "lifecycle_boundary")
BOUNDARY_CALL = re.compile(r"\b(?:" + "|".join(HELPERS) + r")\s*\(")

failures: list[str] = []


def balanced(text: str, open_index: int) -> int:
    """Index just past the brace that closes the one at `open_index`."""
    depth, i = 0, open_index
    while i < len(text):
        if text[i] == "{":
            depth += 1
        elif text[i] == "}":
            depth -= 1
            if depth == 0:
                return i + 1
        i += 1
    raise ValueError("unbalanced braces")


def strip_comments(text: str) -> str:
    text = re.sub(r"/\*.*?\*/", "", text, flags=re.S)
    return re.sub(r"//[^\n]*", "", text)


sources = {p.name: strip_comments(p.read_text(encoding="utf-8")) for p in sorted(SRC.glob("*.rs"))}
if not sources:
    print("FAIL: P03-087 FFI panic boundaries")
    print("  - no native sources found")
    sys.exit(1)

helper_defs = 0
for name in HELPERS:
    for text in sources.values():
        match = re.search(rf"fn {name}<T>\([^)]*\)[^{{]*\{{", text, re.S)
        if match:
            body = text[match.end() - 1 : balanced(text, match.end() - 1)]
            if "catch_unwind" in body and "InternalFailure" in body:
                helper_defs += 1
            break
if helper_defs != BOUNDARY_HELPERS:
    failures.append(
        f"boundary helpers mapping a panic to InternalFailure: measured {helper_defs}, pins {BOUNDARY_HELPERS}"
    )

lifecycle = sources.get("lifecycle.rs", "")
wrapped_lifecycle: set[str] = set()
for match in re.finditer(r"pub\(crate\) fn (\w+)\b[^{;]*\{", lifecycle):
    body = lifecycle[match.end() - 1 : balanced(lifecycle, match.end() - 1)]
    head = body[:600]
    if "lifecycle_boundary(" in head:
        wrapped_lifecycle.add(match.group(1))
# Thin dispatchers whose every path ends in a wrapped lifecycle function.
for match in re.finditer(r"pub\(crate\) fn (\w+)\b[^{;]*\{", lifecycle):
    name = match.group(1)
    if name in wrapped_lifecycle:
        continue
    body = lifecycle[match.end() - 1 : balanced(lifecycle, match.end() - 1)]
    called = set(re.findall(r"\b(\w+)\s*\(", body)) & {
        m.group(1) for m in re.finditer(r"pub\(crate\) fn (\w+)", lifecycle)
    }
    if called and called <= wrapped_lifecycle and "lifecycle_boundary" not in body:
        if len(body) < 1500:
            wrapped_lifecycle.add(name)

exported = wrapped = exempt = 0
unwrapped: list[str] = []
for file_name, text in sources.items():
    for block in re.finditer(r"#\[uniffi::export(?:\([^)]*\))?\]\s*impl\s+(\w+)\s*\{", text):
        impl_end = balanced(text, block.end() - 1)
        impl_body = text[block.end() : impl_end - 1]
        for method in re.finditer(r"\bpub fn (\w+)\s*(?:<[^>]*>)?\s*\(", impl_body):
            signature_end = impl_body.index("{", method.end())
            signature = impl_body[method.start() : signature_end]
            body = impl_body[signature_end : balanced(impl_body, signature_end)]
            exported += 1
            label = f"{file_name}:{block.group(1)}::{method.group(1)}"
            if BOUNDARY_CALL.search(body):
                wrapped += 1
                continue
            delegated = re.findall(r"crate::lifecycle::(\w+)\s*\(", body)
            if delegated and all(name in wrapped_lifecycle for name in delegated):
                wrapped += 1
                continue
            infallible = "Result<" not in signature and re.search(r"->\s*Arc<Self>", signature)
            only_construction = re.fullmatch(r"\{\s*Arc::new\(Self\s*\{[^{}]*\}\)\s*\}", body.strip())
            if infallible and only_construction:
                exempt += 1
                continue
            unwrapped.append(label)

for label in unwrapped:
    failures.append(f"exported method without a catch_unwind boundary: {label}")
if exported != EXPORTED_METHODS:
    failures.append(f"exported UniFFI methods: measured {exported}, pins {EXPORTED_METHODS}")
if wrapped != WRAPPED_METHODS:
    failures.append(f"methods reaching a boundary: measured {wrapped}, pins {WRAPPED_METHODS}")
if exempt != EXEMPT_CONSTRUCTORS:
    failures.append(f"exempt infallible constructors: measured {exempt}, pins {EXEMPT_CONSTRUCTORS}")

cargo = CARGO.read_text(encoding="utf-8") if CARGO.is_file() else ""
profiles = len(re.findall(r'(?ms)^\[profile\.(?:dev|release)\][^\[]*?^panic\s*=\s*"unwind"', cargo))
if profiles != UNWIND_PROFILES:
    failures.append(f'Cargo profiles with panic = "unwind": measured {profiles}, pins {UNWIND_PROFILES}')

if failures:
    print("FAIL: P03-087 FFI panic boundaries")
    for failure in failures:
        print(f"  - {failure}")
    sys.exit(1)

print(
    f"PASS: P03-087 FFI panic boundaries - {exported} exported methods, {wrapped} behind a boundary, "
    f"{exempt} infallible constructor exempt, {helper_defs} helpers, {profiles} unwind profiles"
)
