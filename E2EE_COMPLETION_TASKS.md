# First-public-release E2EE completion checklist

**Status: open; not a release approval.** Updated 2026-11-05. Scope: Android, iOS, Desktop; new
direct and group chats, independent installations, all user-generated content, attachments, and
offline use. This is the path to the agreed WhatsApp-like **experience**, not WhatsApp protocol
compatibility.

**Proposed execution plan:** [MLS device-independence delivery plan](MLS_DEVICE_INDEPENDENCE_PLAN.md)
separates the current retained-signer/async-Welcome path, independent future-epoch rejoin, and
the separately gated future recovery-key history restore. It authorizes no database changes or
reset and checks no completion box; all source, security-review and real-device gates remain open.

**Definition of done:** A newly installed user can start a direct or group chat and send
end-to-end encrypted content **without scanning or comparing any QR/code, confirming a
“verified” state, or manually matching devices**. Device setup and changed-roster processing
are automatic for all signed-in installations. The first observed signer is pinned, but **not
independently authenticated**; a malicious server can substitute a key at first contact. The
owner-bound native MLS tree, enabled live relay roster/epoch, pending-transition and exact
protected-outbox checks still gate every new send and retry. Every supported content path is
encrypted before it leaves the sender; missing keys/state, changed signers, revocation, an
unavailable vault or failed upload stop safely without plaintext/legacy fallback. Offline
delivery, membership changes and lifecycle must work on Android, iOS and Desktop. See ADR 0058;
previous manual `verify_before_send`/optional-verification task descriptions are superseded.

**Source cleanup (ADR 0060; not a completion claim):** Removed the unused QR device-link client,
misleading Profile E2EE v1 password-backup UI/stack, unreachable Chat safety-number scan/
comparison UI, orphaned Kotlin MLS code/manual sync APIs, native v2 manual-code commands and
legacy manual re-pin use case. Legacy encrypted-message reading and peer-pin send checks remain; native signed MLS roster/epoch checks
and automatic device reconciliation remain. Historical SQL rows, local native comparison receipts,
export and migrations were not deleted. No active client path opens an old password backup or
manually approves a changed legacy peer key; reinstall access to old E2EE v1 ciphertext may be lost.
The experimental MLS history archive has not been compiled or device-restored. No T01–T20
acceptance box is checked by this cleanup.

## Known starting point — do not confuse scaffolding with completion

- The repository contains MLS SQL/RPC transport, KMP coordination/interfaces, isolated PGlite/Deno
  tests, and an **experimental** Rust/OpenMLS probe. `core/mls-native` now contains a SQLCipher-only
  device identity/KeyPackage store, initial Welcome/group, epoch-1 application state and a v2
  native session ABI. It is wired to Android/iOS/Desktop product DI but NOT a complete or
  releasable cross-platform session engine. The probe still has a plaintext-store mode and disposable
  identities; never register the probe or ship the incomplete new engine.
- Android has a Keystore/JNI `MlsNativeSessionStore` registered and guarded post-session enrollment;
  its native `.so` files still require manual NDK packaging. An iOS Keychain/C-interop host is now
  wired in source; three isolated Keychain/SQLCipher smoke tests and the full 501-test
  `core:data` suite pass in a signed Mac iOS simulator app. The iOS device build and product app
  remain unverified. Desktop now has an OS-vault/JNI provider wired into the actual JVM app graph
  in source. The macOS arm64 native pair built and the isolated Desktop JVM smoke command
  succeeded on the user's Mac; installation packages, the product app and live flows remain
  unverified.
  Read-only linked-project migration history on 2026-11-05 included the MLS migrations from
  `20270101120000` through `20270114120000`, including direct reopen and initial sender
  activation. No migration was applied as part of the current client fix. The new conversation
  path refuses unprovisioned creation
  and never falls back to legacy messaging. The native adapter now accepts first-observed
  signers without comparison receipts; the shared sender still matches the signed tree to the
  complete active relay roster/epoch on new sends and retries. Current edits have not been
  compiled or verified in product apps or across devices.
- **2026-11-05 direct-chat incident (still open):** a read-only inspection found that the
  currently enabled direct MLS group was initially published by iOS, with Android ACKing and
  sending application wires. A participant's server-side clear boundary does not delete the
  native MLS group, and a notification/count is not evidence of decryption. Source now checks
  the native v2 operation-set version on all hosts, refuses to skip the iOS Release native build,
  and lets an initiating device reopen its *exactly matching* active signed group without
  republishing the old Welcome. Host-only operation/link tests pass; the new Kotlin/Rust/iOS
  builds and actual installed app have not been tested here. An old embedded native archive is
  one possible cause of status 1 and backup-status errors, **not** a proven explanation of the
  unreadable chat. No T03/T04/direct-chat cross-device acceptance item is complete on this basis.
- **2026-11-05 pending membership status 11 (source fix; device acceptance OPEN):**
  OpenMLS 0.9 filters *explicit* Add/Remove proposals with the `build` predicate as well as
  queued proposals. The native membership builder passed `|_| false`, dropping its own
  requested changes, staging only a self-update and producing no successor Welcome; that
  maps to `prepare_membership` status 11 and is consistent with the observed logs. A rebuilt
  native run is still needed to rule out other live causes. Source now excludes the pre-existing
  proposal queue, includes the reserved Add/Remove proposals, and checks their staged counts. A read-only dev
  inspection found one claimed successor package for each affected chat; offline inspection
  verified their public Ed25519 leaf/package signatures and package references, but neither
  this nor an SQL receipt proves a native Commit, Welcome or decryption. Status 8 from a
  local comparison during an unactivated intent is a deliberate conflict, not evidence that
  iOS was erased. An account-wide directory pin can advance in the first chat while another
  still has a valid older signed tree: the older tree remains readable for catch-up, but new
  sends, rotations and stable lock indicators still require its exact current pin set.
  Membership transitions accept only exact predecessor or intended successor pins per account;
  an already signed successor in another chat does not roll pins backward. A native regression
  covering two chats and two distinct one-time Welcomes is written but was **not run here**
  (no Rust toolchain). The dev database, claims, native intents and keys were not reset.
  Native iOS/Android builds and real two-device send/decrypt/ACK verification remain open;
  no T03–T07 or recovery acceptance item is checked by this source change.
- **2026-11-05 repeated iOS `load_initial` status 7 (source fix; acceptance OPEN):**
  Native v2 status 7 means an untrusted roster (`IncompleteRoster` or `MissingPin`), not an
  Android-version result. The direct-chat coordinator previously loaded its durable initial
  Welcome *before* checking whether the idempotently returned chat already had an enabled,
  locally signed and matching current MLS group. An epoch-1 Welcome remains in the initiator's
  outbox after activation; a later device-only Commit can advance pins while that old Welcome
  correctly refuses a new bootstrap retry. Now an owner-bound native group is checked against
  the **current** complete signed roster/epoch and live relay first. With a local group, a
  pending relay Commit returns setup-pending without declaring the chat ready or clearing intents;
  disabled initial-Welcome sessions still retry only the exact original wire. Read-only dev
  inspection found one published successor Commit each for direct and group: both still have
  epoch-1 two-member relay sessions, proposed three-member epoch-2 rosters, an author ACK,
  and **no new-target Welcome ACK**. An offline retained ACK is also absent but is not an
  activation requirement under the installed membership-liveness function. These server
  receipts do not prove the local pins, the installed Android binary, a native join or E2EE
  decryption. Four synthetic Kotlin regressions were added but **not compiled or run here**;
  no database rows, native outboxes, claims or keys were altered. Native/product builds and
  two-device acceptance remain open; no T03–T07 completion box changes.
- **2026-11-05 Android JNI crash (packaging fix in source; device still open):** the installed
  Android APK calls the newly added `operationSetVersion()` JNI method, but its packaged old
  `libmetochat_mls_jni.so` does not export it. The iOS Rust archive cannot update an Android
  APK: rebuild the Android Rust/JNI pair for the installed ABI, then build and install an updated
  APK **without uninstalling or wiping the existing native vault**. Source now converts a
  missing native method into a fail-closed encryption-unavailable error instead of an uncaught
  `UnsatisfiedLinkError`; Android app pre-build and the Android packaging script reject missing
  ELF exports. Synthetic host ELF/NDK checks passed; Android Gradle/device execution and actual
  message opening have not been verified by these changes. No completion box changes.
- **2026-11-05 lost-installation first slice (ADR 0061; not a completed recovery):** a chat
  without a ready local MLS cipher can navigate to a device-list mode that shows each
  session's sign-in time, hides bulk sign-out and requires explicit confirmation for **one**
  recognized erased/lost session. No session is auto-revoked. The existing authenticated
  device-only Commit/targeted Welcome/ACK/activation path is unchanged. An isolated direct
  **and** group SQL test using the real exact-session revoke RPC passed: it checks other
  sessions survive, missing recipient ACK blocks activation, the Welcome remains visible,
  old roster sends fail closed, and post-join SQL ciphertext routing works both ways. Its
  placeholder wires cannot prove native cryptography, recipient join, decryption or actual
  device behavior; the new Kotlin/UI tests and product build were not run (JDK unavailable).
  This source patch does not restore old messages or guarantee recovery without a retained
  member eventually opening its app. Safe ACK liveness redesign, authorized External
  Commit/resync and encrypted recovery-key backup remain **open**.
  No T03–T07 or recovery acceptance box is checked on the basis of this SQL/UX slice.
- **2026-11-05 late successor delivery slice (ADR 0061; code written, acceptance OPEN):**
  `20270115120000_mls_late_epoch_delivery.sql` (now recorded on dev) retains per-installation
  activated-Commit routing and the exact targeted Welcome across same-membership rotations.
  A changed membership, exited/revoked device or invalid signed-in session cannot fetch an old
  Welcome. The closed-chat Kotlin worker stops replay at the exact native Commit cursor and
  skips lower-order inbox hints only after their sequential native replay/ACK, not on the
  server's claimed epoch or a later application cursor. The **full isolated PGlite `npm test`
  suite passed** with direct/group and negative-session cases; placeholder SQL wires cannot
  prove OpenMLS joins, decrypts or ACK durability. The new Kotlin tests were written but
  **NOT compiled/run** (no JDK); native and physical-device tests were not run. At the original test snapshot this migration was not applied; a later read-only inspection
  records its version on dev. It alone did not change activation;
  at that stage all changed-membership ACKs remained mandatory (see later `20270117`). This does not
  bridge a changed-membership gap or recover old messages. No recovery acceptance box is checked.
- **2026-11-05 unchanged-roster rotation liveness slice (ADR 0061; code written, acceptance OPEN):**
  `20270116120000_mls_offline_rotation_activation.sql` (now recorded on dev) accepts a same-roster,
  same-revision Commit with no Welcome after the sender's own exact receipt, complete original
  recipient rows, live roster and unchanged epoch; it never synthesizes an offline recipient ACK.
  A retained direct/group member can use the previously added inbox and signed ordered feed to
  catch up later, including after two rotations while its initial Welcome remains pending.
  At this migration revision, changed-membership additions/removals still require **all**
  retained Commit ACKs and every new installation's targeted Welcome ACK; the later `20270117`
  migration narrows only that retained-member wait. The existing KMP rotation sender already tries
  activation after its own native Commit replay and ACK; this change adds no client shortcut.
  The **full isolated PGlite `npm test` suite passed**, including counterfeited/missing receipt
  rows, targeted Welcome substitution, delayed direct/group routing and the unchanged addition
  gate. Native `accept_initial` also permits retrying the byte-for-byte stored initial Welcome
  after same-roster signed rotations when the verified current tree/ledger still matches; this
  prevents a lost initial ACK from becoming an unretryable receipt after catch-up. A native
  OpenMLS/SQLCipher regression for late initial Welcome, two signed rotations, ACK retry,
  persisted Commit ACKs and epoch-1/2/3 decrypt was written but **NOT run** (Cargo unavailable).
  SQL does not validate OpenMLS signatures, native replay or device decrypt; Kotlin/Rust builds,
  physical-device acceptance and live PostgreSQL concurrency were **not** run here.
  It was not installed at the original test snapshot; later read-only inspection records its
  version on dev. It cannot rejoin a wiped device
  without an extant signer or restore pre-loss messages; no recovery box is checked.
- **2026-11-05 changed-membership async activation slice (ADR 0061; code written, acceptance OPEN):**
  `20270117120000_mls_membership_liveness.sql` (now recorded on dev) requires the **original author's**
  exact server Commit ACK and **every new target's** exact Welcome ACK before activation, but
  does not wait for offline retained-device ACKs. It keeps every original recipient row, live
  roster/epoch validation and native-success-first client ACK ordering. A joined target can
  finish an otherwise ready transition without the author reopening; its local native receipt
  stays pending until activation confirms, including after a lost response. For old builds
  which already marked that ACK, a session-bound, target-only metadata inbox lets the new
  client fetch its exact Welcome, revalidate the persisted native group, re-ACK and finish.
  If the author later returns after another signed epoch, its exact previously ACKed and
  activated native outbox is closed before replaying subsequent Commits; a changed relay
  header alone cannot clear it or authorize sending. An orchestration regression was written
  for the wrong/missing activation receipt and later ordered Commit (not Kotlin-compiled).
  New direct tests cover replacement **with and without** a user-confirmed exact-session
  revocation, two-way SQL ciphertext routing, missing/forged receipts, and an old device
  catching up later. Group tests cover two offline retained devices, removal with no target,
  three independent new targets all ACKing, a later self-update and exact replay. The full
  isolated PGlite test suite passed; its base64 wires are NOT OpenMLS proof. New Kotlin
  target-activation, old-client recovery, owner-switch and malformed-page regressions were
  written; **NOT compiled/run** (no JDK). Rust/native/device decrypt and live PostgreSQL
  concurrency were **NOT** run. A later read-only inspection records all three versions on
  linked dev, but does not exercise their RPCs under real concurrency or device cryptography.
  A retained signer still must publish an authorized device-change Commit at least once;
  without cached current signed GroupInfo or a previously created native-state backup, this
  is NOT independent zero-signer rejoin. Pre-loss messages are not restored; no recovery
  acceptance box can be checked yet.
- **2026-11-05 open-chat successor wakeup (source only; acceptance OPEN):** an already
  published targeted successor Welcome now starts the same native-first foreground receiver
  as soon as an online, owner-bound chat opens or a still-open chat reconnects with a missing
  local group and an existing native vault. The foreground/open-chat scans share one mutex;
  two Kotlin receivers cannot consume the same KeyPackage. An unprovisioned or locked vault
  cannot use this path. The foreground pass now joins existing Welcomes, replays native
  Commit receipts and lets retained signers reconcile device changes **before** a possibly
  45-second public KeyPackage replenishment; a hung supply cannot delay a valid join/ACK.
  Kotlin orchestration/concurrency tests were written but **NOT compiled/run** (no JDK).
  The isolated SQL test suite passed; it does not exercise these Kotlin changes. No signer
  can be conjured from a wiped device: a retained member must already have published the
  signed Add/Welcome; independent zero-signer rejoin and two-way device decrypt remain OPEN.
