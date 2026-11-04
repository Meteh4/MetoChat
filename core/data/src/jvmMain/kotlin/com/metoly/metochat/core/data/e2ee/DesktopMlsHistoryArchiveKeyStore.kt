@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import kotlin.uuid.Uuid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * macOS Security.framework JNI: synchronisable item in the SAME signed access group as iOS.
 * An unsigned Desktop development run must fail rather than inventing a different recovery key.
 * Windows/Linux deliberately use the unsupported provider; DPAPI/Secret Service are local only.
 */
internal class DesktopMlsHistoryArchiveKeyStore : MlsHistoryArchiveKeyStore {
    init { DesktopMlsNativeLoader.ensureLoaded() }

    override suspend fun read(ownerId: String): ByteArray? = withContext(Dispatchers.IO) {
        checkOwner(ownerId)
        readNative(ownerId)?.also { check(it.size == 32) { "Invalid MLS history Keychain key" } }
    }

    override suspend fun add(ownerId: String, key: ByteArray): Unit = withContext(Dispatchers.IO) {
        checkOwner(ownerId)
        require(key.size == 32) { "Invalid MLS history archive key" }
        addNative(ownerId, key)
    }

    private fun checkOwner(ownerId: String) {
        require(runCatching { Uuid.parse(ownerId).toString() == ownerId }.getOrDefault(false)) {
            "Invalid MLS history owner"
        }
    }

    private external fun readNative(ownerId: String): ByteArray?
    private external fun addNative(ownerId: String, key: ByteArray)
}
