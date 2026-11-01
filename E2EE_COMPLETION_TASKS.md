# First-public-release E2EE completion checklist

**Status: open; not a release approval.** Updated 2026-11-01. Scope: Android, iOS, Desktop; new
direct and group chats, independent installations, all user-generated content, attachments, and
offline use. This is the path to the agreed WhatsApp-like **experience**, not WhatsApp protocol
compatibility.

**Definition of done:** A newly installed user can start a direct or named group chat and exchange
content without a mandatory QR/key-comparison step. Each installation has its own keys; optional
independent verification remains available. Every supported content path is encrypted before it
leaves the sender, and a server or outdated client cannot make it plaintext. Offline delivery,
membership changes, and account/device lifecycle work on all three platforms. A missing key, changed
identity, unavailable native store, unsupported version, or failed upload stops safely without a
plaintext fallback.

## Known starting point — do not confuse scaffolding with completion

- The repository contains MLS SQL/RPC transport, KMP coordination/interfaces, isolated PGlite/Deno
  tests, and an **experimental** Rust/OpenMLS probe. `core/mls-native` now contains a SQLCipher-only
  device identity/KeyPackage store, initial Welcome/group, epoch-1 application state and a v2
  native session ABI. It is NOT a complete app-connected native session provider or product engine.
  The probe still has a plaintext-store mode and disposable identities;
  do not register the probe or this incomplete new crate in app DI.
- Android has a Keystore/JNI `MlsNativeSessionStore` registered and guarded post-session enrollment;
  its native `.so` files still require manual NDK packaging. An iOS Keychain/C-interop host is now
  wired in source and awaits a Mac native build/simulator smoke; Desktop still lacks a provider.
  The MLS server migrations have not been deployed. The new conversation path refuses unprovisioned
  creation and never falls back to legacy messaging. `verify_before_send` remains false on both
  product adapters, so product sends and named MLS groups are not usable yet.
- `supabase/MLS_TRANSPORT.md` marks the MLS migrations as not deployed. SQL fixture wire tests
  are **not** cryptographic interoperability. The isolated Android device smoke below is a real
  device run with synthetic identities, not a live chat or cross-platform test. `verify_before_send`
  remains in force.
- Room schema export (F05) and real-device APNs delivery (F01) remain open. Do not add CI/CD
  workflows; build/test logs can be collected manually on equipped machines.

Check a task only when its **acceptance condition** passes. A Kotlin fake, one-platform build,
SQL-only test, or successful C ABI smoke test does not satisfy a cross-platform product task.

## 1. Select and secure the protocol foundation — blocking

- [ ] **T01 — Approve the production protocol and license.** Record the first-contact threat model,
      automatic trust policy, identity-change behavior, supported cipher suites/wire versions,
      multi-device/recovery semantics, and OpenMLS/SQLCipher dependency and license review in an
      approved ADR. Use permissively licensed dependencies only; do not add AGPL libsignal.
    - **Acceptance:** reviewers accept the design and its explicit identity-assurance limits; the
      server's key-directory response alone is never labelled independently verified.
    - [x] Recheck candidate repositories' license identifiers (OpenMLS MIT, SQLCipher BSD-3-Clause,
      libsignal AGPL-3.0) via the GitHub API; this is not a transitive-license audit.
    - [x] Draft the owner/device, first-contact and rollback threat cases and record the candidate
      versions/test ciphersuite in proposed ADR 0059.
    - [ ] Obtain an independent **design review** of first-contact risk and licensing assumptions;
      record the product owner's decision and accept ADR 0059 before checking T01. The production
      `Cargo.lock`, transitive-license inventory and final implementation security review follow
      T03 and T20; do not block coding on them.