- **2026-11-05 dev follow-up (still OPEN):** read-only checks found two participant-bearing
  enabled MLS chats with a new registered device outside each live roster and unclaimed,
  unexpired KeyPackages, but **zero pending epoch Commits**. A separate pair of orphaned
  enabled session rows has no participant rows and is not a join candidate; no data was
  touched. There is no stored signed GroupInfo for an independent External Commit. A retained
  signer must publish an Add/Welcome for the existing groups (not necessarily while the new
  device is online). Foreground now scans a completed device list again after 30 seconds,
  not two minutes; a fake Kotlin regression was written, **not compiled/run**. The local Supabase-CLI deployment guard permits only the exact recovery migration suffix.
  The operator reported a generic CLI refusal; a subsequent read-only inspection found all
  three versions recorded and both activation RPCs installed. The ledger has no installation
  timestamp, so neither the writer nor the failed invocation's stage is known; the agent made
  no database writes and **the CLI must not be rerun or the ledger repaired**. The guard now
  reports safe stage/version diagnostics; its eight offline Python tests pass. PGlite `npm test`
  passed again, but cannot prove native send/decrypt. No completion box changes.
- `supabase/MLS_TRANSPORT.md` records the dev deployment. SQL fixture wire tests
  are **not** cryptographic interoperability. The isolated Android device smoke below is a real
  device run with synthetic identities, not a live chat or cross-platform test. Automatic
  first contact is the current source policy; its post-change product/device result is unknown.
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
    - [x] **Code written (iOS; signed simulator smoke/full suite passed):** `IosMlsKeyVault`
      stores a unique random SQLCipher key in an app-scoped, ThisDeviceOnly Keychain item, keeps
      the database and reservation under a no-backup file-protected directory, and refuses
      partial/lost-key/wrong-owner opens. `IosDeviceIdentity` ignores the backed-up legacy
      preference, atomically writes a no-backup installation ID and rotates it before native
      sign-out/account-switch erasure. A Mac simulator native build and linked test binary passed
      the signed Keychain/SQLCipher smoke (3/3) and the `core:data` suite (501/501). Actual iOS
      device/product-app execution, backup/restore, race/revocation and OS protection review
      remain outstanding.
    - [x] **Code written (Desktop; runtime unverified):** a JVM Keychain/CurrentUser DPAPI/Linux
      Secret Service vault now protects the owner/device SQLCipher key. Desktop has an app-private
      reservation, one-process file lock, an installation ID independent of backed-up general
      preferences, and sign-out ID rotation plus scoped key/file erasure. The macOS arm64 Rust/JNI
      pair and manifest built on the user's Mac. A three-case, offline macOS JVM native smoke uses
      only UUID-scoped test Keychain services and temporary vaults. After fixing the initial
      FileKit fixture failure, the filtered JVM smoke task reported `BUILD SUCCESSFUL` on the
      user's Mac (2026-11-01); it exercises Keychain/JNI/SQLCipher without the product account.
      Windows/Linux builds, real app credentials, multi-installation/recovery and release audit
      remain open.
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
    - [x] **Code written (iOS; signed simulator tests passed):** the iOS DI binds the same
      `NativeMlsSessionAdapter`/`MlsDeviceEnrollment` to `IosMlsSessionBridge`. The post-device-
      registration flow creates a signer only for an entirely unused vault, then publishes and
      confirms the exact pending packages. `SessionLocalDataOwner` closes/erases Keychain/
      SQLCipher before another owner is published. The test-only signed simulator app exercised
      the native iOS ABI in three Keychain/SQLCipher smoke tests and passed the 501-test `core:data`
      suite. Authenticated live registration, revocation, offline retry and product-app execution
      remain unverified.
    - [x] **Code written (Desktop; macOS native smoke passed, app runtime unverified):** JVM DI
      registers the same owner-bound adapter and post-authenticated-device-session
      `MlsDeviceEnrollment` path; only a wholly new
      vault can create a signer. Pending KeyPackages are replayed without new signer generation.
      The real Desktop app/server flow and missing-OS-store behavior still need validation.
    - [x] **Code written (new Kotlin tests NOT compiled/run):** the actual foreground MLS
      lifecycle now refills one-time KeyPackages for an ALREADY enrolled installation instead of
      running only once at device-session registration. Every Android/iOS/Desktop product host
      shares its existing SQLCipher/OS-vault-bound `MlsDeviceEnrollment`; the refill reads the
      same signer, rechecks the active server device session and resumes exact unpublished native
      package bytes before generating replacements. A healthy supply is checked at most every
      15 minutes during one continuous foreground/online session; returning from background or
      reconnecting rechecks immediately because recipients may have claimed those packages.
      Failures retry after a minute without starving another chat's Welcome, Commit or pending
      outbox. A hung, suspending publication attempt times out
      after 45 seconds so the inbox can progress; its exact native outbox remains for retry.
      This does not promise to interrupt a blocking native/OS call. The foreground loop also
      keys its active work by owner ID: a direct A→B account switch cancels A's suspending work
      and immediately starts B's pass, rather than waiting for a Boolean online flag to change.
      An unopenable vault never creates a replacement signer in this path; offline state and
      revoked sessions fail closed.
      Source and fake regressions were added but NOT compiled or exercised with a live account.
      T05 acceptance and automatic first-contact security review remain open.
- [ ] **T06 — Pin signers and reconcile devices automatically without a verification UI.**
      First-observed MLS signer pins are **not** independent identity assurance. Detect changed
      existing signers, stale directory revisions, split/rollback observations and illegal group
      transitions. Try legitimate device additions/removals by authenticated MLS Commit, with no
      QR/code ceremony, “verified/unverified” badge or user-initiated device sync/rotation.
    - **Acceptance:** a fresh direct/group chat can send encrypted content without user security
      actions on all supported targets; an unexpected signer substitution/epoch drift/pending
      transition blocks before upload and does not retarget an already prepared wire. Record and
      review first-contact server substitution risk; do not claim identity verification.
    - [x] **Code written (native/Kotlin product builds and tests NOT run):** SQLCipher stores
      first-observed identities without elevating them to independently verified; signer,
      directory and epoch mismatches fail closed. Historical v9 comparison receipts remain in
      native diagnostics, but no product send gate or dialog reads them for permission.
    - [x] **Code written (new Kotlin tests NOT run):** `MlsSendPolicy` checks the owner-bound
      signed native tree, every installation, the current enabled relay roster/epoch, pending
      state and exact retry wire on preparation, media preflight and delivery; a change after
      preparation cannot substitute recipients. `NativeMlsSessionAdapter` admits first-observed
      signers without a comparison receipt but still rejects owner/group/epoch/roster/pending
      drift before ratchet/outbox changes. The second relay read still binds preparation/retry
      to a fresh native snapshot; a server read is not atomic freshness or identity proof.
    - [x] **Code written (new Kotlin tests NOT run):** the foreground/reconnect lifecycle pages
      direct, archived direct **and group** conversations, resumes native durable device-only
      Commits for locally owned groups, and retries pending states without opening a chat. A
      missing local MLS group is skipped, not created from a server directory. The scan is
      owner-bound, keyset-paginated and cancels on account switch; a failed conversation does
      not starve others. The currently open chat is checked first even if a notification bypasses
      a list page or a successful sweep is throttled; pending/failed pages do not delay the next
      full sweep. A broken Room bootstrap queue still fails its own activation but no longer
      starves independent native device reconciliation. Regression tests were written but not
      run. Native signer changes and unsafe transitions remain blocking.
    - [x] **Code written (Kotlin/UI builds and tests NOT run):** removed chat security comparison
      menu, QR/code dialogs, verified/unverified badge, manual MLS scan/sync/rotation actions,
      old profile QR device-link entry and inaccessible string resources. The composer retains a
      draft on queue refusal; no old plaintext route is introduced. Historical comparison and
      legacy device-link internals remain outside the current MLS product UI.
    - [ ] Compile the current Rust/Kotlin and platform apps, run the new native/DI/ViewModel
      tests, then validate fresh direct/group sends and changed devices on actual cross-platform
      installations and a real staging backend. Independently review the first-contact tradeoff.
- [ ] **T07 — Complete the initial Welcome transaction.** In the same native store, validate each
      claimed package/reference/roster, create and persist the epoch-1 group and immutable Welcome
      outbox, then support exact retry. Recipients decrypt/verify the Welcome and persist their
      group *before* ACK; the sender can activate epoch 1 once the complete immutable Welcome
      is published and its native group matches the fresh roster, even if a recipient is offline.
      Later membership Commits still require their own real receipts and activation.
    - **Acceptance:** direct and group setup across multiple devices survives lost RPC replies,
      offline recipients, and process death without duplicate groups or false ACKs.
    - [x] **Code written:** SQL single-use Welcome/ACK/activation and KMP sender/recipient
      orchestration are mapped to the native ABI through `NativeMlsSessionAdapter` and the
      Android/iOS hosts in source. Live multi-device joins and server acceptance remain open.
    - [x] **Code written (isolated SQL suite 28/28; current Kotlin/Rust tests NOT run):**
      `20270112120000_mls_initial_sender_activation.sql` lets the sender activate after
      publishing the exact, complete, epoch-1 Welcome without waiting for offline recipient
      ACKs; no receipt is forged. The recipient can fetch the original Welcome and ordered
      epoch-1 ciphertext later. A changed roster and a pending successor Commit still block
      new sends. The native-reserved named-group UUID now flows back to the create sheet;
      foreground/manual setup retries reuse ONLY that UUID, freeze the name/members and keep
      the selected photo until the exact encrypted title ACK. If the title finished on the
      background worker, recovery reopens the native title index and active Welcome instead of
      trusting a missing intent. A photo that fails to receive an exact ACK remains selected
      on the sheet and retries with its original client ID (and exact native wire if one was
      prepared); a separate action opens the already-created chat without claiming photo success. Rust late-epoch-1-join and
      Kotlin sender/repository/UI regressions are written but not compiled or run here. A
      read-only linked-project check found this migration installed on 2026-11-05; live devices,
      joins after a successor epoch and crash recovery of an unprepared picked photo remain
      unverified. T07 remains open.
    - [x] **Code written (isolated SQL suite passed; new Kotlin tests NOT run):** an open
      recipient chat now tries its already-published, device-bound initial Welcome through the
      same native receiver as foreground catch-up, and retries it after a failed local open.
      The sender's direct birth reports ready only after its native group reopens against the
      exact enabled server roster; no recipient ACK or online presence is required. After a
      failed empty-chat open recovers to an authenticated native timeline, the UI rechecks
      MLS send readiness rather than retaining a stale blocked composer. An empty chat with no
      hidden native history no longer requires a device ID to display backup erasure status;
      real deletions still require the installation and server readback. Fake Kotlin tests for
      these paths are written but not compiled or run; the sender's actual native store, iOS
      product app and live offline-recipient send remain unverified. T07 remains open.
    - [x] **Code written:** `core/mls-native/src/initial.rs` prepares a real OpenMLS epoch-1 group
      and immutable Welcome in the owner-bound SQLCipher transaction, reopens exact retries and
      validates/decrypts each recipient's Welcome before a local receipt. Rust multi-device,
      tamper and interrupted-write tests were added but have not run here; the signed iOS
      `core:data` suite passed, not a real live-server Welcome transaction.
    - [x] **Code written (isolated SQL 21/21; new Kotlin tests NOT run):**
      `20270101120000_mls_initial_welcome_inbox_recovery.sql` excludes acknowledged historical
      and stale-roster/revision initial Welcomes BEFORE pagination; the exact device-bound read
      remains available and still rejects stale rosters. The foreground receiver checks an
      entire keyset page before a native join and tries independent chats after a bad invitation,
      without ACKing it or persisting a cursor past it; the next tick retries the failed ID.
      An unrelated pending sender bootstrap intent can now activate its own already-prepared
      group despite a different chat's missing/conflicting native record, while wrong-account
      native state and session changes stop the pass. This is retry code, not an identity
      approval or a new KeyPackage claim. SQL fixture regressions and the full isolated suite
      passed; Kotlin syntax parsed, but Kotlin/native tests and product-device joins have NOT
      run. That SQL migration is now on the linked dev project; T07 remains open.
    - [x] **Code written (isolated SQL 19/19; new Rust/Kotlin tests NOT run):**
      `20261226120000_mls_idempotent_named_group_birth.sql` accepts a client-selected random
      group UUID and member IDs, but no name, draft, client-message ID or legacy system event.
      Retrying an uncertain RPC returns ONLY the same owner-created, same-member MLS-from-birth
      conversation; an ID collision, different owner or changed participant set is rejected.
      The owner-bound native SQLCipher title-intent table (introduced in v11; current format v12)
      durably reserves the title, group UUID and title-client ID BEFORE the RPC. The product group repository now calls the coordinator,
      retries the same ID on foreground/reconnect, reuses the existing native Welcome/activation
      and exact MLS application outbox. Direct and named bootstrap now require the exact selected
      USER set in both a new directory and an existing native Welcome before any KeyPackage claim;
      a relay-added/omitted account cannot silently enter the group. It returns success ONLY after native sealed history
      confirms the exact acknowledged title. Waiting on other devices, an unsafe roster or ambiguous
      delivery does not report success. SQL suite passed in isolated PGlite; Rust/Kotlin changes
      have NOT been compiled or device-tested. Those migrations are now on the linked dev project.
      A new SQL trigger snapshots the sender's ADMIN role under the same conversation lock as
      the opaque send; SQLCipher persists that immutable bit beside MLS-authenticated history.
      Recipients suppress a member's title without blocking later valid messages; exact ACK alone
      cannot clear the name intent if the sender was demoted at send time. This relies on the
      server as role authority, NOT as an MLS signer or independent device identity check.
    - [x] **Code written (new Rust/Kotlin tests NOT run):** named-group resume now checks
      native authenticated history first; after a lost native ACK it can read the existing
      immutable wire back from the relay, bind every field, persist the original send-time role
      bit, and complete a historically authorized title after the author is demoted, without
      preparing or transmitting another wire. An exact ACK with a false role bit keeps the
      intent pending and its title suppressed. Once a fresh admin check permits another attempt,
      SQLCipher atomically proves that rejected ACK's own exact bound title and false role before
      renewing ONLY the intent's client ID. Old outbox/history/ratchet remain unchanged; an
      unconfirmed or authorized old send cannot be renewed. A missing relay row is distinct from
      a mismatched ACK: only the normal, currently roster-authorized sender may retry its exact
      previously persisted wire and client ID, never advance a new ratchet on readback. The
      replacement title still goes through signed-tree/live-relay checks and the ordinary MLS sender/
      server role snapshot; a lost
      renewal response resumes the native ID rather than guessing another. Kotlin/Rust regression
      tests were added but have NOT been compiled or run in this sandbox. T07/T12 acceptance,
      live multi-device interoperability and the independent send gate remain open.
    - [x] **Code written (Rust/Kotlin tests NOT compiled or run):** distinct pending named groups
      now keep independent owner-bound SQLCipher title intents, client IDs and Welcome bootstrap
      records (up to 100 pending groups). A repeated title/member request reuses its original
      reservation, while the foreground pass retries every pending group without a stalled
      group's RPC/activation withholding another group's exact native title ACK. The legacy
      single-intent ABI remains readable; the new bounded-list ABI validates every private row,
      targets renewals/completions by conversation and fails closed on malformed duplicates.
      New native/adapter/coordinator regressions cover restart, capacity, multi-chat retry and
      account switches. This does NOT open the independent send gate, prove device joins or
      complete T07's live multi-device acceptance.
    - [x] **Code written (new Kotlin/Room tests NOT compiled or run):** a direct MLS birth now
      reserves only the initiating account/device's peer UUID in bounded, owner-marked Room
      routing metadata BEFORE its idempotent MLS-only creation RPC. If that RPC commits but its
      response is lost before any Welcome/bootstrap ID exists, the foreground app retries that
      exact peer via the same direct RPC and native Welcome coordinator after restart. Independent
      pending peers progress despite another peer's failure. The reservation is removed only after
      native Welcome activation AND exact Room bootstrap cleanup; a changed account, lost owner
      marker, locked/missing native vault or malformed record cannot create a new chat or enable
      legacy sending. No title, message, signer, KeyPackage or Welcome is put in Room. This is
      recovery for newly reserved births, not backfill of old orphaned conversations or live
      cross-device acceptance; it grants no comparison receipts and T07 remains open.
    - [x] **Code written (isolated SQL suite 24/24; new Kotlin tests NOT compiled or run):**
      an earlier dev snapshot had a two-signer enabled epoch-1 MLS direct, an ACKed Welcome,
      zero protected messages and both account rows hidden. A later read-only check found the
      remaining MLS direct visible to BOTH participants, with no protected messages; it does
      not prove the user's newer device/list state. `get_my_conversations` opens a hidden chat
      by ID but omits
      it from the list without a newer message. After an explicit New Chat tap, the client now
      requires the current local signed group to match the enabled relay before calling a new
      authenticated RPC that unhides ONLY this account's direct MLS list row, preserving both
      accounts' deleted-message boundaries and the peer's own hidden choice. Background birth
      retries do not unhide either account. The function is installed on dev without touching
      existing hidden flags; its repo migration is not yet recorded in server history. The chat
      rechecks the lock on foreground and distinguishes a failed native timeline/roster from a
      real transport error; missing local MLS state never gets a send permit.
      Android device transport/local-group status, native interoperability and first-contact
      risk review remain unconfirmed. T07 stays open.
    - [x] **Code written (Kotlin tests and Android/Desktop app runs NOT performed):** the
      session-long UI deleted-ID filter is gone: an explicitly reopened direct chat can reuse its
      ID without vanishing until restart. A successful deletion drops an old search page and
      serializes a final first-page refresh after any in-flight stale fetch. Returning to the
      Chats tab resubscribes immediately; while the online list is observed, a bounded 30-second
      reconciliation can recover peer-created conversations after a missed Realtime broadcast.
      Synthetic delete/reopen, late-fetch and missed-signal tests were written but NOT executed.
      The remaining dev MLS direct was server-visible to both users at the last read-only check;
      this does not certify the reported later device state. T07 acceptance remains OPEN.
