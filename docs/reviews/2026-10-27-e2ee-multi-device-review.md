# E2EE Cross-device Readability Review

- **Original review:** 2026-10-27
- **Updated:** 2026-10-28
- **Scope:** Make iPhone-authored encrypted history readable on a signed-in Desktop, and make future E2EE messages work on both, without exposing plaintext to Supabase.
- **Review lenses:** Senior UI Designer, Senior UX Designer, Senior Compose Multiplatform Developer, Senior Kotlin/Security Developer.
- **Current decision:** Use the smallest compatible solution the owner accepts: explicit QR linking that transfers the existing shared account identity inside an encrypted one-use relay. This supersedes the earlier per-installation fan-out preference in ADR 0051; see [ADR 0052](../adr/0052-shared-key-device-linking.md).
- **Status:** Code and migration added, but the feature is **not yet verified end-to-end**. The current environment has no Java/JDK, so Gradle compile/tests could not run; no staging Supabase or physical iPhone/Desktop pairing test has been performed.

## Symptom and cause

An iPhone and a newly signed-in Desktop create distinct P-256 identities. Existing message ciphertext is addressed to the iPhone identity; authentication alone does not transfer its private key. Desktop therefore cannot open those messages and displays an encrypted placeholder. Supabase cannot fix this without violating the E2EE boundary.

The existing password-protected key backup is manual recovery, not automatic device linking. It is not evidence that Desktop has the iPhone key. The new flow requires explicit QR linking before claiming cross-device readability.

## Four-perspective assessment

### 1. Senior UI Designer

**Assessment:** The action belongs in Profile → Security beside the signed-in device list and existing key-backup controls. Reuse `MetoDisclosureRow`, the profile glass bottom sheet, `KeySheetHeader`/`KeySheetNotice`, and the common `MetoQrCode`; do not add a platform-specific preview or a custom dialog.

**Implementation review:** A Desktop opens the sheet and displays a QR with a visible three-minute, one-use explanation and waiting state. A signed-in phone opens the same action, uses the existing native scanner, and receives a source-side confirmation before key transfer. The privacy warning stays visible: linked installations can read account history, and signing out cannot erase a copied key.

**Remaining UI check:** Verify the sheet at narrow and wide sizes, in light/dark themes, and with large text; confirm native scanner strings and state transitions on iOS and Android.

### 2. Senior UX Designer

**Assessment:** Scanning must not silently authorize private-key transfer. A QR is untrusted input and can be spoofed; require an explicit **Share account key** action after scanning. Explain why a sign-in is insufficient and describe the irreversible key-copy limitation before the user commits.

**Implemented path:** Desktop creates a bounded one-use request and waits. The phone scans and explicitly confirms. The source encrypts its existing account identity for the target public key. Supabase relays ciphertext; the target consumes it once, installs the shared identity with its own installation id, and republishes its public-key directory entry.

**Required edge checks:** QR malformed/expired/replayed; source network failure; wrong account; target closed or offline; camera permission denied/cancelled/unavailable; failed AEAD verification; publication failure; repeated taps; existing target messages sealed for its replaced pre-link key. Error copy must not imply a successful link before target import and key publication complete.

### 3. Senior Compose Multiplatform Developer

**Assessment:** The cross-platform structure follows the project boundary: `core:domain` use case and repository port, `core:network` Supabase RPC adapter, `core:data` repository binding, and an MVI view model in `feature:profile:impl`. QR encoding is common and Desktop displays without camera support; source scanning uses the existing `QrCodeScanner` port. UI strings are Compose resources and English-only.

**Implementation review:** The UI separates request preparation, QR waiting, scan prompt, explicit confirmation, authorization, success, expiry, and failure. Cancelling a sheet cancels the local polling job. The target polls at a fixed interval with a three-minute timeout; no server plaintext or private key enters Compose state.

**Remaining compile/runtime checks:** Compile Android, iOS, and Desktop; verify the Koin graph and generated resource accessors; test native scanner callbacks and app lifecycle cancellation; ensure Desktop reports scanner unavailable but still displays the QR. The repository environment used for this update had no Java executable, so these checks are still outstanding.

### 4. Senior Kotlin / Security Developer

**Assessment:** Shared identity is a compatibility shortcut, not independent-device cryptographic isolation. It satisfies the user's accepted goal only if key transfer is explicit, encrypted, owner-scoped, one-use, and tested against existing message ciphertext.

**Implementation review:** The client generates a high-entropy token; Supabase stores its SHA-256 hash, target public key, and at most one encrypted envelope for three minutes. RPCs derive ownership from `auth.uid()`, serialize access with row locks, validate bounded values, grant only `authenticated`, and have no direct table policy. The sender verifies its published key id; the target locally verifies/decrypts before importing. A crypto interoperability test was added for linked identity and opening existing history.

**Risks and remaining checks:**

- A key copy cannot be revoked by deleting a login session. The UI and ADR disclose this.
- The target's pre-link messages addressed to its temporary key may become unreadable after replacing that key; the UI/docs should set that expectation where appropriate.
- Apply the SQL migration to a disposable/staging Supabase database and test owner checks, token mismatch, expiry, one-use completion/consumption, direct table denial, concurrent consume, and deletion behavior.
- Test source authorization, AEAD failure, account mismatch, and device-key publication in an integration test. Verify any exception/error mapping from the Kotlin Supabase client.
- Run the crypto/domain/network/data/profile Gradle checks and all existing E2EE regressions. Then perform an iPhone→Desktop test with already-sent history and new messages in both directions.
- Do not describe the reported issue as resolved until those end-to-end checks pass.

## Definition of done

- An already signed-in Desktop displays a short-lived QR; an already signed-in iPhone scans it and explicitly authorizes sharing.
- Desktop imports the iPhone account identity only after receiving and opening the AEAD envelope. Its local installation id remains distinct.
- The iPhone and Desktop can both open the account's previously encrypted messages and messages sent after linking in both directions.
- Invalid, wrong-account, expired, replayed, tampered, cancelled, offline, and concurrent requests fail safely; Supabase never stores plaintext/private keys.
- The user sees the full-history and non-erasable-key-copy warning before authorization; session revocation is never described as cryptographic erasure.
- Android, iOS, and Desktop compile; relevant unit/integration tests pass; the migration is tested on staging Supabase; the real-device flow passes.

## Verdict

The shared-key QR approach is a deliberately smaller and user-approved alternative to ADR 0051's independent keys, ciphertext fan-out, and re-sealed history. It can address the cause of the symptom without altering the message wire format, but the current patch is not yet verified. Until the Definition of Done passes, call this an implementation candidate—not a confirmed fix.