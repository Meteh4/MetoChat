@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.crypto

/**
 * Where the device's E2EE secrets are kept (ADR 0048 §2.7).
 *
 * Each installation holds one account identity key pair locally. Its private half is never sent to
 * Supabase; cross-device linking transfers it only inside the password-encrypted key backup. The
 * implementation lives in `core:data` and stores values in the device-local key/value table, so
 * they are erased with the database when the account changes.
 */
public interface CryptoKeyStore {

    /** The stored value of [name], or `null` when nothing is stored. */
    public suspend fun read(name: String): String?

    /** Stores [value] under [name], replacing an earlier value. */
    public suspend fun write(name: String, value: String)

    /** Removes [name]; missing entries are ignored. */
    public suspend fun delete(name: String)
}

/**
 * A [CryptoKeyStore] that keeps secrets in memory only.
 *
 * Used by tests and as the fallback of [CryptoPlatform]'s constructor: an identity created in such
 * a store disappears when the process does, which is exactly what a test wants and never what the
 * app wants — `core:data` always supplies the device-local store.
 */
public class InMemoryCryptoKeyStore : CryptoKeyStore {

    private val values = mutableMapOf<String, String>()

    override suspend fun read(name: String): String? = values[name]

    override suspend fun write(name: String, value: String) {
        values[name] = value
    }

    override suspend fun delete(name: String) {
        values.remove(name)
    }
}
