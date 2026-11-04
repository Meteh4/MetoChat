# MLS native store (in progress)

This **pre-release** Rust library (earlier signed iOS simulator: 3/3 native smoke and
501/501 `core:data`; product app and current edits untested) starts the SQLCipher-only product engine.
It generates an Ed25519 MLS device signer and one-time MLS 1.0 KeyPackages on a single keyed
SQLite connection.
The private OpenMLS KeyPackage material and the publication retry queue commit atomically. The
signer, database owner, installation ID and pre-release schema format 13 are checked on restart.
Known v2–v12 files get only additive personal-index/epoch-ledger/join/membership/verification/
private-title-intent/role-snapshot/opaque-title-reference migrations after owner/key/signer checks;
unknown or damaged versions fail closed rather than being silently replaced. A reviewed forward
migration is required before carrying real users across a later engine update. No
plaintext-database feature or unkeyed open/create API is provided. A single outstanding named
MLS group now reserves its title, random conversation UUID, sorted members and an initially
immutable message-client UUID in this owner-bound SQLCipher vault **before** the idempotent group
RPC. The v2 ABI returns the same reservation after restart; only the exact ACKed, bound own MLS
system event with the send-time admin bit in authenticated local history can clear it. A lost
native ACK can be recovered by reading back the exact old relay wire without sending again.
An exact ACK with a false admin bit instead leaves the title hidden and the intent pending;
only the native vault can atomically renew its client ID after proving that historical rejection.
The old outbox/history/ratchet stay intact; a new attempt still requires a fresh signed
roster/live-relay check and administrator check. The relay and Room receive no title.
The v12 title/role changes and the v13 relay-order changes and their new Rust/Kotlin tests
have NOT been compiled or device-tested here. The server snapshots each sender's group-admin role while serializing the exact opaque
send, and SQLCipher preserves that bit beside the MLS-authenticated sender across restart.
Recipients suppress a title with no send-time admin bit without blocking subsequent MLS ratchets;
the sender cannot clear a named-title intent with such an ACK. V12 indexes only opaque message
references in the same ACK or receiver-completion transaction and backfills authorized completed
v11 history. Group previews reopen the authenticated title rather than scanning only 500 messages;
hiding a title reveals the preceding authorized one, not any server-supplied name. This trusts the
server as the role authority, NOT as an MLS signer or independent device verifier. The KMP
sender matches the owner-bound native signed tree to the complete enabled, nonpending relay
state on new sends and every delivery retry. No independent device receipt or user comparison
is required. Neither relay role nor the signed tree independently authenticates first contact.
The new sender path has not been compiled or exercised on product devices in this sandbox.

V13 stores a positive relay delivery order beside each exact, confirmed sender ACK without
advancing the receive cursor. Completed recipient records already carried that order. The same
owner/pin-validated native history now has a second, order-keyset page for in-memory reaction,
edit, retraction and poll-vote precedence; timeline presentation still paginates by time. Older
v12 sender rows have unknown order until their own exact echo or confirmed readback supplies it:
no timestamp or UUID is promoted into an invented relay order. Until every completed row in a
conversation has an order, that conversation temporarily keeps the old timestamp-based mutation
projection. The SQLite schema/keyset was checked in isolation, but the new Rust/KMP code has not
been compiled or exercised across devices here. Automatic first-contact acceptance has no
independent identity guarantee; the signed-tree/relay/outbox gates remain mandatory.

