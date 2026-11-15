@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.crypto.CryptoKeyStore
import com.metoly.metochat.core.crypto.KeyStoreRead
import com.metoly.metochat.core.crypto.StatefulCryptoKeyStore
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

    private val log = Logger.withTag("GroupMemberKeyPins")

    override suspend fun pinnedKey(groupId: String, memberId: String): String? {
        val name = entryName(groupId, memberId) ?: return null
        return readState(name).valueOrNull()?.takeIf { it.validKey() }
    }

    override suspend fun pinFirstSeen(groupId: String, memberId: String, key: String): Boolean {
        val name = entryName(groupId, memberId) ?: return false
        if (!key.validKey()) return false
        return mutex.withLock {
            val state = readState(name)
            if (state is KeyStoreRead.Unreadable) {
                // A pin this device cannot open is not an absent one: pinning here would accept a key sight-unseen.
                log.w { "Not pinning a group member key while the vault is unreadable code=${MlsFailureCode.StorageUnavailable.value}" }
                return@withLock false
            }
            when (val existing = state.valueOrNull()?.takeIf { it.validKey() }) {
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
        mutex.withLock {
            val state = readState(name)
            if (state is KeyStoreRead.Unreadable) {
                log.w { "Not replacing a group member key while the vault is unreadable code=${MlsFailureCode.StorageUnavailable.value}" }
                return@withLock
            }
            keyStore.write(name, key)
        }
    }

    /** The state-aware read, or the plain one when the store cannot answer with a state. */
    private suspend fun readState(name: String): KeyStoreRead {
        val store = keyStore
        return if (store is StatefulCryptoKeyStore) {
            store.readState(name)
        } else {
            store.read(name)?.let { KeyStoreRead.Value(it) } ?: KeyStoreRead.Absent
        }
    }

    private fun KeyStoreRead.valueOrNull(): String? = (this as? KeyStoreRead.Value)?.value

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
