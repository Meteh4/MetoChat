# Why the identity key is not a one-line swap (P01-012)

**Written 2026-11-12 at `f5c2d16`, before writing any of it.** P01-019 now has durable storage for sealed bytes and migration markers. The obvious next step looks
small: wrap `MetadataCryptoKeyStore` in a decorator that seals values through the vault and keep `CryptoPlatform` unchanged. That decorator is a trap, and this note
exists so the trap is not walked into twice.

## The trap

`CryptoKeyStore` answers with a `String?`:

```kotlin
suspend fun read(name: String): String?
suspend fun write(name: String, value: String)
suspend fun delete(name: String)
```

Three of the vault's four answers have to fit into that `String?`:

| vault | decorator has to return | what the caller then does |
|---|---|---|
| `Available` | the value | uses it |
| `Absent` | `null` | first run: **generates a new identity** |
| `Locked` | `null` | **also generates a new identity** — this is the failure ADR 0066 §4 exists to prevent |
| `Corrupt` | `null` | same |

A decorator cannot express the difference, so a locked device would replace the user's identity, and every message sealed under the old key would become
unreadable — silently, because a regenerated identity looks exactly like a fresh install.

`CryptoPlatform` already treats `null` as "no identity yet" (`CryptoPlatform.kt:125-128`), which is correct for the interface it was written against. The interface is
the thing that has to change.

## What P01-012 therefore needs

1. **`CryptoPlatform` reads identity through a call that can say `Locked`.** Either a new method that returns the vault's answer type, or a `CryptoKeyStore`
   variant whose `read` returns one. Both reach into `core/crypto`, where the identity is actually consumed.
2. **A `legacy-decrypt-only` adapter (P01-010) beside it**, so history sealed under the pre-vault identity can still be opened while nothing new is sealed with it.
3. **The sealing store**, which is now buildable: `WrappingKeyVault` + `MetadataSecretCiphertextStore` (P01-019) + the Android provider (P01-003).
4. **A startup migration** using `SecretClassMigration`, which already fails safe in exactly this situation: a locked vault refuses the seal, keeps the legacy record
   and writes no marker.

## What this note does not decide

Whether the identity is finally *generated* on a locked device (a fresh install) or **refused** with a user-visible state. That is a product decision with a support
cost either way, and it belongs to whoever owns the recovery story — the vault can report `Locked` honestly, but only a human can say what the screen should offer.

## Which class goes where (written once, before the next five boxes)

Two mechanisms exist now, and they are not interchangeable:

| mechanism | what it can say | a class belongs here when |
|---|---|---|
| `VaultCryptoKeyStore` (a `CryptoKeyStore` over the vault) | `Value` / `Absent` / `Unreadable(Locked, Corrupt, Unavailable)` through `readState`; the plain `read` still collapses them to `null` | its consumer **asks for the state**, or its absence only means "derive or fetch a new one" — the identity does, because `ensureIdentityOrRefuse` exists |
| `ProtectedRecordStore` (sealed records with an owner/label context, P01-007) | `Plaintext` / `NoMasterKey` / `Refused(state)` / `Unreadable` to a caller that must handle each | it is a **record** the app reads to display or to retry — drafts (P01-015) and outbox payloads (P01-016) |

**The trap to avoid for P01-013 and P01-014.** Moving a class into the sealed set of `VaultCryptoKeyStore` while its consumer still reads through plain `CryptoKeyStore.read`
means a locked vault answers `null`, and `PersistentGroupKeySessionStore` and `PersistentGroupMemberKeyPins` both treat `null` as *"there is nothing, make a new one"* — which
for a sender key means quietly minting a new epoch and, for a pin, forgetting that a member's key was seen before. **Those two boxes therefore need either a state-aware
consumer (like the identity got) or the record mechanism; a sealed-set entry alone would turn a lock screen into a re-key.** That is a finding, not a plan: it is why
P01-013 and P01-014 are still open while the vault itself is done.