It records complete first-observed device rosters as **unverified**, rejecting changed keys,
devices and stale revisions. It creates an epoch-1 OpenMLS group with a transactionally persisted
immutable Welcome and reopens/validates the group on recipient join before any ACK. The
`application.rs` slice persists application ratchets, exact ciphertext outbox and sender history
in one SQLCipher transaction. It authenticates the receiving member and inner envelope,
stages the receive ratchet/history before exposing content, completes a strictly increasing (not
numerically consecutive) server cursor, handles exact own-device echoes and maintains protected
local drafts. Confirmed sends appear in protected history before the own echo arrives. A pending
send blocks a *new* sender generation for that group. A SQLCipher-only global MLS media index
now records confirmed native message IDs, opaque Storage paths and local retention/save times.
It checks each new reference against the exact source inside native-authenticated content and
reopens current group/pins on each index page. The KMP media repository keeps the persistent
object as GCM ciphertext, not a named plaintext file or Room row, and restores an OS-evictable
plaintext cache copy offline. These new Rust/KMP changes have not been compiled or device tested
in this sandbox. The `epoch.rs` slice stages a same-roster OpenMLS self-update in an immutable
SQLCipher outbox; retained installations authenticate and merge the exact ordered Commit (the
sender merges only its own matching pending Commit) and advance the shared application/Commit
cursor atomically. A recipient ACK is sent only after native merge, and its lost response is
retried from the local inbox. Sender activation is retried from the same outbox and checked against the relay state;
this check does not independently authenticate a first-observed signer.
Existing first-observed
pins, initial Welcomes and prior application history remain bound to the unchanged roster across
rotations. Separately, `epoch_join.rs` allows a NEW installation to validate and durably open a
KeyPackage-backed successor Welcome at epoch N: the signed tree, own private package, exact
sender/group/epoch, first-observed (still unverified) pins and application cursor are committed in
one SQLCipher transaction before a target-specific ACK. It cannot access pre-join ciphertext.
The product's foreground/reconnect Welcome inbox retries native joins and lost ACKs. The
`membership.rs` slice now stores a durable changed-roster Commit intent **before any remote
KeyPackage claim**. The author validates every new package and stages a signed removal/addition
Commit, immutable outbox and optional Welcome before publishing; retained members authenticate
the sender and entire successor MLS tree before changing first-observed pins and the common
cursor. A chain of SQLCipher membership and same-roster rows preserves old-epoch message history
without pinning removed/new devices as though they belonged to that earlier epoch. Kotlin's
single product feed dispatches both Commit kinds, retries local ACKs and resumed sender intents,
and compares the activated server state with the exact native attempt. A group admin's
**remove-member** and single-friend **add-member** UI actions now reserve the native intent before
separate role-checked participant-mutation RPCs; multi-add, leave and encrypted metadata UI remain
blocked. The server cannot prove that reservation or native
Commit signature, and first-observed pins still do not count as independent identity verification.
Format 9 now adds a separate local per-device signer comparison, derived from the own SQLCipher
identity or the currently signed MLS tree (not a server directory). The v2 ABI exposes the own
comparison code and an exact per-installation out-of-band compare/revoke command for historical
pre-release diagnostics. The app no longer exposes the identity/code/QR dialog or requires its
receipt to send. A signed device-removal Commit deletes an old local approval so re-addition
cannot inherit it.
The separate read-only `local_comparison_snapshot` v2 command also binds that current signed
roster to its group, epoch and membership revision, with one comparison bit per installation.
The KMP chat lock now requires that exact native header/roster to match an enabled live relay
state, rather than trusting a remote flag or an old local group by itself. The signed native
roster plus live relay match is a required product send condition, but cannot guarantee relay
freshness after the read or verify a real-world identity. These Rust/Kotlin paths and their
three-device/migration/ABI tests were written, but **current edits have not been compiled or run**.
Product DI uses the signed tree and full live relay roster as a fail-closed condition for media
preflight, new message preparation and retries; there is no separate code/receipt gate. The v2
`prepare_content` request now requires a complete canonical live roster; Rust compares it with
its current signed tree inside the SQLCipher sender-ratchet transaction and rejects a mismatch
before advancing a generation. A committed ciphertext is never posted under a different
relay roster, even if epoch/revision are unchanged. New native ABI, policy and retry regression
tests are **written but not run**. A network read cannot prove server freshness after the read.
First-observed signers may send after the owner-bound MLS tree, live relay epoch/roster,
pending-transition and native outbox checks pass. Their real-world identity is NOT independently
verified. Rust/Kotlin membership and rotation/successor-join tests for the current edits are
**not compiled or run** in this sandbox; earlier smoke runs do not validate these changes.

