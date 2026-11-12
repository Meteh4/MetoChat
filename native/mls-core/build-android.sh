#!/usr/bin/env bash
set -euo pipefail

# Build only the owner-approved Android ABI set: arm64 devices and x86_64 emulators.
SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd -- "$SCRIPT_DIR/../.." && pwd)"
cd "$SCRIPT_DIR"

fail() {
  printf 'FAIL: %s\n' "$*" >&2
  exit 1
}

command -v rustup >/dev/null 2>&1 || fail "rustup not found; install Rustup and Rust 1.91.0 first"
[[ -f Cargo.toml && -f Cargo.lock ]] || fail "run this script from a complete native/mls-core checkout"

RUST_TOOLCHAIN=1.91.0
# cargo-ndk spawns cargo/rustc child processes by name, so pin PATH as well as the outer command.
toolchain_cargo="$(rustup which --toolchain "$RUST_TOOLCHAIN" cargo 2>/dev/null)" || \
  fail "Rustup toolchain $RUST_TOOLCHAIN is not installed"
toolchain_bin="$(dirname "$toolchain_cargo")"
export RUSTUP_TOOLCHAIN="$RUST_TOOLCHAIN"
export PATH="$toolchain_bin:$PATH"
cargo() { rustup run "$RUST_TOOLCHAIN" cargo "$@"; }
rustc() { rustup run "$RUST_TOOLCHAIN" rustc "$@"; }

cargo_version="$(cargo --version 2>/dev/null)" || fail "Rustup toolchain $RUST_TOOLCHAIN is not installed"
rustc_version="$(rustc --version 2>/dev/null)" || fail "Rustc is unavailable from Rustup toolchain $RUST_TOOLCHAIN"
case "$cargo_version" in
  "cargo 1.91.0 "*) ;;
  *) fail "expected Cargo 1.91.0; got $cargo_version" ;;
esac
case "$rustc_version" in
  "rustc 1.91.0 "*) ;;
  *) fail "expected rustc 1.91.0; got $rustc_version" ;;
esac

ndk_version="$(cargo ndk --version 2>/dev/null)" || fail "cargo-ndk not found; install with: rustup run 1.91.0 cargo install cargo-ndk --version 4.1.2 --locked"
case "$ndk_version" in
  *4.1.2*) ;;
  *) fail "expected cargo-ndk 4.1.2; got $ndk_version" ;;
esac

rustup target add --toolchain "$RUST_TOOLCHAIN" aarch64-linux-android x86_64-linux-android

# Keep the minimum native platform aligned with android-minSdk (24) and produce ELF LOAD segments
# with 16 KiB alignment for current Android devices. The script independently checks that output.
export CARGO_NDK_PLATFORM=24
export RUSTFLAGS="${RUSTFLAGS:+$RUSTFLAGS }-C link-arg=-Wl,-z,max-page-size=16384"

staging="$SCRIPT_DIR/target/android-jniLibs.staging-$$"
mkdir -p "$staging"
trap 'rm -rf "$staging"' EXIT

printf 'Toolchain: %s\nCargo: %s\nRustc: %s\ncargo-ndk: %s\nABIs: arm64-v8a, x86_64\nAndroid API: %s\n' \
  "$RUST_TOOLCHAIN" "$cargo_version" "$rustc_version" "$ndk_version" "$CARGO_NDK_PLATFORM"
printf 'Building Rust MLS core for Android...\n'
cargo ndk -t arm64-v8a -t x86_64 -o "$staging" build --release --locked

case "$(uname -s)-$(uname -m)" in
  Darwin-arm64) ndk_host=darwin-arm64 ;;
  Darwin-x86_64) ndk_host=darwin-x86_64 ;;
  Linux-x86_64) ndk_host=linux-x86_64 ;;
  *) fail "unsupported NDK host for page-alignment audit: $(uname -s)-$(uname -m)" ;;
esac

# Ask cargo-ndk for its resolved sysroot so the audit uses the exact NDK it built against, including
# installations discovered through ANDROID_NDK_PATH, NDK_HOME, ANDROID_SDK_HOME, or default SDK paths.
ndk_env_json="$(cargo ndk-env --target arm64-v8a --json)" || fail "cargo-ndk could not resolve its NDK environment"
sysroot_path="$(printf '%s\n' "$ndk_env_json" | sed -n 's/.*"CARGO_NDK_SYSROOT_PATH": "\(.*\)".*/\1/p' | head -n 1)"
case "$sysroot_path" in
  */toolchains/llvm/prebuilt/*/sysroot) ndk_home="${sysroot_path%%/toolchains/llvm/prebuilt/*/sysroot}" ;;
  *) fail "could not derive NDK root from cargo-ndk sysroot: $sysroot_path" ;;
esac
[[ -x "$ndk_home/toolchains/llvm/prebuilt/$ndk_host/bin/llvm-readelf" ]] || \
  fail "llvm-readelf missing under cargo-ndk's resolved NDK: $ndk_home"
readelf="$ndk_home/toolchains/llvm/prebuilt/$ndk_host/bin/llvm-readelf"

jni_libs="$REPO_ROOT/core/crypto/src/androidMain/jniLibs"
for abi in arm64-v8a x86_64; do
  library="$staging/$abi/libmetochat_mls_core.so"
  [[ -s "$library" ]] || fail "cargo-ndk did not produce $library"
  alignments="$("$readelf" -lW "$library" | awk '$1 == "LOAD" { print $NF }')"
  [[ -n "$alignments" ]] || fail "no ELF LOAD segments found in $library"
  for alignment in $alignments; do
    value=$((alignment))
    (( value >= 16384 )) || fail "$library has a LOAD alignment below 16 KiB: $alignment"
  done
  mkdir -p "$jni_libs/$abi"
  cp "$library" "$jni_libs/$abi/libmetochat_mls_core.so"
  printf 'PASS: %s LOAD segment alignments are at least 16 KiB\n' "$abi"
done

printf '\nPASS: Android Rust libraries installed in %s\n' "$jni_libs"
printf 'Artifacts are generated locally and are intentionally ignored by Git.\n'
