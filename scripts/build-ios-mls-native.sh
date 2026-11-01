#!/usr/bin/env bash
# Manual product MLS/SQLCipher static archive build for the iOS app and simulator (no CI).
# Run from any directory: ./scripts/build-ios-mls-native.sh device|simulator|all
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
[[ "$(uname -s)" == Darwin ]] || { echo "An Xcode-equipped Mac is required." >&2; exit 1; }
for tool in xcrun rustup; do
    command -v "$tool" >/dev/null || { echo "Install Xcode and rustup (Rust 1.91+): missing $tool" >&2; exit 1; }
done
RUSTC_BIN="$(rustup which rustc)" || { echo "Select a rustup Rust toolchain (1.91+)." >&2; exit 1; }
CARGO_BIN="$(rustup which cargo)" || exit 1
export RUSTC="$RUSTC_BIN"
export PATH="$(dirname "$RUSTC_BIN"):$PATH"
export IPHONEOS_DEPLOYMENT_TARGET=18.2

build_one() {
    local target="$1" sdk="$2" min_flag="$3" triple="$4"
    local sdk_path clang ar ranlib env_target cc_env_target manifest library
    sdk_path="$(xcrun --sdk "$sdk" --show-sdk-path)"
    clang="$(xcrun --sdk "$sdk" --find clang)"
    ar="$(xcrun --sdk "$sdk" --find ar)"
    ranlib="$(xcrun --sdk "$sdk" --find ranlib)"
    if ! rustup target list --installed | grep -qx "$target"; then
        echo "Install the Rust target first: rustup target add $target" >&2
        exit 1
    fi
    env_target="$(echo "$target" | tr '[:lower:]-' '[:upper:]_')"
    cc_env_target="$(echo "$target" | tr '-' '_')"
    # cc, SQLCipher and vendored OpenSSL must agree on SDK, minimum iOS version and arch.
    # A target-specific CFLAGS is used rather than a host-wide override of cc's defaults.
    export SDKROOT="$sdk_path"
    export "CC_${cc_env_target}=$clang"
    export "AR_${cc_env_target}=$ar"
    export "RANLIB_${cc_env_target}=$ranlib"
    export "CFLAGS_${cc_env_target}=-target $triple -isysroot $sdk_path $min_flag"
    export "CARGO_TARGET_${env_target}_LINKER=$clang"
    export AR="$ar" RANLIB="$ranlib"
    manifest="$ROOT/core/mls-native/Cargo.toml"
    if [[ ! -f "$ROOT/core/mls-native/Cargo.lock" ]]; then
        echo "Creating a lockfile; audit the dependency/license inventory before release."
        "$CARGO_BIN" generate-lockfile --manifest-path "$manifest"
    fi
    "$CARGO_BIN" build --manifest-path "$manifest" --release --locked --target "$target"
    library="$ROOT/core/mls-native/target/$target/release/libmetochat_mls_native.a"
    [[ -s "$library" ]] || { echo "Missing MLS static archive: $library" >&2; exit 1; }
    echo "Built $library (local generated archive; do not commit it)."
}

case "${1:-all}" in
    device)    build_one aarch64-apple-ios iphoneos -miphoneos-version-min=18.2 arm64-apple-ios18.2 ;;
    simulator) build_one aarch64-apple-ios-sim iphonesimulator -mios-simulator-version-min=18.2 arm64-apple-ios18.2-simulator ;;
    all)
        build_one aarch64-apple-ios iphoneos -miphoneos-version-min=18.2 arm64-apple-ios18.2
        build_one aarch64-apple-ios-sim iphonesimulator -mios-simulator-version-min=18.2 arm64-apple-ios18.2-simulator ;;
    *) echo "Usage: $0 device|simulator|all" >&2; exit 1 ;;
esac
