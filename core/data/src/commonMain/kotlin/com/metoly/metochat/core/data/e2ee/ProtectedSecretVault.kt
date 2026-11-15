@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

/**
 * The four failure states ADR 0066 §4 requires, in the one vocabulary both reading and writing use (P01-002).
 */
internal enum class VaultState {

    /**
     * Present, but not readable until the device or the user unlocks it. Normal and recoverable, with a user-visible explanation — not
     * an error to retry blindly, and never a reason to regenerate what the caller was trying to read.
     */
    Locked,

    /** No usable vault root on this device: never provisioned here, or destroyed. */
    Unavailable,

    /**
     * The root worked but the stored value did not authenticate: tampering, a truncated write, or a record from another schema
     * generation. The caller gets no partial plaintext (ADR 0066 §3).
     */
    Corrupt,

    /** The record belongs to another owner or installation — one owner may not address another's namespace (P01-005). */
    OwnerMismatch,
}

/** What a read found. */
internal sealed interface ProtectedSecretRead {

    /** The material, in a type that cannot be printed by accident. */
    class Available(val material: SecretMaterial) : ProtectedSecretRead

    /**
     * Nothing was ever written under this name. **Not** a failure, and **not** permission to generate a new identity: what an absent
     * secret means (first run on this installation, or a vault that was destroyed) is the caller's decision and P01-008's state
     * machine — the vault reports, it does not repair (ADR 0066 §4).
     */
    data object Absent : ProtectedSecretRead

    /** The vault could not hand the secret over, and [state] says why. */
    data class Failed(val state: VaultState) : ProtectedSecretRead
}

/** What a write did. */
internal sealed interface ProtectedSecretWrite {

    data object Stored : ProtectedSecretWrite

    /**
     * Not stored — **and deliberately not stored anywhere else**. There is no plaintext fallback under any failure (ADR 0066 §4), so a
     * refusal is the whole answer: not a file, not a fallback table, and not the `metadata` rows that P01-019 removes.
     */
    data class Refused(val state: VaultState) : ProtectedSecretWrite
}

/**
 * The protected secrets of this device, addressed by name (P01-002; ADR 0066 §2 and §4).
 *
 * Deliberately not `CryptoKeyStore`, and the difference is the point: that interface answers with a `String?`, which cannot tell
 * `Locked` from `Absent` from `Corrupt`. Every caller then has to guess, and a guess is exactly how a locked vault turns into a
 * plaintext file or a freshly generated identity. This interface answers with a type a caller has to handle, and **no method takes or
 * returns a default**, so there is nowhere to put a plaintext value when the vault refuses one.
 *
 * `internal` on purpose: the vault is a data-layer boundary, and feature modules see the repositories that own their secrets, never the
 * vault itself. What implements it here is deliberately absent — Android Keystore is P01-003, iOS Keychain P01-004, the account and
 * installation binding that makes a namespace addressable P01-005, the envelope and AEAD P01-006 and P01-007, and the fail-closed state
 * the UI shows P01-008.
 */
internal interface ProtectedSecretVault {

    /** Reads [name]. Implementations report; they must not create, regenerate or default anything. */
    suspend fun read(name: String): ProtectedSecretRead

    /** Stores [material] under [name], or refuses and stores it nowhere. */
    suspend fun write(name: String, material: SecretMaterial): ProtectedSecretWrite

    /** Removes [name]. Removing something absent is not a failure. */
    suspend fun delete(name: String)
}

/**
 * Secret bytes that do not print themselves.
 *
 * Neither a `data class` nor a bare `ByteArray` in a signature: a generated `toString`, or a `println` of a list that happens to hold
 * one, is the most ordinary way a secret leaves a device — in a crash report or a log line. "No plaintext fallback" (ADR 0066 §4) is
 * about storage, and a log is a form of storage; so the material is reachable only through [bytes], which hands over a copy.
 */
internal class SecretMaterial(source: ByteArray) {

    private val bytes: ByteArray = source.copyOf()

    /** A copy of the material, so a caller cannot mutate what the vault holds. */
    fun bytes(): ByteArray = bytes.copyOf()

    /** Zeroes the material in place, for a caller that is done with it. */
    fun wipe() {
        bytes.fill(0)
    }

    override fun toString(): String = "SecretMaterial(redacted)"
}
