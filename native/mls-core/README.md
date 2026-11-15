# MetoChat MLS core

This is the repository-owned Rust crate for the OpenMLS integration (roadmap P03-086 and
P03-025b). It has a typed UniFFI ABI bootstrap and a pinned `StorageProvider<1>` adapter in
`src/storage.rs`. The adapter delegates all 53 always-enabled OpenMLS storage methods through the
six-operation `MlsStorageBackend` boundary; it has no database, memory, plaintext, or key-generation
fallback. The mobile host still has to supply the authenticated bridge to Kotlin
`MlsStoragePrimitives`. The crate now exposes the draft UniFFI storage callback, staged receive processor, and a staged
outbound application-message processor. It still has no owner-validated platform adapter that
connects the outbound result to Kotlin `MlsAtomicCommitCoordinator.commitOutgoing`, no durable
outgoing provider-flush journal, and no production network confirmation caller; the native send
processor alone is not P03-039 closure.

The crate's direct OpenMLS versions, feature selection, Rust toolchain, and UniFFI version are pinned
in `Cargo.toml` and `rust-toolchain.toml`. `uniffi` default features are disabled; binding CLI and
platform integration are separate tasks. Do not add `openmls/test-utils`, a default feature set,
`openmls_basic_credential/clonable`, or debug/draft features to make a build succeed.

## P03-029 operational policy boundary

`src/operational_policy.rs` is the only native owner of the runtime MLS retention and sender-ratchet
values. `MlsOperationalConfig::approved()` constructs `MaxEpochs(5)` and
`SenderRatchetConfiguration::new(32, 1000)`, and its private fields prevent call sites from silently
falling back to OpenMLS defaults. `try_new` refuses both `PastEpochDeletionPolicy::KeepAll` and
`PastEpochDeletionPolicy::MaxEpochs(usize::MAX)`, including the value that OpenMLS serializes as
`KeepAll` after a restart. The create and Welcome-join helpers consume this validated configuration;
the sender-ratchet value is consequently part of the group configuration used by OpenMLS receive
processing. The ABI bootstrap validates construction of the boundary without creating a group.

The Kotlin data-layer `MlsAtomicCommitCoordinator` is the durable receive gate: the native provider
mutation is journaled by its authenticated pre/post fence checkpoint, while the canonical
ciphertext/AAD event, dedupe marker, and journal deletion commit together in Room. The provider-backed
path never stores the fence marker as an application group-state snapshot. Application plaintext is
released only after that transaction returns `Applied`; replays/refusals release no plaintext, and
the temporary plaintext buffer is cleared.

P03-030 now adds the Room `mls_commit_journal` at schema version 24 and
`MlsCrashRecoveryCoordinator`. Its `journalAndApply` helper persists `Prepared` before the provider
callback, requires the authenticated post-state digest, then uses the one Room transaction that
writes the canonical ciphertext event/dedupe marker and removes the journal. The native provider
already owns the complete OpenMLS mutation; its fence checkpoint is never written as an application
`GroupState` snapshot. On startup, the recovery port compares the provider's authenticated fence
checkpoint to the recorded pre/post digests: pre means safe rollback, post means application repair,
and any missing/divergent/unavailable state remains blocked. The journal has ciphertext and AAD only;
it stores no plaintext or serialized MLS state snapshot. This is a data-layer recovery contract and
source implementation, not a claim that the native OpenMLS group-operation, provider-state reader,
outbox, or host bridge is wired end to end; those remain separate work.

## P03-031 native recovery-state bridge contract