The bounded `metochat_mls_v2_execute` C ABI exposes these initial/session operations through the
**same** owner-bound handle as v1 enrollment (see the header for its exact wire/ownership contract).
`AndroidMlsKeyVault`, `AndroidMlsSessionBridge`, and `jni/metochat_mls_jni.c` now wrap a
no-backup SQLCipher file with an Android Keystore AES-GCM key, use the same serialized handle,
copy/release ABI buffers correctly, and keep reads strictly open-only. A common KMP
`NativeMlsSessionAdapter` maps the ABI to the data layer and always refuses to mark a first-
observed directory independently verified. Isolated device instrumentation is present; the JNI C
shim passes a host-header syntax check. On 2026-11-01 a user reported a successful Android
arm64-v8a Rust release cross-build and `:core:data:connectedAndroidDeviceTest` on an SM-S911B;
this task exercises six synthetic test cases, not a live account or cross-platform chat. Rust
host unit tests, independent security validation and release artifact auditing remain open.

Android now registers this same owner-bound host in its data-layer DI and attempts one-time
provisioning/KeyPackage publication **only after** its authenticated device-session registration
and refresh succeed. The app's sign-out/account-switch eraser closes the handle, rotates the
no-backup device ID (avoiding server-pinned key replacement) and invalidates all production MLS
vault aliases/files before publishing a different owner. The manual JNI `.so`
files must be packaged before the app can actually use this host; missing libraries stop before
creating an identity. iOS now registers `IosMlsSessionBridge` using Kotlin/Native C interop with
this same v1/v2 ABI, a ThisDeviceOnly Keychain SQLCipher key, a no-backup installation ID, and
owner-switch erasure. The user's first standalone iOS simulator run executed 501 tests
(497 passed, four failed): the adapter pinning test exposed a source bug subsequently fixed,
while three Keychain cases lacked an app process (`-25291`). An initial signed test app failed
at `-34018`; signing restricted entitlements into the ad-hoc signature then prevented
SpringBoard launch. Linking test-only XML/DER entitlements into the Mach-O fixed launch and
Keychain access, exposing `CIPHER_UNAVAILABLE` in Rust. Isolating SQLCipher's SQLite symbols
from Room's SQLite fixed that smoke path in the next Mac run: **three signed simulator
Keychain/SQLCipher tests passed (3/3) on 2026-11-01**. A subsequent signed `all` run with
file-based stdout/stderr capture passed the **full 501/501 `core:data` suite**, including the
corrected adapter test. The iOS device archive, frameworks and product app remain unverified;
this is NOT iOS product validation.
The MLS migrations and direct-reopen function were applied to the linked development project;
a live direct/group send between actual installations after the current edits has **not** been
validated. The separate authorized three-chat dev cleanup did not delete profiles, device
sessions/directory, Storage or local histories. An isolated macOS arm64 Desktop native/JVM smoke passed, but Windows/Linux builds,
Desktop product execution, complete offline/reconnect lifecycle and membership Commit builds,
remaining member-edit/metadata UI integration, independent review of first-contact risk, full-database rollback detection and cross-installation
validation of the MLS ciphertext-media app path remain open. Never ship an unreviewed engine or substitute the disposable `tools/openmls-feasibility`
probe (which also supports plaintext storage). Product adapters now accept first-observed signers
without a code/receipt, but still enforce owner/signed-tree/relay/epoch/outbox protections. The
older isolated smoke tests used synthetic accounts and did not contact Supabase.

## Manual verification on a Rust-equipped machine

1. Run `cargo generate-lockfile --manifest-path core/mls-native/Cargo.toml` and review/commit the
   resolved production `Cargo.lock` and full transitive/native license inventory (T03).
2. Run `cargo test --locked --manifest-path core/mls-native/Cargo.toml` on each supported host;
   native tests cover the three-device initial Welcome, recipient re-open, signed package/ref
   checks, stale pins, exact retries, transactional rollback, application sender/receiver/own
   echo/history/drafts, and the v2 ABI. They have not run here.
3. Run `./gradlew :core:data:jvmTest` for the common adapter/coordinator tests on a JDK/Gradle
   machine and `npm test --prefix tools/group-e2ee-tests` for the isolated SQL/RPC suites.
4. Run the separate Android device smoke test below. It covers the native file/Keystore/JNI
   boundary, not a logged-in user's actual chat or cross-platform interoperability.

## Manual Android phone smoke test (no app account or Supabase changes)

