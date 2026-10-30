@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.network.e2ee.GroupEncryptionStateDto
import com.metoly.metochat.core.network.e2ee.GroupKeyRemoteDataSource
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Whether the server has switched a group to encrypted messaging (ADR 0057).
 *
 * The answer comes from `get_group_e2ee_state` and is cached per group for the session. Only a
 * definite answer is cached: a network failure returns "not enabled" without remembering it, so a
 * transient error cannot permanently keep a group in the legacy path. A missing row (not a group,
 * not a member, or an older server) also means "not enabled": the server-side guard refuses
 * plaintext in an enabled group, so the worst case is a visibly failed message, never a silent
 * downgrade.
 *
 * This class only reports the flag. Sealing, publishing keys and refusing are done by
 * [GroupMessageCipherSession]; nothing here sends or stores a message.
 */
internal class GroupEncryptionGate(
    private val remote: GroupKeyRemoteDataSource,
) {

    private val mutex = Mutex()
    private val known = mutableMapOf<String, GroupEncryptionStateDto>()

    /** True only when the server said the group is encrypted. Never inferred from local state. */
    suspend fun isEnabled(groupId: String): Boolean = state(groupId)?.enabled == true

    /** The cached or freshly read state, or `null` when the server did not answer usefully. */
    suspend fun state(groupId: String): GroupEncryptionStateDto? {
        if (groupId.isBlank()) return null
        val cached = mutex.withLock { known[groupId] }
        if (cached != null) return cached
        val fetched = try {
            remote.fetchState(groupId)
        } catch (error: Exception) {
            // Not cached: the next send asks again instead of waiting for a restart.
            return null
        } ?: return null
        mutex.withLock { known[groupId] = fetched }
        return fetched
    }

    /** Drops a cached answer, e.g. after the server refused a send with a stale or changed flag. */
    suspend fun forget(groupId: String) {
        mutex.withLock { known.remove(groupId) }
    }
}
