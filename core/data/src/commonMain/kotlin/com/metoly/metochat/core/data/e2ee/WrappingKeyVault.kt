@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

/** What a wrap or unwrap produced. */
internal sealed interface WrappingResult {

    class Bytes(val bytes: ByteArray) : WrappingResult

    /** The platform key could not be used, and [state] is why. */
    data class Failed(val state: VaultState) : WrappingResult
}

/**
 * L1 of ADR 0066 §2: the device's wrapping key.
 *
 * The platform owns the key material and this interface says so: there is **no method that returns the key**, only [wrap] and [unwrap], so a
 * caller cannot export it even by accident. On Android that is the Keystore (P01-003); on iOS the Keychain (P01-004).
 */
internal interface WrappingKeyProvider {

    /**
     * Whether the key can be used right now: `null` when it can, otherwise the state that stops it.
     *
     * Cheap and side-effect free, and the vault asks it **before** it looks at the store. Without this question an empty entry on a locked device
     * is indistinguishable from an entry that was never written, and that is exactly the reading that starts a new identity on a device that
     * merely cannot be unlocked yet.
     */
    fun usability(): VaultState?

    /** Wraps [plaintext] under the device's wrapping key with a fresh nonce. */
    fun wrap(plaintext: ByteArray): WrappingResult

    /** Unwraps [wrapped], or reports the state that stopped it. */
    fun unwrap(wrapped: ByteArray): WrappingResult
}

/** Where wrapped secrets wait: a row, a file, wherever the platform keeps bytes. Never plaintext — the vault wraps before it writes. */
internal interface SecretCiphertextStore {

    suspend fun read(name: String): ByteArray?

    suspend fun write(name: String, bytes: ByteArray)

    suspend fun delete(name: String)
}

/**
 * A [ProtectedSecretVault] whose secrets are wrapped by the platform key and stored as ciphertext (P01-003's data-layer half).
 *
 * The split is deliberate: **[WrappingKeyProvider] is the only platform-specific part**, and everything that decides what a failure means lives
 * here, where it can be tested without a device. A locked phone and a missing key produce different answers because this class says so, not
 * because a provider happened to throw.
 *
 * The store never sees plaintext: [write] wraps first, and [read] unwraps only after the bytes came back from the store.
 */
internal class WrappingKeyVault(
    private val provider: WrappingKeyProvider,
    private val store: SecretCiphertextStore,
) : ProtectedSecretVault {

    override suspend fun read(name: String): ProtectedSecretRead {
        provider.usability()?.let { return ProtectedSecretRead.Failed(it) }
        val wrapped = store.read(name) ?: return ProtectedSecretRead.Absent
        return when (val unwrapped = provider.unwrap(wrapped)) {
            is WrappingResult.Bytes -> ProtectedSecretRead.Available(SecretMaterial(unwrapped.bytes))
            is WrappingResult.Failed -> ProtectedSecretRead.Failed(unwrapped.state)
        }
    }

    override suspend fun write(name: String, material: SecretMaterial): ProtectedSecretWrite {
        provider.usability()?.let { return ProtectedSecretWrite.Refused(it) }
        return when (val wrapped = provider.wrap(material.bytes())) {
            is WrappingResult.Bytes -> {
                store.write(name, wrapped.bytes)
                ProtectedSecretWrite.Stored
            }
            is WrappingResult.Failed -> ProtectedSecretWrite.Refused(wrapped.state)
        }
    }

    override suspend fun delete(name: String) {
        store.delete(name)
    }
}
