@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.fake.FakeMetadataDao
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class MlsWelcomeAcknowledgementStoreTest {

    private val entry = MlsWelcomeAcknowledgement(
        conversationId = "conversation-a",
        receiptId = "11111111-1111-4111-8111-111111111111",
        groupId = "opaque-group-id",
        epoch = 4,
        commitHash = "ab".repeat(32),
        deviceId = "22222222-2222-4222-8222-222222222222",
    )

    @Test
    fun acknowledgementSurvivesAStoreReopenAndIsOwnerScoped() = runTest {
        val metadata = FakeMetadataDao()
        var owner = "owner-a"
        val first = RoomMlsWelcomeAcknowledgementStore(metadata) { owner }

        assertEquals(MlsWelcomeAcknowledgementMutation.Applied, first.enqueue(entry))

        val reopened = RoomMlsWelcomeAcknowledgementStore(metadata) { owner }
        val pending = reopened.pending()
        assertTrue(pending is MlsWelcomeAcknowledgementPending.Available)
        assertEquals(listOf(entry), (pending as MlsWelcomeAcknowledgementPending.Available).entries)

        owner = "owner-b"
        assertEquals(MlsWelcomeAcknowledgementPending.Unavailable, reopened.pending())
    }

    @Test
    fun sameReceiptIsIdempotentButAConflictingTupleIsRefused() = runTest {
        val metadata = FakeMetadataDao()
        val store = RoomMlsWelcomeAcknowledgementStore(metadata) { "owner-a" }

        assertEquals(MlsWelcomeAcknowledgementMutation.Applied, store.enqueue(entry))
        assertEquals(MlsWelcomeAcknowledgementMutation.AlreadyExists, store.enqueue(entry))
        assertEquals(
            MlsWelcomeAcknowledgementMutation.Conflict,
            store.enqueue(entry.copy(epoch = entry.epoch + 1)),
        )
    }

    @Test
    fun nativeJoinPromotionIsSeparateFromTheAckEligibleState() = runTest {
        val metadata = FakeMetadataDao()
        val store = RoomMlsWelcomeAcknowledgementStore(metadata) { "owner-a" }

        store.enqueue(entry)
        assertEquals(MlsWelcomeAcknowledgementMutation.Applied, store.markJoined(entry))
        val pending = store.pending()
        assertTrue(pending is MlsWelcomeAcknowledgementPending.Available)
        assertTrue((pending as MlsWelcomeAcknowledgementPending.Available).entries.single().joined)
    }

    @Test
    fun successfulCleanupRemovesOnlyTheExactPendingRow() = runTest {
        val metadata = FakeMetadataDao()
        val store = RoomMlsWelcomeAcknowledgementStore(metadata) { "owner-a" }

        store.enqueue(entry)
        assertEquals(MlsWelcomeAcknowledgementMutation.Applied, store.delete(entry))
        assertEquals(
            MlsWelcomeAcknowledgementPending.Available(emptyList()),
            store.pending(),
        )
    }

    @Test
    fun malformedHashesNeverEnterTheDurableQueue() = runTest {
        val metadata = FakeMetadataDao()
        val store = RoomMlsWelcomeAcknowledgementStore(metadata) { "owner-a" }

        assertEquals(
            MlsWelcomeAcknowledgementMutation.InvalidInput,
            store.enqueue(entry.copy(commitHash = "not-a-hash")),
        )
        assertEquals(MlsWelcomeAcknowledgementPending.Available(emptyList()), store.pending())
    }
}