- [ ] **T08 — Complete native application send/receive/history.** Implement
      `MlsNativeSessionStore`'s existing prepare, immutable outbox, sender sealed history, receive
      stage/complete, contiguous delivery cursor, pending replay, and encrypted drafts on that same
      store. Bind wire, inner content/context, sender credential, epoch, conversation, client ID,
      and server order; never trust a server-claimed sender identity.
    - **Acceptance:** simultaneous send, retry, duplicate/reordered/tampered wire, own-device echo,
      restart, and send-versus-join tests produce one authenticated result or a visible safe
      failure—never a second encryption for the same attempted ID.
    - [x] **Code written:** SQL opaque application relay/ordered inbox and KMP send/receive/outbox
      coordination are mapped to the native ABI through the Android/iOS app hosts in source;
      the owner-bound signed-roster/live-relay gate still blocks unsafe product sends.
    - [x] **Code written:** `core/mls-native/src/application.rs` implements epoch-1 OpenMLS
      send/receive on the owner-bound SQLCipher connection, atomic ratchet/outbox/SQLCipher-
      encrypted sent history, exact retry and own-device echo, staged then completed monotonic
      delivery cursor, protected paginated history/pending and drafts. Multi-device/tamper/
      restart/v2 ABI Rust tests are written but have not run here. Membership Commits,
      first-contact risk review and real app/device acceptance are still open.
