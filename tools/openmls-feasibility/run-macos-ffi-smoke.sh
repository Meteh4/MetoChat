#!/usr/bin/env bash
# Manual macOS host probe. Builds and invokes an isolated OpenMLS Rust library from C and Swift.
# This does not test Android/iOS packaging, persistent state, or any shipped MetoChat client.
set -euo pipefail

if [[ "$(uname -s)" != "Darwin" ]]; then
    echo "This smoke probe must run on macOS" >&2
    exit 1
fi
for tool in cargo clang swiftc; do
    if ! command -v "$tool" >/dev/null 2>&1; then
        echo "Required tool is missing: $tool" >&2
        exit 1
    fi
done

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
probe="$root/tools/openmls-feasibility"
cargo build --release --manifest-path "$probe/Cargo.toml" --lib

lib_dir="$probe/target/release"
if [[ ! -f "$lib_dir/libmetochat_openmls_feasibility.dylib" ]]; then
    echo "OpenMLS probe dynamic library is missing" >&2
    exit 1
fi
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
clang -std=c11 -Wall -Wextra -Werror \
    -I "$probe/include" "$probe/tests/native_probe.c" \
    -L "$lib_dir" -lmetochat_openmls_feasibility \
    -Wl,-rpath,"$lib_dir" -o "$work/probe-c"
swiftc -import-objc-header "$probe/include/metochat_openmls_probe.h" \
    "$probe/tests/native_probe.swift" \
    -L "$lib_dir" -lmetochat_openmls_feasibility \
    -Xlinker -rpath -Xlinker "$lib_dir" -o "$work/probe-swift"
"$work/probe-c"
"$work/probe-swift"
