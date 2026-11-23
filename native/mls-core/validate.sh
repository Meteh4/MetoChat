#!/usr/bin/env bash
set -euo pipefail

# Run from any working directory; all Cargo commands execute against this crate's pinned toolchain.
SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
cd "$SCRIPT_DIR"

fail() {
  printf 'FAIL: %s\n' "$*" >&2
  exit 1
}

command -v rustup >/dev/null 2>&1 || fail "rustup not found; the repository-pinned Rust toolchain is required"
[[ -f Cargo.toml ]] || fail "Cargo.toml missing next to $0"
[[ -f Cargo.lock ]] || fail "Cargo.lock missing; from this directory run: cargo generate-lockfile"

# Invoke the pinned Rustup toolchain explicitly. This avoids accidentally using Homebrew cargo/rustc
# earlier on PATH even when rustup correctly reports the repository override.
RUST_TOOLCHAIN=1.91.0
cargo() { rustup run "$RUST_TOOLCHAIN" cargo "$@"; }
rustc() { rustup run "$RUST_TOOLCHAIN" rustc "$@"; }

if ! cargo_version="$(cargo --version 2>/dev/null)"; then
  fail "Rustup toolchain $RUST_TOOLCHAIN is not installed; run: rustup toolchain install $RUST_TOOLCHAIN"
fi
rustc_version="$(rustc --version)"
printf 'Crate: %s\nCargo: %s\nRustc: %s\nPinned toolchain: %s\n' \
  "$SCRIPT_DIR" "$cargo_version" "$rustc_version" "$RUST_TOOLCHAIN"

case "$cargo_version" in
  "cargo 1.91.0 "*) ;;
  *) fail "Rustup returned unexpected Cargo version (expected 1.91.0)" ;;
esac
case "$rustc_version" in
  "rustc 1.91.0 "*) ;;
  *) fail "Rustup returned unexpected rustc version (expected 1.91.0)" ;;
esac

printf '\n== Rust formatting ==\n'
cargo fmt -- --check
printf '\n== Rust unit tests ==\n'
cargo test --locked
printf '\n== Default-feature build ==\n'
cargo build --locked

# Audit both the normal dependency graph and the optional UniFFI generator graph.
feature_dir="target/mls-feature-audit"
mkdir -p "$feature_dir"
for profile in default bindgen; do
  printf '\n== %s feature graph ==\n' "$profile"
  if [[ "$profile" == bindgen ]]; then
    cargo tree --locked --features bindgen -e features --prefix none | sort -u > "$feature_dir/$profile.txt"
  else
    cargo tree --locked -e features --prefix none | sort -u > "$feature_dir/$profile.txt"
  fi
  printf 'Saved: %s/%s.txt\n' "$feature_dir" "$profile"
done

forbidden='feature "(crypto-debug|content-debug|unchecked-conversions|test-utils|all-ciphersuites|generate-kats|backtrace|draft-ietf-mls-pq-ciphersuites|extensions-draft(-test-dependencies)?|virtual-clients-draft(-test-dependencies)?|targeted-messages-draft(-test-dependencies)?|sqlite-provider|libcrux-provider|0-8-1-storage-format|migration-import|js(-test)?|clonable)"'
for graph in "$feature_dir/default.txt" "$feature_dir/bindgen.txt"; do
  if grep -nE "$forbidden" "$graph"; then
    fail "forbidden feature found in $graph"
  fi
done
# Guard against a broken audit expression that would otherwise silently miss clonable.
printf '%s\n' 'openmls_basic_credential feature "clonable"' > "$feature_dir/probe.txt"
grep -qE "$forbidden" "$feature_dir/probe.txt" || fail "feature audit probe did not detect clonable"
printf 'PASS: forbidden-feature scan and clonable detection probe\n'

case "$(uname -s)" in
  Darwin) library="target/debug/libmetochat_mls_core.dylib" ;;
  Linux) library="target/debug/libmetochat_mls_core.so" ;;
  *) fail "binding generation supports macOS and Linux in this script; found $(uname -s)" ;;
esac
[[ -f "$library" ]] || fail "native library not found at $library after cargo build"

printf '\n== UniFFI Kotlin binding generation ==\n'
cargo run --locked --features bindgen --bin uniffi-bindgen -- generate \
  --library "$library" \
  --language kotlin \
  --out-dir bindings/kotlin

