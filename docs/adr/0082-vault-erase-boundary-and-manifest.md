# 0082 — What a vault erase removes, and how it can be exhaustive

> **Superseded — E2EE/MLS removed (ADR 0087, 2026-12-27).** End-to-end encryption is not in the app: messages are stored and synced as plaintext (local database v25; Supabase migration `20270119120000_plaintext_messaging.sql`). This ADR is retained as the historical record of the removed design; it no longer describes current behaviour.

- **Status:** Proposed (unblocks P01-030; P01-029 already publishes the blocked state the failure path needs)
- **Date:** 2026-11-12
- **Related:** ADR 0066 (secret classes and no-plaintext-fallback), ADR 0079 (recovery default and backup boundary), ADR 0081 (interim storage-erasure containment), P01-012/P01-019 (sealed class boundary), P01-029 (erase failure blocks the handover), P01-030.

## Context

Signing out erases the database and the account's files (P01-017, P01-033), and a failed erase now blocks the handover (P01-029). It does **not** touch the protected
secrets. Measured on 2026-11-12: `SessionLocalDataOwner.erase` calls `LocalDataEraser.eraseAll()` (tables) and `wipeAccountFiles` (files) and nothing else. The vault keeps
whatever names the account created — `record-master-key`, `group-sender-key:*`, `group-member-key:*`, the sealed class names, and the legacy `vault:` / `crypto:` rows a
migration has not yet moved.

The deletion primitives exist per name (`ProtectedSecretVault.delete`, `VaultCryptoKeyStore.delete`, `MetadataCryptoKeyStore.delete`). What does not exist is a **list of
the names an account owns**, and that is the whole difficulty: a platform keyring can be written and deleted by name but generally cannot be listed. "Erase the vault"
therefore has no definition, and P01-030 cannot be implemented as "call delete in a loop" until one exists.

Two wrong answers are available and both are expensive:

- **Delete everything the app has ever stored.** This takes device-level material with it — the device fingerprint trust that keeps a fresh install from masquerading as a
  new device — and it cannot be scoped to one account on a device that has only ever had one.
- **Delete nothing, or delete what a prefix scan happens to find.** Prefix scanning works for `e2ee_*` and the group-secret prefixes because their names are shaped, and it
  fails for every fixed name a future class adds: the next secret stored under a new name is silently left behind, and the failure is invisible because nothing asked for
  it by name.

## Decision

**1. The erase boundary is "names this account created", stated as a list, not a prefix rule.**

Account-owned (deleted on erase):

| Class | Name(s) | Why it is the account's |
| --- | --- | --- |
| Record master key (L2) | `record-master-key` | One per account and installation; every per-record key is derived from it, so deleting it destroys the message-metadata, composer-draft and outbox payload classes at once |
| Group secrets | `group-sender-key:*`, `group-member-key:*` | Derived per (group, member) for this account's membership |
| Peer and designation rows | `e2ee_peer_*`, `e2ee_designated_*`, changed-key rows | About this account's conversations |
| Sealed class names | the `sealedNames` set of `VaultCryptoKeyStore` | Named secrets of this account's device |
| Legacy rows | `vault:*`, `crypto:*` prefixes | Pre-migration copies of the above; deleting the sealed copy while leaving these would defeat P01-012 |

Device-level (kept): device fingerprint trust. It describes the installation, not the account, and a re-install is the only thing that should clear it.

**2. Exhaustiveness comes from a manifest, not from enumeration.**

The names an account creates are recorded in the metadata table under one key per owner (`vault-manifest:<ownerId>`), written **before** the secret is created and removed
**after** it has been deleted and verified absent. The ordering is the point: a crash between the two leaves a manifest entry for a secret that does not exist, which erases
harmlessly; the reverse ordering would leave a secret nobody knows about.

An erase reads the manifest, deletes each name, then reads each name back and requires `Absent`. A name that still reads back is a failed erase. Devices predating the
manifest get a one-time reconciliation: the known fixed names plus the shaped prefixes, with anything not verifiable logged as unaccounted rather than assumed gone.

**3. A failed vault erase is part of the erase outcome, exactly like a failed file wipe.**

`EraseFailed` (P01-029) already exists and already blocks the handover, and this ADR adds no second mechanism: the erase result gains "secrets remaining", the state is
published as `EraseFailed`, and the blocked screen offers the retry. The worst outcome available — a device that reports a clean sign-out while a group sender key is still
in the keyring — becomes impossible without someone choosing to ignore a published failure.

**4. The server-side backup is not touched.**

Deleting local secrets says nothing about the recovery material on the server (ADR 0079). Sign-out must not imply "your backup is gone", and the screen must not say it does.
Erasing the backup is a separate, explicit action.

## Alternatives considered

- **Delete the whole platform keyring entry.** Cannot be scoped per account, takes device-level trust with it, and still cannot be verified name by name.
- **Prefix scan only.** Cheapest, and wrong the first time a class is stored under a fixed name — which is most of them.
- **Enumerate by attempting reads of every plausible name.** Unbounded and untestable; the manifest is the same idea with a bounded, inspectable list.
- **Erase lazily on next sign-in.** Leaves the previous account's secrets on the device indefinitely, which is the state this ADR exists to end.

## Consequences

- New: a manifest writer/reader and a reconciliation path for pre-manifest installs; a `VaultEraser` seam in the data layer; the erase result widened to carry the remaining
  names; a test that creates a secret, erases, and requires the read-back to be `Absent`.
- The erase becomes slower (a delete and a read per name). It is a sign-out path; correctness beats latency.
- ADR 0079's boundary becomes load-bearing in copy as well as code: the blocked screen must distinguish "local data erased" from "backup deleted".
- P01-030 stays open until the erase is wired, the reconciliation path is exercised, and the failure is shown on the P01-037 screen.
