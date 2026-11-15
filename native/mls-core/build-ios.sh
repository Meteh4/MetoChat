#!/usr/bin/env bash
set -euo pipefail

# Build the pinned Rust MLS core for iOS device and simulator, generate UniFFI Swift/C headers,
# and package the static libraries as an XCFramework. This script is owner-run on macOS/Xcode.
SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd -- "$SCRIPT_DIR/../.." && pwd)"
cd "$SCRIPT_DIR"

fail() {
  printf 'FAIL: %s\n' "$*" >&2
  exit 1
}

[[ "$(uname -s)" == Darwin ]] || fail "iOS XCFramework builds require macOS; found $(uname -s)"
[[ -f Cargo.toml && -f Cargo.lock ]] || fail "run this script from a complete native/mls-core checkout"
command -v rustup >/dev/null 2>&1 || fail "rustup not found; install the pinned Rust toolchain"
command -v xcodebuild >/dev/null 2>&1 || fail "xcodebuild not found; install/select Xcode"
command -v lipo >/dev/null 2>&1 || fail "lipo not found; install/select Xcode command-line tools"

RUST_TOOLCHAIN=1.91.0
toolchain_cargo="$(rustup which --toolchain "$RUST_TOOLCHAIN" cargo 2>/dev/null)" || \
  fail "Rustup toolchain $RUST_TOOLCHAIN is not installed"
toolchain_bin="$(dirname "$toolchain_cargo")"
export RUSTUP_TOOLCHAIN="$RUST_TOOLCHAIN"
export PATH="$toolchain_bin:$PATH"
cargo() { rustup run "$RUST_TOOLCHAIN" cargo "$@"; }

cargo_version="$(cargo --version 2>/dev/null)" || fail "Cargo $RUST_TOOLCHAIN is unavailable"
case "$cargo_version" in
  "cargo 1.91.0 "*) ;;
  *) fail "expected Cargo 1.91.0; got $cargo_version" ;;
esac

for tool in aarch64-apple-ios aarch64-apple-ios-sim x86_64-apple-ios; do
  rustup target add --toolchain "$RUST_TOOLCHAIN" "$tool"
done

# Keep scratch output in Cargo's ignored target tree. Do not touch generated artifacts elsewhere.
stamp="$(date -u +%Y%m%dT%H%M%SZ)"
staging="$SCRIPT_DIR/target/ios-xcframework-staging-$stamp-$$"
output="$SCRIPT_DIR/target/ios-xcframework-$stamp"
mkdir -p "$staging/bindings/swift" "$staging/bindings/headers" "$staging/device" "$staging/simulator"
trap 'rm -rf "$staging"' EXIT

build_staticlib() {
  local target="$1"
  printf '\n== Rust static library: %s ==\n' "$target"
  cargo rustc --locked --lib --release --target "$target" --crate-type staticlib
  local library="$SCRIPT_DIR/target/$target/release/libmetochat_mls_core.a"
  [[ -s "$library" ]] || fail "Cargo did not produce $library"
  printf '%s\n' "$library"
}

printf 'Pinned toolchain: %s\nCargo: %s\nDeployment target: %s\n' \
  "$RUST_TOOLCHAIN" "$cargo_version" "${IPHONEOS_DEPLOYMENT_TARGET:-18.2 (project floor)}"

device_library="$(build_staticlib aarch64-apple-ios | tail -n 1)"
simulator_arm64_library="$(build_staticlib aarch64-apple-ios-sim | tail -n 1)"
simulator_x86_64_library="$(build_staticlib x86_64-apple-ios | tail -n 1)"

cp "$device_library" "$staging/device/libmetochat_mls_core.a"
lipo -create "$simulator_arm64_library" "$simulator_x86_64_library" \
  -output "$staging/simulator/libmetochat_mls_core.a"

printf '\n== Generate UniFFI Swift bindings and XCFramework headers ==\n'
cargo run --locked --features bindgen --bin uniffi-bindgen-swift -- \
  "$device_library" "$staging/bindings/swift" --swift-sources
cargo run --locked --features bindgen --bin uniffi-bindgen-swift -- \
  "$device_library" "$staging/bindings/headers" \
  --headers --modulemap \
  --module-name metochat_mls_coreFFI \
  --modulemap-filename module.modulemap

find "$staging/bindings/swift" -maxdepth 1 -name '*.swift' -print -quit | grep -q . || \
  fail "UniFFI Swift source generation produced no .swift file"
find "$staging/bindings/headers" -maxdepth 1 -name '*.h' -print -quit | grep -q . || \
  fail "UniFFI FFI header generation produced no .h file"
[[ -s "$staging/bindings/headers/module.modulemap" ]] || \
  fail "UniFFI Clang module.modulemap was not generated"
grep -q '^module metochat_mls_coreFFI {' "$staging/bindings/headers/module.modulemap" || \
  fail "module.modulemap must declare a plain metochat_mls_coreFFI module for the static-library XCFramework"
# The iOS target runs a real byte/error boundary probe during bootstrap. Fail here if a stale
# generated library/binding pair does not contain the recovery-state records and typed error that
# probe references; otherwise Xcode can appear linked while the acceptance surface is missing.
grep -R -q 'MlsRecoveryStateReader' "$staging/bindings/swift" || \
  fail "generated Swift bindings do not contain MlsRecoveryStateReader"
grep -R -q 'MlsRecoveryStateSnapshot' "$staging/bindings/swift" || \
  fail "generated Swift bindings do not contain MlsRecoveryStateSnapshot"
grep -R -q 'MlsRecoveryStateError' "$staging/bindings/swift" || \
  fail "generated Swift bindings do not contain MlsRecoveryStateError"

printf '\n== Package device and universal simulator slices ==\n'
xcodebuild -create-xcframework \
  -library "$staging/device/libmetochat_mls_core.a" \
  -headers "$staging/bindings/headers" \
  -library "$staging/simulator/libmetochat_mls_core.a" \
  -headers "$staging/bindings/headers" \
  -output "$staging/MetoChatMlsCore.xcframework"

mkdir -p "$(dirname "$output")"
mv "$staging/MetoChatMlsCore.xcframework" "$output"

# Install only the generated iOS artifacts into stable, ignored paths consumed by the Xcode project.
app_framework="$REPO_ROOT/iosApp/Frameworks/MetoChatMlsCore.xcframework"
app_swift="$REPO_ROOT/iosApp/iosApp/Generated/MlsCore"
rm -rf "$app_framework" "$app_swift"
mkdir -p "$(dirname "$app_framework")" "$app_swift"
cp -R "$output" "$app_framework"
find "$staging/bindings/swift" -maxdepth 1 -name '*.swift' -exec cp {} "$app_swift/" \;
find "$app_swift" -maxdepth 1 -name '*.swift' -print -quit | grep -q . || \
  fail "no generated Swift source was installed under $app_swift"

printf '\nPASS: iOS Rust/UniFFI artifacts built and installed locally.\n'
printf 'XCFramework: %s\n' "$app_framework"
printf 'Generated Swift bindings: %s\n' "$app_swift"
printf 'Timestamped build artifact: %s\n' "$output"
printf 'The XCFramework and generated Swift source are ignored local build artifacts, not committed.\n'
printf 'This build does not by itself prove iOS runtime initialization.\n'
