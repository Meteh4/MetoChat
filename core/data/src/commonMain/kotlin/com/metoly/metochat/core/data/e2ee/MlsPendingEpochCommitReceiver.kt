@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.network.e2ee.MlsEpochCommitRemoteDataSource
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Foreground inbox for retained installations while their chats are CLOSED. The relay gives
 * only IDs and order; the existing per-chat native receiver fetches the ordered application/
 * Commit feed, verifies and persists the OpenMLS transition, and alone sends the device ACK.
 * Never call the ACK RPC with an inbox hint or infer identity/send permission from it. */
internal class MlsPendingEpochCommitReceiver(
    private val remote: MlsEpochCommitRemoteDataSource,
    private val messages: MlsApplicationMessages,
    private val owner: LocalDataOwner,
) {
    suspend fun synchronize(ownerId: String, deviceId: String): Boolean {
        if (owner.userId.value != ownerId || deviceId.isBlank()) return false
        var beforeTime: Instant? = null
        var beforeId: String? = null
        var healthy = true
        // One ordered native replay may authenticate and ACK several older Commits in the
        // same chat. The inbox page was fetched before those ACKs; do not reinterpret its
        // now-stale earlier hints as a second native transition in this pass.
        val authenticatedThrough = mutableMapOf<String, Long>()
        do {
            currentCoroutineContext().ensureActive()
            if (owner.userId.value != ownerId) return false
            val page = remote.pendingCommitInbox(deviceId, beforeTime, beforeId, PAGE_SIZE)
            if (owner.userId.value != ownerId || page.size > PAGE_SIZE) return false
            var previousTime = beforeTime
            var previousId = beforeId
            // Validate the ENTIRE untrusted keyset page before applying even its first Commit.
            // A later malformed hint must not cause a partial native/SQL ACK side effect.
            for (hint in page) {
                if (hint.conversationId.isBlank() || hint.commitId.isBlank() ||
                    hint.deliveryOrder <= 0 ||
                    previousTime != null && (hint.createdAt > previousTime ||
                        hint.createdAt == previousTime && hint.commitId >= previousId.orEmpty())
                ) return false
                previousTime = hint.createdAt
                previousId = hint.commitId
            }
            for (hint in page) {
                currentCoroutineContext().ensureActive()
                if (owner.userId.value != ownerId) return false
                // The newest exact Commit was authenticated and its native replay already
                // ACKed earlier events before reaching it. Only lower orders in that same chat
                // can be skipped; a forged same-order/different-ID hint is still checked.
                if (authenticatedThrough[hint.conversationId]?.let { hint.deliveryOrder < it } == true) {
                    continue
                }
                // An invalid native group or a bad signed event stops this chat only; other
                // conversations can still make progress. The failed hint recurs next tick.
                try {
                    if (messages.syncPendingCommit(ownerId, hint.conversationId,
                            hint.commitId, hint.deliveryOrder)) {
                        authenticatedThrough[hint.conversationId] = hint.deliveryOrder
                    } else healthy = false
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    healthy = false
                }
                if (owner.userId.value != ownerId) return false
            }
            if (page.size < PAGE_SIZE) return healthy && owner.userId.value == ownerId
            val last = page.last()
            if (last.createdAt == beforeTime && last.commitId == beforeId) return false
            beforeTime = last.createdAt
            beforeId = last.commitId
        } while (true)
    }

    private companion object {
        const val PAGE_SIZE: Int = 50
    }
}
