#!/usr/bin/env bash
# Manual (no CI) Android packaging of the product SQLCipher-only MLS engine and its JNI shim.
# Usage: ANDROID_NDK_HOME=/path/to/ndk ./scripts/build-android-mls-native.sh arm64-v8a
#        ./scripts/build-android-mls-native.sh x86_64  (emulator)
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
NDK="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}"
if [[ -z "$NDK" ]]; then
    # Android Studio writes sdk.dir for the same checkout Gradle builds. Permit a one-command
    # Mac/Linux rebuild without guessing the user's NDK version or changing installed app data.
    SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
    if [[ -z "$SDK" && -f "$ROOT/local.properties" ]]; then
        SDK="$(sed -n 's/^sdk\.dir=//p' "$ROOT/local.properties" | tail -n 1)"
    fi
    if [[ -z "$SDK" ]]; then
        if [[ "$(uname -s)" == Darwin ]]; then
            SDK="$HOME/Library/Android/sdk"
        else
            SDK="$HOME/Android/Sdk"
        fi
    fi
    for candidate in "$SDK"/ndk/*; do
        if [[ -d "$candidate/toolchains/llvm/prebuilt" ]]; then NDK="$candidate"; fi
    done
fi
if [[ -z "$NDK" || ! -d "$NDK/toolchains/llvm/prebuilt" ]]; then
    echo "Install the Android NDK or set ANDROID_NDK_HOME to its directory." >&2
    exit 1
fi
command -v rustup >/dev/null || { echo "rustup and an installed Android Rust target are required." >&2; exit 1; }
# `rustup target add` installs stdlib into a rustup toolchain, not Homebrew's Rust.
# Resolve both binaries from the *same active toolchain* even when Homebrew precedes rustup on PATH.
RUSTC_BIN="$(rustup which rustc)" || { echo "Install an active rustup Rust toolchain (1.91+)." >&2; exit 1; }
CARGO_BIN="$(rustup which cargo)" || { echo "Install Cargo for the active rustup toolchain." >&2; exit 1; }
export RUSTC="$RUSTC_BIN"
export PATH="$(dirname "$RUSTC_BIN"):$PATH"

ABI="${1:-arm64-v8a}"
case "$ABI" in
    arm64-v8a)  TARGET="aarch64-linux-android";     CLANG_TARGET="aarch64-linux-android" ;;
    armeabi-v7a) TARGET="armv7-linux-androideabi";  CLANG_TARGET="armv7a-linux-androideabi" ;;
    x86_64)      TARGET="x86_64-linux-android";      CLANG_TARGET="x86_64-linux-android" ;;
    x86)         TARGET="i686-linux-android";        CLANG_TARGET="i686-linux-android" ;;
    *) echo "Unsupported ABI: $ABI" >&2; exit 1 ;;
esac
HOST_OS="$(uname -s | tr '[:upper:]' '[:lower:]')"
case "$(uname -m)" in
    x86_64) HOST_ARCH=x86_64 ;;
    aarch64|arm64) HOST_ARCH=aarch64 ;;
    *) echo "Unsupported build host architecture." >&2; exit 1 ;;
esac
# NDK prebuilt on macOS is named darwin-x86_64 even on Apple Silicon.
if [[ "$HOST_OS" == darwin ]]; then HOST_ARCH=x86_64; fi
BIN="$NDK/toolchains/llvm/prebuilt/$HOST_OS-$HOST_ARCH/bin"
COMPILER="$BIN/${CLANG_TARGET}24-clang"
if [[ ! -x "$COMPILER" ]]; then
    echo "Android API 24 NDK compiler not found: $COMPILER" >&2
    exit 1
fi
ARCHIVER="$BIN/llvm-ar"
RANLIB_BIN="$BIN/llvm-ranlib"
for tool in "$ARCHIVER" "$RANLIB_BIN"; do
    [[ -x "$tool" ]] || { echo "Android NDK tool not found: $tool" >&2; exit 1; }
done
if ! rustup target list --installed | grep -qx "$TARGET"; then
    echo "Install the Rust target first: rustup target add $TARGET" >&2
    exit 1
fi
TARGET_LIBDIR="$("$RUSTC_BIN" --print target-libdir --target "$TARGET")"
if ! compgen -G "$TARGET_LIBDIR/libcore-*.rlib" >/dev/null; then
    echo "Active rustup compiler is missing libcore for $TARGET: $TARGET_LIBDIR" >&2
    echo "With enough free disk space, reinstall it: rustup target remove $TARGET && rustup target add $TARGET" >&2
    exit 1
fi
# SQLCipher's vendored OpenSSL/C code must use the NDK LLVM tools, not the removed
# <target>-ranlib name that cc/openssl-src otherwise chooses for cross compilation.
ENV_TARGET="$(echo "$TARGET" | tr '[:lower:]-' '[:upper:]_')"
CC_ENV_TARGET="$(echo "$TARGET" | tr '-' '_')"
export "CARGO_TARGET_${ENV_TARGET}_LINKER=$COMPILER"
export "CC_${CC_ENV_TARGET}=$COMPILER"
export "AR_${CC_ENV_TARGET}=$ARCHIVER"
export "RANLIB_${CC_ENV_TARGET}=$RANLIB_BIN"
export AR="$ARCHIVER"
export RANLIB="$RANLIB_BIN"
export ANDROID_NDK_HOME="$NDK"
MANIFEST="$ROOT/core/mls-native/Cargo.toml"
if [[ ! -f "$ROOT/core/mls-native/Cargo.lock" ]]; then
    echo "Creating a lockfile; review the resolved dependency and license inventory before release."
    "$CARGO_BIN" generate-lockfile --manifest-path "$MANIFEST"
fi
"$CARGO_BIN" build --manifest-path "$MANIFEST" --release --locked --target "$TARGET"

LIB="$ROOT/core/mls-native/target/$TARGET/release/libmetochat_mls_native.so"
[[ -s "$LIB" ]] || { echo "Missing native SQLCipher library: $LIB" >&2; exit 1; }
# AGP's KMP Android library target includes androidMain/jniLibs in the AAR; both the
# library's device test APK and its androidApp consumer then get the exact same native pair.
OUTPUT="$ROOT/core/data/src/androidMain/jniLibs/$ABI"
mkdir -p "$OUTPUT"
"$COMPILER" -std=c11 -O2 -fPIC -Wall -Wextra -Werror \
    -I"$NDK/toolchains/llvm/prebuilt/$HOST_OS-$HOST_ARCH/sysroot/usr/include" \
    -I"$ROOT/core/mls-native/include" \
    -shared -Wl,--no-undefined -Wl,-z,relro,-z,now \
    -Wl,-soname,libmetochat_mls_jni.so \
    "$ROOT/core/mls-native/jni/metochat_mls_jni.c" \
    -L"$(dirname "$LIB")" -lmetochat_mls_native \
    -o "$OUTPUT/libmetochat_mls_jni.so"
cp "$LIB" "$OUTPUT/libmetochat_mls_native.so"
python3 "$ROOT/scripts/verify-android-mls-native.py" --abi "$ABI"
echo "Packaged MLS engine and JNI shim for $ABI in $OUTPUT (generated .so files are gitignored)."
echo "Inspect native dependencies, run cargo tests, then run the Android device smoke test."