- [x] **T02 — Inventory every content and bypass path.** Map the current direct/group writers, RPCs,
      triggers, Storage buckets, old-client routes, local caches, Edge Functions, and UI surfaces
      for text, edits, replies, reactions, polls, locations, stickers, media, group metadata,
      previews, notifications, widgets, search, and exports.
    - **Acceptance:** every discovered surface is classified as already protected, deliberately
      metadata-only, explicitly fail-closed, or outstanding work with a concrete implementation
      and negative-test owner (T12–T17). Completing those implementations is a later task, not a
      prerequisite for finishing the inventory.
    - [x] Map current known paths and outstanding leak/bypass tests in
      `docs/qa/e2ee-content-surface-inventory.md`.
    - [x] Write repository guards and Kotlin regression tests for MLS/E2EE server search, unknown
      plaintext edits and unknown plaintext reactions. Kotlin compilation/device runs remain open.
    - [x] Review current client RPC/Storage, Edge, local-cache and notification call sites and map
      outstanding paths to T12–T17 in the inventory. Implement and test them under those tasks.

## 2. Build one real owner-bound native MLS engine — blocking

- [ ] **T03 — Replace the disposable probe with a production Rust library.** OpenMLS and SQLCipher
      must use an encrypted store in *every* shipping configuration: owner + installation binding,
      schema/version management, transactional group/key persistence, recovery after interrupted
      writes, replay protection, and no plaintext SQLite option in the app. Commit a resolved
      production `Cargo.lock` with exact native versions and a transitive-license inventory;
      require `--locked` in manual build/test commands.
    - **Acceptance:** fresh/open/restart, wrong owner/key, corrupted/rolled-back state, and
      reinstall tests fail closed; inspect the on-disk database and app logs for plaintext/keys.
    - [x] **Code written:** `core/mls-native` adds a SQLCipher-only owner/installation-bound
      OpenMLS signer and transactional KeyPackage/outbox store with restart, wrong-key/owner,
      plaintext-file and unknown-format fail-closed tests. Epoch-1 group/application ratchets now
      share that store. User-reported Android arm64-v8a and iOS simulator Rust release archives
      built; the standalone iOS test binary linked and executed. Rust host unit tests, real schema
      migration, full-file rollback detection, production lockfile/license audit, iOS device
      and Desktop linkage remain open.
- [ ] **T04 — Protect and lifecycle-manage native keys on each OS.** Android Keystore, iOS Keychain,
      and an appropriate protected credential store for every supported Desktop OS must protect the
      database/cache keys independently of the database. Define lock/unlock, backup/restore, sign-out,
      account switching, key loss, and device revocation behavior.
    - **Acceptance:** deleting/losing an OS key never silently creates a replacement identity for an
      existing store; one account cannot open another account's data.
    - [x] **Code written (Android):** an AES-GCM-wrapped random SQLCipher key in no-backup app-private
      storage, a non-exportable Android Keystore wrapping key per owner/device, open-only reads,
      explicit one-time provisioning, and production sign-out/account-switch native erasure and
      durable Android installation-ID rotation before `LocalDataOwner` publishes another owner.
      The ID moves out of backed-up general settings to `noBackupFilesDir` to avoid a cloned device
      ID with a new signer. Isolated device tests exercise key loss, partial provisioning, changed
      installation, multi-owner erase and restart; the Android device-test task passed on an
      SM-S911B per the 2026-11-01 user log.
    - [x] **Code written (iOS; NOT built/tested on a Mac yet):** `IosMlsKeyVault` stores a unique
      random SQLCipher key in an app-scoped, ThisDeviceOnly Keychain item, keeps the database and
      reservation under a no-backup file-protected directory, and refuses partial/lost-key/wrong-
      owner opens. `IosDeviceIdentity` ignores the backed-up legacy preference, atomically writes
      a no-backup installation ID and rotates it before native sign-out/account-switch erasure.
      Simulator-only isolated key loss, restart, partial-marker and owner tests are written. Mac
      build, backup/restore, race/revocation and OS protection review are still outstanding;
      Desktop still has no protected vault.
