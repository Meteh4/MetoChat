# OpenMLS compatibility experiment (not shipped)

These tests compile against MIT-licensed [OpenMLS 0.9.0](https://github.com/openmls/openmls/tree/openmls-v0.9.0).
The first exercises a device key package, asynchronous welcome, serialized application
message and group-state load with the **in-memory** Rust provider. The second models
two installations of one account using separate providers, signing keys and key packages:
both open a pre-removal message, a remove commit advances the epoch, the remaining
installation can receive and reply, and the removed installation can neither open
a new message nor send one. Two more checks use the matching MIT-licensed OpenMLS
SQLite provider: one reopens a device's group and signer from a disposable test
database to receive a delayed message and reply; the other puts MLS sender-state
changes and a ciphertext-only retry outbox on one connection. It drops an
uncommitted transaction without publishing, then commits a new ciphertext and
checks that a restart reads the exact same wire bytes and can advance the sender
ratchet. All tests use public protocol APIs, not OpenMLS's `test-utils` methods.

The SQLite tests' temporary files store test secrets **without at-rest encryption** and
are deleted when the tests finish. They must never be used as app storage. Dropping a
connection with an open transaction is *not* a power-loss test, and this prototype
has no durable delivery service, rollback protection, OS-protected key store,
authenticated device directory, process-level crash injection, or cross-platform app binding.
A failed transaction also poisons the in-memory MLS group: the test drops and reloads it before
another send. These tests do not implement the MetoChat protocol. No OpenMLS artifact
is linked into `core:crypto` or any app target.

On a machine with Rust 1.91+ and access to crates.io:

```bash
cargo test --manifest-path tools/openmls-feasibility/Cargo.toml
```

Manual macOS results: both in-memory tests passed at `bca8803`; after `df1bdbf`
the two SQLite tests also passed. At `1a333f6`, all 9 unit tests (including the
pinned sender and native input validation) and both SQLite integration tests passed.
At `0f65947`, **all 14 unit tests and both SQLite integration tests passed**,
including receiver rollback, sealed local cache, replay and within-epoch reordering.
At `31dcdac`, the opt-in SQLCipher build passed **17 unit tests and both SQLite
integration tests** on macOS. At `1d9129d`, the expanded SQLCipher suite passed
**20 unit tests and both SQLite integration tests**, including sender-history
rollback, restart, protected retry and shared cache domain separation. At
`bf145c5`, the new native-store ABI test also passed: **21/21 unit and 2/2 SQLite
integration tests**, zero failures or doc-tests. These are macOS host results, not
iOS, Android, process-crash or power-loss results.

## Native host-loader probe (not an app bridge)

A version-1 C ABI exposes an ephemeral OpenMLS round trip: a native caller passes
binary plaintext into a short-lived Alice/Bob in-memory exchange and gets a
success/failure code. It deliberately returns no ciphertext, keys, group handle or
session state. The C header is under `include/`; a manual macOS script builds the Rust
library and invokes the same ABI from C and Swift command-line programs:

```bash
bash tools/openmls-feasibility/run-macos-ffi-smoke.sh
```

A macOS result was reported at `12cbee9`: the C and Swift host probes each printed
`passed`. That is **not** an iOS app build. The JNI wrapper uses the same ABI with a
byte array from a Desktop JVM; it generates its JNI header via `javac -h` and never
links to the app:

```bash
bash tools/openmls-feasibility/run-macos-jvm-smoke.sh
```

This requires a JDK (not just a JRE); set `JAVA_HOME` if `jni.h` is not found.
A manual run at `a422b9e` printed `OpenMLS probe Desktop JVM host smoke passed`.
Its JDK warned that `System.load` needs native access enabled in future Java
releases; the warning did not fail this run. For supported JDKs, invoking Java with
`--enable-native-access=ALL-UNNAMED` permits this unnamed-module loader; a future
app bridge would need its own module/native-access configuration. The Rust input
validation passed in the separate `1a333f6` macOS `cargo test` run. A Desktop JVM
command-line call is **not** Android packaging or Kotlin Multiplatform
integration. No app target loads this probe. The version number belongs only to
this disposable ABI, not to a deployable protocol.

## Experimental stateful sender and receiver (not shipped)

`src/experimental_sender.rs` begins a separate, feature-gated sender/outbox path.
The default C/Swift/JNI probe build does **not** compile it. Its test database
holds MLS group and signer state plus a ciphertext-only outbox on **one** SQLite
connection. Before a send, the sender requires an existing conversation/group
binding and an exact local pin for *every* MLS member's credential and public
signing key (including the sender's). The tests install those pins as trusted
fixtures; the module neither obtains nor authenticates a real device directory.

The original `prepare`/`retry` pair loads MLS state inside `BEGIN IMMEDIATE`, embeds
an experimental version, conversation ID, client ID and epoch **inside** the
application ciphertext, and commits the ratchet and immutable ciphertext outbox
together. It does **not** retain the sender's plaintext. `retry` returns the same
bytes, refusing a changed binding, pin, roster or group epoch. Its six unit tests
passed on macOS at `1a333f6`. Neither this envelope nor this store is deployable.

The opt-in `prepare_with_history` now also AES-256-GCM-seals the sender's own content
with a separate caller-supplied 32-byte per-device key. The MLS ratchet, outbox and
sealed history are written in **one SQLite transaction**; a history-write failure
rolls all three back before any wire bytes escape. Its cache AEAD authenticates a
separate *sent* domain, conversation/client/group IDs, epoch, sender credential and
pinned signing key, and the exact MLS wire bytes. `sent_history` opens only a
committed record after rechecking the binding and sender pin. Protected sends mark
their outbox row as requiring history: legacy `retry` refuses them, while
`retry_with_history` verifies the cache inside the retry transaction before
returning the original ciphertext. Missing history, a changed key, modified wire
or tampered cache stops that retry. The unencrypted `open` store still exposes
MLS secret state, even though it seals this one cache column. The opt-in SQLCipher
store provides at-rest encryption for the entire experimental database, **not**
platform key protection or secure deletion. The 20-unit, two-integration-test
SQLCipher suite passed manually on macOS at `1d9129d`; no app calls these APIs.

`src/experimental_receiver.rs` adds a receive path on the same disposable SQLite
connection; its five unit tests passed on macOS at `0f65947`. It requires an external 32-byte local-cache key
(the experiment supplies no Keystore/Keychain lifecycle), a trusted binding and
exact pins for the current MLS roster. It rejects untrusted senders, mismatched
server routing fields, unsupported versions, handshake messages and unknown/past
epochs, rather than advancing the receive ratchet on such input. It seals the
received plaintext with AES-256-GCM using OpenMLS's Rust crypto provider: the
random nonce and ciphertext are stored in the inbox; the key is not. Associated
data binds the local conversation, client ID, group, sender credential and signing
key, epoch, and original wire ciphertext. MLS state and the sealed local copy
commit atomically; only then can the caller acknowledge or display the message.
An exact replay reads that protected local copy instead of processing the MLS
ciphertext again; a wrong key or modified record fails closed. New tests exercise
restart/replay, rollback on failed inbox write, altered server metadata, pin changes
and reversed within-epoch delivery. These cases passed on macOS at `0f65947`.

The current-epoch restriction is deliberately conservative: a production delivery
service must handle delayed messages across membership commits using authenticated
historic membership, and preserve forward secrecy without retaining all old keys.
The original plaintext SQLite test store still leaves MLS private keys unencrypted;
sealing sender/receiver history columns alone is NOT a safe app storage solution.
Do not turn this experiment into a messaging path or ship its test-only keys.

On a machine with Rust 1.91+ and crates.io, please run:

```bash
cargo test --manifest-path tools/openmls-feasibility/Cargo.toml
```

Without extra features, the previous macOS run at `0f65947` discovered **14 unit
tests** and two SQLite integration tests. The newer SQLCipher-feature run at
`1d9129d` includes three more unit tests (shared AEAD domain separation, sender
restart/tampering and failed-history rollback), plus three SQLCipher-specific
tests. That run does **not** separately verify a new no-feature build. The default
release probe leaves the sender
and receiver modules out; to compile them into the Rust library for manual
inspection only, use `cargo test --manifest-path tools/openmls-feasibility/Cargo.toml --features experimental-persistence`.
**Neither command enables them in the app.** The ordinary SQLite provider stores
MLS secrets **unencrypted**; all test keys are fixtures. There is no OS-protected
key lifecycle, authenticated device directory, rollback detection, commit delivery,
server acknowledgment, media, cross-process/physical-crash test or safe way to
re-target a stale outbox. A retry must not be published without an authenticated
fresh directory/group check outside this isolated slice. Do not use this storage
or envelope for real user content.

## Initial Welcome establishment experiment (not linked to the app)

`experimental_bootstrap.rs` now adds a real multi-installation OpenMLS *initial* group
operation to the same disposable SQLite store: before creating an epoch-1 group it validates
**every** independently pinned signing key, each claimed KeyPackage's MLS signature, Basic
credential, ciphersuite and computed reference. A single add-members Commit produces one
Welcome for all other devices. The group ratchet, conversation binding, single-use claimed refs
and exact retryable Welcome wire commit in the same SQLite transaction. A recipient checks the
entire Welcome secret-ref set and pinned member roster, signed sender leaf, own local KeyPackage,
group ID, epoch and **the native group's own leaf** before joining or replaying a receipt. The
group and receipt commit atomically and are re-opened;
failed joins roll back consumed local key material. An exact replay checks the saved wire,
roster and binding instead of joining again. The new tests exercise independent Bob phone/tablet
joins, authenticated application decryption after reopening, invalid packages, missing pins,
changed sender, partial roster, replay conflicts and rollback. **These new Rust tests have not
been compiled or run in this sandbox.** To validate on a machine with Rust 1.91+:

```bash
cargo test --manifest-path tools/openmls-feasibility/Cargo.toml
cargo test --manifest-path tools/openmls-feasibility/Cargo.toml --features experimental-sqlcipher
```

The default test store still contains plaintext MLS secrets; only the opt-in SQLCipher build
encrypts them. Neither has an authenticated first-contact directory, OS-protected key lifecycle,
verified C/JNI/Swift bridge, app binding, crash recovery on a device, Commit transport for later
membership changes or an approved production protocol. Never interpret this experimental
native group as permission to activate MLS messaging or turn off `verify_before_send`.

## Optional encrypted-store feasibility check (previous macOS result passed)

An opt-in `experimental-sqlcipher` Cargo feature builds the MIT-licensed
[`rusqlite` 0.37](https://github.com/rusqlite/rusqlite/tree/v0.37.0) against
[SQLCipher](https://github.com/sqlcipher/sqlcipher) (BSD-3-Clause), with vendored
OpenSSL. It is **not** in the default probe, and no application target links it.
With a host-supplied random 32-byte key, `create_encrypted` creates a *new* device
file without overwriting an existing one; `open_encrypted` opens only an existing,
owner-bound encrypted file. It checks for a real SQLCipher runtime before keying
and forces a first-page read before touching MLS tables. Missing files, wrong
keys/owners, plaintext SQLite files and interrupted creations stop instead of
silently creating a fresh identity or migrating user data. The key is supplied to
SQLCipher's native API, never stored in the test database or interpolated into SQL.
The host must protect and supply it; the test uses a fixed **fixture key only**.

Manual macOS check (the first run may spend time compiling SQLCipher and OpenSSL):

```bash
cargo test --manifest-path tools/openmls-feasibility/Cargo.toml --features experimental-sqlcipher
```

At `31dcdac`, the three opt-in SQLCipher tests plus the previous 14 unit tests
and two SQLite integration tests **all passed on macOS (17 + 2)**. They covered
keyed sender restart/immutable outbox, encrypted receiver restart with sealed
local history, wrong key/owner/plaintext-file refusal and the absence of a clear
SQLite header. At `1d9129d`, the expanded keyed sender-history suite also passed
manually on macOS (**20 unit + 2 integration tests**). This does not prove Android
NDK/iOS builds, platform key provisioning, secure deletion on flash,
backup/restore, anti-rollback, crash durability, simultaneous writer behavior,
OpenSSL/SQLCipher license notice packaging, or app integration. The older
`ExperimentalDevice::open` remains deliberately unencrypted for disposable
non-shipping tests; do not use it for app data.

### Feature-gated native store interoperability checks (macOS host and iOS compile/link passed)

`include/metochat_openmls_store_probe.h` adds a **separate, disposable** C ABI (version
1, unrelated to the older ephemeral probe or an app protocol). Its two calls accept a
host-owned UTF-8 scratch path, 16-byte owner ID and 32-byte SQLCipher key. The first
creates a *new* owner-bound SQLCipher file and stores a fixture MLS group and signer;
the second reopens that file and checks the group and signer on a separate call.
Invalid pointer/length combinations, missing files, wrong keys/owners and an existing
path are refused. A C caller and a Swift caller each exercise these calls:

```bash
bash tools/openmls-feasibility/run-macos-store-ffi-smoke.sh
```

The ABI deliberately has **no** message, transport, trust-directory, production
device-enrollment, platform key-lifecycle or secret recovery operation. The callers use hard-coded
throwaway fixtures; Rust never saves the supplied SQLCipher key. Neither this native-loader
probe nor the Rust crate is linked to any app target. A manual macOS run of the
script at `bf145c5` built the SQLCipher-feature release library and reported both
`OpenMLS encrypted store C host smoke passed` and
`OpenMLS encrypted store Swift host smoke passed`. This proves that macOS C/Swift
can call the encrypted-store entry points, **not** iOS or Android. The added
SQLCipher-feature ABI test passed on macOS at `bf145c5` (**21 unit + 2 integration
tests** overall).

A second **manual** script uses the installed full-Xcode SDKs and Rust targets to
build arm64 iOS-device and host-architecture iOS-simulator static libraries with
SQLCipher enabled, then *links* the Swift scratch caller on both targets. It does
not install Rust targets, sign a bundle or execute the result:

```bash
bash tools/openmls-feasibility/run-macos-ios-store-build-smoke.sh
```

It requires Rust's `aarch64-apple-ios` target plus `aarch64-apple-ios-sim` on Apple
Silicon, or `x86_64-apple-ios` for an Intel simulator. It uses the app's iOS 18.2
minimum deployment target. A first manual attempt stopped before any build because
`rustup` was absent; the corrected script now checks for the required iOS standard
libraries **in the active rustc sysroot** instead of requiring a specific toolchain
manager. It never installs targets or skips a target and calls the result successful.
A subsequent manual macOS run completed the SQLCipher-enabled OpenMLS static-library
build and Swift caller link for both `aarch64-apple-ios-sim` and `aarch64-apple-ios`.
The script explicitly reported **not executed**: this is NOT an iOS runtime/device
test, Kotlin/Native bridge, packaged XCFramework, OS-protected key, or approval to
enable MLS in the app. Android/Desktop packaging and real E2EE sends remain
separate gates.

**Not a release gate pass:** next we must prove Android/iOS/Desktop FFI and packaging,
a persistent encrypted/authenticated storage provider with crash-safe atomic
outbox/state commits, per-device identity validation, group membership and
concurrent commit ordering, and recovery on physical devices. OpenMLS states
that previously used key material must be securely deleted for forward secrecy,
and that it trusts stored state. It also discards an author's send key immediately:
retrieving one's own message from ciphertext requires a separate, protected
local-history/recovery design. The new local cache is only a disposable
experiment toward that requirement, **not**
a device restore, multi-device sync, or anti-rollback solution. Its new outbox
column is not a migration for previously created experimental files: a pre-change
store may fail closed rather than retry or send until handled explicitly. These
requirements cannot be bypassed by keeping all old chain keys or claiming that
the static identity opens the history.

The test adapts the API sequence shown in the upstream MIT-licensed
[`book_code.rs`](https://github.com/openmls/openmls/blob/openmls-v0.9.0/openmls/tests/book_code.rs).