`src/recovery_state.rs` defines the narrow UniFFI foreign-trait boundary used by the Android host
bridge. A platform supplies an owner-bound `MlsRecoveryStateBackend`; Rust validates the bounded
device and opaque GroupId address, rejects empty state, computes the SHA-256 digest over the
authenticated serialized state, and maps backend failures or panics to typed errors. The exported
`MlsRecoveryStateReader` and `MlsRecoveryStateSnapshot` contain no OpenMLS handle and do not process
ciphertext. Android's `AndroidMlsProviderStateReaderFactory` captures the authenticated owner/device
namespace, enters the protected `MlsStoragePrimitives` through a bounded synchronous callback, and binds that reader
to the startup supervisor. `MlsIncomingReceivePath` consumes the resulting explicit `Ready` gate
before the deployed group-message opener or the native commit/release adapter may release content.
`src/receive.rs` now supplies a two-phase native application receive: OpenMLS loads and processes
against an in-memory staging view, returns plaintext plus authenticated AAD and pre/post provider
fence digests, and flushes only after the host journal is durable. The fence record is written
`pre -> in_progress -> post`; a process death during a partial flush is therefore divergent and
remains blocked rather than being retried. Android has the owner/device-bound six-operation callback, native processor factory, and the
`MlsNativeReceiveAdapter` wired into `MlsIncomingReceivePath`. The adapter now detaches every mutable UniFFI result buffer before clearing it, calls `prepare`,
persists `MlsCrashRecoveryCoordinator`, calls `commit`, records `provider_applied`, and invokes
`MlsIncomingReceivePath`'s release gate. Native commit/discard retain a pending operation when a
host write or fence update fails, so a retry or startup recovery can inspect the same staged receive
instead of silently losing the active-group reservation. P03-032 adds the authenticated native
`deletePastEpochSecrets` group operation: it loads the OpenMLS group through the same provider,
reasserts the approved `MaxEpochs(5)` ceiling when an older persisted config is encountered, then
runs `PastEpochDeletion::older_than_duration(7 days).max_past_epochs(5)`. The common lifecycle
coordinator invokes that operation after a committed catch-up receive and on foreground entry for a
bounded registry of observed opaque GroupIds; a maintenance refusal never falls back to Kotlin row
enumeration or deletion. P03-033 adds `deleteGroupState`: it writes a protected native deletion
tombstone, calls OpenMLS `MlsGroup::delete` through the authenticated provider, and removes the
receive fence only after the provider deletion succeeds. Kotlin keeps an account-scoped negative
snapshot marker and filters omitted/stale group-list and conversation-detail responses before they
can upsert a row; a local-device revocation walks the persisted opaque-group registry. Neither a
stale Realtime snapshot nor a stale device-directory row can clear those markers or authorize a
native receive for the retired GroupId. The deployed custom group-cipher opener is still a separate legacy path:
its recovery admission is wired, but no production caller yet supplies serialized OpenMLS messages
to `processNativeApplication`. The iOS/Swift callback remains unavailable; owner Rust and Android
generated-binding validation, plus a real deployed-message caller and provider-backed restart
evidence, are still required before claiming this item closed. The native unit test
`restart_fence_rejects_in_progress_and_unknown_markers` is only a fail-closed fence regression; it
is not the required process-death test because it does not load a real persisted OpenMLS group or
kill/restart an Android process.

The baseline lockfile and feature graph were owner-generated on the pinned toolchain and committed
for P03-086. This manifest now adds an optional UniFFI binding-generator feature, so the owner must
regenerate `Cargo.lock` and re-check the resolved feature graph for this change before committing it.
Keep normal builds on the default feature set; the CLI feature is only for explicit binding generation.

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
are documented in ADR 0064 and `docs/qa/openmls-host-spike-runbook.md` §4. Android/JVM/Swift linking
is not provided by this crate yet; the current UniFFI export is only a typed ABI bootstrap and does
not enable MLS operations.

## Owner-run Rust panic-boundary and Kotlin binding check

After pulling the scaffold, run the single validation script from the repository root (or use the
script path from any working directory):

```bash
./native/mls-core/validate.sh
```

It changes into this crate automatically and invokes Cargo/Rustc through `rustup run 1.91.0`, so a
Homebrew Rust earlier on `PATH` cannot override the pin. It then runs format, unit-test, and build
checks; audits both default and `bindgen` feature graphs (including a scanner mutation probe); and
generates Kotlin bindings into `native/mls-core/bindings/kotlin`. Gradle compiles the generated file
in a separate bindings module without rewriting upstream output; handwritten `core:crypto` APIs remain
under strict `explicitApi()`. It requires an existing `Cargo.lock` and deliberately does not rewrite it. If the lockfile is missing, run
`cd native/mls-core && cargo generate-lockfile` once, review the resulting lockfile, then rerun the
script. The `minimal` Rustup profile omits `rustfmt`; install it once with
`rustup component add rustfmt --toolchain 1.91.0-aarch64-apple-darwin` if the script reports it missing.

