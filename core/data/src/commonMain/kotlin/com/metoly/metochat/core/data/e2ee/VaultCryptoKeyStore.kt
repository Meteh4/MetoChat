@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.CryptoKeyStore
import com.metoly.metochat.core.crypto.KeyStoreRead
import com.metoly.metochat.core.crypto.KeyStoreUnreadable
import com.metoly.metochat.core.crypto.StatefulCryptoKeyStore

/**
 * A [CryptoKeyStore] that seals the names it is given and leaves the rest alone (P01-012, P01-019).
 *
 * Two things this class exists to make impossible:
 *
 * - **A fallback write.** When the vault refuses — locked, corrupt, unavailable — there is nowhere else to put the value, and this class does not invent one. It
 *   throws, because [CryptoKeyStore.write] returns `Unit` and a silent refusal would mean an identity that exists only in memory.
 * - **A silent `null`.** [readState] carries the vault's answer through to [CryptoPlatform], which is what makes it possible to refuse instead of regenerate on a
 *   device that is merely locked.
 *
 * Names outside [sealedNames] are plain: this is a migration boundary, not a rewrite, and a class moves into the vault one name at a time (P01-011).
 */
internal class VaultCryptoKeyStore(
    private val vault: ProtectedSecretVault,
    private val sealedNames: Set<String>,
    private val plain: CryptoKeyStore,
) : StatefulCryptoKeyStore {

    override suspend fun read(name: String): String? = when (val state = readState(name)) {
        is KeyStoreRead.Value -> state.value
        KeyStoreRead.Absent, is KeyStoreRead.Unreadable -> null
    }

    override suspend fun readState(name: String): KeyStoreRead {
        if (name !in sealedNames) return plain.read(name)?.let { KeyStoreRead.Value(it) } ?: KeyStoreRead.Absent
        return when (val result = vault.read(name)) {
            is ProtectedSecretRead.Available -> KeyStoreRead.Value(result.material.bytes().decodeToString())
            ProtectedSecretRead.Absent -> KeyStoreRead.Absent
            is ProtectedSecretRead.Failed -> KeyStoreRead.Unreadable(result.state.unreadable())
        }
    }

    override suspend fun write(name: String, value: String) {
        writeState(name, value)
    }

    override suspend fun writeState(name: String, value: String) {
        if (name !in sealedNames) return plain.write(name, value)
        when (val wrote = vault.write(name, SecretMaterial(value.encodeToByteArray()))) {
            ProtectedSecretWrite.Stored -> Unit
            is ProtectedSecretWrite.Refused -> throw IllegalStateException("The vault refused to seal $name: ${wrote.state}")
        }
    }

    override suspend fun delete(name: String) {
        if (name in sealedNames) vault.delete(name) else plain.delete(name)
    }

    private fun VaultState.unreadable(): KeyStoreUnreadable = when (this) {
        VaultState.Locked -> KeyStoreUnreadable.Locked
        VaultState.Corrupt, VaultState.OwnerMismatch -> KeyStoreUnreadable.Corrupt
        VaultState.Unavailable -> KeyStoreUnreadable.Unavailable
    }
}
