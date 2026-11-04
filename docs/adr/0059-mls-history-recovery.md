# ADR 0059 — Recoverable MLS history without cloning an installation

- **Status:** Proposed; implementation and signed-device acceptance are not complete.
- **Date:** 2026-11-04
- **Scope:** MLS history only. Does not replace ADR 0058's MLS membership, sender validation, or native vault.

## Problem and limits

An MLS Welcome only grants access from the joining epoch onward. A new installation cannot
calculate the keys for earlier ciphertext from Apple/Supabase login, its own KeyPackages or the
old `key_backups` identity bundle. An existing installation with readable native history must
produce a backup *before* it disappears; otherwise that earlier plaintext is not recoverable.
Never copy an OpenMLS database, ratchet, device signer, SQLCipher key or pending send to another
installation: doing so would clone an MLS member and defeat device-bound send/receive invariants.

An automatic, server-blind restore with **no other device and no user-held secret** requires an
independent OS/cloud-synchronised secret. A new randomly generated 256-bit **history archive
key** may be kept in a separately named, synchronisable iCloud Keychain item, scoped to the
Supabase account UUID and an explicitly shared, signed Apple Keychain access group. It is not a
native MLS key, a password, an OAuth token, or a key in Supabase/Room/Storage. macOS and iOS
must use the *same signed access group and Apple ID*; unsigned Desktop builds cannot promise
this. iCloud Keychain availability, same Apple account, signing entitlements and device
unlock are prerequisites, not facts established by a successful Supabase login. If any fail,
show an unavailable backup state; do not silently generate a new key over an existing backup.
Android, Windows and Linux have no shared iCloud Keychain in this design. Cross-provider
passwordless recovery without another independently trusted key service is **not possible**
under the stated E2EE requirements. A separately user-held recovery secret could later
support those targets, but is not smuggled into this no-interaction path.

## Archive boundary

Only native-authenticated, **completed** history (including its authenticated inner context,
sender and message/epoch identifiers) may be archived. Encrypt each bounded record on the
client with fresh AEAD nonce and domain-separated associated data binding owner UUID,
conversation UUID, message UUID, backup key identifier and wire version. The server stores
opaque, immutable, owner-only records; it cannot reconstruct the archive key. Bind server
reads/writes to a current, non-revoked MLS device session and the account UUID, not a
caller-supplied owner. Enforce size/page limits, idempotent identical retries, and reject
same-ID different-ciphertext attempts and different recovery keys. **Never display individual
rows before an AEAD-authenticated per-chat manifest has committed the complete set of record
IDs.** Verify every record, the exact ID set and the unchanged manifest after pagination;
atomic CAS publication follows upload and an old device must retain prior committed IDs when
extending history. A matching manifest detects missing/replaced actions and partial uploads,
not a malicious server replaying an *older valid* manifest. An authenticated record
can be *displayed as recovered, read-only history*, never installed in the MLS ratchet or
used to authorize sending, read receipts, mutation, stars or membership. Decrypt only into
owner-scoped memory or an independently owner-bound protected local archive, never Room,
widget data, notifications, plaintext exports or legacy message RPCs. A server row is not
itself an authenticated message; malformed/tampered/foreign rows must fail closed.

Key creation must be separate from first archive upload: if a server backup already exists
and the OS has no matching key, fail. If two first devices race with different new keys, the
first immutable key identifier wins and the loser fails without replacing the archive.
New installs that have the key but no archive must not present older messages as restored.
Sign-out clears any in-memory opened archive, not the synchronised recovery key (which must
outlive a reinstall); account deletion needs an explicit archive/key-erasure policy.

## Implementation state and signed build boundary

The additive PostgreSQL migration, owner-scoped opaque RPCs, per-record AEAD, native-history
backfill, read-only chat recovery, foreground sweep, and fake/isolated tests are written. The
isolated `tools/group-e2ee-tests` suite passes (including the archive RPC tests). No migration
has been applied to the linked dev database; Kotlin, JNI, iOS and product signing have not been
compiled or exercised here. An existing **signed** installation that can actually open old
SQLCipher history must run the foreground sweep once and upload those records before it is lost.
The 22 previously observed MLS ciphertext rows are not evidence of an available old vault or a
completed backup. A fresh installation has nothing to decrypt if that sweep never succeeded.

The macOS DMG is configured to require a signing identity and generate its Keychain entitlement
from a ten-character Apple Team ID (`meto.mac.signingIdentity` and `meto.appleTeamId` Gradle
properties, or `METO_MAC_SIGNING_IDENTITY` and `METO_APPLE_TEAM_ID` local environment variables).
Compose Desktop's default JVM hardened-runtime entitlements are retained; the shared `history`
Keychain access group has the same team-qualified name on iOS and macOS. `:desktopApp:run`
is **not** a signed recovery build and cannot be used to certify this transfer. A signer and
matching Apple provisioning/capability settings must be validated on actual Apple installations;
no certificate or account secret belongs in the repository.

## Trade-offs and acceptance

A retained archive deliberately keeps *previously opened message content* recoverable after
MLS ratchet deletion. Theft of the iCloud Keychain item + owner-scoped ciphertext can reveal
that archived history; an Apple/iCloud account compromise is therefore in the threat model.
The archive MUST NOT contain MLS credentials or session secrets. The server already knows
conversation/message routing IDs; archive metadata may expose which conversations were backed
up and approximate size. The service can withhold or roll back an archive on a fresh device;
AEAD catches substitution/tampering but cannot prove completeness/freshness without an
independently synchronised checkpoint. Missing attachment bytes remain encrypted media
references; recovery needs separate file availability and key validation. Local hides,
conversation clear, account deletion, backup retention, media survival, key rotation,
completeness/rollback, and fail-closed UI status must be resolved before release; do not claim
that a partial archive is a complete WhatsApp-like restore.

Ship only after signed macOS→iOS and iOS→iOS real-account tests: backup, reinstall, locked/offline
Keychain, owner switch, wrong Apple ID, tampered/withheld/deleted records, revoked device session,
new-device pre-join history, post-join live merge, same-ID conflict, media, deletion and older
unbacked-up history. Until then the general E2EE implementation and the recovery user journey
are separate progress figures; source code is not evidence of a working device restore.