The Rust tests must show that a synthetic panic maps to a typed error and an ABI mismatch remains a
typed initialization error. Do not add a handwritten JNI/JNA substitute, and do not treat the ABI
bootstrap as an initialized MLS/storage provider.

## Owner-run Android native libraries

The owner-approved Android ABI set is `arm64-v8a` and `x86_64` (arm64 devices plus x86_64 emulators).
From the repository root, install the pinned cargo-ndk tool if needed, then build and stage the Android
libraries with the script:

```bash
rustup run 1.91.0 cargo install cargo-ndk --version 4.1.2 --locked
./native/mls-core/build-android.sh
./gradlew :core:crypto:compileAndroidMain --console=plain
```

The script pins both its own and cargo-ndk's child Cargo/Rustc processes to Rust 1.91.0, installs the
matching Rust targets, builds for Android API 24, requests 16 KiB ELF LOAD alignment, audits the
produced segments with the NDK's `llvm-readelf`, and stages the two `.so` files
under `core/crypto/src/androidMain/jniLibs/`. The staged binaries are local build artifacts and are
intentionally ignored by Git. `ANDROID_NDK_HOME` may be set to the NDK directory if automatic Android
Studio SDK discovery does not find it. Then, with an ABI-supported Android device/emulator attached, run the real JNA/UniFFI smoke test:

```bash
./gradlew :androidApp:connectedDebugAndroidTest --console=plain
```

The instrumentation test calls `AndroidMlsCoreRuntime.initialize()` and requires ABI 1. Keep its
result and the ABI/page-size evidence in the owner's approved evidence workflow.

## Owner-run iOS static libraries and UniFFI bindings

On the owner's macOS/Xcode environment, build the same Rust core for iOS devices and both supported
simulator architectures, generate the UniFFI Swift source plus XCFramework-compatible C header/module
map, and package the native static libraries:

```bash
./native/mls-core/build-ios.sh
```

The script pins Cargo to Rust 1.91.0, builds `aarch64-apple-ios`, `aarch64-apple-ios-sim`, and
`x86_64-apple-ios`, combines the simulator slices with `lipo`, and uses the pinned UniFFI 0.32.2
`uniffi-bindgen-swift` entry point. The FFI map is a plain Clang `module` (not `framework module`),
because the XCFramework packages static libraries with `-library`; its name, `metochat_mls_coreFFI`,
matches the generated Swift import. Xcode receives the platform-specific generated-header paths.
The script creates timestamped evidence artifacts below the ignored
`native/mls-core/target/` directory, then installs the framework and generated Swift source into the
ignored stable paths `iosApp/Frameworks/MetoChatMlsCore.xcframework` and
`iosApp/iosApp/Generated/MlsCore/`. The Xcode project links the XCFramework and compiles the generated
Swift source. Save the command output and build evidence through the owner's approved evidence workflow.

To compile the Xcode app against the generated bindings, run:

```bash
xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp \
  -destination 'generic/platform=iOS Simulator' CODE_SIGNING_ALLOWED=NO build
```

`iOSApp.init()` calls `IosMlsCoreBootstrapRuntime.initialize()`, retains the opaque handle, and
preserves any UniFFI error as an `Error` rather than text. Startup now also runs
`IosMlsCoreFfiBoundaryProbe`: the real owner-bound recovery-state FFI receives and returns a binary-safe
`Data` vector containing NUL and non-UTF-8 values, then returns the generated typed
`MlsRecoveryStateError.InvalidInput` for an invalid address. The probe creates no group and exposes no
secret; it is a boundary check, not OpenMLS protocol validation. Owner device/simulator execution of
this probe is still required before closing P03-005, and static-library creation alone is insufficient.
