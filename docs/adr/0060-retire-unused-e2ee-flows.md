# ADR 0060: Retire unused legacy E2EE product flows without deleting history

- **Status:** Proposed implementation record; Kotlin builds and device acceptance pending.
- **Date:** 2026-11-04
- **Context:** ADR 0058 replaces manual device verification and QR pairing in the pre-release MLS product. ADR 0059 proposes a separate MLS history archive; it is not yet a verified restore.

## Decision

Remove five misleading or unreachable *product* paths:

1. The Profile password-backed **E2EE v1 identity** backup/restore/delete sheets, their domain/data/network callers, crypto import/export and password-sealing APIs, and obsolete prekey generation. This backup contains neither native MLS messages nor the MLS history archive key. It must not appear to offer MLS recovery.
2. The QR **device-linking** domain/data/network clients and the shared-key import API. No product screen called them. Sharing an old static identity key would not enroll an independent MLS member. Keep the unrelated QR user-invite flow.
3. The Chat safety-number comparison/scan UI state, actions and use case. The shipping chat DI always supplies the native MLS route, so this old dialog was unreachable and cannot authorize an MLS send. A directory's first observed signer is **not** independently authenticated.
4. The now-orphaned Kotlin MLS device-code DTO, comparison/revocation operations and manual sync/rotation repository/use-case adapters. No screen calls these. Keep automatic device reconciliation, pending-Commit recovery, signed native roster/epoch snapshots and the live-relay send guard. The Rust native store still reads historical comparison receipts to form that snapshot; native fixture coverage and historical schema are retained, but the v2 product ABI and Kotlin adapters no longer expose code-comparison commands.
5. The legacy domain safety-number form/verification use case and its unused peer-key replacement/publication entry points. Keep the local E2EE route used for private search and link previews, exact peer-scoped historical trust *reads*, directory/pin checks before legacy sends, and the original identity needed to open old ciphertext. A changed legacy pin is never silently accepted. This does not add a new way to approve an identity.

Retain the E2EE v1 message decryptor, peer-pin checks, and legacy group reader for old encrypted rows. Keep historical SQL migrations, existing `key_backups` and device-link records, owner-scoped data export, device-key metadata, local history, and the pending MLS archive implementation. Do not drop tables, delete backups, rewrite ciphertext, grant a plaintext fallback, or mistake the old identity bundle for an MLS vault. Native MLS KeyPackages, Commit/Welcome, sender checks and group delivery are separate and remain enabled.

## Consequences and release gates

The current client no longer offers a password to open a previously saved E2EE v1 identity backup. An existing installation that still has its old local identity can read its legacy encrypted messages, but **reinstallation may lose access** to old ciphertext. Preserving the stored backup row or exporting its opaque bytes is not a usable restore path. Legacy chats with a changed peer key cannot be manually re-pinned by this client; an already stored account-bound trust receipt is still required for any legacy send. This is deliberately fail-closed, **not** a promise that such chats can resume sending. If any old backup or changed legacy peer must be supported in a release, design and validate an authenticated migration/recovery path *before* removing the last readable installation. Do not silently restore an old static identity into an MLS member.

MLS history on a new installation likewise remains unavailable unless an existing installation made a complete protected archive and the independently synced archive key is present. ADR 0059's code has not passed Kotlin/native signing, platform keychain, full data-lifecycle or real-device restore tests. Android has no supported automatic MLS history-key sync here. Neither Apple/Supabase login nor an MLS Welcome retroactively decrypts previous epochs.

Validation for this cleanup: source-reference and DI scans, tests of legacy ciphertext decryption and unchanged MLS sends, and target builds. Static source scans and isolated SQL/JS tests cannot establish a working device restore or a release-ready E2EE product. Historical ADR 0048/0052 descriptions of legacy backup and QR linking remain a record of former designs, not instructions to re-enable them.