- [ ] **T05 — Implement independent per-installation enrollment.** Generate and persist the native
      signing identity and one-time KeyPackages; bind the enrolled device to the current
      authenticated installation, register/publish via the existing MLS RPCs, replenish consumed
      packages, and stop using revoked sessions.
    - **Acceptance:** two installations of one account have different identities; restart and retry
      do not republish or claim a KeyPackage incorrectly; a revoked installation cannot join or
      send.
    - [x] **Code written:** SQL one-time KeyPackage directory/register/claim RPCs and KMP remote
      transport are written (not native device enrollment).
    - [x] **Code written:** SQLCipher-only native signer/KeyPackage generation and durable
      unpublished-package retry/ack APIs are written, now called through Android and iOS OS vaults.
    - [x] **Code written:** authenticated per-installation availability and exact-publication
      confirmation RPCs, KMP registration/replenishment coordinator and lost-reply/owner-switch
      tests. Confirmation handles a package claimed after its publish reply was lost. SQL tests
      pass; Android arm64 native/JNI and device-test compilation/link passed, but KMP host unit
      tests, live registration and other target platforms remain unverified.
    - [x] **Code written (Android):** actual platform DI registers one native session host and
      performs one-time Keystore/DB provisioning and exact-package MLS registration only after
      the authenticated device-session RPC and refresh succeed. Sign-out rotates the durable,
      non-backed-up installation ID before invalidating vault keys, so the new signer cannot reuse
      the server's old device ID. Missing native libs/key or remote failure stays unavailable.
      Live registration/reconnect retry, revoked-device races and server migrations remain open;
      the isolated Android device test did not exercise the authenticated server path.
    - [x] **Code written (iOS; Mac test pending):** the iOS DI now binds the same
      `NativeMlsSessionAdapter`/`MlsDeviceEnrollment` to `IosMlsSessionBridge`. The post-device-
      registration flow explicitly creates a signer only for an entirely unused vault, then
      publishes and confirms the exact pending packages. `SessionLocalDataOwner` closes/erases
      Keychain/SQLCipher before another owner is published. Live registration, revocation,
      offline retry and actual iOS ABI execution remain unverified.
- [ ] **T06 — Implement identity pinning and an honest first-contact policy.** Pin device identities
      locally; detect changed keys, device-set changes, stale directory revisions, and
      split/rollback observations. Specify how routine first contact can proceed without mandatory
      QR while preserving an optional independent verification/safety-number flow and an
      exceptional-change warning.
    - **Acceptance:** server substitution cannot silently acquire an *independently verified* label
      or replace an already-attempted recipient; any residual first-contact risk is documented and
      approved before changing the current gate.
    - [x] **Code written:** the encrypted native store/C ABI now persists complete first-observed
      rosters as **unverified**, refuses changed signers/device sets and monotonic-revision
      rollback, and checks the owner's own signer. Independent verification, authorized device
      additions, host integration and policy review remain open.
- [ ] **T07 — Complete the initial Welcome transaction.** In the same native store, validate each
      claimed package/reference/roster, create and persist the epoch-1 group and immutable Welcome
      outbox, then support exact retry. Recipients decrypt/verify the Welcome and persist their
      group *before* ACK; activation follows all real joins and a fresh membership check.
    - **Acceptance:** direct and group setup across multiple devices survives lost RPC replies,
      offline recipients, and process death without duplicate groups or false ACKs.
    - [x] **Code written:** SQL single-use Welcome/ACK/activation and KMP sender/recipient
      orchestration are written (not yet connected to the native engine).
    - [x] **Code written:** `core/mls-native/src/initial.rs` now prepares a real OpenMLS epoch-1
      group and immutable Welcome in the owner-bound SQLCipher transaction, reopens exact retries
      and validates/decrypts each recipient's Welcome before a local receipt. Rust multi-device,
      tamper and interrupted-write tests were added but cannot run here; app ABI/interop and a
      real platform provider are still open.