- [ ] **T09 — Implement ordered MLS membership Commits.** Add/remove devices and people, rotate
      epochs, authenticate the resulting roster, distribute/confirm Commit and Welcome in a defined
      order, and prevent removed devices from reading new content. Handle concurrent
      proposals/commits and stale/offline senders.
    - **Acceptance:** group add/remove and a new/revoked account installation work while messages
      are in flight, with no epoch skip, stale-roster send, or old-member access to later messages.
    - [x] **Self-leave code written (new isolated SQL regression passed; Rust/Kotlin builds and
      device tests NOT run):** `20270108120000_mls_group_self_leave.sql` accepts an authenticated
      owner/device leave request without plaintext content or deleting the local group. A different
      retained member discovers it in the foreground and uses the EXISTING durable native
      account-removal Commit coordinator; the server permits a non-admin author only for that
      requesting account and promotes the last admin's successor in the same protected mutation.
      The old group member is not told "left" until every retained installation has ACKed and
      the Commit has advanced the MLS epoch. A two-person group can retain one signed MLS leaf;
      its owner can send under the new epoch or later add a fresh member with a successor Welcome.
      Initial group creation remains >=2; zero-leaf groups stay forbidden. Read-only status,
      retry-safe requests, pending/complete UI and a stale-consent-on-rejoin guard were added.
      The full 26-script isolated PGlite chain and Kotlin syntax/XML parsing cover SQL behavior,
      NOT native signatures, a Kotlin build or device interop. Rust singleton Remove/Welcome and
      Kotlin repository/reconciler/send-guard tests are written but NOT run here. A later
      read-only dev inspection found this migration recorded and its request/queue RPCs and
      one-leaf Commit constraint installed; that is NOT a real device acceptance. A previously
      removed installation's native rejoin to the SAME group and concurrent live PostgreSQL/RLS/
      device acceptance remain
      OPEN; T09 is not accepted. Never substitute the revoked legacy leave RPC or local hiding.
    - [x] **Terminal last-member leave code written (isolated PGlite tests passed; Kotlin build
      and product-device acceptance NOT run):** `20270109120000_mls_group_last_member_shutdown.sql`
      allows an authenticated sole account to leave without an impossible self-removal Commit.
      It requires the exact active MLS roster/epoch, installed signer and no pending epoch or
      membership intent; only then does it atomically record the earlier/new leave consent and
      remove the final participant. The historical one-leaf MLS snapshot is never forged into
      a zero-leaf Commit or rolled back. No account remains authorized to send future wires.
      The status RPC is read-only; a separate RPC finishes ONLY a previously recorded request,
      so a forged worker hint cannot create new consent. A current member's earlier pending
      request can complete after a peer Remove Commit activates and leaves them alone. The
      foreground worker retries this automatically; tapping a pending tile retries it without
      another confirmation. The cache is deleted only after the server reports `Left`.
      Regression SQL covers both last-member paths, no premature close, exact retry, no
      plaintext event, non-member/session denial and blocked sends. The fixture uses placeholder
      MLS wires, not native signatures. The exact 09 version is recorded on linked dev; a
      read-only check found the terminal table RLS-enabled without authenticated table grants.
      Kotlin tests are written but NOT run; live PostgreSQL races/RLS and real device behavior
      are still OPEN.
    - [x] **Immediate self-leave code written (isolated SQL regression passed; product acceptance OPEN):**
      `20270110120000_mls_group_immediate_self_leave.sql` supersedes the earlier peer-wait
      behavior. The signed-in member's OWN request atomically removes their server participant
      row and returns `Left` immediately, regardless of another member's presence. All server
      reads/writes then deny that account. The historical MLS tree is intentionally left frozen;
      OLD-epoch application sends are blocked for everyone until a remaining installation
      stages/publishes a genuine signed Remove Commit and recipient ACKs activate the successor.
      Several independently departed accounts can be removed by ONE native Commit, not by
      inventing a server-authored MLS wire. If EVERY account leaves, the already-reviewed
      terminal record closes the group without a zero-leaf Commit even when a pending native
      Commit has already been reserved or published: no recipient remains to ACK it. Previously
      pending consent can be finished without asking the user again. A simultaneous unfinished epoch
      mutation fails closed for a later retry; it is NOT a peer's approval requirement.
      Isolated SQL tests cover immediate revocation, frozen sends, batched departures, terminal
      closure, authenticated retries, server-side rejoin to the SAME group and permission denials.
      Kotlin repository/worker/coordinator, stale group-list page, in-flight group-search and
      immediate-exit UI regressions are written but NOT compiled or run. The full 28/28 isolated
      SQL suite passed. The exact 09 and 10 migration versions are recorded on linked dev; a
      read-only inspection found the immediate-exit RPCs and RLS-enabled private tables without
      authenticated table grants. Live PostgreSQL RLS/concurrency and real Android/iOS/Desktop
      native MLS behavior are OPEN; do NOT mark T09 accepted.
    - [x] **Same-installation rejoin code written (isolated SQL tests passed; native/Kotlin builds
      and device tests NOT run):** `20270111120000_mls_group_rejoin_exit_boundary.sql` retains
      the authenticated device's own earlier exit epoch/revision when the older leave consent is
      cleared by a genuine re-invitation. A session-bound RPC releases that boundary only to the
      exact previously exited installation for its still-pending Welcome, native KeyPackage and
      currently authorized participant. No participant grants access to the private history table.
      The native v14 SQLCipher migration can transactionally archive the exact old OpenMLS group
      provider records before staging the new public-API Welcome, retaining pre-exit protected
      history while never importing skipped epoch keys. Only the exact exit boundary authorizes
      this path; a relay Welcome alone cannot overwrite a stored group. Old unfinished sends,
      incomplete receives, membership and rotation jobs are isolated from the new epoch segment.
      The v2 FFI and KMP foreground receiver pass the boundary without fabricating one if the RPC
      is missing or fails, retain owner checks and ACK only after native acceptance. SQL backfill,
      session/package/rejoin denials and trigger tests passed in the isolated 28-script suite.
      Native OpenMLS/SQLCipher rollback/history/FFI, repeated re-invite and v13→v14 upgrade
      tests, plus Kotlin receiver regressions, were added but NOT compiled or run here. This
      migration is recorded on linked dev in the 2026-11-05 read-only migration history;
      same-installation rejoin, PostgreSQL concurrency and product-device acceptance remain OPEN.
    - [x] **Code written (isolated PGlite tests passed; native/Kotlin builds and device tests not run):**
      `20261218120000_mls_epoch_commit_transport.sql` relays an opaque Commit on the application
      delivery-order sequence and a separately permissioned, exact-package Welcome for each new
      installation. Claim/publish/retry/inbox/recipient ACK/activation RPCs bind the old and new
      rosters, signer devices, epoch and member revision. Pending transitions block new application
      wires and MLS uploads; in this original migration activation atomically advances one
      epoch only after every retained device (including the author) and new target has
      acknowledged; the later dev-recorded `20270117` removes only the offline retained ACK wait.
      Removed installations lose
      application-feed, Welcome and private media access; joins/rejoins record the Commit order.
      The old application-only receive RPC is disabled after publication even with a cursor
      beyond the Commit. The KMP RPC transport and
      product application reader fetches the unified event feed. The isolated suite is **17/17**
      including additions, removals, account joins/rejoins, replay, stale writers, roles and targets.
      PGlite cannot establish live PostgreSQL concurrency/RLS or cryptographic correctness;
      these migrations are installed on the linked dev project. Never treat SQL receipts as independent identity proof or lift
      the signed-tree/live-relay requirement because a server epoch advanced.
    - [x] **Code written (native/Kotlin builds and device tests not run):** for an **unchanged
      pinned roster only**, a SQLCipher epoch ledger (format v7 after the successor-join upgrade)
      and an OpenMLS self-update stage the exact Commit outbox; retained devices verify the
      previous-epoch signed wire (or byte-for-byte own pending Commit), merge its ratchet and
      advance the application/Commit cursor atomically.
      Kotlin now consumes a Commit in the real product feed, ACKs only after native persistence,
      retries lost ACKs and sender activation from the same durable attempt, and validates the
      exact relay state. An explicit same-roster sender entry point is available internally; group
      edit UI was not wired in that v7 pass. Epoch-2 application send/receive/history and three-device tamper, restart,
      replay, interrupted-transaction and second-rotation tests are written. The Rust/Kotlin tests
      have **not run** in this sandbox. A new **v7 fresh-installation successor-join** path also
      validates the private KeyPackage, signed MLS Welcome sender/tree/group/epoch, full new roster
      and first-observed (unverified) pins atomically before a durable cursor/target ACK. Kotlin's
      foreground/reconnect inbox retries an exact native join and lost Welcome ACK; new devices
      cannot access pre-join history. Native and Kotlin tests for this path are written but not run.
      This is NOT complete membership support: group addition/leave UI, independent trust
      decisions, concurrent Commit resolution and live multi-installation validation remain open.
    - [x] **Code written (SQL 16/16; new Rust/Kotlin tests NOT compiled or run):** the v8 native
      SQLCipher ledger now reserves a durable per-epoch Commit ID and exact target roster BEFORE
      any remote KeyPackage claim. A changed-roster author validates each claimed package/ref,
      stages an OpenMLS add/remove Commit plus optional successor Welcome and immutable outbox,
      and resumes interrupted partial claims or uncertain publication with the SAME ID/wire.
      Existing members process the signed predecessor-tree Commit, compare the complete
      successor roster, update only first-observed (still UNVERIFIED) pins and persist the common
      delivery cursor/ACK in one transaction. Historical application messages resolve their own
      epoch's roster across both rotation and membership ledger rows; a new installation still
      starts only at its Welcome epoch. The product feed dispatches both Commit kinds and retries
      native ACK and author activation. The participant-scoped SQL state RPC now returns the
      frozen predecessor roster; its isolated SQL regression and full 16-case suite passed.
      Native tamper/rollback/restart/old-history/addition/removal tests and Kotlin feed/ACK tests
      are written, NOT run. This authenticated Commit is not proof of the real-world identity
      behind a first-observed signer. Do not mark T09 accepted.
    - [x] **Code written (isolated SQL suite 20/20; current Kotlin builds/device tests NOT run):**
      the native SQLCipher device-only Commit coordinator refuses account-set/revision changes,
      retained-signer substitution and conflicting pending intents before reservation. It uses
      the exact package claims, opaque Commit/Welcome, receipts and relay activation; uncertain
      responses retry the same durable ID. The old manual security-menu route and dialog were
      removed. The owner-bound foreground reconciler now pages direct, archived and group chats
      and calls this coordinator without user action; neither source wiring nor earlier SQL
      fixtures prove live multi-installation safety. T09 remains OPEN.
    - [x] **Code written (current Kotlin builds/device tests NOT run):** the durable same-roster
      epoch-rotation coordinator still exists for protocol use and exact retry, but the manual
      “rotate epoch” button/dialog was removed. A pending changed-roster transition blocks a new
      rotation. No optional code, badge or security menu remains in the product UI. This does
      not claim automatic periodic same-roster rotation or completed cross-platform acceptance.
    - [x] **Code written (isolated SQL 21/21; new Kotlin tests NOT compiled/run):**
      `20261231120000_mls_pending_commit_inbox.sql` adds a read-only, authenticated
      installation-bound, keyset-paginated inbox for unacknowledged **retained-device** Commit
      IDs/orders, without Welcome bytes or ciphertext. An active device session, current
      participant, frozen predecessor and target signer roster are required; removed/revoked,
      unrelated and newly added installations cannot use this route to bypass the ordered feed.
      While online and foreground, the existing 15-second lifecycle now catches up CLOSED chats
      through the shared native-authenticated application/Commit cursor, verifies the exact
      hinted ID/order after persistence, and only the native receive path sends an ACK. It then
      retries sender rotation, membership, application outbox and durable recipient receipts from
      their SAME protected IDs/wires; a failed chat no longer starves independent chats. A signed
      Commit/Welcome/ACK alone never grants independent identity proof or bypasses the
      owner-bound signed-tree/live-relay/outbox send checks.
      The real-migration PGlite tests passed all 21 groups, including multi-chat keyset, role,
      revocation, per-device ACK and new-join separation. Kotlin/native builds, live migrations,
      concurrent PostgreSQL, actual multi-device recovery and device-tested self-leave remain OPEN;
      the later self-leave code above has not passed those checks. T09 is not accepted.
      No live or Storage data was removed by that step.
    - [x] **Code written (isolated SQL 21/21; new Kotlin tests NOT run):**
      `20270102120000_mls_epoch_welcome_inbox_recovery.sql` excludes an unacknowledged successor
      Welcome whose frozen predecessor or live target roster/revision no longer matches BEFORE
      pagination; the exact target-only read and its ML017 stale-roster refusal are unchanged.
      The recipient now handles independently failing native joins/receipts across chats and
      keyset pages in one foreground pass; the next pass starts from the first still-pending
      Welcome. A replacement installation can join without growing the total roster, but a
      substituted sender key still fails before native. An account change, unordered page or
      missing native receipt blocks a server ACK.
      The real SQL migration, stale-row regression and full isolated suite passed. Kotlin source
      syntax parsed; Kotlin/Rust builds, real devices, live-device validation and concurrency have NOT
      been verified. The automatic sender policy still requires the signed-tree/live-relay gate; T09 remains open.
    - [x] **Code written (group removal only; SQL 16/16; Kotlin/native tests NOT run):**
      `20261220120000_mls_group_removal.sql` permits an admin to remove a non-admin account
      without a plaintext system event. The production participant-version trigger advances the
      revision once; the RPC binds the exact author, Commit ID, frozen old roster and remaining
      devices to an idempotent retry. Direct group participant INSERT/DELETE/identity rewrites in
      enabled MLS groups are rejected; an unauthorized Commit ID cannot hijack the reserved
      removal. SQL regression checks roles, retries, protected writes, ACK/activation and empty
      plaintext messages. The Kotlin group repository now routes **removeMember** through the
      native reservation BEFORE this RPC and the common Commit/feed/ACK/reconnect coordinator;
      no activation is claimed from an RPC reply alone. If the native host, group role, directory
      or transport is missing, it fails closed. This code has not been compiled or run on a product
      device; the migration is now installed on the linked dev project.
    - [x] **Code written (isolated SQL suite 17/17; Kotlin/native builds NOT run):**
      `20261221120000_mls_group_addition.sql` returns an authorized read-only prospective roster
      for ONE accepted friend including every enrolled installation. After the author durably
      reserves a native Commit ID and validates the plan, the exact-ID, admin-only RPC adds the
      account, binds the old/new roster and participant revision, and retries without adding
      again or emitting plaintext activity. The planner and locked apply now refuse a target
      installation with no usable KeyPackage before changing membership (not an atomic claim).
      A rival Commit cannot claim the new member's single-use packages. The exposed unbound claim RPC is revoked and a fresh initial-Welcome
      claim after publication/activation is rejected; otherwise either older route could drain
      the new member's packages around the Commit-ID guard. SQL regression covers the
      two-device target, all three bypass attempts, retries, Welcome/ACK/activation,
      prior-epoch isolation and unchanged plaintext feed.
      The original single-friend native/SQL/feed path remains supported; the multi-account
      extension below now supersedes its former one-person picker/repository restriction.
      Pending recipient/device ACKs are shown as waiting for encryption, not as a successful
      change or a spurious offline error. Kotlin fakes cover native reservation, a tampered
      plan, lost-RPC-response/activation retry with the same ID and the active native+relay
      header lock; they have NOT been compiled here.
      The SQL test relays opaque bytes and does NOT verify OpenMLS signatures. Named group
      creation acceptance, self-leave device acceptance and account/device reconciliation under
      concurrency remain open; the self-leave code above is not cross-device acceptance.
      MLS title/photo editing has separate code paths but not cross-device acceptance.
      Native build, real multi-device interoperability, independent security review and live
      migration remain outstanding. This membership action grants no identity receipts;
      the separately conditional native/live sender checks do not mark T09 accepted.
    - [x] **Code written (isolated SQL suite 22/22; new Kotlin tests NOT compiled/run):**
      `20270103120000_mls_atomic_group_multi_add.sql` extends the protected addition ledger
      for a sorted, distinct batch of 2–99 friends. The admin-only planner validates every
      enrolled target device and refuses an already depleted/near-expiry target KeyPackage before
      changing participants; the apply RPC rechecks that preflight under its group lock and
      inserts ALL participants in one transaction, advancing the revision by the exact account
      count. Another conversation can still consume a package later: this check is not an atomic
      KeyPackage claim or a concurrency guarantee. The ledger binds one native-reserved Commit ID,
      complete old/new signer rosters and the exact target set; a lost reply retries that SAME
      reservation, never a partial add. The updated KeyPackage guard allows only those target
      devices for that author/Commit. The existing one-account RPC remains supported. The group
      picker, repository, Supabase transport and owner-bound MLS coordinator now use this batch
      route for multiple selections and refuse a tampered plan or a changed selection on retry.
      The KMP coordinator now distinguishes the server's ML005 package depletion during plan,
      locked apply or later claim: before any reservation it does not invent a pending Commit;
      afterward it retains the exact native ID for the SAME selection. The group UI reports
      that recipients must replenish, not a successful change or a generic network failure.
      Kotlin regressions for these races and UI wording were written but NOT run.
      A locally saved predecessor distinguishes the actual added accounts from pre-existing group
      members after activation. The isolated real-migration regression covers atomic inserts,
      canonical input, plan refusal, exact retries, claims, Welcome/Commit/ACK/activation and no
      plaintext system event; the full manual PGlite chain passed 22/22. Kotlin/UI and native
      two-account/three-installation Commit/Welcome regressions were written and syntax parsed,
      but NOT compiled or run. The SQL fixture relays placeholder bytes, NOT native OpenMLS
      signatures. The migration is installed on the linked dev project; no native build, multi-installation product
      test or concurrency acceptance was performed. This membership operation cannot
      independently approve any signer; self-leave is a separate unaccepted path above.
    - [x] **Code written (isolated real-migration PGlite chain 23/23; Kotlin tests written,
      NOT compiled/run; dev migrations applied):** `20270104120000_mls_atomic_epoch_package_claims.sql`
      claims the COMPLETE sorted set of new devices for one reserved Commit in one server
      transaction; `20270105120000_mls_atomic_initial_package_claims.sql` does the same for
      every non-sender installation at initial direct/group birth. A late `ML009` rolls back
      earlier one-time claims. The KMP transport and both product coordinators now call the
      appropriate batch RPC for 2+ target devices, never fall back to sequential single claims,
      reject missing/reordered/duplicate/changed package responses before native staging, and
      retain the SAME durable Commit/bootstrap ID on retry. Existing single-target RPCs remain
      for one device and old clients, so this is not a server-wide old-client cutover. Planning
      and participant mutation still precede epoch claims: another chat can deplete stock
      between preflight and claim; the coordinator reports the missing package without staging
      a partial native Commit. The initial and epoch batch regressions check rollback, exact
      retry and authorization in isolated PostgreSQL. Kotlin source syntax parsed only;
      there was NO Kotlin/native build, live database migration, concurrency proof or real
      multi-installation product test. No one-time package claim approves a signer;
      the later self-leave path above has not passed device acceptance.
    - [x] **Code written (isolated SQL suite 18/18; Kotlin/native builds and devices NOT run):**
      `20261222120000_mls_group_roles.sql` permits an admin-only, role-only metadata change
      **without** an MLS roster mutation, plaintext system message or group title. Its separate
      RPC checks the active server epoch, the caller's registered live signer and current full
      device roster, and rejects a pending Commit. A participant trigger blocks direct role
      UPDATEs in MLS-from-birth groups; RLS still blocks authenticated table UPDATE even when
      a client forges the transaction marker, and anonymous clients cannot invoke the RPC.
      Revoked signers and drifted rosters are rejected. Exact role retries are no-ops with no duplicate
      participant signal. The KMP group repository now routes `updateMemberRole` through the
      native owner-bound catch-up/Commit lock and the dedicated role transport (not the revoked
      legacy RPC); it rejects a missing/locked native group, a local unpublished Commit,
      non-admin callers and account switches. The SQL regression covers authorization, pending
      Welcome/Commit, repeat requests, direct-update bypass and unchanged MLS roster/plaintext
      feed. Kotlin orchestration/repository regressions are written but **not run here**.
      This role receipt is server authorization metadata, **not** independent identity proof or
      permission to send encrypted content; the signed native roster and live send policy are
      checked separately.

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
      build passed; the iOS signed simulator Keychain/SQLCipher smoke (3/3) and full `core:data`
      suite (501/501) passed. Audited artifacts, Rust host unit tests, iOS device and Desktop
      linkage, MLS Commits and cross-platform app interoperability remain open.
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
    - [x] **Code written (iOS; signed simulator smoke and full data suite passed):** the same
      header's v1/v2 ABI is imported via Kotlin/Native C interop, checked for version/status and
      called under one serialized handle. Rust-owned v1/v2 buffers are copied and freed with the
      matching API, never logged. The Rust build script isolates the bundled SQLCipher symbols
      from Room's SQLite in a separate iOS archive; the linked, test-only signed simulator app
      passed three Keychain/SQLCipher/reopen/fail-closed smoke cases and the full 501-test
      `core:data` suite on the user's Mac (2026-11-01). The device archive, `Shared` frameworks,
      Xcode product app and real server/cross-platform interoperability are NOT verified.
    - [x] **Code written (iOS product-link integration; Mac Xcode build NOT run, 2026-11-04):**
      Xcode's main app build phase now builds the Rust archive for the selected iOS device or arm64
      simulator SDK before embedding the Kotlin framework and stops if that native build fails.
      Only the Debug/Release app targets link the matching namespaced MLS archive at the final
      executable link with Security; the share/widget extensions are not linked against MLS.
      Four host-only build-phase/linkage regressions passed, as did all 19 local Python script
      tests. These use stubs and structural checks, not an Apple linker, Rust compile, signed
      app/Archive, TestFlight install, actual Keychain or end-to-end MLS product proof. T10 stays open.
    - [x] **Code written (Desktop; isolated macOS JVM smoke passed):** the actual JVM app now
      loads the same Rust SQLCipher ABI through a checked JNI shim, scopes its key to the OS
      credential store,
      serializes native calls under one owner/device handle and refuses mismatched native hashes/
      ABI. Manual macOS/Linux and Windows MSVC scripts build the native pair into ignored KMP
      resources; Desktop package tasks reject missing artifacts. Signing/native dependency audit,
      per-OS packaging and Android↔iOS↔Desktop interoperability remain open.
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
      Its legacy-named local `isVerifiedForSend` now accepts first-observed signers without
      receipts; the separate signed-roster/live-epoch/pending policy still decides whether a send can proceed.
      Both Android Keystore/JNI and iOS
      Keychain/C-interop hosts are app-registered with post-device-session onboarding and
      owner-switch erasure. Android arm64 artifacts passed a synthetic device test; the iOS
      signed simulator passed three isolated smoke tests and the full 501-test `core:data` suite,
      but the Xcode product app remains unverified. Desktop now has an OS-vault/JNI host and native
      onboarding bound in the real JVM app's DI; the macOS native pair and isolated JVM smoke
      passed, but the product app/live-server path has not run.
      Product-app integration and artifact review remain open. Automatic first-contact
      sending is now source policy but has not been validated on product devices.
    - [x] **Code written (SQL 21/21; Kotlin/platform tests not run):** the foreground
      provider now reuses the actual timeline receiver for retained-device pending Commits when
      their chat is closed, then replays EXACT native outbox/receipt IDs every 15 seconds or on
      reconnect while enrolled, online and foreground. A forged inbox hint cannot ACK a Commit;
      native SQLCipher cursor persistence and signed feed processing are still required. The
      per-installation RPC and KMP tests are written; the SQL suite passed and the migrations are
      on the linked dev project, but Kotlin compilation, real device catch-up and T11 acceptance
      are still outstanding.
    - [x] **Code written (2026-11-04; Kotlin tests NOT run):** a cold MLS timeline failure now
      leaves the indefinite loading placeholder for a persistent error without drawing relay
      ciphertext or labelling an unavailable group an empty chat. A previously opened local page
      remains visible on transient read failure, repeated failures do not queue identical toasts,
      and only a successful protected timeline clears the error. An active failed MLS read retries
      every 15 seconds while subscribed; native initial/successor Welcome acceptance additionally
      wakes its exact owner/chat immediately after a durable join. The existing foreground device
      reconciler remains the only path to a signed add-device Commit. Regression tests were added
      for missing native group, eventual join, owner/chat isolation and ACK retry; syntax/XML
      checks passed, but no Java/Kotlin toolchain is installed here to compile or run them.
      The linked development database shows two chats whose signed rosters include the old
      desktop but not the newly enrolled iOS installation, despite complete directory rows and
      available KeyPackages. Neither chat has an activated add-device Commit or successor Welcome.
      This does NOT prove any old installation has run reconciliation after the iOS login, nor
      that this device can open messages after joining. No migration or live data was changed.
    - [ ] Validate a real old-device foreground reconciliation, successor Welcome/receipts,
      activation and iOS post-join encrypted message read. A new device cannot decrypt pre-join
      ciphertext without an explicitly designed, authenticated encrypted history transfer;
      such a transfer is NOT implemented and must not be inferred from successful enrolment.