Prerequisites: JDK/Android SDK+NDK, Rust **1.91+** with `cargo` and `rustup`, a connected
**arm64-v8a** phone with USB debugging, and a working Gradle environment. Use the project's
minSdk 24; the script cross-compiles both libraries with the NDK API-24 clang wrapper and uses
NDK `llvm-ar`/`llvm-ranlib` for the vendored SQLCipher/OpenSSL C dependencies.
It runs Cargo and rustc from the active **rustup** toolchain, even when macOS Homebrew's Rust is
first on `PATH`: the Android Rust standard library installed by `rustup target add` is not present
in Homebrew's sysroot. If the script reports a missing `libcore`, ensure there is enough disk space
and reinstall that rustup target before retrying; do not proceed to the device tests without both
`.so` files.

```sh
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/<installed-version>"
rustup target add aarch64-linux-android
./scripts/build-android-mls-native.sh arm64-v8a
adb devices
./gradlew :core:data:connectedAndroidDeviceTest --stacktrace
# Optional: compile the actual app with packaged native host. Dev MLS migrations are installed;
# this still does NOT prove a live direct/group product send or production deployment.
./gradlew :androidApp:assembleDebug --stacktrace
adb install -r androidApp/build/outputs/apk/debug/androidApp-debug.apk
```

If AGP's device-test task or class-filter property differs locally, list the actual tasks with
`./gradlew :core:data:tasks --all | grep -i deviceTest` and run its connected device-test task.
The test creates **only** random synthetic owners and an isolated
`noBackupFilesDir/mls-native-device-tests` vault namespace, and erases its own aliases/files.
It checks SQLCipher's non-plaintext header, a stable signer and exact KeyPackage retry across
close/reopen, first-observed pins, a removed Keystore key, a partial provisioning marker and a
wrong installation/owner. A separate three-store test creates and joins an epoch-1 Welcome,
rejects a tampered Welcome/application wire, stages/completes authenticated application content,
checks exact retry/cursors/history and reopens an encrypted draft. That test calls the native ABI
**directly** with synthetic accounts to exercise crypto; the product sender now accepts
first-observed signers only after signed-tree/live-relay/epoch/outbox checks. No package is
published and no real chat/server is used in this isolated smoke.
The generated `.so` files under `core/data/src/androidMain/jniLibs/<abi>` are gitignored;
review signatures/ABI/license inventory and package **all** supported ABIs before a release.
For an emulator, install the x86_64 Rust target and rerun the script with `x86_64`.
Report the first Rust/NDK/Gradle/test failure with the entire stacktrace; do not erase a real
user's MLS database to make a failed open pass. The local test namespace is separate.

## Desktop product host (macOS native pair built; runtime not verified)

`core:data` now registers one Desktop `NativeMlsSessionAdapter` and a post-authenticated-device
onboarding hook in the actual JVM application Koin graph. The same v1/v2 Rust SQLCipher handle
backs local enrollment, first-observed unverified rosters, Welcome and application state.
The new same-roster epoch path has not been built or executed on Desktop.
On macOS the DB key lives in an app-scoped, unsynchronised login Keychain item (Security.framework
JNI, not a password on a command line); on Windows it is wrapped by CurrentUser DPAPI and only
the ciphertext is saved in the private vault; on Linux it lives in the system Secret Service via
`/usr/bin/secret-tool` (secret on stdin, not argv). Missing/locked OS storage, native libraries,
changed installation, partial writes and missing keys fail closed. The desktop installation ID
is no longer read from the backed-up general preferences; sign-out rotates it and invalidates
OS credentials before deleting only the validated MLS vault. A process-wide file lock prevents
two Desktop instances from opening the same native identity concurrently.