- [ ] **T08 — Complete native application send/receive/history.** Implement
      `MlsNativeSessionStore`'s existing prepare, immutable outbox, sender sealed history, receive
      stage/complete, contiguous delivery cursor, pending replay, and encrypted drafts on that same
      store. Bind wire, inner content/context, sender credential, epoch, conversation, client ID,
      and server order; never trust a server-claimed sender identity.
    - **Acceptance:** simultaneous send, retry, duplicate/reordered/tampered wire, own-device echo,
      restart, and send-versus-join tests produce one authenticated result or a visible safe
      failure—never a second encryption for the same attempted ID.
    - [x] **Code written:** SQL opaque application relay/ordered inbox and KMP send/receive/outbox
      coordination are written (not yet connected to the native engine).
    - [x] **Code written:** `core/mls-native/src/application.rs` now implements epoch-1 OpenMLS
      send/receive on the owner-bound SQLCipher connection, atomic ratchet/outbox/SQLCipher-encrypted
      sent history, exact retry and own-device echo, staged then completed monotonic delivery cursor, protected
      paginated history/pending and drafts. Multi-device/tamper/restart/v2 ABI Rust tests are
      written but cannot run here. Membership Commits, native↔KMP binding, independent verification
      and real app/device acceptance are still open.
- [ ] **T09 — Implement ordered MLS membership Commits.** Add/remove devices and people, rotate
      epochs, authenticate the resulting roster, distribute/confirm Commit and Welcome in a defined
      order, and prevent removed devices from reading new content. Handle concurrent
      proposals/commits and stale/offline senders.
    - **Acceptance:** group add/remove and a new/revoked account installation work while messages
      are in flight, with no epoch skip, stale-roster send, or old-member access to later messages.

## 3. Connect the engine to the actual apps — blocking

- [ ] **T10 — Build and link the native ABI on all targets.** Ship audited, versioned
      C/JNI/Swift/Kotlin bindings and signed/native artifacts for Android, iOS, and Desktop; define
      ownership of buffers and typed, non-secret errors.
    - **Acceptance:** real Android↔iOS↔Desktop wire interoperability tests, cold starts, and
      platform packaging/link checks pass; no test-only or plaintext implementation is packaged.
    - [x] **Code written:** Isolated C/Swift/JNI host-loader smoke probes exist (not app packaging
      or a production binding).
    - [x] **Code written:** `core/mls-native/include/metochat_mls_native.h` and `src/ffi.rs`
      define a versioned, typed enrollment/KeyPackage C ABI with explicit buffer ownership and
      non-secret error codes; the C header passes a syntax check.
    - [x] **Code written:** `src/session_ffi.rs` and the C header add bounded version-2 initial
      Welcome and epoch-1 application session calls on that same handle; native ABI test cases
      are written and C11 header syntax checks pass. `NativeMlsSessionAdapter.kt` maps those
      operations into KMP's real session interfaces via a serialized host-bridge contract, with
      fake-bridge owner/pin/row/draft tests. Directory rows are now all validated before any
      native first-observed pin is written. The isolated Android arm64 native/JNI/device-test
      build passed; an iOS simulator test binary linked and ran (four tests still failing).
      Audited artifacts, host unit tests, iOS device and Desktop linkage, MLS Commits and
      cross-platform app interoperability remain open.
    - [x] **Code written (Android):** a JNI v1/v2 transport that copies and frees Rust-owned
      buffers, checks ABI version/status, a Keystore-bound serialized `AndroidMlsSessionBridge`,
      manual arm64-v8a/x86_64 NDK packaging (with other ABIs selectable), and isolated
      `androidDeviceTest` coverage, including three synthetic, isolated native stores joining an
      epoch-1 group and opening an application wire (direct ABI only, not a product send permit).
      A user-reported arm64-v8a Rust release build packaged both `.so` files, and
      `:core:data:connectedAndroidDeviceTest` finished BUILD SUCCESSFUL on an SM-S911B on
      2026-11-01 (six synthetic cases discovered in the previous run). Native artifact/signature
      review, Rust host unit tests, iOS/Desktop and real cross-platform wire interoperability
      remain open.
    - [x] **Code written (iOS; simulator runtime failures still open):** the same header's v1/v2 ABI
      is imported via Kotlin/Native C interop, checked for version/status and called under one
      serialized handle. Rust-owned v1/v2 buffers are copied and freed with the matching API,
      never logged. `scripts/build-ios-mls-native.sh` builds device/simulator static archives and
      the `Shared` framework links the target-specific archive; isolated simulator smoke tests
      are written for SQLCipher, Keychain, exact KeyPackage retry and fail-closed loss. A user
      built the simulator archive and linked/ran 501 tests (four failed); the standalone test
      runner reported Keychain unavailable (`-25291`). The first signed app-hosted run executed
      three tests but its ad-hoc signature lacked Keychain entitlement (`-34018` at `hasAny`).
      The next attempt signed with an isolated test-only app identifier/Keychain group and
      installed, but SpringBoard denied its launch before the tests; its reason is not yet known.
      The runner now reinstalls only the disposable app and captures signed metadata and launch
      diagnostics for the next Mac attempt. This is not a passing iOS smoke test, device/framework
      build, or cross-platform product test.
