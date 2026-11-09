# ADR 0066: Local vault, encrypted persistence, and Room safety

- **Status:** Accepted for the vault approach and the iOS accessibility trade-off (owner selections, 2026-11-08). Drafted under roadmap P01-001. **P01 implementation remains gated on M00**, and the desktop L1 root is still open (P01-056, opened by P00-015).
- **Date:** 2026-11-08
- **Owners:** mobile-lead, security-architect
- **Roadmap tasks:** P01-001 (this draft), P01-002…P01-041, P03-025a…P03-025e
- **Depends on:** ADR 0064 (MLS selected; P00-078 placed OpenMLS state in the Room transaction domain), ADR 0076 (FFI boundary)
- **Supersedes:** the plaintext-secret storage assumption in ADR 0048 §2.7, once approved
- **Related requirements:** SR-01, SR-28, SR-31, SR-38

## 1. Current verified state (source inspection, not a device result)

| Fact | Evidence |
| --- | --- |
| E2EE secrets are stored as **plaintext strings** in the Room `metadata` table under a `crypto:` prefix | `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MetadataCryptoKeyStore.kt` |
| The code explicitly documents that Room is not encrypted and relies on the app sandbox and backup exclusion | KDoc in the same file: "Room itself is not encrypted (ADR 0048 §2.7) … not SQLCipher" |
| The secret interface is `String`-based with no locked/unavailable/corrupt outcome | `core/crypto/src/commonMain/kotlin/com/metoly/metochat/core/crypto/CryptoKeyStore.kt` (`read`/`write`/`delete`, `String?`) |
| A schema **downgrade drops every table** | `core/database/src/commonMain/kotlin/com/metoly/metochat/core/database/DatabaseFactory.kt`: `.fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)` |
| The database is described as "mostly a cache" | KDoc in the same `DatabaseFactory.kt` |
| Wired as the default key store | `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/di/DataModule.kt`: `single<CryptoKeyStore> { MetadataCryptoKeyStore(metadata = get()) }` |

**The "mostly a cache" assumption stops being true the moment MLS state lands here.** Under P00-078 the same database will hold group state, epoch secrets, KeyPackage private material, and the durable outbox. Those are not re-fetchable: losing them means losing the ability to decrypt, and losing epoch secrets is only acceptable when it is a deliberate forward-secrecy decision. This is why the downgrade policy is in scope for this ADR rather than treated as a separate database nicety.

## 2. Decision: three-layer key hierarchy, partial record encryption

Encrypt **sensitive records**, not the whole database.

| Layer | What it is | Where it lives |
| --- | --- | --- |
| **L1 — platform root** | Non-exportable wrapping key | Android Keystore (StrongBox when available); iOS Keychain with `ThisDeviceOnly` |
| **L2 — owner record master key (RMK)** | Random 256-bit key, one per `(account, local installation)` | Stored **wrapped** by L1; never in plaintext |
| **L3 — per-record keys** | Derived from the RMK via HKDF with domain separation | Never stored; derived on use |

Rationale:

- Whole-database encryption would require SQLCipher or another encrypted SQLite engine. That was rejected in the dependency inventory: new dependency, new license/audit surface, and it would reintroduce the second-store problem that P00-078 deliberately avoided.
- Partial encryption keeps ordinary queries (conversation lists, timestamps, ordering) working on non-secret columns while secret payloads stay opaque.
- A per-owner RMK makes **crypto-erase** possible: destroying the RMK renders residual SQLite pages useless, which is the practical answer to the fact that SQLite does not guarantee physical erasure of freed pages.

**A Keystore entry does not encrypt Room.** L1 only wraps L2; every protected record is separately AEAD-encrypted at L3. Any implementation that stores a key in Keystore and calls the database "encrypted" is wrong.

## 3. Record envelope

Versioned, authenticated, and context-bound:

```
envelope = { version, key_id, nonce, ciphertext, tag }
AAD      = owner_id || record_label || record_key || schema_generation || envelope_version
```

- Randomized AEAD per record; nonce management must be explicit and never reused under one key.
- The AAD binds the record to its owner, purpose, and schema generation, so a row copied to another owner, another label, or another generation fails to open.
- Decryption failure returns a typed error and **no partial plaintext**.

This is the boundary the OpenMLS storage adapter (P03-025a…P03-025e) sits on. Because OpenMLS trusts whatever its provider returns, authentication must happen **before** a value is handed to the library.

