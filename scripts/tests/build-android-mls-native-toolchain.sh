#!/usr/bin/env bash
# Regression check: use rustup's Android target and NDK's archiver/ranlib, not Homebrew's tools.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
TEMP="$(mktemp -d)"
trap 'rm -rf "$TEMP"' EXIT
mkdir -p "$TEMP/homebrew" "$TEMP/toolchain" "$TEMP/target-lib" \
    "$TEMP/ndk/toolchains/llvm/prebuilt"

cat > "$TEMP/homebrew/rustup" <<'SH'
#!/usr/bin/env bash
case "$1 $2" in
    'which rustc') printf '%s\n' "$STUB_TOOLCHAIN_BIN/rustc" ;;
    'which cargo') printf '%s\n' "$STUB_TOOLCHAIN_BIN/cargo" ;;
    'target list') printf '%s\n' aarch64-linux-android ;;
    *) exit 3 ;;
esac
SH
cat > "$TEMP/toolchain/rustc" <<'SH'
#!/usr/bin/env bash
[[ "$1 $2 $3" == '--print target-libdir --target' ]] || exit 4
printf '%s\n' "$STUB_LIBDIR"
SH
cat > "$TEMP/toolchain/cargo" <<'SH'
#!/usr/bin/env bash
[[ "$RUSTC" == "$STUB_TOOLCHAIN_BIN/rustc" ]] || exit 5
[[ "$(command -v rustc)" == "$STUB_TOOLCHAIN_BIN/rustc" ]] || exit 6
tools="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/$STUB_NDK_HOST/bin"
[[ "$AR" == "$tools/llvm-ar" ]] || { echo "Wrong AR: $AR" >&2; exit 9; }
[[ "$RANLIB" == "$tools/llvm-ranlib" ]] || { echo "Wrong RANLIB: $RANLIB" >&2; exit 10; }
[[ "$AR_aarch64_linux_android" == "$AR" ]] || { echo 'Wrong target AR' >&2; exit 11; }
[[ "$RANLIB_aarch64_linux_android" == "$RANLIB" ]] || { echo 'Wrong target RANLIB' >&2; exit 12; }
printf 'rustup cargo and NDK tools: %s\n' "$1" > "$STUB_LOG"
exit 42  # Stop before generating a lockfile or building native artifacts.
SH
cat > "$TEMP/homebrew/cargo" <<'SH'
#!/usr/bin/env bash
exit 7
SH
cat > "$TEMP/homebrew/rustc" <<'SH'
#!/usr/bin/env bash
exit 8
SH
chmod +x "$TEMP/homebrew/"* "$TEMP/toolchain/"*

HOST_OS="$(uname -s | tr '[:upper:]' '[:lower:]')"
HOST_ARCH="$(uname -m)"
case "$HOST_ARCH" in
    arm64|aarch64) HOST_ARCH=aarch64 ;;
esac
if [[ "$HOST_OS" == darwin ]]; then HOST_ARCH=x86_64; fi
STUB_NDK_HOST="$HOST_OS-$HOST_ARCH"
mkdir -p "$TEMP/ndk/toolchains/llvm/prebuilt/$STUB_NDK_HOST/bin"
for tool in aarch64-linux-android24-clang llvm-ar llvm-ranlib; do
    touch "$TEMP/ndk/toolchains/llvm/prebuilt/$STUB_NDK_HOST/bin/$tool"
    chmod +x "$TEMP/ndk/toolchains/llvm/prebuilt/$STUB_NDK_HOST/bin/$tool"
done

export STUB_TOOLCHAIN_BIN="$TEMP/toolchain" STUB_LIBDIR="$TEMP/target-lib" STUB_LOG="$TEMP/cargo.log" STUB_NDK_HOST
export ANDROID_NDK_HOME="$TEMP/ndk" PATH="$TEMP/homebrew:$PATH"

# A rustup target label alone is not proof that its compiler has the core library.
if bash "$ROOT/scripts/build-android-mls-native.sh" arm64-v8a > "$TEMP/stdout" 2> "$TEMP/stderr"; then
    echo 'Build should fail without the active toolchain libcore.' >&2
    exit 1
fi
grep -q 'Active rustup compiler is missing libcore' "$TEMP/stderr"
[[ ! -e "$STUB_LOG" ]]

touch "$STUB_LIBDIR/libcore-test.rlib"
if bash "$ROOT/scripts/build-android-mls-native.sh" arm64-v8a > "$TEMP/stdout" 2> "$TEMP/stderr"; then
    echo 'Fake Cargo must stop the build before producing artifacts.' >&2
    exit 1
fi
if [[ ! -e "$STUB_LOG" ]]; then
    cat "$TEMP/stderr" >&2
    echo 'The build did not reach the rustup Cargo stub.' >&2
    exit 1
fi
grep -q '^rustup cargo and NDK tools: ' "$STUB_LOG"

# Android Studio's installed NDK is discovered without a separate environment variable.
mkdir -p "$TEMP/sdk/ndk"
ln -s "$TEMP/ndk" "$TEMP/sdk/ndk/27.0.0"
if ANDROID_NDK_HOME= ANDROID_NDK_ROOT= ANDROID_SDK_ROOT="$TEMP/sdk" \
    bash "$ROOT/scripts/build-android-mls-native.sh" arm64-v8a > "$TEMP/stdout" 2> "$TEMP/stderr"; then
    echo 'Fake Cargo must stop the SDK-discovered build too.' >&2
    exit 1
fi
grep -q '^rustup cargo and NDK tools: ' "$STUB_LOG"

rm "$TEMP/ndk/toolchains/llvm/prebuilt/$STUB_NDK_HOST/bin/llvm-ranlib" "$STUB_LOG"
if bash "$ROOT/scripts/build-android-mls-native.sh" arm64-v8a > "$TEMP/stdout" 2> "$TEMP/stderr"; then
    echo 'Build should fail without the NDK ranlib.' >&2
    exit 1
fi
grep -q 'Android NDK tool not found: .*llvm-ranlib' "$TEMP/stderr"
[[ ! -e "$STUB_LOG" ]]
echo 'Rustup toolchain, target-libcore, and NDK archiver/ranlib checks passed.'