- [ ] **T11 — Register the real provider and finish onboarding.** Register one
      `MlsNativeSessionStore` in each `platformDataModule`; connect account/device enrollment,
      KeyPackage publication, conversation creation, Welcome inbox/activation, send/receive,
      foreground/reconnect sync, pending replay, and sign-out cleanup to the existing KMP
      repositories.
    - **Acceptance:** the shipped UI—not a standalone probe—creates a chat and sends/receives on all
      targets after reinstall/restart; missing enrollment never routes to legacy RPCs.
    - [x] **Code written:** Common DI/repository routing and startup/reconnect hooks are written;
      missing native provider keeps them fail-closed.
    - [x] **Code written:** `NativeMlsSessionAdapter` maps v1/v2 native enrollment, first-observed
      directory, Welcome, application send/receive/history, pending and drafts into KMP contracts.
      It deliberately returns false for `isVerifiedForSend`; both Android Keystore/JNI and iOS
      Keychain/C-interop hosts are now app-registered with post-device-session onboarding and
      owner-switch erasure. Android arm64 artifacts passed a synthetic device test; iOS linkage
      and simulator tests await a Mac, Desktop lacks a host, and server migrations/release artifact
      review remain open. This does not enable an independently unverified send on any platform.
- [ ] **T12 — Make every client content feature use the protected path.** Encrypt text,
      replies/quotes, edits, forwards, reactions, polls, locations, stickers, system/user-generated
      events, group titles/photos, and relevant metadata before transmission; preserve correct read
      receipts and local timeline/search/preview behavior.
    - **Acceptance:** each feature has sender→recipient tests plus a server-value inspection; named
      group creation and membership management work without sending a plaintext name/photo.
    - [x] **Code written:** KMP MLS text preparation/routing and legacy edit/reaction/search leak guards are written (non-text content still missing).
- [ ] **T13 — Encrypt files before Storage upload.** Generate independent authenticated per-object
      keys; seal bytes, captions, filenames/sensitive metadata, thumbnail/previews, and recipient
      key envelopes as appropriate. Bind authorization and conversation/epoch context; handle upload
      retry, recipient download, cancellation, deletion, and key/roster changes mid-upload.
    - **Acceptance:** honest clients upload only encrypted objects for new chats; old
      upload/reference routes cannot attach plaintext to an MLS conversation. A server cannot prove
      that arbitrary opaque bytes supplied by a malicious client are encrypted; document this limit.
- [ ] **T14 — Preserve privacy in local and peripheral surfaces.** Native encrypted drafts/history
      and protected temporary media must not leak into Room JSON, logs, shared preferences, widgets,
      notification payloads, exports, app backups, or desktop caches. Push may carry routing
      identifiers, not decrypted content; preview/search/export decrypt locally under the owner's
      policy.
    - **Acceptance:** inspect actual device/desktop storage, a captured push, logs, and an export
      after send, restart, sign-out, and account switch.
    - [x] **Code written:** KMP refuses plaintext Room MLS drafts/outbox and accepts native protected
      history only when a provider is present.
    - [x] **Code written:** The owner-bound native SQLCipher store now holds epoch-1 sent/received
      history and drafts, with exact own-device echo and no Room plaintext copy. Actual OS vault,
      backup/log/export/widget inspection and platform hookup remain open.
