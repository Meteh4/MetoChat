@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.fake.FakeConversationRemote
import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.fake.NoGroupRemote
import com.metoly.metochat.core.network.conversation.ConversationRemoteDataSource
import com.metoly.metochat.core.network.conversation.dto.ConversationCursorDto
import com.metoly.metochat.core.network.conversation.dto.ConversationPreviewDto
import com.metoly.metochat.core.network.group.GroupRemoteDataSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest

/** Orchestration fixtures only; real MLS Commit/Welcome cryptography is not tested here. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class MlsDeviceAutoReconcilerTest {
    private val alice = "11111111-1111-1111-1111-111111111111"
    private val bob = "22222222-2222-2222-2222-222222222222"
    private val owner = FakeLocalDataOwner(alice)
    private val now = Instant.parse("2026-11-03T12:00:00Z")
    private val clock = object : Clock {
        var current = now
        override fun now(): Instant = current
    }
    private val rows = mutableListOf<ConversationPreviewDto>()
    private val groupRows = mutableListOf<ConversationPreviewDto>()
    private val calls = mutableListOf<Pair<Boolean, ConversationCursorDto?>>()
    private val groupCalls = mutableListOf<ConversationCursorDto?>()
    private val groupRemote = object : GroupRemoteDataSource by NoGroupRemote() {
        override suspend fun fetchMyGroups(before: ConversationCursorDto?, limit: Int): List<ConversationPreviewDto> {
            groupCalls += before
            val sorted = groupRows.sortedWith(compareByDescending<ConversationPreviewDto> {
                it.lastMessageAt ?: it.createdAt
            }.thenByDescending { it.conversationId })
            return (if (before == null) sorted else sorted.dropWhile { it.conversationId != before.id }.drop(1))
                .take(limit)
        }
    }
    private val remote = object : ConversationRemoteDataSource by FakeConversationRemote() {
        override suspend fun fetchMyConversations(
            before: ConversationCursorDto?, limit: Int, archived: Boolean,
        ): List<ConversationPreviewDto> {
            calls += archived to before
            val sorted = rows.filter { (it.archivedAt != null) == archived }
                .sortedWith(compareByDescending<ConversationPreviewDto> { it.pinnedAt != null }
                    .thenByDescending { it.lastMessageAt ?: it.createdAt }
                    .thenByDescending { it.conversationId })
            return (if (before == null) sorted else sorted.dropWhile { it.conversationId != before.id }.drop(1))
                .take(limit)
        }
    }
    private fun row(index: Int, archived: Boolean = false, pinned: Boolean = false) = ConversationPreviewDto(
        conversationId = "${index.toString().padStart(8, '0')}-1111-1111-1111-111111111111",
        createdAt = now - index.minutes,
        lastMessageAt = now - index.minutes,
        pinnedAt = if (pinned) now else null,
        archivedAt = if (archived) now else null,
    )

    @Test
    fun scansDirectArchivedAndGroupPagesWithoutAnyCodeOrChatScreenAction() = runTest {
        rows += (1..27).map { row(it, pinned = it == 1) }
        rows += row(28, archived = true)
        rows += row(29, archived = true)
        groupRows += row(30).copy(conversationKind = "group")
        val visited = mutableListOf<String>()
        val reconciler = MlsDeviceAutoReconciler(owner, remote, groupRemote,
            hasLocalGroup = { user, id -> user == alice && id != row(3).conversationId },
            reconcileDevices = { id -> visited += id; MlsEpochRotationOutcome.AlreadyCurrent },
            clock = clock)
        assertTrue(reconciler.synchronizeOnce(alice)) // First 25 ordinary chats.
        assertTrue(reconciler.synchronizeOnce(alice)) // Remaining 2 ordinary chats.
        assertTrue(reconciler.synchronizeOnce(alice)) // 2 archived chats.
        assertTrue(reconciler.synchronizeOnce(alice)) // Group chat.
        assertEquals(3, calls.size)
        assertEquals(null, calls.first().second)
        assertEquals(row(25).conversationId, calls[1].second?.id)
        assertEquals(false, calls[1].second?.pinned)
        assertEquals(true, calls.last().first)
        assertEquals(null, calls.last().second)
        assertEquals(29, visited.size, "a server-only direct is skipped, but the group is included")
        assertEquals(listOf(groupRows.single().conversationId), visited.takeLast(1))
        assertEquals(listOf(null), groupCalls)
        assertFalse(row(3).conversationId in visited)
        assertTrue(reconciler.synchronizeOnce(alice)) // Completed scan is throttled.
        assertEquals(3, calls.size)
        clock.current += 2.minutes
        assertTrue(reconciler.synchronizeOnce(alice))
        assertEquals(4, calls.size)
    }

    @Test
    fun groupChatsAreKeysetPagedEvenWhenThereAreNoDirectChats() = runTest {
        groupRows += (100..127).map { row(it).copy(conversationKind = "group") }
        val visited = mutableListOf<String>()
        val reconciler = MlsDeviceAutoReconciler(owner, remote, groupRemote,
            hasLocalGroup = { user, _ -> user == alice },
            reconcileDevices = { id -> visited += id; MlsEpochRotationOutcome.AlreadyCurrent },
            clock = clock)
        assertTrue(reconciler.synchronizeOnce(alice)) // Empty direct page.
        assertTrue(reconciler.synchronizeOnce(alice)) // Empty archived page.
        assertTrue(reconciler.synchronizeOnce(alice)) // First 25 group chats.
        assertTrue(reconciler.synchronizeOnce(alice)) // Remaining 3 group chats.
        assertEquals(2, groupCalls.size)
        assertEquals(null, groupCalls.first())
        assertEquals(groupRows[24].conversationId, groupCalls.last()?.id)
        assertEquals(groupRows.map { it.conversationId }, visited)
        assertTrue(reconciler.synchronizeOnce(alice)) // Completed scan throttled.
        assertEquals(2, groupCalls.size)
    }

    @Test
    fun aFailedOrPendingChatCannotStarveAnotherAndReconnectRetries() = runTest {
        rows += row(1)
        rows += row(2)
        val visited = mutableListOf<String>()
        var firstPending = true
        val reconciler = MlsDeviceAutoReconciler(owner, remote, groupRemote,
            hasLocalGroup = { _, _ -> true },
            reconcileDevices = { id ->
                visited += id
                if (id == row(1).conversationId && firstPending) MlsEpochRotationOutcome.AwaitingReceipts
                else MlsEpochRotationOutcome.AlreadyCurrent
            }, clock = clock)
        assertFalse(reconciler.synchronizeOnce(alice))
        assertEquals(rows.map { it.conversationId }, visited)
        assertTrue(reconciler.synchronizeOnce(alice)) // Archive page is empty.
        assertTrue(reconciler.synchronizeOnce(alice)) // Group page is empty, then throttled.
        firstPending = false
        reconciler.reset() // Foreground/reconnect invalidates even a recent completed scan.
        assertTrue(reconciler.synchronizeOnce(alice))
        assertEquals(3, calls.size)
        assertEquals(rows.map { it.conversationId }, visited.takeLast(2))
    }

    @Test
    fun accountSwitchStopsTheCurrentPageBeforeItsNextCommitAndRestartsFromPageOne() = runTest {
        rows += row(1)
        rows += row(2)
        val visited = mutableListOf<String>()
        val reconciler = MlsDeviceAutoReconciler(owner, remote, groupRemote,
            hasLocalGroup = { _, _ -> true },
            reconcileDevices = { id ->
                visited += id
                if (visited.size == 1) owner.userId.value = bob
                MlsEpochRotationOutcome.AlreadyCurrent
            }, clock = clock)
        assertFalse(reconciler.synchronizeOnce(alice))
        assertEquals(listOf(row(1).conversationId), visited)
        assertFalse(reconciler.synchronizeOnce(alice))
        assertEquals(1, calls.size)
        assertTrue(reconciler.synchronizeOnce(bob))
        assertEquals(2, calls.size)
        assertEquals(null, calls.last().second)
        assertEquals(3, visited.size)
    }
}
