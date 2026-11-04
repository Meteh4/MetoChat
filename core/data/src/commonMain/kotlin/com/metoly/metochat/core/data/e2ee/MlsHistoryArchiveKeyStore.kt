@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

/**
 * Independent, owner-scoped recovery key. A missing provider is NOT a new MLS identity and must
 * not fall back to an OAuth token, an app preference or the native SQLCipher encryption key.
 * Implementations never erase this item on ordinary sign-out: recovery after reinstall depends
 * on the separate cloud credential remaining available to the same OS account.
 */
internal interface MlsHistoryArchiveKeyStore {
    /** Null only when no synchronised item has arrived; a locked/denied provider must throw. */
    suspend fun read(ownerId: String): ByteArray?

    /** Add-once, never overwrite. A duplicate must fail; caller can read that existing key. */
    suspend fun add(ownerId: String, key: ByteArray)
}