## 4. Enforce the protocol at the server boundary — blocking

- [ ] **T15 — Complete transport for Commit epochs and device lifecycle.** Add forward-only SQL/RPC
      changes for ordered Commits, new-device joins, removals, epoch/version checks, and
      membership/device-set changes; integrate server authorization with the native receipts, not as
      proof of cryptographic validity.
    - **Acceptance:** PostgreSQL concurrency and RLS tests reject stale writers, unauthorized
      package/Welcome/message access, replay, and improperly advanced epochs.
- [ ] **T16 — Close *all* plaintext and old-client bypasses.** Audit and test direct/group creation,
      edits, media/upload references, group metadata, system rows, URL unfurl, Storage policies,
      privileged services, and remaining legacy RPC `EXECUTE` grants. Enforce a minimum client
      protocol version.
    - **Acceptance:** signed-in/old clients cannot use a deprecated plaintext field/RPC/upload
      route, relabel legacy history as E2EE, or bypass the new protocol route. Supabase cannot
      detect plaintext deliberately disguised as opaque ciphertext by a malicious authorized client;
      inspect actual client uploads in end-to-end tests. Supabase can still see documented routing
      metadata; do not claim metadata secrecy.
    - [x] **Code written:** MLS-from-birth SQL guards/legacy creation revocations and client downgrade checks are written but not deployed.
- [ ] **T17 — Finish generic notification/read delivery.** Verify join/read/clear cursors,
      mute/preferences, and no preview/inline reply downgrade for MLS on Android, iOS, and Desktop.
      Complete **F01** with signed real-device APNs delivery and negative/privacy tests; existing
      mocked JWT/APNs tests are not enough.
    - **Acceptance:** offline, delayed, revoked, muted, and already-read pushes do not disclose
      content or resurrect cleared notifications.
    - [x] **Code written:** MLS SQL read/clear cursors, generic Edge push, and Android preview/inline-action guards are written (real APNs still pending).
## 5. Cross-platform proof and release — blocking

