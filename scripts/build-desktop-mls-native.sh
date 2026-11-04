#!/usr/bin/env bash
# Manually build the product SQLCipher-only Rust cdylib and matching JVM JNI/OS-vault shim.
# Run on EACH supported host OS/architecture before packaging desktopApp; no CI or fallback.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
for tool in rustup python3; do
    command -v "$tool" >/dev/null || { echo "Missing $tool (Rust 1.91+ and Python 3 required)." >&2; exit 1; }
done
RUSTC_BIN="$(rustup which rustc)" || exit 1
CARGO_BIN="$(rustup which cargo)" || exit 1
export RUSTC="$RUSTC_BIN"
export PATH="$(dirname "$RUSTC_BIN"):$PATH"
TARGET="$("$RUSTC_BIN" -vV | awk '$1 == "host:" {print $2}')"
case "$(uname -m)" in
    arm64|aarch64) ARCH=arm64 ;;
    x86_64|amd64) ARCH=x64 ;;
    *) echo "Unsupported MLS desktop CPU." >&2; exit 1 ;;
esac
case "$(uname -s)" in
    Darwin)
        PLATFORM="macos-$ARCH"; SUFFIX=dylib; JAVA_INCLUDE=darwin
        case "$ARCH:$TARGET" in
            arm64:aarch64-apple-darwin|x64:x86_64-apple-darwin) ;;
            *) echo "Active Rust toolchain does not match this macOS CPU: $TARGET" >&2; exit 1 ;;
        esac
        # xcrun --find returns clang's path, but does NOT select its SDK for a later
        # direct invocation. An inherited iOS SDKROOT (or an unselected macOS SDK)
        # makes jni.h fail at its first system include, <stdio.h>.
        MAC_SDK="$(xcrun --sdk macosx --show-sdk-path)"
        [[ -f "$MAC_SDK/usr/include/stdio.h" ]] || {
            echo "macOS SDK is missing stdio.h: $MAC_SDK (check xcode-select/Xcode CLT)." >&2
            exit 1
        }
        export SDKROOT="$MAC_SDK"
        CC_BIN="$(xcrun --sdk macosx --find clang)"
        ;;
    Linux)
        PLATFORM="linux-$ARCH"; SUFFIX=so; JAVA_INCLUDE=linux
        case "$ARCH:$TARGET" in
            arm64:aarch64-unknown-linux-gnu|x64:x86_64-unknown-linux-gnu) ;;
            *) echo "Active Rust toolchain does not match this Linux CPU: $TARGET" >&2; exit 1 ;;
        esac
        CC_BIN="$(command -v cc)"
        ;;
    *) echo "Use build-desktop-mls-native.ps1 on Windows." >&2; exit 1 ;;
esac
if [[ -z "${JAVA_HOME:-}" && "$(uname -s)" == Darwin ]]; then
    JAVA_HOME="$(/usr/libexec/java_home)"
fi
if [[ -z "${JAVA_HOME:-}" ]]; then
    JAVA_HOME="$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")"
fi
[[ -f "$JAVA_HOME/include/jni.h" && -f "$JAVA_HOME/include/$JAVA_INCLUDE/jni_md.h" ]] || {
    echo "JAVA_HOME must point to an installed JDK with JNI headers." >&2; exit 1;
}
MANIFEST="$ROOT/core/mls-native/Cargo.toml"
if [[ ! -f "$ROOT/core/mls-native/Cargo.lock" ]]; then
    echo "Creating an unreviewed lockfile; dependency/license audit still blocks release."
    "$CARGO_BIN" generate-lockfile --manifest-path "$MANIFEST"
fi
"$CARGO_BIN" build --release --locked --manifest-path "$MANIFEST" --target "$TARGET"
LIBDIR="$ROOT/core/mls-native/target/$TARGET/release"
ENGINE="$LIBDIR/libmetochat_mls_native.$SUFFIX"
[[ -s "$ENGINE" ]] || { echo "Missing MLS SQLCipher cdylib: $ENGINE" >&2; exit 1; }
OUTPUT="$ROOT/core/data/src/jvmMain/resources/metochat/mls-native/$PLATFORM"
mkdir -p "$OUTPUT"
# A failed rebuild must not leave an apparently complete old resource pair for packaging.
rm -f "$OUTPUT/sha256.txt"
cp "$ENGINE" "$OUTPUT/$(basename "$ENGINE")"
SHIM="$OUTPUT/libmetochat_mls_jni.$SUFFIX"
if [[ "$(uname -s)" == Darwin ]]; then
    # The shim is loaded from the JVM's private extracted resource directory. Its Rust
    # dependency must resolve there, not against this developer's Cargo target directory.
    xcrun install_name_tool -id "@rpath/$(basename "$ENGINE")" "$OUTPUT/$(basename "$ENGINE")"
    "$CC_BIN" -std=c11 -O2 -fPIC -Wall -Wextra -Werror -dynamiclib \
        -isysroot "$MAC_SDK" \
        -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/$JAVA_INCLUDE" \
        -I"$ROOT/core/mls-native/include" \
        "$ROOT/core/mls-native/jni/metochat_mls_jni.c" \
        "$ROOT/core/mls-native/jni/metochat_mls_mac_keychain.c" \
        "$ROOT/core/mls-native/jni/metochat_mls_mac_history_keychain.c" \
        -L"$OUTPUT" -lmetochat_mls_native -Wl,-rpath,@loader_path \
        -framework Security -framework CoreFoundation -o "$SHIM"
else
    "$CC_BIN" -std=c11 -O2 -fPIC -Wall -Wextra -Werror -shared \
        -Wl,-z,relro,-z,now "-Wl,-rpath,\$ORIGIN" \
        -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/$JAVA_INCLUDE" \
        -I"$ROOT/core/mls-native/include" \
        "$ROOT/core/mls-native/jni/metochat_mls_jni.c" \
        -L"$LIBDIR" -lmetochat_mls_native -o "$SHIM"
fi
python3 - "$OUTPUT" "$(basename "$ENGINE")" "$(basename "$SHIM")" <<'PY'
import hashlib
import sys
from pathlib import Path
root = Path(sys.argv[1])
entries = []
for name in sys.argv[2:]:
    data = (root / name).read_bytes()
    if not data:
        sys.exit(f"Missing MLS native library: {name}")
    entries.append(f"{hashlib.sha256(data).hexdigest()}  {name}")
(root / 'sha256.txt').write_text('\n'.join(entries) + '\n', encoding='ascii')
PY
echo "Packaged MLS SQLCipher engine + JNI/OS credential bridge: $OUTPUT"
echo "Native output is gitignored. Before release: audit/sign artifacts, dependencies and licenses."