Build the native pair **on each target host**, before any Desktop package task: macOS/Linux use
`./scripts/build-desktop-mls-native.sh`; Windows x64 MSVC uses
`./scripts/build-desktop-mls-native.ps1` in a VS Developer PowerShell. The scripts require Rust
1.91+, a JDK with JNI headers, and Xcode CLT (`clang`) / Linux `cc` / Windows `cl.exe` as
appropriate. Linux also requires a running Secret Service and the OS-provided `secret-tool` at
runtime. The scripts put an ignored Rust cdylib, JNI shim and SHA-256 manifest in
`core/data/src/jvmMain/resources/metochat/mls-native/<host>`; Desktop packaging refuses a
missing native pair. The JVM checks both hashes and ABI version before use. No native binaries,
keys, credentials or generated data are committed to Git. The macOS arm64 Rust/JNI native pair
and manifest **built on the user's Mac**; the filtered, isolated three-case macOS JVM smoke task
subsequently reported `BUILD SUCCESSFUL`. Windows/Linux builds, product OS-vault behavior,
installation packages and live-server flows are not verified. A release still needs code signing,
transitive license/artifact audit, OS storage review and cross-platform tests.
Native provider wiring alone never grants send permission or allows plaintext fallback. The
product now accepts a first-observed signer without a comparison receipt, but requires a fresh
owner-bound signed MLS tree, exact active relay roster/epoch, no pending transition and its
protected outbox. This does NOT independently authenticate a peer.

## Manual macOS Desktop native smoke (offline; no app account or Supabase changes)

On a Mac with an unlocked login Keychain, install a JDK with JNI headers, Xcode Command Line
Tools and the active rustup Rust 1.91+ toolchain. Gradle also requires this project's usual
Android SDK for KMP configuration. The macOS build script selects the macOS SDK explicitly for
both Cargo's C dependencies and the direct JNI clang step; `xcrun --find clang` alone does not
select system headers if the shell inherited another SDK. It stops before building if the macOS
SDK has no `stdio.h`. Run these commands **one at a time**, from the user's existing checkout;
stop on the first failure and send its complete output/stacktrace:

```sh
cd /Users/bordo/AndroidStudioProjects/MetoChat
git fetch origin arena/d7b6ed64-metochat
git switch arena/d7b6ed64-metochat
git pull --ff-only origin arena/d7b6ed64-metochat
./scripts/build-desktop-mls-native.sh
./gradlew :core:data:jvmTest --tests '*DesktopMlsNativeSmokeTest' --stacktrace --no-daemon
```

Do **not** run the JVM smoke until the native script completes and writes both the shim and
`sha256.txt` under the ignored `macos-<arch>` resource directory. The test uses new random
UUID-suffixed **test-only** Keychain services and `metochat-mls-native-test-*` temporary vaults;
it cannot select the production Keychain service or product MLS root. Its three cases cover
JNI/ABI loading, SQLCipher header and wrong-key rejection, signer/KeyPackage cold reopen, v2
JSON, partial provisioning, lost credentials and service-scoped erasure. Cleanup is attempted
for only those random services and temporary files, including on failure; report cleanup errors.
This is **not** an app login, a Desktop package/run, a server migration, or proof of cross-platform
interoperability.
The native Rust lockfile may be generated locally; do not commit generated artifacts without
review. After explicit SDK selection, a reported Mac run built and packaged the Rust engine,
JNI shim and manifest. Cargo warned that rustup's `rust-objcopy` could not load `libLLVM.dylib`
while stripping symbols: this did **not** fail the Rust build, but its toolchain/artifact
implications still need review before release. The first JVM smoke run compiled, then all three
cases failed **before calling JNI**: the isolated fixture looked up the product FileKit directory,
which is uninitialized in tests. The fixture now avoids FileKit for test-only service roots. On
the user's Mac (2026-11-01), the filtered `:core:data:jvmTest` rerun reported `BUILD SUCCESSFUL`
with the three smoke methods selected by `--tests '*DesktopMlsNativeSmokeTest'`. This validates
the isolated macOS JVM/Keychain/SQLCipher path only; neither the installed Desktop product app
nor a real account/server has run.

## Manual iOS simulator/device build and isolated smoke (Mac only; no CI)

Use Xcode with iOS 18.2+ SDK, JDK, Gradle and the active rustup Rust 1.91+ toolchain. Run the
following commands **one at a time in the same terminal**; the `cd` below is the checkout path
from the reported Android build. Substitute it only if your checkout moved. Build the simulator
and device archives BEFORE running the standalone Gradle iOS link/test tasks below. The script
uses the Apple SDK and deployment target without overriding cc's target flags: vendored OpenSSL
already selects `iossimulator-arm64-xcrun` and rejects a second `-target` in CFLAGS. A failed
archive build must be retried before any dependent standalone Gradle link task. Stop at the first
failure; run the `all` signed test command only after `smoke` reports three passing native tests.