- [ ] **T12 — Make every client content feature use the protected path.** Encrypt text,
      replies/quotes, edits, forwards, reactions, polls, locations, stickers, system/user-generated
      events, group titles/photos, and relevant metadata before transmission; preserve correct read
      receipts and local timeline/search/preview behavior.
    - **Acceptance:** each feature has sender→recipient tests plus a server-value inspection; named
      group creation and membership management work without sending a plaintext name/photo.
    - [x] **Code written:** MLS text, file-free locations and bundled stickers use the same native
      protected outbox/history. Replies and mentions stay inside the conversation/client-bound
      authenticated inner payload; older text attempts keep their exact bytes for outbox retry.
      Unsealed/unsupported file drafts still fail before any old RPC or Storage upload.
    - [x] **Code written:** MLS search pages protected native history from the actual search screen,
      not the server RPC or only the visible timeline. Local groups veto false legacy routing for
      sends, drafts, searches, URL unfurls and group mutations; a locked native vault cannot
      authorize a plaintext fallback. Legacy edit/reaction/poll guards remain. MLS reactions and
      own text/caption edits, delete-for-everyone and MLS polls now have separate coded paths
      below. Title/photo events and selected membership Commits have code paths but no
      cross-device product acceptance.
    - [x] **Code written (Kotlin tests not run):** direct/group inbox lists and their search/detail
      paths now read completed owner-bound native history, open the last MLS message through the
      same conversation/content validator as the timeline, and show the preview only in memory.
      Online inbox catch-up uses the timeline's shared receiver, ordered wire cursor and ratchet;
      offline lists use existing native history. Untrusted DTO/Room body fields cannot replace an
      MLS preview, and opened content is not written back to Room or widget snapshots. No local
      MLS group permits the legacy sealed opener only after an explicit legacy routing answer;
      an unknown/MLS-only route or locked vault blanks the preview. Tests for the opener, receiver
      and both repository lists are written but have not been run in this sandbox.
    - [x] **Code written (Kotlin tests not run):** direct inbox and group-title search no longer
      transmit terms to `search_my_conversations` / `search_my_group_conversations`. They scan
      membership-scoped unfiltered pages (including archive), open previews, and match only on
      the device, beyond Room's stored pages. Pagination uses the last match cursor; account
      changes cancel results, and Turkish case folding agrees with the displayed chat list. The
      list/header opener blanks server-supplied MLS group titles and photos (including locked/
      unjoined MLS chats) rather than trusting relay metadata. Legacy groups retain their explicit
      legacy-route titles. If the optional native preview opener is absent, the group repository
      now also blanks MLS/unknown-route titles, photos and message previews, and a local native
      group (including an inaccessible vault) overrides a false legacy server route. Group
      list and post-mutation detail refreshes now strip server title, photo and legacy message
      fields BEFORE writing protected/unknown-route rows to Room; opened native content remains
      in memory only. Historical explicit-legacy group titles remain cached. Kotlin regressions
      were written but NOT run. The direct-chat/Archive pager and single-chat refresh also
      clear a relay-only message/filename/ciphertext before Room persistence on MLS or unknown
      routing, and a missing native opener cannot fall through to the legacy renderer. Native
      opened bytes are still in-memory only; Kotlin regressions were written but NOT run.
      A local Room 21→22 migration also scrubs OLD cached conversation previews and group
      title/photo paths before an offline app start or widget read. It keeps rows, unread state,
      messages, drafts and outbox intact; explicitly legacy previews refill on online refresh.
      The new migration regression was written but NOT run and Room 22 schema JSON is NOT exported.
      The message timeline now also hides OLD Room messages when routing is unknown, and the
      legacy page/change readers recheck account and explicit legacy routing before network
      access, after the response and at persistence. A cutover/unknown route cannot fetch or
      apply new legacy plaintext through that pager. Single-message reads for notifications,
      decrypt/share and forwarding likewise refuse a stale Room row unless the route is
      explicitly legacy, while authenticated native history remains readable offline. Race and
      stale-cache regressions were written but NOT run.
      MLS title/photo projection is now coded separately below; device tests have not run here.
    - [x] **Code written (Kotlin/Room tests NOT run):** when offline, direct and group search now
      reads only previously synced, bounded conversation rows and reopens candidates through the
      same owner-bound native MLS preview path used online. It matches native-authenticated text
      and the v12 title index only in memory, not old Room body/title fields or relay claims;
      offline queries cannot reach the old server search RPC or make per-row routing/catch-up HTTP
      requests. Without a native opener or a local signed group, a local-only preview blanks
      cached body/title rather than treating old Room data as an explicit legacy route. Direct
      chat/archive/pin ordering
      and group activity ordering retain last-match keyset cursors. A mid-search owner change
      cancels the result. Fake regressions cover stale Room content, a hidden group title,
      pagination, no list RPC and account switching; they have NOT been compiled or run.
      Offline search is limited to locally synced membership rows, not a claim to cover all
      remote conversations, live membership revocations or missing/locked native stores.
    - [x] **Code written (Kotlin tests NOT run):** the MLS timeline now fills newest/older pages
      with *visible* authenticated messages instead of treating suppressed, non-admin title
      events as visible slots. It advances by the last inspected native `(time, id)` cursor,
      checks strictly descending history, yields during long scans and reopens the rows through
      the existing content validator. A full suppressed page cannot strand an older message.
      Native search remains bounded to 500 inspected rows per request; the chat search screen
      continues across empty local windows until it finds a match or reaches EOF, rejects a
      stalled/non-descending cursor, rechecks the MLS-only route and never sends the query to
      the legacy server. Inbox previews likewise scan older native pages instead of blanking
      after 100 suppressed title events; they never revive a relay/Room body. Fake tests cover
      150 suppressed newest events, older page recovery, a sparse 620-row search, multiple
      empty screen pages, cursor refusal, 501 suppressed inbox events and an unattributed
      newest sender. They have NOT been compiled or run here. This history scan is also used
      for the newer photo event below; signed-tree/live-relay send checks and device acceptance remain
      open. MLS reactions, text/caption edits and visible retractions have separate coded paths
      below; MLS polls are coded below but cross-device acceptance remains open.
    - [x] **Code written (Kotlin/device tests not run):** an MLS-only group rename now checks the
      local native group, explicit MLS route, signed-in owner and current administrator role before
      sending a normalized 1–64 character title as a conversation/client-bound MLS application
      event via the protected outbox. Generic inline/system sends still reject it; the receive
      decoder rejects malformed or forged membership events, unbound titles, replies and mentions.
      Group lists, detail and on-device title search project opened native titles into memory
      only; relay/Room titles still remain blank for MLS groups. A missing independent device
      comparison refuses preparation with a distinct UI error, not a legacy RPC fallback.
      Kotlin sender, repository, preview and UI regressions are written but NOT run. A follow-up
      (see T07) codes native-intent-backed named group creation through this sender; its title
      event requires the same independent approvals and live-group send policy as text.
    - [x] **Code written (new Rust/Kotlin tests NOT run):** SQLCipher format v12 now indexes only
      opaque references to bound MLS title events with the immutable send-time administrator
      bit, in the same transaction as exact sender ACK or ordered receiver completion. A v11→v12
      upgrade backfills authorized, completed history; old unknown-role events stay excluded.
      The owner-bound native read reopens and validates the authenticated record and skips local
      hide masks. The Kotlin list/header/search opener uses this read rather than dropping a
      title after 500 newer records; the last-message preview now independently pages native
      history until a visible authenticated message or EOF (see the T12 subtask above).
      Rust multi-device ACK/receive/restart/backfill/hide and Kotlin 501-message/ABI regressions
      were written but not compiled or run. No plaintext title is put in the index, relay, Room,
      or widget. Group photos now have a separate coded MLS application event below (not indexed
      here); independent first-contact identity assurance is not provided, and live multi-device
      interoperability remains open. Event-time admin gating relies on server role metadata plus
      the MLS-authenticated signer, not a server-independent role proof. Do not count a pending
      or a group with an unresolved MLS transition as complete T12 acceptance.
    - [x] **Code written (new Kotlin/Rust regressions NOT run):** an MLS-only group administrator
      can now send a static group photo or its removal as a conversation/client-bound MLS system
      event through the protected native outbox, never via a raw Storage upload, legacy photo RPC
      or Room photo field. The selected image is checked before decode, reduced to at most 96×96,
      re-encoded as a <=40 KB PNG and validated as canonical Base64 with PNG chunk/CRC/frame
      checks; the protected sender rechecks the full signed native/live relay roster. The receive
      decoder rejects non-admin attribution, wrong event fields, malformed photos, replies and
      mentions. The sender checks the exact committed content and immutable send-time admin bit
      before treating an ACK as success; an explicit null event removes the photo. Native-only
      history scanning finds the most recent authenticated photo/removal beyond 500 newer rows,
      keeps it in a nonserialized UI field and suppresses untrusted relay/Room values. The Groups
      tab, management sheet, group info, Chats tab, chat header, forward target, common-group and
      starred-message avatars display the inline image with Coil disk/memory caching disabled.
      The photo system row is generic; its serializable chat UI row now strips the PNG and keeps
      only a set/removed flag. The PNG does not enter a list preview, widget, SavedState or
      notification. Kotlin sender/repository/preview/payload tests and a Rust four-field legacy
      title-shape regression were added but NOT compiled or run; no live recipient or device flow
      is confirmed. Signed-tree/live-roster checks continue to block unsafe sending,
      and T12 acceptance remains open.
    - [x] **Code written (Kotlin/device tests NOT run):** setting, replacing or removing an MLS
      message reaction now sends the canonical emoji (or null removal) and target UUID only in a
      conversation/client-bound native MLS application event, using the existing durable outbox,
      exact native target lookup, account check and independent send gate. Generic inline sends
      cannot forge the event; malformed UUIDs/emojis, quotes and mentions are rejected on open.
      Completed, signer-attributed events are projected in memory onto their target across the
      newest/older timeline pages and starred messages, including after restart; the event itself
      is not a bubble, chat-list preview, search match or widget message. No legacy reaction RPC,
      plaintext Room row or reaction sidecar is used. Projection scans authenticated native
      history from the newest row to the oldest selected target on each refresh (not yet indexed),
      and refuses an event preceding its *own* target. This can be slow for very old messages.
      V13 orders new completed native history by relay delivery order; old v12 sender rows
      without an exact echo/readback temporarily keep their timestamp/ID projection.
      Synthetic sender/receiver, projection, repository,
      preview and boundary regressions were written but not compiled or run; real recipient
      behavior, multiple installations, performance and server-value inspection remain open.
      Sending now requires the exact signed native tree and active live MLS roster;
      it does not require device comparisons. Neither native/Kotlin product builds nor cross-device sends have
      been verified here.
    - [x] **Code written (new native/Kotlin tests NOT run):** SQLCipher format v13 preserves
      a positive relay `delivery_order` on the exact sender ACK, without advancing the receive
      cursor, and exposes the existing completed recipient order in owner/pin-checked history.
      A separate native keyset pages by delivery order; the in-memory projection and sender
      edit/delete/vote ACK checks use it to decide whether a mutation follows its own target and
      which reaction/edit/retraction/ballot wins. A later event with an earlier server timestamp
      is no longer dropped. Legacy v12 sender ACKs have no fabricated order; only an exact
      readback or own echo can fill it, and a conversation with still-unsequenced rows retains
      its old timestamp projection. Rust SQLCipher migration, sender ACK/echo/restart/inverted-time
      and Kotlin adapter/projection tests were written; none were compiled or run in this sandbox.
      Real cross-device ordering, backend inspection, performance, security review and the
      independent send gate remain open; this is not T12 acceptance.
    - [x] **Code written (isolated SQL test passed; Kotlin/device tests NOT run):** group
      “seen by” now uses the v13 native message's exact positive delivery order and a new,
      bounded current-member-only server RPC for each participant's MLS read and join orders.
      The list/group remotes batch and merge these metadata cursors only when the complete
      membership snapshot matches; unknown RPC, absent order, old v12 ACK and partial member
      data cannot claim a read via legacy wall-clock timestamps. Native message protocol/order
      tags are UI-only and not serialized into Room or SavedState; participant cursor metadata
      can be cached in Room for offline display. The existing legacy timestamp receipts remain
      unchanged. Isolated PostgreSQL tests passed for confirmed reads, reversed timestamps,
      revoked/nonmembers, invalid batches and anonymous denial; Kotlin DTO/UI regressions were
      added but not run. The migration is on the linked dev project, but offline receipts can be stale,
      direct-chat MLS “seen” is separately coded below (not device-accepted); no live
      cross-device/device acceptance or independent identity assurance is claimed. T12 remains open.
    - [x] **Code written (isolated SQL test passed; Kotlin/Room/device tests NOT run):** direct
      native MLS “Seen” now uses each authenticated native message's exact v13 delivery order
      and the current peer's own relay read/join order. A second bounded, member-only RPC returns
      this metadata only for an exactly two-person protected direct chat. Network enrichment
      requires the exact peer ID and exactly one nonnegative answer; absent/older RPC, revoked or
      changed peer, incomplete order and pre-join messages stay Sent rather than using the old
      timestamp. Legacy direct receipts and group seen-by lists keep their existing paths.
      Direct metadata survives restart in two nullable Room columns with an additive 22→23
      migration; old outbox/drafts/legacy time are preserved and old times are not guessed into
      MLS orders. The real ChatViewModel observes both kinds of cursor, updating the actual
      native message status. Isolated PostgreSQL membership/role/revocation/bounds tests passed;
      Kotlin network/domain/Room/UI tests were written but NOT run. The server migration was NOT
      deployed, Room v23 JSON was NOT generated, offline peer snapshots may be stale, and no
      live recipient, target-platform build or independent identity assurance is accepted. T12 is open.
    - [x] **Code written (Kotlin/device tests NOT run):** own MLS text and media-caption edits now
      send only the new text/null-caption and original UUID inside a fresh conversation/client-bound
      protected application event. The original signed media row and its file key stay immutable;
      neither a generic inline send nor the legacy plaintext edit RPC can send the event. A fresh
      native target lookup, original writer, eligible kind, 15-minute edit window and independent
      send gate are checked before preparation; the exact native ACK rechecks original authorship,
      event content and server-frozen time so a late edit is not reported as applied. The decoder
      rejects bad targets, quotes, mentions and malformed text. Completed events are projected
      in memory onto their own target after signed-sender, per-target chronology and window checks,
      including older/starred timeline pages and native inbox previews. Local native search matches
      the *edited* content, not the old body; the event is never a second bubble, search hit,
      unread widget message, Room plaintext row or Storage object. Kotlin sender/receiver,
      repository, caption/key-preservation, search, preview and late-ACK regressions were written
      but NOT compiled/run here. The current history projection scans from newest events back to
      old targets. The v13 native relay-order projection below replaces `(time, id)` when
      all completed local rows have an exact order; device acceptance/performance remain OPEN. MLS
      delete-for-everyone and polls have separate coded paths below; product sending remains
      blocked by the signed-tree/live-relay gate when its state is unsafe.
    - [x] **Code written (Kotlin/device tests NOT run):** MLS delete-for-everyone seals a new
      target-ID-only retraction through the native outbox rather than calling the old delete RPC
      or removing any Storage object. The sender reopens the immutable target, checks the signed
      original author, 48-hour window and independent send gate, and checks the server-frozen ACK
      time. The receiver validates the bound event and projects only the original author's
      in-window event after its own target, displaying the existing Deleted tombstone while
      clearing original text/caption, media links, quote, mentions, reactions and preview. The
      event itself never becomes a bubble, search hit, widget incoming message or relay/Room
      plaintext row. Native inbox, timeline and starred views display only the projected
      tombstone; local search no longer matches the old text. Synthetic sender, receiver,
      repository, inbox and late-ACK regressions were written but NOT compiled/run here. This is
      visible retraction, NOT cryptographic erasure: authenticated native history and ciphertext
      Storage objects remain, and a recipient with old keys may retain the old content. Local
      history scanning and relay-order projection still require real cross-device validation;
      v12 rows with unknown order retain their old timestamp fallback. T12 acceptance and
      product sending are still open.
    - [x] **Code written (Kotlin/device tests NOT run):** an MLS poll draft now creates a
      normalized question and 2–10 canonical, client-ID-bound option IDs in the conversation-
      bound native application ciphertext. The legacy `create_poll` plan and its optimistic
      `pending-*` IDs are never transmitted or persisted in Room. The receiver refuses altered
      option IDs, nonzero sender-supplied counts/selections and malformed polls. A vote/withdrawal
      seals only the target UUID and complete option selection as an MLS application event. The
      sender reopens the authenticated, currently visible native poll, validates choices against
      its exact options before ratchet preparation and again against the server-frozen ACK time;
      generic inline sends and old `vote_poll`/encrypted-ballot RPCs cannot transmit an MLS vote.
      Recipients tally each account's latest **valid**, target-after event from completed native
      history, collapsing all of its installations into one ballot. Native timeline, older pages,
      starred/search views and the poll UI show the locally computed counts/selection; invalid
      cross-poll choices are ignored, a retracted poll is not votable and votes do not become
      bubbles, inbox previews or widget entries. Kotlin repository, decoder, receiver, restart,
      multi-installation fixture, malformed-wire, search, widget and retraction regressions are
      written but NOT compiled/run. The fakes do not prove real MLS signatures, ordered relay
      concurrency or cross-device interoperability. The native store/SQL migrations have not
      been validated together on devices; the signed-tree/live-relay gate still blocks unsafe product
      sends. T12 acceptance remains OPEN.
    - [x] **Code written (Kotlin/device tests not run):** forwarding a native-authenticated MLS
      text, location or bundled sticker to another MLS chat generates a fresh conversation-bound
      ciphertext and drops the source quote/mentions. File-bearing MLS image/album, video,
      audio/voice, document and uploaded-sticker forwards now open their authenticated source
      objects locally and queue a new target-bound native send with fresh per-object keys/paths;
      they never copy the source object's key or ciphertext through the relay. Source and target
      routing, a fresh exact native-history/pin lookup, owner and the target signed-roster gate are
      checked before the download and again before queueing. The same exact lookup now guards
      file-free forwards against a stale in-memory window. The outgoing bubble reports later
      upload/commit errors; a successful forward action only means queued, not delivered. The
      source voice cache is copied rather than moved. Unknown/mixed routes remain blocked, and a
      hidden native ID or stale Room row from an MLS chat cannot reach the legacy forward RPC.
      Self/peer photo, album, video/poster, voice, tampered object, locked native history,
      verification, account-switch, UI and legacy-downgrade regressions were written but not
      executed here; document/audio-file/sticker forwards and real recipient playback still need
      acceptance.
    - [x] **Code written (not device-accepted):** photos/albums, video/poster, audio/voice,
      documents and uploaded stickers now enter a separate MLS ciphertext bucket through the
      native protected message outbox. Plaintext captions, original filenames and per-file keys
      travel inside the bound MLS payload; a media reply drops any unsealed thumbnail. The
      authenticated receive side rejects keyless, local, legacy-bucket and cross-sender objects.
