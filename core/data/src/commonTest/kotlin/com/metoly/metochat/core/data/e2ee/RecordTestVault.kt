@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

/**
 * The vault plumbing the record tests need, in one place: a wrapping key that transforms in both directions and a ciphertext map that behaves like the store.
 *
 * Deliberately not a mock of the vault: sealing a draft goes through [WrappingKeyVault] and [MetadataSecretCiphertextStore] shapes that the production code also uses,
 * so a test that passes is a statement about the real chain with a fake key, not about a fake chain.
 */
internal object RecordTestVault {

    fun store(): MapBackedCiphertextStore = MapBackedCiphertextStore()

    private fun transform(bytes: ByteArray): ByteArray = ByteArray(bytes.size) { (bytes[it].toInt() xor 0x5A).toByte() }

    internal class MapBackedCiphertextStore : SecretCiphertextStore {

        private val entries = mutableMapOf<String, ByteArray>()

        /** Both the store and the provider behind it report the same lock; a vault that is half locked would not be a vault. */
        var locked = false
            private set

        fun lock() {
            locked = true
        }

        override suspend fun read(name: String): ByteArray? {
            if (locked) return null
            return entries[name]?.let(::transform)
        }

        override suspend fun write(name: String, bytes: ByteArray) {
            if (locked) return
            entries[name] = transform(bytes)
        }

        override suspend fun delete(name: String) {
            entries.remove(name)
        }
    }
}

/** A provider over [RecordTestVault.MapBackedCiphertextStore] that reports the same lock. */
internal class VaultForTest(private val store: RecordTestVault.MapBackedCiphertextStore) : WrappingKeyProvider {

    override fun usability(): VaultState? = if (store.locked) VaultState.Locked else null

    override fun wrap(plaintext: ByteArray): WrappingResult =
        if (store.locked) WrappingResult.Failed(VaultState.Locked) else WrappingResult.Bytes(transform(plaintext))

    override fun unwrap(wrapped: ByteArray): WrappingResult =
        if (store.locked) WrappingResult.Failed(VaultState.Locked) else WrappingResult.Bytes(transform(wrapped))

    private fun transform(bytes: ByteArray): ByteArray = ByteArray(bytes.size) { (bytes[it].toInt() xor 0x5A).toByte() }
}

/**
 * A vault that transforms on the way in and back on the way out, so a round trip is exercised rather than short-circuited, and that can be locked.
 *
 * Shared by every record test on purpose: the P01-006 finding was a double that transformed one way while a claim assumed the other.
 */
internal class InMemorySecretVault(var locked: Boolean = false) : ProtectedSecretVault {

    private val sealed = mutableMapOf<String, ByteArray>()

    fun stored(name: String): ByteArray? = sealed[name]

    override suspend fun read(name: String): ProtectedSecretRead {
        if (locked) return ProtectedSecretRead.Failed(VaultState.Locked)
        val bytes = sealed[name] ?: return ProtectedSecretRead.Absent
        return ProtectedSecretRead.Available(SecretMaterial(transform(bytes)))
    }

    override suspend fun write(name: String, material: SecretMaterial): ProtectedSecretWrite {
        if (locked) return ProtectedSecretWrite.Refused(VaultState.Locked)
        sealed[name] = transform(material.bytes())
        return ProtectedSecretWrite.Stored
    }

    override suspend fun delete(name: String) {
        sealed.remove(name)
    }

    private fun transform(bytes: ByteArray): ByteArray = ByteArray(bytes.size) { (bytes[it].toInt() xor 0x5A).toByte() }
}