```sh
cd /Users/bordo/AndroidStudioProjects/MetoChat
xcode-select -p
xcrun --sdk iphonesimulator --show-sdk-path
rustup target add aarch64-apple-ios
rustup target add aarch64-apple-ios-sim
./scripts/build-ios-mls-native.sh all
./gradlew :core:data:jvmTest --stacktrace --no-daemon
./gradlew :core:data:iosSimulatorArm64Test --tests '*NativeMlsSessionAdapterTest' --stacktrace --no-daemon
./gradlew :core:data:linkDebugTestIosSimulatorArm64 --stacktrace --no-daemon
./scripts/run-ios-mls-signed-tests.sh smoke
./scripts/run-ios-mls-signed-tests.sh all
./gradlew :shared:linkDebugFrameworkIosSimulatorArm64 --stacktrace --no-daemon
./gradlew :shared:linkReleaseFrameworkIosArm64 --stacktrace --no-daemon
```

For an **Xcode** build or signed Archive, the `iosApp` scheme now runs the native build itself:
its `Compile Kotlin Framework` phase selects `device` for `iphoneos` or `simulator` for
`iphonesimulator`, builds the matching Rust archive, then runs Gradle. It fails the build if
Xcode/Rust/Python, the selected Rust target, SQLCipher isolation or Gradle fails. Xcode launched
from Finder gets the normal Rust/Homebrew tool paths in this phase. The main application target
links the matching `libmetochat_mls_native_namespaced.a` **at the final app link** in Debug and
Release, plus Apple's Security framework; neither extension links the MLS library. Kotlin/Native
`Shared` is a *static* framework, so framework linker settings alone must not be relied upon to
supply the Rust C ABI to the final app executable. This fixes the `_metochat_mls_v1_*` and
`_metochat_mls_v2_*` missing-symbol link path without hiding linker errors or weakening signing.
Use your distribution signing profile when archiving; no physical iPhone is needed for an
App Store Connect/TestFlight archive. The separate test-only ad-hoc signature below does not
sign or modify the production app. A Mac Xcode build/Archive of this change remains to be run.