- [ ] **T13 — Encrypt files before Storage upload.** Generate independent authenticated per-object
      keys; seal bytes, captions, filenames/sensitive metadata, thumbnail/previews, and recipient
      key envelopes as appropriate. Bind authorization and conversation/epoch context; handle upload
      retry, recipient download, cancellation, deletion, and key/roster changes mid-upload.
    - **Acceptance:** honest clients upload only encrypted objects for new chats; old
      upload/reference routes cannot attach plaintext to an MLS conversation. A server cannot prove
      that arbitrary opaque bytes supplied by a malicious client are encrypted; document this limit.
    - [x] **Code written:** MLS message attachments use fresh per-object AES-GCM keys, a dedicated
      private `mls-media` bucket and a strict conversation/sender/client path; the legacy upload
      policy still rejects MLS-from-birth media, including a false legacy route. KMP prepares
      plaintext only in app cache after the native verification preflight, uploads ciphertext,
      authenticates key/length/path in the MLS application wire and rechecks trust and epoch before
      commit. Receive/download refuses missing key or length and verifies all chunks/total length.
      Storage object names are generated indices with an invariant `.bin` suffix; the playback
      extension is sealed inside MLS and only reconstructed in local cache. Photo/sticker auto-
      rendering accepts known raster MIME/extension pairs, not executable SVG/HTML claims. Immutable ciphertext
      scratch is reused on retry to prevent AES-GCM nonce reuse. MLS media forwards now decrypt
      an MLS-authenticated source locally and enter this SAME upload path with new target-scoped
      keys and object names; the forward action must pass the signed-roster gate before any download. The
      source voice recording's offline cache is no longer moved into the outbox. PGlite RLS tests
      exercise member, pending, removed, malformed-path and legacy-bucket denial; new Kotlin
      forwarding regressions are written, not run in this sandbox.
    - [x] **Code written (2026-11-03; Kotlin/device tests NOT run):** a confirmed MLS download
      creates its hashed persistent ciphertext destination before FileKit's atomic move. Previously
      that first move could fail after AES-GCM had successfully opened the media, deleting its
      temporary plaintext and making photos, video, voice, files and stickers appear undownloadable.
      A FileKit-like directory-enforcing fake now covers first downloads of those kinds and a
      separately sealed video poster, from an exact native v2 message through the domain download
      use case; the tests have NOT been compiled or run here. Own sent MLS photos now use the same
      explicit local open/auto-download as incoming photos, including a retry control on failure;
      video posters also use only decrypted local copies. The shared image interceptor refuses
      to fall back to a ciphertext URL when opening fails or the MLS reference lacks a key.
      One opaque linked dev MLS-bucket object matched an application wire, but server metadata
      cannot attest encryption or recipient decryption, rendering, or platform device acceptance.
      T13 remains OPEN.
    - **Still open:** no cross-installation/device media acceptance or release review; unconfirmed
      ciphertext orphans need a reviewed retention policy. Group avatars now use the distinct
      small inline MLS event described under T12, not this media bucket; its cross-device and
      disk-cache acceptance is still open. Protected offline download metadata is coded under
      T14 but has not passed device acceptance. A malicious client can upload raw bytes declared
      as `application/octet-stream`, which SQL cannot attest as encryption.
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
      history and composer drafts, with exact own-device echo and no Room plaintext copy. The
      repository also vetoes a false legacy routing answer when a native MLS group is present;
      a locked native store blocks new Room drafts and legacy uploads. Actual device storage,
      backup/log/export/widget inspection and product app acceptance remain open.
    - [x] **Code written (Rust/Kotlin tests NOT run):** the selected name of a new group is now
      stored only as owner/installation-bound SQLCipher v11 intent before network creation; Room,
      legacy group RPCs and Supabase do not receive the name or title-client ID. A lost response
      retains the same intent; native completion checks the exact own acknowledged MLS title
      record AND send-time admin bit before deleting it. SQL tests assert null relay title and no
      plaintext message; the new role-snapshot SQL tests cover promotion, demotion and a forged
      client-supplied bit. Rust/Kotlin regression code is written but NOT compiled or run here.
      Actual Android/iOS/Desktop disk, logs, backups and export inspection remains open.
    - [x] **Code written (Kotlin tests not run):** the chat header now shows an MLS encryption
      lock only when the correct owner's native tree reopens AND a live session is enabled with
      a roster; a pending Welcome, absent/locked vault, missing server state or owner switch
      shows no active lock. This is not an identity-verification badge or permission to send.
      Kotlin fake regressions were added, not compiled or device-tested here.
    - [x] **Code written (Kotlin/Android tests NOT run):** Android MLS background notifications
      now sanitize all provider-controlled title/body/preview/avatar fields *before* adding an
      in-memory, owner-bound native MLS preview. The exact committed message ID and delivery
      order must match protected native history; at most a short, gap-free suffix of authenticated
      silent actions may follow it. Hidden, suppressed, own, stale, malformed, mismatched or
      unavailable rows stay generic. A fresh server preference read
      must allow previews and the authenticated conversation kind's notification switch; a
      current mute, missing/locked vault, unknown owner, offline policy or timeout keeps generic
      wording. The same MLS receive/mutation projection as the timeline supplies text/captions;
      neither FCM/APNs nor Room obtains plaintext. Android payload and Kotlin fake regression
      tests are written but could not be compiled or device-accepted here. iOS still displays a
      generic APNs alert without a local decryption extension; provider delivery and lock-screen
      privacy inspection remain open. This does NOT complete T14.
    - [x] **Code written (2026-11-03; Kotlin/Android tests NOT run):** a captionless MLS photo,
      album, video, voice, audio file, document or sticker can now display a *local Android resource*
      for its kind after that exact native message passes the same owner, policy, consent and
      delivery-order checks as text previews. Provider display fields are still stripped; on a
      locked vault, failed open, disabled previews, wrong owner or mismatch the alert stays generic.
      The photo/attachment itself is not sent to FCM/APNs. Real background push and lock-screen
      privacy acceptance, including iOS, remains OPEN.
    - [x] **Code written (2026-11-03; Kotlin/Android tests NOT run):** The same exact native-opened
      MLS result now supplies an in-memory sealed photo/first album image/video poster/sticker
      reference and its optional caption. Android alone decrypts the raster through the authenticated
      media repository, decodes it within a size/pixel budget, writes a hash-named temporary PNG to
      its private notification cache, and silently updates the still-active notification. Provider
      `attachment_path` never enters this route. A timeout, owner switch, replaced/dismissed alert,
      locked vault or disabled preview leaves only local text/generic wording and cleans unused
      thumbnails. This code has NOT been built or visually checked on a device: real thumbnail,
      caption, album, poster, lock-screen and foreground/background acceptance remain OPEN.
    - [x] **Code written (2026-11-03; Kotlin/Android tests NOT run):** MLS conversation alerts
      again offer Reply and Mark as read only with owner/message/order-bound action hints. A stale
      PendingIntent cannot cross accounts or acknowledge a newer notification; replies queue only
      through the MLS-locked outbox and never echo their plaintext into the panel, even if preview
      consent changed. Mark as read reopens that exact message in protected native history and
      calls `mark_mls_conversation_read_confirmed`; only its matching server-confirmed delivery
      order persists the local read cursor and dismisses the alert. The legacy read queue is not
      used. Native, policy and repository regressions are written but NOT run; offline read errors,
      action latency, send/receive/display and device UX remain OPEN.
    - [x] **Code written (2026-11-03; Kotlin/Android tests NOT run):** MLS text/audio and generic
      alerts no longer wait for another session or repost the unchanged notification; only a
      native-opened, consented raster triggers a bounded silent thumbnail update. The channel,
      owner and active message/order are rechecked before that update or a Reply refresh. The PNG
      cache now has an opaque owner namespace so old-account cleanup removes orphan thumbnails
      without deleting a newly signed-in owner's in-flight/published image; old-format images are
      retained only while referenced by a current-owner notification. Account reconciliation also
      preserves the new owner's confirmed read cursors/alerts and restores their shortcuts, while
      discarding unowned older social/legacy alerts on a detected switch. The non-backed-up cursor
      preferences now persist the observed owner so an FCM-only cold start or missing prior marker
      reconciles unowned alerts before a new MLS post; sign-out clears it. Pure cache-name tests
      were added but NOT run; cold-start/order races, OS panel behavior, read/reply buttons and
      real image display still need device acceptance. First-release Android chat pushes without
      an explicit MLS protocol marker are now rejected rather than entering the legacy provider
      text/image route; social alerts and legacy read/clear cleanup are unchanged. A payload
      regression was added but not run.
    - [x] **Code written (Kotlin tests not run):** the widget publisher now clears the previous
      account's snapshot and cached avatars when the signed-in identity disagrees with Room's
      owner, without waiting for a content debounce. It rechecks ownership after draft and avatar
      loading so a suspended write cannot publish the previous owner's payload after a switch.
      Encrypted chat-list previews discard untrusted body fields from both server DTOs and old Room
      rows, so a missing ciphertext cannot fall back to widget plaintext. The app now reads bounded,
      owner-bound native history for widget routing metadata, renders generic encrypted chat/message
      rows with native-authenticated IDs, and never copies MLS bodies, keys or attachments into the
      shared snapshot. A locked native vault suppresses any stale Room fallback. The widget's
      visible unread badge comes from the batched MLS count RPC; richer locally decrypted previews
      are deliberately not copied into an unprotected widget file. Device/backup and account-switch
      widget acceptance is still open.
    - [x] **Code written (isolated SQL suite 18/18; Kotlin tests NOT run):** even without a
      local Welcome/native group, the widget now uses one bounded, participant-scoped routing
      batch for its cached rows. Only an explicit, complete legacy answer permits the old Room
      preview/message; offline, missing, failed, partial, switched-account and MLS-only answers
      suppress that fallback. For protected/unknown groups it also discards cached title, photo
      and participant names, showing only generic native-authenticated IDs when available. A
      failed native metadata source hides all candidate Room content rather than resurrecting it.
      Reconnection triggers a fresh widget snapshot without waiting for a Room mutation. A
      stalled routing/native source also has a bounded timeout before publishing generic rows,
      rather than leaving an older widget snapshot indefinitely; timeout regressions are written
      but NOT run. The SQL function and authorization regressions passed in the isolated suite,
      but the migration is on the linked dev project, Kotlin/Room widget tests are NOT run, and device widget/privacy inspection
      remains open; this does not complete T14 or encrypted MLS group metadata.
    - [x] **Code written:** MLS preparation and decrypted objects use cache-only locations; the
      unencrypted Room media-files table never records MLS original filenames, MIME types or keys.
      Cache hits bind the exact per-object key, nonce prefix and declared plaintext length. Cache
      and recording directories are wiped before a new account is published, and an in-flight
      download refuses to publish after owner change.
    - [x] **Code written (Kotlin tests not run):** MLS chat bubbles now identify downloads by the
      *whole* authenticated media reference, not a path-only Room record. An opened native timeline
      can rehydrate photo/album, video/poster, audio, document and uploaded-sticker offline states
      after restart via a read-only, owner-bound key/nonce/length/extension cache probe; missing or
      short copies no longer count as downloaded. MLS cache paths are owner-namespaced and the two
      cache writers/deleters share a lock; session changes clear volatile UI states and invalidate
      late download completions. No private
      names, keys or MLS download rows are added to Room. This initially restored only files
      currently opened in a chat from OS-evictable cache. The subsequent protected ciphertext/
      index implementation below adds durable offline rehydration and a global storage list;
      backup/Desktop cache inspection and device acceptance remain open.
    - [x] **Code written (Rust/Kotlin builds and devices not run here):** Native schema v5 adds an
      owner-bound SQLCipher-only MLS media index, with additive v2/v3/v4 migration after owner,
      installation, signer and existing-table checks. The v2 dispatcher resolves a Storage path's
      client ID only from completed/confirmed native history, compares an exact full key/nonce/
      length/extension source in authenticated content before indexing, and reopens the current
      pins/group for every global index row. The KMP repository independently parses strict v2
      native content, verifies every reference, persists **only authenticated ciphertext** in the
      app media directory and leaves playable plaintext in OS-evictable cache; after eviction it
      reopens GCM and verifies the declared length offline. The gallery-save flag and global storage
      list live in/derive from SQLCipher, not Room; delete, delete-all and owner switch remove the
      sealed directory. Common fake-index tests and native source/schema tests are written, not
      compiled here. This is not proof of actual SQLCipher/GCM behavior on any platform, and
      cross-device sending, native Commits and device backup inspection remain open.
    - [x] **Code written (isolated SQL/Edge tests passed):** DSAR export now includes paginated
      opaque MLS application wires in `mls_messages.json`, never server-decrypted content.
      A service-role-only SQL RPC rechecks CURRENT participation and post-join/clear delivery
      order for every page; removal or rejoin cannot export later/prior wires on a stale worker
      snapshot. The worker uses the authenticated job owner, validates ordered page bounds and
      allowlists fields before ZIP creation, and fails before upload on revocation or malformed
      wire pages. Legacy key backups are explicitly not described as MLS recovery; MLS media
      links/private keys are not included. Isolated PGlite and mocked Edge ZIP tests pass, not
      live service/native backup or device acceptance.
    - [x] **Code written (Kotlin tests written, NOT run):** An MLS-only chat now offers an explicit
      readable, text-only local transcript in its overflow menu. A plaintext warning precedes the
      OS destination picker; canceling the picker does not decrypt or create a plaintext cache
      file. After selection, the repository rechecks the route/owner and pages only completed,
      native-authenticated SQLCipher history, projects edits/reactions/retractions/poll votes,
      omits local hides and attachment bytes/paths/photo data, and writes only to the chosen file.
      The separate server DSAR ZIP is NOT a plaintext transcript or a native-vault restore. The
      in-memory export fails rather than truncating over 10,000 native rows, 8 MB of opened
      envelopes or 2 million output characters; only history already available on this
      installation is included. Save failures warn that a
      chosen file may contain partial plaintext. Kotlin coordinator/formatter tests were written
      but not compiled or executed here. Device picker/storage/backup/owner-switch inspection and
      optional authenticated media inclusion remain open; T14 is not accepted.