- [ ] **T18 — Run manual real-toolchain builds and tests.** On equipped machines build
      Rust/SQLCipher + Android NDK/JNI, iOS/Xcode/Swift, and Desktop/JVM artifacts; run KMP/unit,
      native, SQL/PGlite, Deno, actual PostgreSQL/RLS/concurrency, and end-to-end tests. Save manual
      command output and exact dependency/artifact versions; do **not** add a CI/CD pipeline.
    - **Acceptance:** encrypted direct/group messages and media work across *three independently
      enrolled installations* on Android, iOS, and Desktop; offline/restart, KeyPackage depletion,
      add/remove, revocation, corruption, and malicious wire cases pass.
    - [x] **Code written:** Nine isolated PGlite test groups pass locally; this is not native, PostgreSQL-concurrency, or device validation.
    - [x] **Android device smoke passed (user log, 2026-11-01):** the arm64-v8a Rust release
      cross-build packaged the native/JNI libraries and
      `./gradlew :core:data:connectedAndroidDeviceTest --stacktrace` finished BUILD SUCCESSFUL on
      an SM-S911B (six synthetic cases discovered in the previous run). This proves only the
      isolated Keystore/JNI/SQLCipher/epoch-1 smoke path; Rust host tests, cross-platform/live
      server acceptance, native artifact audit and production PostgreSQL validation remain open.
    - [ ] **iOS manual proof still needed:** the user successfully built the Apple simulator Rust
      archive (`rust-objcopy` printed a nonfatal missing-libLLVM warning) and linked/executed
      `:core:data:iosSimulatorArm64Test`: **501 tests, 497 passed, 4 failed**. The common adapter
      test `missingOrChangedDevicePinStopsBeforeNativePreparation` exposed premature native pinning
      and its code path is now fixed by validating the entire roster first; a rerun is still
      needed. The three `IosMlsNativeSmokeTest` XML failures report `-25291` (Keychain
      unavailable) in `eraseAll` from the bare Kotlin/Native simulator process, which masked the
      first error. Test cleanup now preserves the primary failure and reports Keychain operation
      names. The first app-hosted simulator rerun successfully booted, installed, launched and
      ran the three native smoke tests, but all failed at `hasAny` with `-34018` (the ad-hoc app
      signature lacked an application identifier/Keychain entitlement). Subsequent runs with
      those **test-only** entitlements in the ad-hoc signature installed but SpringBoard denied
      launch before any tests (`FBProcessExit 64 / RBS 5 / POSIX 163`); the most recent trace also
      showed unfinished uninstall events, not a proven cause. The runner now links the XML/DER
      test entitlements into ONLY the simulator debug test Mach-O and ad-hoc signs **without** a
      code-signature entitlement blob, verifies those sections, avoids unconditional uninstall/
      reinstall, and captures a broader launch window. The first Mac link attempt with these
      sections failed before testing: Kotlin/Native sent `-Xlinker` options straight to Apple
      `ld`; bare `-sectcreate` fixed the link. The next Mac run launched the test app and all
      three smoke cases without the earlier `-34018`, but every case failed closed at Rust
      SQLCipher create with native status 5 (`CIPHER_UNAVAILABLE`). The iOS Rust build script now
      namespaces the bundled SQLCipher `sqlite3*` definitions AND references in a separate
      archive to prevent resolution against Room/system SQLite; both the test and `Shared` Apple
      frameworks link that copy. This collision hypothesis and the adapter fix still await a real
      rerun; no passing iOS test is claimed. The device Rust archive, device/simulator `Shared`
      framework, Xcode app, passing isolated iOS smoke, real server and cross-platform proof
      remain open.
      Individual Mac commands are in `core/mls-native/README.md`.
- [ ] **T19 — Resolve Room schema gate (F05).** Export genuine compiler-generated schema JSON;
      restore/validate historical versions or explicitly approve a first-release clean baseline (no
      public release yet) with a reviewed treatment of existing developer-device data. Add the
      appropriate migration tests; never fabricate JSON/identity hashes or silently erase local
      outboxes.
    - **Acceptance:** `tools/verify-room-schemas.py` passes for the chosen approved strategy and
      real migration/startup tests pass.
- [ ] **T20 — Review security and switch the everyday UX only afterward.** Independently review the
      application protocol integration, first contact, recovery, encrypted media, pinned native
      dependency/license inventory, leak/bypass matrix, and cross-device test evidence. Only then
      revisit `verify_before_send`
      under ADR 0058, allowing automatic first send with optional independent QR/safety-number
      verification and exceptional change warnings.
    - **Acceptance:** approved threat model and security review; no automatic claim of *verified
      identity* or WhatsApp wire compatibility.
- [ ] **T21 — Stage and perform a controlled manual release.** Apply migrations/Edge changes to a
      disposable staging project first, test actual Storage/FCM/APNs, then approve production
      deployment with an old-client block, monitoring, and a **fail-closed** rollback plan (no
      plaintext rollback). Verify deployed migration/function versions and first-run account
      enrollment on all targets.
    - **Acceptance:** release acceptance matrix is signed off and a production smoke test succeeds.
      Do not delete users, Storage objects, or any further live data as part of this checklist; the
      earlier authorized relational chat cleanup is not permission for additional deletion.

**Execution order:** draft T01/T02 → implement T03–T09 → connect T10/T11 → complete T12–T17 →
validate T18/T19/T20 → release T21. T01's independent *design* review and T02's inventory review
may run alongside implementation; both must close before release. T19 can proceed in parallel but
also blocks release. The experimental probe and fixture-only tests do not skip any gate.
