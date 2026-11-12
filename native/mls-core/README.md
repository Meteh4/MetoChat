# MetoChat MLS core (scaffold)

This is the repository-owned Rust crate scaffold for the OpenMLS integration (roadmap P03-086).
It deliberately has no group, credential, storage, encryption, decryption, or FFI operation yet.
The crate's direct OpenMLS versions, feature selection, Rust toolchain, and UniFFI version are pinned
in `Cargo.toml` and `rust-toolchain.toml`. `uniffi` default features are disabled; binding CLI and
platform integration are separate tasks. Do not add `openmls/test-utils`, a default feature set,
`openmls_basic_credential/clonable`, or debug/draft features to make a build succeed.

The first lockfile and resolved feature graph must be generated and reviewed by the owner on the
pinned toolchain. The P03-086 roadmap item stays open until that owner-run check is recorded. After
it succeeds, commit the generated `Cargo.lock` so later builds use the reviewed resolution.

## Owner-run first resolution and verification

From the repository root, run these commands on the approved Rust environment. `rustup` must be the
proxy that honors the local pin; stop if `cargo --version` is not `1.91.0` or contains a vendor marker.

```bash
set -eu
cd native/mls-core
cargo_version="$(cargo --version)"
rustc_version="$(rustc --version)"
active_toolchain="$(rustup show active-toolchain)"
printf 'cargo: %s\nrustc: %s\nactive toolchain: %s\n' "$cargo_version" "$rustc_version" "$active_toolchain"
case "$cargo_version" in
  "cargo 1.91.0 "*) ;;
  *) echo "STOP: expected cargo 1.91.0"; exit 1 ;;
esac
case "$rustc_version" in
  "rustc 1.91.0 "*) ;;
  *) echo "STOP: expected rustc 1.91.0"; exit 1 ;;
esac
case "$cargo_version $active_toolchain" in
  *Homebrew*) echo "STOP: Homebrew rust binaries do not honor the toolchain pin"; exit 1 ;;
esac
case "$active_toolchain" in
  1.91.0-*) echo "PASS: pinned rustup toolchain is active" ;;
  *) echo "STOP: rustup does not report the pinned 1.91.0 toolchain"; exit 1 ;;
esac
echo "Resolving exact dependencies and creating Cargo.lock..."
cargo generate-lockfile
echo "Building the scaffold with the generated lockfile..."
cargo build --locked
echo "Capturing resolved Cargo features..."
cargo tree --locked -e features --prefix none | sort -u > /tmp/metochat-mls-features.txt
echo "Feature graph written to /tmp/metochat-mls-features.txt"
if grep -nE 'feature "(crypto-debug|content-debug|unchecked-conversions|test-utils|all-ciphersuites|generate-kats|backtrace|draft-ietf-mls-pq-ciphersuites|extensions-draft|extensions-draft-test-dependencies|virtual-clients-draft|virtual-clients-draft-test-dependencies|targeted-messages-draft|targeted-messages-draft-test-dependencies|sqlite-provider|libcrux-provider|0-8-1-storage-format|migration-import|js|js-test|clonable)"' /tmp/metochat-mls-features.txt; then
  echo "FAIL: forbidden feature present in resolved graph"
  exit 1
else
  echo "PASS: forbidden feature set absent from resolved graph"
fi
cp /tmp/metochat-mls-features.txt /tmp/metochat-mls-features-probe.txt
echo 'openmls_basic_credential feature "clonable"' >> /tmp/metochat-mls-features-probe.txt
test "$(grep -cE 'feature "(clonable|crypto-debug|test-utils)"' /tmp/metochat-mls-features-probe.txt)" -gt 0
```

The final `grep -cE` must return a positive count, proving the assertion pattern detects the
`clonable` hazard. Keep the owner-run build output and resolved graph under the evidence workflow's
approved location. Record only the evidence identifier and result in the roadmap; do not paste
private or machine-specific data into this repository.

The approved feature list and the reason for checking the resolved graph (not only this manifest)
are documented in ADR 0064 and `docs/qa/openmls-host-spike-runbook.md` §4. UniFFI generation and
platform linking are later tasks; this scaffold does not claim those paths work.