## 4. Enforce the protocol at the server boundary — blocking

- [ ] **T15 — Complete transport for Commit epochs and device lifecycle.** Add forward-only SQL/RPC
      changes for ordered Commits, new-device joins, removals, epoch/version checks, and
      membership/device-set changes; integrate server authorization with the signed native roster, not as
      proof of cryptographic validity.
    - **Acceptance:** PostgreSQL concurrency and RLS tests reject stale writers, unauthorized
      package/Welcome/message access, replay, and improperly advanced epochs.
    - [x] **Code written (SQL 16/16; native/Kotlin builds not run):** the opaque ordered relay and
      device-targeted Welcome transport are in place; see T09. This pass connects unchanged-roster
      native epoch rotations to the product's unified feed and receipt/activation retries, and
      adds a fresh-installation successor Welcome join/target ACK (native test code not run).
      The server cannot authenticate the MLS Commit. The added v8 changed-roster author/receiver
      and recipient-scoped frozen state RPC are written but native/Kotlin builds remain unrun;
      server group removal is now role-checked, exact-intent-bound and exercised in isolated SQL;
      group add/admin removal and title/photo metadata have separate client paths (T09/T12);
      self-leave now has the separate unaccepted request/Commit path above. Live PostgreSQL
      concurrency/RLS, offline recipient behavior and cross-platform product tests remain open.
      First-contact signer substitution remains a disclosed trust limitation, not a QR/code task.
      T15 acceptance is
      not complete.
    - [x] **Code written (isolated SQL suite 25/25 passed; Kotlin/device tests NOT run):**
      `20270107120000_mls_group_revision_isolation.sql` is installed on the linked dev backend.
      Legacy `device_keys` writes still rotate legacy groups but cannot advance an MLS-from-birth
      membership revision. A previous drifted initial Welcome can be repaired ONLY by its
      authenticated creator installation with the same bootstrap, unchanged live roster and
      membership, and no active/inactive MLS session, Commit, application wire, legacy message or
      sender-key delivery. The owner-bound native prepared Welcome is compared to the server's
      immutable Welcome before the app requests repair. It never inserts an ACK or session or
      downgrades the chat. That earlier stranded Welcome was part of an authorized dev cleanup;
      a later read-only inspection instead found one active MLS group at epoch 1 and revision 3
      with two people on two installations. Neither its native security nor its self-leave flow
      was verified on devices here. PostgreSQL authorization/race and real-device group
      send/receive acceptance remain open. This does NOT complete T09 or T15.
    - [x] **Code written (isolated SQL 18/18 passed; dev migration installed):** an additive INSERT trigger
      rejects new application ciphertext in a predecessor epoch with a reserved add/remove
      intent, including privileged direct INSERTs before the participant roster changes. Exact
      retries of a previously saved wire still return its immutable row. Synthetic addition and
      removal reservations exercise both RPC and direct INSERT; this does not establish live
      PostgreSQL concurrency or native cryptographic validity.
- [ ] **T16 — Close *all* plaintext and old-client bypasses.** Audit and test direct/group creation,
      edits, media/upload references, group metadata, system rows, URL unfurl, Storage policies,
      privileged services, and remaining legacy RPC `EXECUTE` grants. Enforce a minimum client
      protocol version.
    - **Acceptance:** signed-in/old clients cannot use a deprecated plaintext field/RPC/upload
      route, relabel legacy history as E2EE, or bypass the new protocol route. Supabase cannot
      detect plaintext deliberately disguised as opaque ciphertext by a malicious authorized client;
      inspect actual client uploads in end-to-end tests. Supabase can still see documented routing
      metadata; do not claim metadata secrecy.
    - [x] **Code written:** MLS-from-birth SQL guards/legacy creation revocations and client downgrade checks are installed on the linked dev project but not product-validated. The new private media bucket adds exact-path, active-session and participant-scoped RLS; no MLS object can be smuggled through the legacy `chat-media` upload policy.
    - [x] **Code written (isolated SQL tests passed; dev migration installed):** first-release server cutover revokes signed-in/anonymous `EXECUTE` on every existing overload of legacy send/edit/forward/reaction/poll and plaintext search RPCs. It drops only the old `chat-media` INSERT policy, preventing a raw upload even before a rejected send; historical objects, erasure/read RPCs, profile/sticker policies, MLS creation/transport and private MLS media upload remain. A new insert trigger prevents privileged writes from seeding a plaintext title/photo in an MLS-from-birth conversation before Welcome. The PGlite test covers old-role denial, overloads, historical reads, new MLS creation and the birth guard. Privileged service and live PostgreSQL/RLS audit, explicit protocol-version enforcement and native cross-device validation remain open; server grant changes alone do not establish full T16 acceptance.
    - [x] **Code written (isolated PGlite tests passed; dev migration installed):** a follow-up first-release guard now rejects even service-role/SECURITY DEFINER inserts into legacy `messages` or plaintext-capable `conversations`, and rejects new plaintext group metadata, reaction/mention/attachment/poll sidecars, cached link URLs, and `chat-media` / public `link-previews` Storage writes or replacements. Existing rows, reads, deletes, per-user stars/hides and nullable content-erasing tombstones remain. An owner-initiated legacy message tombstone now purges its poll options/votes, mentions, attachments and ballots in addition to clearing its body; the migration does not rewrite existing data or delete Storage objects. An isolated PGlite test checks service-role attempts, authenticated privilege denial, historical erasure and valid MLS birth; it does not exercise live Supabase Storage internals or actual PostgreSQL concurrency. The earlier client-RPC/Storage cutover and this stricter migration are installed on the linked dev backend; a live Storage/RLS audit remains open.
    - [x] **Code written (Kotlin builds/tests not run):** the first-release product DI now refuses a definite legacy send before Room outbox persistence, file preparation or upload, and refuses old edits/reactions/polls/forwards/search/URL unfurl. Composer drafts in a legacy-routed chat are neither newly saved in Room nor shown as sendable; old rows are not silently deleted. Actual Supabase network adapters throw before serializing old content/group metadata, membership RPCs, direct creation, server search or raw chat-media upload, including when a repository caller is bypassed; MLS media, native MLS sends, historical reads/erasure and owner-bound MLS drafts remain. Legacy group rename/photo preparation/membership/leave UI paths fail locally until encrypted metadata and native Commit transport are implemented. The `unfurl-link` HTTP entry point is changed in code to return 410 before reading an old-client/webhook body, credentials or any external resource; all 10 Edge helper tests pass under Node's TypeScript stripping (not Deno/live Edge validation or deployment). Pre-cutover fake-remote tests explicitly opt in so their historical behavior is still tested; release-denial and error-mapping regressions were added but not run on a Kotlin toolchain. This fail-closed cutover itself did not implement MLS edits/reactions/polls; later T09/T12 subtasks code selected membership, title/photo, reactions, own edits, visible retractions and MLS polls without satisfying T12/T15/T16 acceptance.
    - [x] **Code written (Kotlin tests not run):** legacy delete-for-everyone, delete-for-me and
      star RPCs now require every ID to be a locally stored message in an explicitly legacy-routed
      chat; a native MLS ID, stale row in an MLS-routed chat or mixed batch cannot reach the old
      RPC. The starred-list loader refuses rows attributed to an MLS/unknown route and rechecks
      the owner before display. Local MLS hide/star and protected own-edit/reaction events are
      coded separately; MLS visible retraction is now coded in T12, while cross-device acceptance
      and cryptographic erasure of already delivered content remain open.
    - [x] **Code written (Rust/Kotlin build and device tests not run here):** MLS stars now live only
      in an owner/installation-bound SQLCipher table, not a plaintext Room row, MLS wire or legacy
      `set_message_star` RPC. Additive native v2/v3→v4 schema upgrades authenticate the owner,
      installation and signer before altering the file. The v2 session ABI admits star/unstar only
      for a completed or confirmed native history row and reopens its pinned roster/inner context;
      global starred pages revalidate every row. The chat's visible star changes offline, and the
      global starred screen merges native and legacy pages without accepting a server-labelled MLS
      star. Native, bridge, repository and UI-facing orchestration tests were written, not run with
      a Rust/Kotlin toolchain in this sandbox. Stars are per installation (no cross-device star
      sync); offline starred pages show only local native stars because the legacy page has no
      protected local index. A never-enrolled owner does not accidentally open a vault, while a
      damaged/locked existing vault fails closed rather than returning an empty page.
    - [x] **Code written (Rust/Kotlin/device tests not run here):** the mixed starred screen now
      pages both sources by the exact last-fetched `(created_at, message_id)` key. An additive
      `get_starred_messages_page` legacy RPC keeps the old timestamp-only RPC intact; the native
      SQLCipher page and v2 ABI gain a separate `starred_page` operation, leaving `starred` intact.
      Unstarring the last visible row does not move the ViewModel's fetched cursor. Equal-time
      native/legacy, Rust/ABI, Kotlin-adapter and UI regressions were added. The isolated PGlite
      migration suite passed 12/12 including equal-time, owner, hidden, cleared and deleted
      legacy cases. No migration was deployed; native/Kotlin builds or device flows have not run.
    - [x] **Code written (Rust/Kotlin build and device tests not run here):** the same owner-bound
      SQLCipher store now atomically hides an entire *single-chat* MLS selection only after every ID
      is verified against completed pinned history. No ciphertext row, receive cursor or peer
      message is deleted; exact authenticated ID lookup still validates a hidden read boundary
      after offline/restart. Native visible history filters the mask before paging, so timeline,
      preview, widget, local search and global stars no longer surface the hidden content. The
      repository accepts this path offline and rejects mixed native/legacy batches without any
      legacy delete RPC. Native/Kotlin/adapter/preview/widget regressions are written, not run on
      equipped devices. The native personal mask remains per installation; the separate
      owner-only history-archive tombstone/recovery exclusion is described below. Another joined
      device's native timeline does not automatically adopt this local mask. Visible retractions
      and authenticated edits/reactions are coded in T12, not yet validated across independent
      live installations or a cryptographic erasure guarantee.
    - [x] **Code written (isolated SQL suite passed; Kotlin/Apple/device NOT tested):** ADR 0059's
      additive owner/device-bound opaque MLS history archive RPCs, per-record AEAD, separate
      synchronisable Apple Keychain key, native completed-history backfill, automatic foreground
      sweep for local direct/archived/group chats, AEAD-authenticated complete-inventory
      manifest with atomic CAS publication, and read-only recovered conversation window are
      implemented in source. UI marks recovered rows and blocks their native write actions;
      no MLS ratchet or signer is imported from the archive. SQL role, owner, revocation, page,
      manifest, retry and tombstone tests passed as part of `tools/group-e2ee-tests` `npm test` on
      2026-11-04. The linked dev migration has NOT been installed; no Kotlin compile, signed
      macOS/iOS Keychain transfer, account switch or reinstall proof exists.
    - [x] **Code written (isolated SQL suite passed; Kotlin/Rust/device tests NOT run):**
      archive deletion is now an owner/device-scoped tombstone plus ciphertext removal and
      manifest CAS in ONE proposed SQL transaction. Native SQLCipher v15 indexes and reopens
      hidden-history pages for offline/restart retries; the coordinator handles hides before the
      first backup set, a final zero-row signed manifest, lost responses, concurrent backfill and
      no-archive-key invalidation/repair. Restore rejects invalidated manifests and open chats
      evict cached recovered rows after a later deletion. The chat now reads protected local hides
      plus current-server tombstones/record absence on open/reconnect/after deletion; it shows
      pending, current-server-confirmed or unavailable status. Local-only hide returns pending,
      never remote success. New PGlite SQL cases passed; Kotlin fixtures (including status after
      restart) and Rust tests were added but cannot run here. **Not installed on the connected
      development backend.** No real device restore, cross-installation native-mask sync, full
      media/account erasure or independent R04 anti-rollback proof exists.
    - [ ] **History recovery release gate:** test same-Apple-ID signed macOS→iOS and iOS→iOS
      backup/restore with a real account and previously readable old history; confirm macOS
      provisioning/capabilities, iCloud Keychain synchronization, Android/other-platform
      recovery strategy, safe local-hide/tombstone and retention/account-erasure policy,
      media availability, complete archive/anti-rollback checkpoint and conflict handling.
      A server withholding a retraction can currently resurrect old text in an archived-only
      view; do NOT represent this as a complete or device-validated restore. Existing ciphertext
      without a successful backup is not recoverable by login alone.