## 4. Failure model — fail closed, never fall back

The protected-secret interface must express at least: `Available`, `Locked`, `Unavailable`, `Corrupt`, `OwnerMismatch`.

- No plaintext fallback under any failure.
- No silent identity regeneration when a key cannot be read — that would silently create a new device identity and break verification.
- `Locked` is a normal, recoverable state with a user-visible explanation, not an error to retry blindly.

The current `String?`-returning `CryptoKeyStore` cannot express any of this; replacing it is P01-002, not something this ADR implements.

## 5. Platform specifics and the background trade-off

**Android:** Keystore wrapping key, non-exportable, StrongBox best-effort with a documented fallback to TEE. User-authentication-required is **not** set on the key needed for background receive, because that would break message delivery while the device is locked. Hardware-backed behavior varies by device and is an owner manual check, not an assumption.

**iOS:** `ThisDeviceOnly` always. Accessibility is an explicit trade-off:

| Choice | Consequence |
| --- | --- |
| `WhenUnlockedThisDeviceOnly` | Strongest, but background receive cannot decrypt while locked |
| `AfterFirstUnlockThisDeviceOnly` (**selected by the owner, 2026-11-08**) | Background receive works after the first unlock following reboot; keys remain accessible while the device is subsequently locked |

**Owner decision, 2026-11-08: `AfterFirstUnlockThisDeviceOnly`.** The owner chose background functionality over the stricter alternative after the trade-off was presented explicitly.

**Residual risk that must be disclosed, not buried:** after the first unlock following a reboot, the RMK is accessible while the device is locked. An attacker with code execution on a locked-but-previously-unlocked device is therefore in a stronger position than under `WhenUnlockedThisDeviceOnly`. This belongs in the P09 security claims (SR-35) alongside the other residual limits.

Two constraints still hold regardless of this choice: `ThisDeviceOnly` is mandatory so the material never migrates through a backup, and no key or group state is exposed to an NSE, widget, or share extension (SR-24). Generic push (ADR 0071 / P07) means the extension never needed keys in the first place.

## 6. Migration of existing plaintext secrets

Expand → migrate → verify → contract, never a destructive switch:

1. Add the protected record table alongside the existing `metadata` rows.
2. On a run where the vault is `Available`, re-encrypt each `crypto:` row into the protected store.
3. Verify the round-trip, then delete the plaintext row in the same transaction.
4. If the vault is `Locked`/`Unavailable`, leave the plaintext row untouched and retry later — do **not** delete it and do **not** regenerate identity.
5. Legacy identity material stays readable for legacy-history decryption until cutover (P09); migration must not break existing history.

A partially migrated state must be safe to resume.

## 7. Owner isolation, erase, and the downgrade policy

- Namespaces are bound to `(account, local installation)`; one owner cannot address another's records (SR-28).
- Account switch/erase deletes the owner's records **and destroys the RMK**. Stale background work must not write into a new owner's namespace.
- **Remove `fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)` before protocol state is written** (P01-036 / SR-31). Once group state and the outbox live here, a downgrade that drops tables destroys unrecoverable data. The correct behavior is to fail closed with a visible, typed error and preserve the file.

## 8. Scratch files and backups

- Temporary decrypted media/scratch files are encrypted or explicitly bounded, and cleaned on success, failure, and cancellation (P01-020…P01-022).
- Vault material and protected records are excluded from platform cloud backup. Recovery is the explicit, validated mechanism in ADR 0072 / P08 — never an OS backup side channel.

## 8a. Desktop gap opened by P00-015

The owner selected **full desktop MLS participation** on 2026-11-08. This ADR's L1 root is Android Keystore / iOS Keychain, and **neither exists on a JVM desktop host**. Desktop therefore needs its own L1 protection before it may store an RMK or MLS group state.

That choice is **not made here** and is tracked as **P01-056**. Desktop MLS writes stay disabled until it is decided; the approved scope is a target, not permission to persist desktop secrets unprotected.

## 9. What this ADR does not decide

Recovery-secret design and device linking (ADR 0072), key transparency level (ADR 0075), and the notification boundary (ADR 0071). It also does not approve implementation: M00 and the owner's approval of this draft come first.

## 10. Manual acceptance

Owner procedures under P01 (vault availability, locked-device behavior, migration resume, owner isolation, downgrade refusal) and P03-065 (crash at the receive commit boundary). Nothing here is validated by writing it down; no code, migration, or schema was changed by this document.
