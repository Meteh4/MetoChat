#!/usr/bin/env bash
# Offline regression for the manual iOS build script's Rust toolchain preflight.
# Fake tools make this runnable without macOS, Xcode, Cargo, or rustup; no app build occurs.
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
probe="$root/tools/openmls-feasibility/run-macos-ios-store-build-smoke.sh"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
mkdir -p "$work/bin" "$work/sysroot"

cat > "$work/bin/uname" <<'EOF'
#!/usr/bin/env bash
case "$1" in
    -s) echo Darwin ;;
    -m) echo arm64 ;;
    *) exit 1 ;;
esac
EOF
cat > "$work/bin/xcrun" <<'EOF'
#!/usr/bin/env bash
if [[ "$1" == "--sdk" && "$3" == "--show-sdk-path" ]]; then
    printf '/fake/%s.sdk\n' "$2"
else
    exit 1
fi
EOF
cat > "$work/bin/rustc" <<'EOF'
#!/usr/bin/env bash
if [[ "$1" == "--print" && "$2" == "sysroot" ]]; then
    printf '%s\n' "$FAKE_SYSROOT"
elif [[ "$1" == "--print" && "$2" == "target-libdir" && "$3" == "--target" ]]; then
    printf '%s/lib/rustlib/%s/lib\n' "$FAKE_SYSROOT" "$4"
else
    exit 1
fi
EOF
cat > "$work/bin/cargo" <<'EOF'
#!/usr/bin/env bash
echo 'Fake cargo build reached after iOS target checks' >&2
exit 91
EOF
chmod +x "$work/bin/"*

fake_path="$work/bin:/usr/bin:/bin"
if output="$(env PATH="$fake_path" FAKE_SYSROOT="$work/sysroot" bash "$probe" 2>&1)"; then
    echo "The preflight unexpectedly accepted missing target stdlibs" >&2
    exit 1
fi
if ! grep -q 'The active rustc has no standard library' <<< "$output" ||
   ! grep -q 'aarch64-apple-ios-sim' <<< "$output" ||
   ! grep -q 'aarch64-apple-ios' <<< "$output" ||
   grep -q 'Fake cargo build reached' <<< "$output"; then
    echo "Missing target libraries did not fail before invoking Cargo" >&2
    printf '%s\n' "$output" >&2
    exit 1
fi

for target in aarch64-apple-ios-sim aarch64-apple-ios; do
    mkdir -p "$work/sysroot/lib/rustlib/$target/lib"
    : > "$work/sysroot/lib/rustlib/$target/lib/libstd-fixture.rlib"
done
if output="$(env PATH="$fake_path" FAKE_SYSROOT="$work/sysroot" bash "$probe" 2>&1)"; then
    echo "Fake Cargo unexpectedly completed an iOS build" >&2
    exit 1
fi
if ! grep -q 'Fake cargo build reached after iOS target checks' <<< "$output" ||
   grep -q 'Required tool is missing: rustup' <<< "$output"; then
    echo "A non-rustup toolchain with target stdlibs did not pass the preflight" >&2
    printf '%s\n' "$output" >&2
    exit 1
fi

echo "iOS Rust target preflight regression passed without rustup"
