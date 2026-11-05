@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.model.conversation.ConversationKind
import com.metoly.metochat.core.network.e2ee.GroupEncryptionStateDto
import com.metoly.metochat.core.network.e2ee.GroupKeyRemoteDataSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The server's group encryption flag (ADR 0057). Only a definite `true` permits group sends.
 * A disabled group, a missing local conversation or server row, and a failed lookup are all
 * unavailable, never permission to upload plaintext media or send plaintext content.
 *
 * An enabled flag is cached for this session: a server rollback can reject a sealed send, but it
 * cannot make it plaintext. A disabled flag is never cached, so enabling a group on the server
 * can make a previously blocked draft eligible for an encrypted retry.
 */
internal enum class GroupSendMode {
    Direct,
    SealedGroup,
    Unavailable,
}

internal class GroupEncryptionGate(
    private val remote: GroupKeyRemoteDataSource,
    private val conversationKind: suspend (String) -> String?,
) {

    private val mutex = Mutex()
    private val enabled = mutableMapOf<String, GroupEncryptionStateDto>()

    /**
     * A disabled group is distinct from a known direct chat. Neither may authorize a plaintext
     * content send; the direct-chat E2EE designation and QR verification are checked separately.
     */
    suspend fun sendMode(conversationId: String): GroupSendMode = when (conversationKind(conversationId)) {
        ConversationKind.Direct.value -> GroupSendMode.Direct
        ConversationKind.Group.value -> when (state(conversationId)?.enabled) {
            true -> GroupSendMode.SealedGroup
            false, null -> GroupSendMode.Unavailable
        }
        else -> GroupSendMode.Unavailable
    }

    /** The cached enabled flag or a fresh answer. A failed/missing answer is never cached. */
    suspend fun state(groupId: String): GroupEncryptionStateDto? {
        if (groupId.isBlank()) return null
        val cached = mutex.withLock { enabled[groupId] }
        if (cached != null) return cached
        val fetched = try {
            remote.fetchState(groupId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return null
        } ?: return null
        if (fetched.enabled) mutex.withLock { enabled[groupId] = fetched }
        return fetched
    }

    /** Drop a cached flag when the server explicitly refuses an encrypted send. */
    suspend fun forget(groupId: String) {
        mutex.withLock { enabled.remove(groupId) }
    }
}
