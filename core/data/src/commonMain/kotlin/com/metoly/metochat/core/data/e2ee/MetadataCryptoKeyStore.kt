@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.CryptoKeyStore
import com.metoly.metochat.core.database.dao.MetadataDao
import com.metoly.metochat.core.database.entity.MetadataEntity

/**
 * The device's E2EE secrets, kept in the local `metadata` table (ADR 0048 §2.7).
 *
 * Putting them there — rather than in a file or the platform keystore alone — is what makes
 * "sign out" and "another account signs in" also delete the private key: [LocalDataOwner] erases
 * the database, and the key goes with it. Room itself is not encrypted (ADR 0048 §2.7): these
 * values are protected by the app sandbox and exclusion from platform backups, not SQLCipher.
 * The naming prefix keeps them apart from the app's own bookkeeping rows.
 */
internal class MetadataCryptoKeyStore(
    private val metadata: MetadataDao,
) : CryptoKeyStore {

    override suspend fun read(name: String): String? = metadata.get(PREFIX + name)

    override suspend fun write(name: String, value: String) {
        metadata.put(MetadataEntity(name = PREFIX + name, value = value))
    }

    override suspend fun delete(name: String) {
        metadata.delete(PREFIX + name)
    }

    internal companion object {
        /** Namespace of every E2EE secret in `metadata`. */
        const val PREFIX: String = "crypto:"
    }
}