The script builds an uncommitted target-specific `libmetochat_mls_native.a` and derives a
`libmetochat_mls_native_namespaced.a` under `core/mls-native/target/<rust-target>/release`.
The iOS copy rewrites Mach-O `sqlite3*` symbol-table names in BOTH bundled SQLCipher definitions
and Rust references, then Xcode `ranlib` rebuilds its archive index. The original Rust archive
and Android JNI `.so` are not changed. Room's normal SQLite and the private MLS SQLCipher must
never resolve the same unprefixed SQLite symbols: the Mac test reached Rust but failed closed
with `CIPHER_UNAVAILABLE` on all three cases before this isolation. This guards against the
[SQLCipher/SQLite symbol collision](https://github.com/sqlcipher/sqlcipher/issues/385); the
next Mac run passed all three smoke tests after isolation. That before/after result supports the
collision hypothesis, but does not constitute a full release/artifact audit. No SQLCipher check
has been disabled. `core:data` imports the C header through cinterop and links the isolated
archive into its test binary;
`Shared` also links the isolated archive for each Apple target. Run the native build script
before either Gradle link task; cinterop compilation alone cannot provide Rust C ABI symbols.
The default Kotlin/Native `iosSimulatorArm64Test` task uses a bare `simctl spawn --standalone`
process. On the user's Mac, that process reported `-25291` (Keychain unavailable) for all three
MLS smoke tests; each test's `finally` then failed in `eraseAll`, hiding the original exception.
The test fixture now preserves the original failure with cleanup errors suppressed, and Keychain
errors identify their operation. **Do not** disable Keychain protection or silently pass these
smoke cases. `run-ios-mls-signed-tests.sh` packages the *same* linked test executable in a
separately installed iOS simulator app, runs the three smoke cases first and optionally the
whole suite, and fails if they are not all observed to pass. The first Mac run confirmed that
this app launches, but ad-hoc signing **without entitlements** failed at the initial `hasAny`
with `-34018` (missing entitlement). The test executable now links a **test-only**
`application-identifier` and `keychain-access-groups` as `__TEXT,__entitlements` (XML) and
`__TEXT,__ents_der` (DER), following
Xcode's simulator layout (see [xtool simulator fix](https://github.com/xtool-org/xtool/pull/309));
the script verifies both Mach-O sections before ad-hoc signing the disposable app **without**
entitlements in its code signature. It requests no production ID, App Group or APNs capability.
Signing those same Keychain entitlements into an ad-hoc signature previously installed but
SpringBoard refused to start the app; bare `-sectcreate` linker options embed them instead.
The runner skips an unchanged install and never uninstalls every run. After the namespaced
SQLCipher archive was linked, the user ran all three signed simulator smoke tests successfully
(3/3). This validates that isolated test path, NOT the product app. The first signed `all` run
then stalled while the app printed an expected Throwable: a Mac process sample placed the test's
main thread in Kermit's console `write`, not the retry backoff or SQLCipher. The runner now
redirects stdout/stderr directly to files in the simulator's own TMPDIR, copies complete output
into `smoke.log` or `all.log`, and prints short progress to the terminal. It does **not** mute
the production logger or skip any test. If a test stops advancing for two minutes, it samples
and terminates **only** the disposable test app; the local sample is named
`all-hang-<pid>-sample.txt`. On 2026-11-01 the user ran the updated runner on a Mac: the signed
`all` mode completed with `[  PASSED  ] 501 tests.`, followed by
`Signed iOS all test verification passed: 501 real simulator tests.` This verifies the test-only
linked data-module suite, not the Xcode product app, device archive or live chat. On a launch
denial the runner saves section/signature details and a short simulator process window as
`smoke-signature.log` and `smoke-launch-diagnostics.log` beside `smoke.log` under
`core/data/build/ios-mls-signed-tests`. **Review diagnostics before sharing**: system logs and
process samples can mention other simulator apps. If signing, linking or tests fail, stop and
share the first error and relevant logs; do not change product Keychain behavior.
The simulator tests use fresh random owner IDs, a private test directory and a separate
Keychain service; they never open or delete a logged-in user's database. They cover a stable
signer and exact KeyPackage bytes across close/reopen, a SQLCipher (not plaintext SQLite)
header, a wrong key/owner, a missing Keychain item, a partial reservation, and service-scoped
erasure. The installation ID test ignores a backed-up legacy preference and checks rotation.
A build/smoke result is NOT live onboarding, three-device interoperability or a product send
permit. This smoke cannot establish the product signed-tree/live-relay send checks or prove
first-contact identity; do not delete a real vault to make a failed open pass. If a command fails, share that first error and its stacktrace for a code fix.
Gradle's `--stacktrace` does not print the individual test exceptions. From the project root,
run the following separately to extract failures from the existing simulator XML (no rerun):

```sh
cd /Users/bordo/AndroidStudioProjects/MetoChat
python3 - <<'PY'
from pathlib import Path
from xml.etree import ElementTree as ET
reports = Path('core/data/build/test-results/iosSimulatorArm64Test')
files = sorted(reports.rglob('*.xml'))
print(f'Found {len(files)} simulator XML reports in {reports}')
failures = 0
for path in files:
    root = ET.parse(path).getroot()
    for case in root.iter('testcase'):
        for failure in (*case.findall('failure'), *case.findall('error')):
            failures += 1
            print(f'\n{path}: {case.get("classname", "")} {case.get("name", "")}')
            print(f'Message: {failure.get("message", "")}')
            print((failure.text or '').strip()[:8000])
print(f'Printed {failures} test failures')
PY
```

Share any newly failing test messages/stacktraces; Gradle's console alone does not identify
individual test causes. For the signed test app, share its script console and saved log instead.

The host MUST generate a different high-entropy 32-byte key and installation ID for each
installation, keep the key in an OS credential vault (never the DB/backup), use an app-private
parent directory, serialize access to the store, and never replace a missing key or incomplete
store with a fresh identity for an existing installation. `generate_packages` must return only
committed public packages; `unpublished_packages` retries their *exact* bytes, and
`mark_published_batch` is called only after the corresponding RPC succeeds or the authenticated
exact-wire confirmation RPC matches every acknowledged reference. The server may have consumed
packages after a lost reply; `confirm_mls_key_package_publications` can still confirm them.
A mismatch must stop instead of regenerating the identity. A server directory alone does not
authenticate a recipient's public key.
