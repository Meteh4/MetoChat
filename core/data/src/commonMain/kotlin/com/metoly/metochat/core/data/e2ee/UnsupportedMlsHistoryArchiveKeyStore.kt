@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

/** No cross-provider zero-interaction secret source is available on this platform. */
internal object UnsupportedMlsHistoryArchiveKeyStore : MlsHistoryArchiveKeyStore {
    override suspend fun read(ownerId: String): ByteArray? =
        error("MLS history automatic recovery needs a synchronised Apple Keychain")

    override suspend fun add(ownerId: String, key: ByteArray): Unit =
        error("MLS history automatic recovery needs a synchronised Apple Keychain")
}
