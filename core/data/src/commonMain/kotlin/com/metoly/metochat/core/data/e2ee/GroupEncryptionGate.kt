@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.model.conversation.ConversationKind
import com.metoly.metochat.core.network.e2ee.GroupEncryptionStateDto
import com.metoly.metochat.core.network.e2ee.GroupKeyRemoteDataSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The server's group encryption rollout flag (ADR 0057). Only a definite `false` for a known
 * group permits the pre-release legacy path for messages without uploads; group file uploads
 * never take that path. A missing local conversation, a missing server row, and a failed lookup are
 * all *unknown*, not permission to upload plaintext media or send plaintext content.
 *
 * An enabled flag is cached for this session: a server rollback can reject a sealed send, but it
 * cannot make it plaintext. A disabled flag is never cached, so enabling a group on the server
 * cannot leave a long-lived client treating it as legacy for the rest of the session.
 */
internal enum class GroupSendMode {
    Direct,
    LegacyGroup,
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
     * An explicitly disabled group is distinct from a known direct chat. Only the latter may
     * upload plaintext media; an unknown answer cannot authorize any plaintext send or forward.
     */
    suspend fun sendMode(conversationId: String): GroupSendMode = when (conversationKind(conversationId)) {
        ConversationKind.Direct.value -> GroupSendMode.Direct
        ConversationKind.Group.value -> when (state(conversationId)?.enabled) {
            true -> GroupSendMode.SealedGroup
            false -> GroupSendMode.LegacyGroup
            null -> GroupSendMode.Unavailable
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