- [ ] **T17 — Finish generic notification/read delivery.** Verify join/read/clear cursors,
      mute/preferences, and no preview/inline reply downgrade for MLS on Android, iOS, and Desktop.
      Complete **F01** with signed real-device APNs delivery and negative/privacy tests; existing
      mocked JWT/APNs tests are not enough.
    - **Acceptance:** offline, delayed, revoked, muted, and already-read pushes do not disclose
      content or resurrect cleared notifications.
    - [x] **Code written:** MLS SQL read/clear cursors, generic Edge push and Android preview/inline-action guards are written. Android now discards any server-supplied MLS preview, title, sender, image or arbitrary deep link before displaying a notification; a delayed rich update cannot repost a dismissed or superseded thread. This does not prove delayed/revoked/muted push acceptance, a missing protocol marker, or real-device APNs delivery.
    - [x] **Code written (Edge runtime/device acceptance open):** first-release `send-push` rejects queued legacy message, group-member-added and orderless read events after authenticating the webhook but before querying any message/title or sending to FCM/APNs. Unknown event bodies and downstream errors are no longer echoed into Edge logs or pg_net responses. Six push helper tests passed with Node TypeScript stripping; the actual HTTP entry was exercised with a Node Deno shim against three blocked legacy event types with zero DB/provider calls and an error case with no secret in logs/response. This is not a Deno deployment, live-service or real-device push test; MLS/friend-request event routing remains as before.
    - [x] **Dev Edge deployment corrected; real-device push still OPEN (2026-11-03):** the user reports that a built client sent a message, its recipient received it and replied, but incoming push alerts did not arrive. The linked dev database had an enabled MLS trigger, pg_net, webhook Vault names and one Android push target; all six recent webhook responses were HTTP 200 `unknown_type` because deployed `send-push` v14 lacked `mls_message`. Deployed the bundled MLS-only handler as active dev v15 and used an identifier-free trigger-path smoke request: HTTP 200 `missing_ids`, not `unknown_type`, with no recipient/provider call. The stale jobs were not replayed. Source/bundle fake-FCM tests and seven pure MLS/read helper tests passed under Node, including action/read suppression; provider-error logging now omits token/response text. No post-deployment FCM receipt, Android OS display, background notification, iOS APNs delivery or group notification was observed here. A foreground open chat intentionally suppresses its own OS/in-app banner; an old unknown-type count is not evidence of any new send after v15.
    - [x] **Code written (Kotlin/device tests not run):** foreground Android suppresses its OS push, but the in-app center previously fetched only direct rows and opened only legacy sealed previews. It now fetches both direct/group candidates, opens each using the same owner-bound native MLS history as the lists, refuses locked/unknown routes without displaying server content, and leaves the other candidates available when a single row or RPC fails. The existing two-minute announcement freshness window also avoids remote native catch-up for old list rows; server activity alone never authenticates content. New common tests cover a foreground realtime direct/group announcement, relay-content exclusion, stale-row filtering, failure isolation and account switching. This is not evidence of an FCM send, an actual banner on a device, or APNs delivery; the T17 acceptance checkbox stays open.
    - [x] **Code written (Kotlin tests not run):** a visible-chat read now authenticates the requested MLS ID against this owner's native opened history, queues the last *contiguous delivery-order* receive ID instead of a potentially out-of-order timeline timestamp, and rechecks protected history after offline/restart before sending an RPC. Missing/locked vaults defer, invalid IDs are dropped, and a server downgrade cannot replay an MLS-only ID as a legacy read without a matching Room row. A membership-checked, session-bound, count-only SQL RPC now supplies MLS unread counts in one batch per direct/group list, search and detail page (the legacy list RPCs cannot SELECT MLS wires), so the visible chat actually sees unread > 0. The visible chat retries a refused read with bounded backoff and cancels when hidden, caught up or replaced by a newer message. MLS read and clear cursor triggers now signal peer/UI updates only on read and dispatch order-bounded silent dismissal to the reader's other devices; Android and iOS compare that order to the posted MLS alert before dismissing, and Android refuses an older alert replacing a newer thread. Conversation/native/UI and pure notification-order regression tests were added but not run here. The isolated PostgreSQL read/clear/badge suite also tests timestamp/commit-order inversion and silent event boundaries; all 10 `tools/group-e2ee-tests` groups passed via `npm test` after the trigger addition. Four MLS Edge helper tests passed under Node's TypeScript stripping. Cross-device push delivery, delayed incoming alerts after process death and real-device APNs acceptance remain open.
    - [x] **Code written (Kotlin/device tests not run):** Android persists a per-owner/per-chat maximum MLS read delivery boundary on silent read/clear pushes before dismissing a notification, even when there is no active thread. A later or post-restart MLS alert at/below that boundary (or without a known order after a read) is not posted; newer orders remain eligible. Sign-out clears the boundary, and both Android backup paths exclude it. MLS push and read routing now carry the service-role-derived recipient ID; Android refuses an older account's delayed FCM push or a missing recipient ID, and the iOS silent read handler likewise checks its current signed-in account before removing an alert. Legacy device payload parsing is unchanged; the first-release Edge handler no longer dispatches legacy chat events. Pure read-order and recipient-binding tests were added; delayed iOS system alerts and device-level acceptance remain open.
    - [x] **Code written (Kotlin/Android/iOS builds not run here):** the native-authenticated read boundary now carries its monotonic delivery order. A new additive MLS-only RPC advances or confirms the exact delivery-order read and returns zero for missing/pre-join/revoked rows; the older void legacy RPC is untouched. Only a successful, equal-order server confirmation reaches the optional OS listener. Android reuses the no-backup owner-scoped read tombstone and dismisses no newer alert, even without a silent push; iOS removes only already-delivered, owner-matching alerts at/below that order. Queued offline receipts, zero/mismatched/rejected RPCs, legacy reads and a mid-flight account switch never notify the OS. The isolated PGlite read/clear suite passed including join/revocation/retry/role cases; common fake regressions were added but not run. That migration is installed on the linked dev server; Android restart/FCM and iOS APNs/device behavior are not yet accepted. iOS cannot stop a delayed system-displayed APNs alert while suspended without additional platform handling.
    - [x] **Code written (isolated SQL 19/19 and Node Edge entry/helper tests passed; Kotlin/device tests not run, dev migration installed):** new MLS reaction/edit/retraction/poll-vote sends use a client UUID with the reserved UUIDv8 `8e2e` tag as a single public *silent-action* QoS bit. The immutable ID is already bound to the MLS inner content/outbox; sender and receiver reject ordinary message content under that bit. The additive SQL migration keeps every action in the ordered recipient feed and refreshes active projections, but excludes it from unread counts, badge, chat-list last-message bump and queued generic pushes; the Edge entry independently checks the persisted ID so a delayed/spoofed webhook cannot notify. Historical version-4 action attempts and non-reserved UUIDv8 IDs remain decryptable/retryable and may still alert. The backend learns only action-versus-visible-message metadata, not target/choice/type or plaintext. Isolated PostgreSQL tests cover badge, feed, ordering, read and exact retry; a Node Edge shim checks no participant/provider lookup for a silent webhook. This does not establish real-device/APNs, Kotlin compilation, first-contact security review or complete T17 acceptance.
    - [x] **Code written (Kotlin/Android tests not run; Edge helper 5/5, source/bundle entry and provider-error fixtures passed):** Android can show a reply's exact locally authenticated body when a short, contiguous suffix of native-authenticated silent actions has advanced the receive cursor. A newer visible message, Commit, hidden/incomplete history or changed owner still leaves the push generic; the pushed read boundary is unchanged. New fake-native regressions cover the reply's sealed quote, the silent action and negative cases. Android and Edge source now use the neutral "New message" fallback rather than "New encrypted message"; no plaintext was added to FCM/APNs. The linked dev Edge was v15 at this stage; see the 2026-11-04 v18 deployment below. iOS still has no Notification Service Extension and cannot decrypt background alerts. Device acceptance and T17 remain OPEN.
    - [x] **Code written (2026-11-04; Kotlin/Android builds and tests NOT run):** Android group/direct MLS pushes fetch current member-scoped kind/mute and fresh preview consent, open only the exact owner/message/order in native history, and display authenticated text, media kinds, captions and an owner-bound native group title. Photo/album-first-image/video-poster/uploaded/bundled-sticker raster is a best-effort, silent update to the *same still-active* notification: a bounded two-second attempt AFTER the first FCM post, then a durable worker on failure. WorkManager also retries an unavailable native group title, persists identifiers/order/timestamps only, expires at ten minutes, and never resurrects a dismissed, read, superseded or switched-owner alert. It is deliberately non-expedited on Android 24–30 (no second foreground-service notification). MLS group title is not written into our thread extras or shortcut labels. Reply and Mark as read remain owner/message/order-bound. Locked vault, revoked membership, changed consent or missing image keeps generic/kind-only wording; visual appearance is NOT yet verified. iOS suspended/background APNs is still generic, with no authenticated title, image or decrypted text.
    - [x] **Linked DEVELOPMENT Edge v18 deployed (2026-11-04; real-device/provider acceptance OPEN):** `scripts/bundle-send-push.sh` produced esbuild 0.28.2 body SHA-256 `015cd46290bdb47b12979bb21cb928f8a8fad0ff11168a8b3454535047bb9971`; Node source and both pinned raw/deploy bundle entry tests passed against a fake FCM endpoint, including OAuth grant-type and FID. Supabase readback shows `send-push` ACTIVE v18, JWT verification off for the existing secret-authenticated webhook, an `mls_message` branch and generic `New message` payload with no plaintext or key. No new real provider send, phone notification, photo, action, APNs delivery or post-deployment trigger-path smoke is claimed. `20270112120000_mls_initial_sender_activation.sql` was not installed at the time of this 2026-11-04 smoke; the 2026-11-05 read-only migration history records it on dev. T17 remains OPEN.
## 5. Cross-platform proof and release — blocking

- [ ] **T18 — Run manual real-toolchain builds and tests.** On equipped machines build
      Rust/SQLCipher + Android NDK/JNI, iOS/Xcode/Swift, and Desktop/JVM artifacts; run KMP/unit,
      native, SQL/PGlite, Deno, actual PostgreSQL/RLS/concurrency, and end-to-end tests. Save manual
      command output and exact dependency/artifact versions; do **not** add a CI/CD pipeline.
    - **Acceptance:** encrypted direct/group messages and media work across *three independently
      enrolled installations* on Android, iOS, and Desktop; offline/restart, KeyPackage depletion,
      add/remove, revocation, corruption, and malicious wire cases pass.
    - [ ] **Current automatic policy NOT validated:** rebuild the updated native engine and
      Android/iOS/Desktop product, run new roster/foreground/UI regressions, then test direct and
      group first sends, device changes, failures and exact-wire retry WITHOUT user codes. Earlier
      signed simulator 501/501 and Android/Desktop smoke precede these edits and do not count.
    - [x] **Isolated SQL test run (2026-11-03):** `npm test` in `tools/group-e2ee-tests` passed all 24 PGlite test groups, including MLS transport, group/direct creation, media RLS, member/epoch transitions and legacy-write cutovers. XML and changed Kotlin/Rust syntax checks passed except two known full-file parser limitations (edited test blocks parsed separately; the other large file has a comment-only change). This is **not** a Kotlin/Rust build, live PostgreSQL concurrency check or product-device validation.
    - [x] **Android device smoke passed (user log, 2026-11-01):** the arm64-v8a Rust release
      cross-build packaged the native/JNI libraries and
      `./gradlew :core:data:connectedAndroidDeviceTest --stacktrace` finished BUILD SUCCESSFUL on
      an SM-S911B (six synthetic cases discovered in the previous run). This proves only the
      isolated Keystore/JNI/SQLCipher/epoch-1 smoke path; Rust host tests, cross-platform/live
      server acceptance, native artifact audit and production PostgreSQL validation remain open.
    - [x] **iOS signed simulator smoke passed (user log, 2026-11-01):**
      `./scripts/build-ios-mls-native.sh simulator` derived a namespaced archive (923 SQLCipher
      symbols); `:core:data:linkDebugTestIosSimulatorArm64` succeeded; and
      `./scripts/run-ios-mls-signed-tests.sh smoke` passed **3/3 actual Keychain/SQLCipher tests**
      with a separately installed, test-only signed simulator app. The previous `-34018` and
      `CIPHER_UNAVAILABLE` failures did not recur. The rust-objcopy/libLLVM warning and the
      unsupported cinterop `linkerOpts` warning were nonfatal in this build; neither is a
      release/artifact audit. No plaintext fallback or weakened SQLCipher check was added.
    - [x] **Signed simulator output capture validated (user log, 2026-11-01):** the first signed
      `all` run stalled in Kermit's `Throwable` console `write` (confirmed by a process sample).
      The runner now redirects both app streams into files in the simulator's own TMPDIR, keeps
      complete error logs and fails closed if progress stalls. The subsequent Mac run advanced
      past the earlier stall and finished; mocked runner/failure/noisy-output/watchdog tests also
      passed locally. Production logging was not silenced.
    - [x] **iOS signed simulator `core:data` full suite passed (user log, 2026-11-01):**
      `./scripts/run-ios-mls-signed-tests.sh all` launched the test-only signed app, printed
      `[  PASSED  ] 501 tests.`, and the strict runner reported
      `Signed iOS all test verification passed: 501 real simulator tests.` This rerun checks the
      linked full test binary after the adapter pinning fix as well as the three native smoke
      cases; it is not a product-app or live-server test.
    - [x] **macOS Desktop native smoke passed (user log, 2026-11-01):**
      `./scripts/build-desktop-mls-native.sh` built and packaged the arm64 Rust SQLCipher engine,
      JNI/Keychain shim and SHA-256 manifest. After fixing the isolated fixture's FileKit startup
      bug, `:core:data:jvmTest --tests '*DesktopMlsNativeSmokeTest'` reported `BUILD SUCCESSFUL`.
      The three selected smoke cases use only random test Keychain services and temporary vaults;
      they exercise signer/pending-package cold reopen, SQLCipher wrong-key rejection, v2 JNI,
      lost/partial identity refusal and service-scoped erasure. This is not a packaged Desktop app,
      a signed/release-artifact audit, a real account/server test or Windows/Linux validation.
      Rust's `rust-objcopy`/`libLLVM.dylib` warning remains a separate release-review item.
    - [ ] **iOS device/product, remaining Desktop builds/runtime and cross-platform proof still needed:**
      build the iOS device Rust archive and simulator/device `Shared` frameworks, build and run
      the signed Xcode product app, finish Desktop OS-vault/JNI builds on the other supported
      hosts and validate macOS runtime/packaging, then verify real-server enrollment,
      cross-platform interoperability and the T18 acceptance
      matrix. Native code wiring is not product/runtime acceptance; details are in
      `core/mls-native/README.md`.
- [ ] **T19 — Resolve Room schema gate (F05).** Export genuine compiler-generated schema JSON;
      restore/validate historical versions or explicitly approve a first-release clean baseline (no
      public release yet) with a reviewed treatment of existing developer-device data. Add the
      appropriate migration tests; never fabricate JSON/identity hashes or silently erase local
      outboxes.
    - **Acceptance:** `tools/verify-room-schemas.py` passes for the chosen approved strategy and
      real migration/startup tests pass.
- [ ] **T20 — Independently review security before release.** The automatic, code-free
      everyday UX is already selected and implemented in source under ADR 0058; it is **not** a
      sign-off. Independently review first-contact substitution/equivocation, MLS application
      integration, recovery, encrypted media, dependency/license inventory, leak/bypass matrix,
      product builds and cross-device evidence. Do not reintroduce optional or mandatory QR/code
      comparison as a product requirement.
    - **Acceptance:** reviewed/approved threat model and test evidence; no claim of verified
      real-world identity or WhatsApp wire compatibility. Public release remains blocked.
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
