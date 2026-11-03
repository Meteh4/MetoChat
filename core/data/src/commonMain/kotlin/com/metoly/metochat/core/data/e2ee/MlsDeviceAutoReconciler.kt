@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.network.conversation.ConversationRemoteDataSource
import com.metoly.metochat.core.network.conversation.dto.ConversationCursorDto
import com.metoly.metochat.core.network.group.GroupRemoteDataSource
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Best-effort foreground device-only reconciliation, with no chat-screen or QR action.
 *
 * Prioritize the currently open chat even if it is absent from the visible server lists or a
 * completed list scan is throttled. Then walk direct, archived direct and group lists one keyset
 * page per foreground pass. The native store must already hold this owner's group; the
 * coordinator uses its EXISTING durable device-only Commit path, never an admin membership
 * mutation. A missing native group, an unavailable directory, a changed account or a pending
 * epoch cannot authorize plaintext or independently verify a signer. Failed scans retry on the
 * next foreground tick; this loop is not guaranteed to run while the app is backgrounded.
 */
internal class MlsDeviceAutoReconciler(
    private val owner: LocalDataOwner,
    private val conversations: ConversationRemoteDataSource,
    private val groups: GroupRemoteDataSource,
    private val hasLocalGroup: suspend (ownerId: String, conversationId: String) -> Boolean,
    private val reconcileDevices: suspend (conversationId: String) -> MlsEpochRotationOutcome,
    private val clock: Clock = Clock.System,
    private val activeConversationId: () -> String? = { null },
) {
    private enum class Phase { Direct, ArchivedDirect, Groups }

    private data class Scan(
        val ownerId: String,
        val phase: Phase = Phase.Direct,
        val cursor: ConversationCursorDto? = null,
        val hadFailure: Boolean = false,
    )

    private val lock = Mutex()
    private var scan: Scan? = null
    private var lastFinishedOwner: String? = null
    private var lastFinishedAt: Instant? = null

    /** A reconnect/foreground return starts a fresh scan, not a cached successful one. */
    suspend fun reset() = lock.withLock {
        scan = null
        lastFinishedOwner = null
        lastFinishedAt = null
    }

    suspend fun synchronizeOnce(ownerId: String): Boolean = lock.withLock {
        if (owner.userId.value != ownerId) return@withLock false
        var healthy = true
        var processedActive: String? = null
        // A chat can be opened from a notification/deep link without being in the current
        // list page. Its device change must not wait for a long list sweep or a cached scan.
        val active = try {
            activeConversationId()?.takeIf { it.isNotBlank() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            healthy = false
            null
        }
        if (active != null) {
            try {
                if (hasLocalGroup(ownerId, active)) {
                    if (owner.userId.value != ownerId) return@withLock false
                    val outcome = reconcileDevices(active)
                    processedActive = active
                    if (owner.userId.value != ownerId || outcome == MlsEpochRotationOutcome.SessionChanged) {
                        return@withLock false
                    }
                    if (outcome != MlsEpochRotationOutcome.AlreadyCurrent &&
                        outcome !is MlsEpochRotationOutcome.Activated) healthy = false
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                healthy = false // Still scan the other chats; do not let one starve the rest.
            }
        }
        if (owner.userId.value != ownerId) return@withLock false
        val now = clock.now()
        if (scan == null && lastFinishedOwner == ownerId && lastFinishedAt?.let {
                now >= it && now - it < 2.minutes
            } == true
        ) return@withLock healthy
        val pageAt = scan?.takeIf { it.ownerId == ownerId } ?: Scan(ownerId)
        val rows = try {
            when (pageAt.phase) {
                Phase.Direct -> conversations.fetchMyConversations(pageAt.cursor, PAGE_SIZE, archived = false)
                Phase.ArchivedDirect -> conversations.fetchMyConversations(pageAt.cursor, PAGE_SIZE, archived = true)
                Phase.Groups -> groups.fetchMyGroups(pageAt.cursor, PAGE_SIZE)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return@withLock false
        }
        if (owner.userId.value != ownerId || rows.size > PAGE_SIZE ||
            rows.map { it.conversationId }.distinct().size != rows.size
        ) return@withLock false
        for (row in rows) {
            if (owner.userId.value != ownerId) return@withLock false
            if (row.conversationId == processedActive) continue
            val outcome = try {
                if (!hasLocalGroup(ownerId, row.conversationId)) continue
                if (owner.userId.value != ownerId) return@withLock false
                reconcileDevices(row.conversationId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                healthy = false
                continue // One corrupt chat cannot starve other chats on this page.
            }
            if (owner.userId.value != ownerId || outcome == MlsEpochRotationOutcome.SessionChanged) {
                return@withLock false
            }
            if (outcome != MlsEpochRotationOutcome.AlreadyCurrent &&
                outcome !is MlsEpochRotationOutcome.Activated
            ) healthy = false // A pending/failed Commit will be retried from its exact outbox.
        }
        if (owner.userId.value != ownerId) return@withLock false
        val hadFailure = pageAt.hadFailure || !healthy
        if (rows.size == PAGE_SIZE) {
            val last = rows.last()
            val cursor = ConversationCursorDto(last.lastMessageAt ?: last.createdAt,
                last.conversationId, pinned = last.pinnedAt != null)
            if (cursor == pageAt.cursor) return@withLock false
            scan = pageAt.copy(cursor = cursor, hadFailure = hadFailure)
        } else when (pageAt.phase) {
            Phase.Direct -> scan = Scan(ownerId, phase = Phase.ArchivedDirect, hadFailure = hadFailure)
            Phase.ArchivedDirect -> scan = Scan(ownerId, phase = Phase.Groups, hadFailure = hadFailure)
            Phase.Groups -> {
                scan = null
                lastFinishedOwner = ownerId
                // A failed chat on any page must not be hidden by a later successful page.
                // Retry the full sweep on the next tick; the native outbox remains exact.
                lastFinishedAt = clock.now().takeUnless { hadFailure }
            }
        }
        healthy
    }

    private companion object {
        const val PAGE_SIZE = 25
    }
}
