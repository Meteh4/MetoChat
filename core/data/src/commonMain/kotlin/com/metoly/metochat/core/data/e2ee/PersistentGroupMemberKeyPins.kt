@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.CryptoKeyStore
import com.metoly.metochat.core.domain.group.GroupMemberKeyPins
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Member identity pins for groups, kept beside the identity key and erased with the account
 * (ADR 0057). A pin is a public key, not a secret; it is stored locally so a later substitution
 * cannot silently become the recipient of a fresh sender key.
 */
internal class PersistentGroupMemberKeyPins(
    private val keyStore: CryptoKeyStore,
) : GroupMemberKeyPins {

    private val mutex = Mutex()

    override suspend fun pinnedKey(groupId: String, memberId: String): String? {
        val name = entryName(groupId, memberId) ?: return null
        return keyStore.read(name)?.takeIf { it.validKey() }
    }

    override suspend fun pinFirstSeen(groupId: String, memberId: String, key: String): Boolean {
        val name = entryName(groupId, memberId) ?: return false
        if (!key.validKey()) return false
        return mutex.withLock {
            when (val existing = keyStore.read(name)?.takeIf { it.validKey() }) {
                null -> {
                    keyStore.write(name, key)
                    true
                }
                key -> true
                // A stored value that is not the same key must be reviewed, never overwritten here.
                else -> false
            }
        }
    }

    override suspend fun replace(groupId: String, memberId: String, key: String) {
        val name = entryName(groupId, memberId) ?: return
        if (!key.validKey()) return
        mutex.withLock { keyStore.write(name, key) }
    }

    private companion object {
        const val MAX_ID_LENGTH = 128
        const val MAX_KEY_LENGTH = 1024

        fun String.validId(): Boolean = isNotBlank() && length <= MAX_ID_LENGTH &&
            all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_' }

        fun String.validKey(): Boolean = isNotBlank() && length <= MAX_KEY_LENGTH &&
            all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '+' || it == '/' || it == '=' || it == '-' || it == '_' }

        fun entryName(groupId: String, memberId: String): String? =
            if (groupId.validId() && memberId.validId()) "group-member-key:$groupId:$memberId" else null
    }
}
