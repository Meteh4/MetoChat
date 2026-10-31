#!/usr/bin/env bash
# Manual macOS C/Swift host smoke for a disposable owner-bound SQLCipher MLS store.
# Not an iOS build, a device keystore, or an app link; never use real user files or keys.
set -euo pipefail

if [[ "$(uname -s)" != "Darwin" ]]; then
    echo "The encrypted-store host probe requires macOS" >&2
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
cargo build --release --manifest-path "$probe/Cargo.toml" --lib --features experimental-sqlcipher
lib_dir="$probe/target/release"
if [[ ! -s "$lib_dir/libmetochat_openmls_feasibility.dylib" ]]; then
    echo "The encrypted OpenMLS host library is missing" >&2
    exit 1
fi
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
clang -std=c11 -Wall -Wextra -Werror \
    -I "$probe/include" "$probe/tests/store_probe.c" \
    -L "$lib_dir" -lmetochat_openmls_feasibility \
    -Wl,-rpath,"$lib_dir" -o "$work/store-probe-c"
swiftc -import-objc-header "$probe/include/metochat_openmls_store_probe.h" \
    "$probe/tests/store_probe.swift" \
    -L "$lib_dir" -lmetochat_openmls_feasibility \
    -Xlinker -rpath -Xlinker "$lib_dir" -o "$work/store-probe-swift"
"$work/store-probe-c"
"$work/store-probe-swift"
