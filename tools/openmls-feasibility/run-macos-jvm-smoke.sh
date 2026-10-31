#!/usr/bin/env bash
# Manual Desktop JVM/JNI host probe. NOT an app protocol or Android packaging test.
set -euo pipefail

if [[ "$(uname -s)" != "Darwin" ]]; then
    echo "This JNI host probe must run on macOS" >&2
    exit 1
fi
for tool in cargo clang; do
    if ! command -v "$tool" >/dev/null 2>&1; then
        echo "Required tool is missing: $tool" >&2
        exit 1
    fi
done

java_home="${JAVA_HOME:-}"
if [[ ! -f "$java_home/include/jni.h" ]]; then
    java_home="$(/usr/libexec/java_home 2>/dev/null || true)"
fi
if [[ ! -f "$java_home/include/jni.h" || ! -f "$java_home/include/darwin/jni_md.h" ]]; then
    echo "Set JAVA_HOME to a JDK containing include/jni.h and include/darwin/jni_md.h" >&2
    exit 1
fi
if [[ ! -x "$java_home/bin/javac" || ! -x "$java_home/bin/java" ]]; then
    echo "JAVA_HOME must contain the java and javac executables" >&2
    exit 1
fi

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
mkdir -p "$work/headers" "$work/classes"
"$java_home/bin/javac" -h "$work/headers" -d "$work/classes" \
    "$probe/tests/jvm/com/metoly/metochat/probe/OpenMlsNativeProbe.java"
clang -dynamiclib -std=c11 -Wall -Wextra -Werror \
    -I "$java_home/include" -I "$java_home/include/darwin" \
    -I "$work/headers" -I "$probe/include" \
    "$probe/tests/native_probe_jni.c" \
    -L "$lib_dir" -lmetochat_openmls_feasibility \
    -Wl,-rpath,"$lib_dir" -o "$work/libmetochat_openmls_probe_jni.dylib"
"$java_home/bin/java" -Dmetochat.probe.jni="$work/libmetochat_openmls_probe_jni.dylib" \
    -cp "$work/classes" com.metoly.metochat.probe.OpenMlsNativeProbe
