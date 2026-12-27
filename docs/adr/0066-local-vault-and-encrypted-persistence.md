# ADR 0066: Local vault, encrypted persistence, and Room safety

> **Superseded — E2EE/MLS removed (ADR 0087, 2026-12-27).** End-to-end encryption is not in the app: messages are stored and synced as plaintext (local database v25; Supabase migration `20270119120000_plaintext_messaging.sql`). This ADR is retained as the historical record of the removed design; it no longer describes current behaviour.

- **Status:** Accepted for the vault approach and the iOS accessibility trade-off (owner selections, 2026-11-08). Drafted under roadmap P01-001. **P01 implementation remains gated on M00**, and the desktop L1 root (P01-056, opened by P00-015 and decided 2026-11-08 after research).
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

## 8a. Desktop L1 root (P01-056, decided 2026-11-08)

The owner selected full desktop MLS participation (P00-015) but asked for research and a recommendation on how to protect desktop secrets, having no prior position on the topic. This section records that research and the resulting choice.

### Decision

**Use the operating system's credential store, reached through the Rust `keyring` crate inside the existing Rust core.** Store a random 32-byte **desktop root key** there and use it to wrap the owner RMK, exactly as mobile L1 wraps L2. The architecture stays uniform across platforms and the secret never crosses into the JVM.

| Host | Backend | Crate feature |
| --- | --- | --- |
| Windows | Windows Credential Manager | `windows-native-keyring-store` |
| macOS | Keychain Services | `apple-native-keyring-store/keychain` |
| Linux / BSD | Secret Service over D-Bus | `zbus-secret-service-keyring-store` |

Verified at tag `v4.2.0` of `open-source-cooperative/keyring-rs` (2026-11-08): license **MIT OR Apache-2.0**, `rust-version = 1.88.0` (below the project's pinned 1.91.0, so no toolchain conflict), repository pushed 2026-11-06, not archived. The default `v1` feature selects one store per platform and is target-gated by Cargo. The Linux path uses **zbus**, a pure-Rust D-Bus implementation, so it does not require a system `libdbus` — this differs from older documentation of the crate.

Both license options are permissive and compatible with the project's AGPL-3.0-or-later (see the inventory).

### Why this rather than the alternatives

| Alternative | Why not |
| --- | --- |
| Hand-written JNA bindings to DPAPI, Keychain, and libsecret | Three separate hand-written native bindings, which is exactly the risk ADR 0076 rejected as option F2. It would also pull secrets into JVM memory, contradicting the opaque-handle rule. |
| A JVM keyring library | Adds a second native secret path beside the Rust core, so secrets cross the FFI boundary and two implementations must be reviewed instead of one. |
| Passphrase-derived key as the primary root | Works everywhere and needs no OS daemon, but imposes a prompt at every launch, blocks unattended background operation, and creates a password-recovery burden. Kept as a **deferred fallback**, not the default (P01-060). |
| File permissions only | Violates SR-01. This is precisely the design Signal Desktop was publicly criticized for, and the failure mode below shows how easily it reappears. |
| SQLCipher / whole-database encryption | Already rejected under P00-078: new dependency, new audit surface, and a second transaction domain. |

### The precedent that shaped the rules

Signal Desktop stored its SQLCipher key in **plaintext** in `config.json` until 2024, drew public criticism, and moved to Electron `safeStorage` (macOS Keychain, Windows DPAPI, Linux libsecret). That is the same direction chosen here.

But the move did not end the problem. Signal Desktop issue #7944 documents that on Linux the selected backend changes when the desktop environment or KWallet/libsecret availability changes, producing `SafeStorageBackendChangeError` and blocking startup — and that users and packagers work around it with `--password-store=basic`, which stores the key as **plaintext** again. The Signal Flatpak defaults to that basic mode deliberately, for compatibility. Only a `kwallet5 → kwallet6` migration exists.

**The lesson is not "avoid OS keyrings". It is "an OS keyring with a silent plaintext fallback is worse than no claim at all."** Three rules follow directly:

1. **Never fall back to plaintext.** If the store is unavailable, locked, or errors, desktop MLS writes are disabled with a typed reason. The app may still read legacy history. There is no `basic_text` equivalent in this design.
2. **Record which backend wrapped the RMK.** On startup, if the available backend differs from the recorded one, refuse to proceed and surface an explicit recovery state rather than silently re-wrapping or regenerating a key. Silent regeneration would create a new device identity and break verification.
3. **Treat "unavailable" as a normal, expected state on Linux**, not an exotic error. A headless session or a minimal window manager without a Secret Service daemon is a legitimate configuration in which desktop MLS simply does not run.

### Residual risks — desktop is weaker than mobile, and that must be said

- **No hardware backing.** Unlike Android StrongBox or the iOS Secure Enclave path, a desktop credential store is software protected and user-scoped. Malware running as the same user can generally obtain the secret; DPAPI material, for example, is decryptable in that user's context. Desktop at-rest protection raises the bar against other users and casual disk inspection; it does not stop same-user malware.
- **Linux availability.** Secret Service needs a running daemon and an active D-Bus session. Where absent, desktop MLS is disabled by rule 1.
- **IPC latency.** Secret Service calls cost tens to hundreds of milliseconds. The root key must be read once per session and the unwrapped RMK held in Rust memory, never fetched per message.
- **Platform quirks to honour.** Windows Credential Manager does not serialize concurrent access to one credential, so access must be single-threaded per entry. macOS treats empty service/user names as wildcards, so both must be non-empty.
- **D-Bus transport confidentiality** must be verified at the pinned version; older crate documentation notes that Secret Service traffic is not encrypted by default. Tracked as an owner verification item rather than assumed safe.
- **No audit claim.** `keyring` is widely used and maintained; no independent audit of it, or of MetoChat's use of it, is claimed.

### Scope boundary

Desktop MLS writes remain disabled until P01-057…P01-059 are implemented and manually checked. A passphrase fallback for hosts without a credential store is **deferred** to P01-060 and must not be built implicitly.

### Manual acceptance

P01-059 (locked, unavailable, and backend-changed behaviour on each desktop OS the app ships for). Mobile acceptance does not cover any of this.

## 9. What this ADR does not decide

Recovery-secret design and device linking (ADR 0072), whose product boundary is now fixed by **ADR 0079** (P00-016): the local vault protects live secrets, while a history backup is a separate opt-in product with its own user-held secret. Key transparency level (ADR 0075) and the notification boundary (ADR 0071) remain out of scope here. It also does not approve implementation: M00 and the owner's approval of this draft come first.

## 10. Manual acceptance

Owner procedures under P01 (vault availability, locked-device behavior, migration resume, owner isolation, downgrade refusal) and P03-065 (crash at the receive commit boundary). Nothing here is validated by writing it down; no code, migration, or schema was changed by this document.
