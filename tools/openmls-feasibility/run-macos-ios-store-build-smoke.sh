#!/usr/bin/env bash
# Manual iOS *compile/link* smoke for the isolated SQLCipher + OpenMLS store ABI.
# Builds a device and host-architecture simulator static library, then links a Swift caller.
# Does NOT run on an iOS device/simulator or link the MetoChat app; no CI or code signing.
set -euo pipefail

if [[ "$(uname -s)" != "Darwin" ]]; then
    echo "The iOS store build probe requires macOS with full Xcode" >&2
    exit 1
fi
for tool in cargo rustc xcrun; do
    if ! command -v "$tool" >/dev/null 2>&1; then
        echo "Required tool is missing: $tool" >&2
        exit 1
    fi
done
if ! xcrun --sdk iphoneos --show-sdk-path >/dev/null 2>&1 ||
   ! xcrun --sdk iphonesimulator --show-sdk-path >/dev/null 2>&1; then
    echo "The iPhoneOS and iPhoneSimulator SDKs are required; select a full Xcode installation" >&2
    exit 1
fi

# Match iosApp's minimum deployment version, not the macOS host or Xcode's default.
deployment="18.2"
if [[ "$(uname -m)" == "arm64" ]]; then
    simulator_target="aarch64-apple-ios-sim"
    simulator_swift_target="arm64-apple-ios${deployment}-simulator"
elif [[ "$(uname -m)" == "x86_64" ]]; then
    simulator_target="x86_64-apple-ios"
    simulator_swift_target="x86_64-apple-ios${deployment}-simulator"
else
    echo "Unsupported macOS host architecture for the iOS simulator probe" >&2
    exit 1
fi
device_target="aarch64-apple-ios"
device_swift_target="arm64-apple-ios${deployment}"

# rustup is not required when an alternate Rust distribution already ships these targets.
# Check the active rustc's target stdlibs, not an unrelated rustup installation's target list.
sysroot="$(rustc --print sysroot)"
missing_targets=()
for target in "$simulator_target" "$device_target"; do
    target_libdir="$(rustc --print target-libdir --target "$target" 2>/dev/null || true)"
    if [[ -z "$target_libdir" ]] ||
       ! compgen -G "$target_libdir/libstd-*.rlib" >/dev/null; then
        missing_targets+=("$target")
    fi
done
if (( ${#missing_targets[@]} != 0 )); then
    echo "The active rustc has no standard library for these iOS targets:" >&2
    printf '  %s\n' "${missing_targets[@]}" >&2
    echo "Active rustc sysroot: $sysroot" >&2
    if command -v rustup >/dev/null 2>&1 && [[ "$sysroot" == *"/.rustup/toolchains/"* ]]; then
        echo "Install manually for this toolchain: rustup target add ${missing_targets[*]}" >&2
    else
        echo "Use a Rust toolchain that supplies those targets (for example rustup with matching cargo/rustc)." >&2
        echo "Do not mix target libraries from another compiler installation. No targets were installed." >&2
    fi
    exit 1
fi

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
probe="$root/tools/openmls-feasibility"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

build_and_link() {
    local sdk="$1" rust_target="$2" swift_target="$3" output="$4"
    local sdk_root
    sdk_root="$(xcrun --sdk "$sdk" --show-sdk-path)"
    echo "Building the encrypted OpenMLS store probe for $rust_target"
    # The iOS probe needs a staticlib, not the macOS host's optional cdylib output.
    SDKROOT="$sdk_root" IPHONEOS_DEPLOYMENT_TARGET="$deployment" \
        cargo rustc --release --manifest-path "$probe/Cargo.toml" --lib \
        --features experimental-sqlcipher --target "$rust_target" -- --crate-type staticlib
    local library="$probe/target/$rust_target/release/libmetochat_openmls_feasibility.a"
    if [[ ! -s "$library" ]]; then
        echo "The iOS OpenMLS static library is missing for $rust_target" >&2
        return 1
    fi
    echo "Linking a Swift caller against the $rust_target static library (not running it)"
    xcrun --sdk "$sdk" swiftc -target "$swift_target" -sdk "$sdk_root" \
        -import-objc-header "$probe/include/metochat_openmls_store_probe.h" \
        "$probe/tests/store_probe.swift" "$library" \
        -Xlinker -framework -Xlinker Security \
        -Xlinker -framework -Xlinker CoreFoundation \
        -Xlinker -lresolv -Xlinker -liconv \
        -o "$work/$output"
    if [[ ! -s "$work/$output" ]]; then
        echo "The iOS Swift link output is missing for $rust_target" >&2
        return 1
    fi
}

build_and_link iphonesimulator "$simulator_target" "$simulator_swift_target" store-probe-simulator
build_and_link iphoneos "$device_target" "$device_swift_target" store-probe-device
echo "OpenMLS SQLCipher iOS simulator and device compile/link smoke passed (not executed)"