binding_file="bindings/kotlin/uniffi/metochat_mls_core/metochat_mls_core.kt"
[[ -f "$binding_file" ]] || fail "generated Kotlin binding missing at $binding_file"
grep -q 'interface MlsRecoveryStateBackend' "$binding_file" || fail "generated binding omitted MlsRecoveryStateBackend"
grep -q 'class MlsRecoveryStateReader' "$binding_file" || fail "generated binding omitted MlsRecoveryStateReader"
grep -q 'fun `checkAvailable`' "$binding_file" || fail "generated binding omitted MlsRecoveryStateReader.checkAvailable"
grep -q 'interface MlsStorageBackendBridge' "$binding_file" || fail "generated binding omitted MlsStorageBackendBridge"
grep -q 'class MlsNativeReceiveResult' "$binding_file" || fail "generated binding omitted MlsNativeReceiveResult"
grep -q 'class MlsNativeReceiveProcessor' "$binding_file" || fail "generated binding omitted MlsNativeReceiveProcessor"
grep -q 'fun `prepareApplicationMessage`' "$binding_file" || fail "generated binding omitted MlsNativeReceiveProcessor.prepareApplicationMessage"
grep -q 'fun `commitApplicationMessage`' "$binding_file" || fail "generated binding omitted MlsNativeReceiveProcessor.commitApplicationMessage"
grep -q 'fun `deletePastEpochSecrets`' "$binding_file" || fail "generated binding omitted MlsNativeReceiveProcessor.deletePastEpochSecrets"
grep -q 'fun `deleteGroupState`' "$binding_file" || fail "generated binding omitted MlsNativeReceiveProcessor.deleteGroupState"
grep -q 'fun `discardApplicationMessage`' "$binding_file" || fail "generated binding omitted MlsNativeReceiveProcessor.discardApplicationMessage"

# The receive and outgoing processors intentionally share method names. Check the methods inside
# the generated outgoing class rather than a repository-wide grep, which would let the receive
# processor satisfy this audit while the outgoing FFI surface was absent.
binding_class_has_method() {
  local class_name="$1"
  local method_name="$2"
  awk -v class_name="$class_name" -v method_name="$method_name" '
    $0 ~ "^open class " class_name ":" { in_class = 1; next }
    in_class && $0 ~ "^open class " { exit }
    in_class && index($0, "fun `" method_name "`") > 0 { found = 1 }
    END {
      if (found) exit 0
      exit 1
    }
  ' "$binding_file"
}

grep -q 'class MlsNativeOutgoingResult' "$binding_file" || fail "generated binding omitted MlsNativeOutgoingResult"
grep -q 'class MlsNativeOutgoingProcessor' "$binding_file" || fail "generated binding omitted MlsNativeOutgoingProcessor"
binding_class_has_method MlsNativeOutgoingProcessor prepareApplicationMessage \
  || fail "generated outgoing binding omitted prepareApplicationMessage"
binding_class_has_method MlsNativeOutgoingProcessor commitApplicationMessage \
  || fail "generated outgoing binding omitted commitApplicationMessage"
binding_class_has_method MlsNativeOutgoingProcessor confirmApplicationMessage \
  || fail "generated outgoing binding omitted confirmApplicationMessage"
binding_class_has_method MlsNativeOutgoingProcessor joinGroup \
  || fail "generated outgoing binding omitted joinGroup"
binding_class_has_method MlsNativeOutgoingProcessor selfUpdateGroup \
  || fail "generated outgoing binding omitted selfUpdateGroup"
binding_class_has_method MlsNativeOutgoingProcessor selfUpdateCount \
  || fail "generated outgoing binding omitted selfUpdateCount"
binding_class_has_method MlsNativeOutgoingProcessor groupEpochAuthenticatorFingerprint \
  || fail "generated outgoing binding omitted groupEpochAuthenticatorFingerprint"
binding_class_has_method MlsNativeOutgoingProcessor signGroupStateEcho \
  || fail "generated outgoing binding omitted signGroupStateEcho"
binding_class_has_method MlsNativeOutgoingProcessor verifyGroupStateEcho \
  || fail "generated outgoing binding omitted verifyGroupStateEcho"
binding_class_has_method MlsNativeOutgoingProcessor groupEpoch \
  || fail "generated outgoing binding omitted groupEpoch"
binding_class_has_method MlsNativeOutgoingProcessor processExistingGroupCommit \
  || fail "generated outgoing binding omitted processExistingGroupCommit"
binding_class_has_method MlsNativeOutgoingProcessor discardApplicationMessage \
  || fail "generated outgoing binding omitted discardApplicationMessage"

printf '\nPASS: Rust validation and Kotlin binding generation completed.\n'
printf 'Review generated bindings in: %s/bindings/kotlin\n' "$SCRIPT_DIR"
printf 'Feature graphs are in: %s/%s\n' "$SCRIPT_DIR" "$feature_dir"
