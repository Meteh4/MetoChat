# ADR 0065: Identity, trust and recovery separation

> **Superseded — E2EE/MLS removed (ADR 0087, 2026-12-27).** End-to-end encryption is not in the app: messages are stored and synced as plaintext (local database v25; Supabase migration `20270119120000_plaintext_messaging.sql`). This ADR is retained as the historical record of the removed design; it no longer describes current behaviour.

- **Status:** **Proposed** — drafted 2026-11-12 under the roadmap's own delegation for P02-001. It supersedes ADR 0052 **only when the owner approves it**; until then ADR 0052 stands exactly as accepted, and nothing in this document is a claim that shipped behaviour has changed.
- **Date:** 2026-11-12
- **Owners:** security-architect, protocol-engineer, backend-lead
- **Roadmap tasks:** P02-001 (this record), P02-002…P02-008, P02-020…P02-023, P02-045
- **Depends on:** ADR 0064 (MLS via OpenMLS 0.9.2; `BasicCredential`; Supabase is the Delivery Service), ADR 0076 (Rust core behind a UniFFI boundary), ADR 0077 (AS/DS split, commit ordering), ADR 0066 (vault and protected-secret boundary), ADR 0079 (recovery default and backup boundary)
- **Related requirements:** SR-32, SR-36, SR-39, SR-41

## The problem this record exists to solve

ADR 0052 solved a real user problem by making the *account* key the *device* key: a linked installation received the same private identity and could therefore read history. That works, and it also means the app has exactly one identity where it needs five distinct ones, so a person, a session, a device, a mailbox for key material and a recovery authority are all the same object.

Everything downstream then becomes unstatable: a device cannot be revoked without destroying the account's history, a session cannot be re-authenticated without deciding what happens to keys, a stolen backup is indistinguishable from a legitimate restore, and "who may add a device to a group" has no answer that is not "whoever holds the account key".

This record separates the five. **It is the vocabulary the rest of P02…P05 is written in**, which is why it comes before any code.

## The five, kept apart

### 1. Account authentication — *who is signed in right now*

- **What it is:** the Supabase session (JWT), refreshed and revocable server-side.
- **What it proves:** control of the account *at this moment*, to the Delivery Service. Nothing about key material, nothing durable, nothing that survives sign-out.
- **What it must never be used for:** as evidence that a credential, a public key, a device or a backup bundle is authentic. ADR 0077 already forbids treating "the DS returned this row" as identity.
- **Failure state:** expired or revoked session → the app cannot reach the DS; the local vault is unaffected and unopened secrets stay unopened.

### 2. Account trust root — *what makes an account's key history verifiable*

- **What it is:** the client's record of the account's accepted identity history: pinned fingerprints, the monotonic key-history checkpoint, and the verification decisions a person made (P02-020…P02-023, P02-045).
- **Lives in:** the device, sealed by the vault (ADR 0066). It is **per installation**, never synced, and a restored copy from another device is not authoritative on this one.
- **What it proves:** that the identity being used now is a continuation of the one that was accepted before — or that it is a change somebody must look at.
- **Failure state:** an inconsistent or rolled-back checkpoint is a **visible warning with a recovery path**, never a silent re-pin and never an automatic accusation (ADR 0077's detection-not-prevention rule).

### 3. MLS leaf credential and signature identity — *which device is in this group*

- **What it is:** one leaf per approved device: a leaf signature key pair, an HPKE init key pair, and a `BasicCredential` whose identity bytes carry the signed account/device binding (P02-003, P02-004).
- **What it proves:** the holder of this leaf's signature key speaks for **this device of this account**. Because ADR 0064 selected `BasicCredential`, the credential is *not* self-authenticating on its own; its authenticity comes from the binding signature, the trust root above, and validation on join and on every Add/Update (P02-056…P02-059).
- **Never shared:** unlike ADR 0052's account key, this key is per device and never leaves the vault; no export path exists for it in the FFI boundary (ADR 0076).
- **Failure state:** a credential that fails validation is refused for that commit, and refusing is the default — the group does not proceed and the person is told which device and why.

### 4. KeyPackage material — *a mailbox, not an identity*

- **What it is:** published, single-use KeyPackages a Delivery Service hands out so somebody can add this device to a group.
- **What it is not:** an identity, a proof of liveness, or permission. A consumed KeyPackage is spent; a published one only says "this device could be added".
- **Consequence:** KeyPackage rotation and exhaustion are ordinary maintenance, not identity changes, and must never move the trust root or the checkpoint.

### 5. Recovery authority — *who may put a new device into the account's groups*

- **What it is:** the explicit, user-visible decision that adds a device: owner-approved pairing (P08) or the recorded recovery path, bound to the exact device/key proof being approved (P02-008).
- **Never implicit:** authentication does not activate a device, and a pending device cannot send as an approved one (P02-006, P02-007).
- **What it does not restore:** a forgotten password does not recreate an identity. ADR 0079 records the default — a password-sealed backup the user chose, and a clear "cannot be recovered" outcome otherwise.

## Consequences

**What becomes possible that was not:** a device can be revoked without destroying history; a session can end without the keys being re-derived; a backup can be recognised as somebody else's; and "a new device joined your groups" is a statement a person can be shown and act on.

**What this costs:** more state, more vocabulary, and more places where a refusal has to be explained. The alternative — one shared key — buys simplicity precisely by making every one of those questions unanswerable.

**What this record does not do:** it adds no dependency, writes no crate, changes no schema, and authorises no migration of development or production ciphertext. It does not supersede ADR 0052 until approved, and it does not claim that any of the five separations is implemented — P02-002…P02-008 and P02-020…P02-023 are where they become real.

## Migration posture for ADR 0052 (when approved)

1. New-protocol devices never link by sharing an account key. Device addition is §5's recovery authority, and the added device gets its own leaf (§3).
2. Existing development ciphertext needs no migration; there is no production E2EE history, and any disposal of test data requires its own authorisation.
3. A linked installation that already holds the shared account key is treated as a device whose identity must be replaced, not as a device to keep in new-protocol groups — silently trusting the shared key in the new protocol would carry ADR 0052's limitation into a protocol that can state the difference.
4. ADR 0052's user-visible warning stays true and stays visible until the replacement ships: sharing an identity means no independent cryptographic revocation per installation.
