@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.fake.FakeMetadataDao
import com.metoly.metochat.core.database.dao.MetadataDao
import com.metoly.metochat.core.database.entity.MetadataEntity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest

/**
 * The local leaf ledger (P03-046) is a *report*, so these tests hold it to two things: it must say what
 * this installation actually did, and it must never say more than that — no invented join epoch, no
 * claim about another owner's row, and no reachability answer when it has nothing to answer from.
 */
class MlsLeafProcessingStoreTest {

    private val deviceId = "22222222-2222-4222-8222-222222222222"

    @Test
    fun joinsAndProcessedEpochsFoldIntoOneDurableLedger() = runTest {
        val metadata = FakeMetadataDao()
        val store = RoomMlsLeafProcessingStore(metadata) { "owner-a" }

        assertEquals(MlsLeafProcessingMutation.Applied, store.record(joined(epoch = 5)))
        assertEquals(MlsLeafProcessingMutation.Applied, store.record(processed(epoch = 6)))
        assertEquals(MlsLeafProcessingMutation.Applied, store.record(processed(epoch = 7)))
        assertEquals(MlsLeafProcessingMutation.Applied, store.record(refused(epoch = 8)))

        // Re-opened over the same rows: the ledger is durable metadata, not an in-memory cache.
        val reopened = RoomMlsLeafProcessingStore(metadata) { "owner-a" }
        val status = reopened.status(deviceId)
        assertEquals(
            MlsLeafConversationProcessing(
                conversationId = CONVERSATION_ID,
                joinedEpoch = 5L,
                lastProcessedEpoch = 7L,
                processedMessages = 2,
                refusedMessages = 1,
            ),
            (status as MlsLeafProcessingStatus.Available).record?.conversationFor(CONVERSATION_ID),
        )
    }

    @Test
    fun aLaterJoinAndAStaleEpochSayNothingNew() = runTest {
        val metadata = FakeMetadataDao()
        val store = RoomMlsLeafProcessingStore(metadata) { "owner-a" }

        store.record(joined(epoch = 5))
        // The ledger records *this leaf's* first join. A later Welcome replaces native state, and the
        // DS receipt is what proves that; rewriting the join bound here would quietly narrow what the
        // leaf may be told about its own history.
        assertEquals(MlsLeafProcessingMutation.Redundant, store.record(joined(epoch = 9)))
    }

    @Test
    fun reachabilitySeparatesPreJoinHistoryFromTheRetainedWindow() {
        val leaf = MlsLeafConversationProcessing(
            conversationId = CONVERSATION_ID,
            joinedEpoch = 5L,
            lastProcessedEpoch = 9L,
            processedMessages = 4,
            refusedMessages = 0,
        )

        // A device added after a message was sent: that message was never this leaf's to read.
        assertEquals(MlsLeafEpochReach.BeforeThisLeafJoined, leaf.reachFor(epoch = 4, currentEpoch = 9))
        // The join epoch itself is the leaf's first own epoch, so it is reachable, not history.
        assertEquals(MlsLeafEpochReach.Reachable, leaf.reachFor(epoch = 5, currentEpoch = 9))
        assertEquals(MlsLeafEpochReach.Reachable, leaf.reachFor(epoch = 9, currentEpoch = 9))
        // Past the MaxEpochs(5) window the message keys are gone — a different fact from "never mine".
        assertEquals(MlsLeafEpochReach.OutsideRetainedEpochs, leaf.reachFor(epoch = 5, currentEpoch = 11))
        // Without a current epoch the retention bound cannot be applied, so nothing is claimed.
        assertEquals(MlsLeafEpochReach.Reachable, leaf.reachFor(epoch = 6, currentEpoch = null))
    }

    @Test
    fun nothingRecordedIsReportedAsUnknownAndNeverAsFullyOld() = runTest {
        val metadata = FakeMetadataDao()
        val store = RoomMlsLeafProcessingStore(metadata) { "owner-a" }

        assertEquals(MlsLeafProcessingStatus.Available(null), store.status(deviceId))
        val absent: MlsLeafConversationProcessing? = null
        assertEquals(MlsLeafEpochReach.Unknown, absent.reachForOrUnknown(epoch = 3, currentEpoch = 9))

        // A join was recorded but the row itself carries no epoch (an unbound or legacy projection):
        // still no answer, and never "older than the join".
        store.record(joined(epoch = 7))
        assertEquals(MlsLeafEpochReach.Unknown, leafEntry(store).reachForOrUnknown(epoch = null, currentEpoch = 9))
    }

    @Test
    fun aMessageSeenBeforeAnyJoinReceiptIsNotDeclaredHistory() = runTest {
        val store = RoomMlsLeafProcessingStore(FakeMetadataDao()) { "owner-a" }

        store.record(processed(epoch = 1))
        val entry = leafEntry(store)
        // The unknown join bound sits below every real epoch on purpose, so the oldest message this
        // leaf opened stays reachable instead of being re-labelled as pre-join history.
        assertEquals(0L, entry.joinedEpoch)
        assertEquals(MlsLeafEpochReach.Reachable, entry.reachFor(epoch = 1, currentEpoch = 1))
    }

    @Test
    fun aRowBelongingToAnotherAccountIsNeitherReadNorOverwritten() = runTest {
        val metadata = FakeMetadataDao()
        var owner = "owner-a"
        val store = RoomMlsLeafProcessingStore(metadata) { owner }
        store.record(joined(epoch = 5))

        owner = "owner-b"
        assertEquals(MlsLeafProcessingStatus.Unavailable, store.status(deviceId))
        assertEquals(MlsLeafProcessingMutation.Conflict, store.record(joined(epoch = 6)))
        assertEquals(MlsLeafProcessingStatus.Unavailable, store.status(deviceId))
    }

    @Test
    fun malformedIdentifiersAndEpochsNeverEnterTheLedger() = runTest {
        val metadata = FakeMetadataDao()
        val store = RoomMlsLeafProcessingStore(metadata) { "owner-a" }

        assertEquals(
            MlsLeafProcessingMutation.InvalidInput,
            store.record(MlsLeafProcessingEvent.Joined(deviceId = deviceId, conversationId = "", epoch = 4)),
        )
        assertEquals(
            MlsLeafProcessingMutation.InvalidInput,
            store.record(
                MlsLeafProcessingEvent.Joined(
                    deviceId = deviceId,
                    conversationId = "conversation/name",
                    epoch = 4,
                ),
            ),
        )
        assertEquals(
            MlsLeafProcessingMutation.InvalidInput,
            store.record(MlsLeafProcessingEvent.Processed(deviceId = deviceId, conversationId = CONVERSATION_ID, epoch = 0)),
        )
        assertEquals(MlsLeafProcessingStatus.Available(null), store.status(deviceId))
        assertEquals(MlsLeafProcessingStatus.Unavailable, store.status(deviceId = ""))
    }

    @Test
    fun reachForAnswersFromTheLedgerWithoutNamingADevice() = runTest {
        val metadata = FakeMetadataDao()
        val store = RoomMlsLeafProcessingStore(metadata) { "owner-a" }

        // Nothing recorded: the reporter cannot answer, and an unanswered question keeps a row sealed.
        assertEquals(MlsLeafEpochReach.Unknown, store.reachFor(CONVERSATION_ID, epoch = 3))

        store.record(joined(epoch = 1))
        store.record(processed(epoch = 9))
        assertEquals(MlsLeafEpochReach.Reachable, store.reachFor(CONVERSATION_ID, epoch = 9))
        // Past the MaxEpochs(5) window behind the newest epoch this leaf opened, the message keys are
        // gone. The newest opened epoch stands in for the group's current one, because it is the only
        // local bound.
        assertEquals(MlsLeafEpochReach.OutsideRetainedEpochs, store.reachFor(CONVERSATION_ID, epoch = 3))

        // A conversation whose leaf joined later answers with its own bound, not with another one's.
        store.record(
            MlsLeafProcessingEvent.Joined(deviceId = deviceId, conversationId = LATE_CONVERSATION_ID, epoch = 5),
        )
        store.record(MlsLeafProcessingEvent.Processed(deviceId = deviceId, conversationId = LATE_CONVERSATION_ID, epoch = 9))
        assertEquals(MlsLeafEpochReach.BeforeThisLeafJoined, store.reachFor(LATE_CONVERSATION_ID, epoch = 4))
        assertEquals(MlsLeafEpochReach.Reachable, store.reachFor(LATE_CONVERSATION_ID, epoch = 5))
        // A conversation nobody joined here is not answerable either.
        assertEquals(MlsLeafEpochReach.Unknown, store.reachFor("conversation-z", epoch = 9))
    }

    @Test
    fun anUnattributableLocalRowSilencesTheReporterInsteadOfGuessing() = runTest {
        val metadata = FakeMetadataDao()
        val store = RoomMlsLeafProcessingStore(metadata) { "owner-a" }
        store.record(joined(epoch = 5))
        store.record(
            MlsLeafProcessingEvent.Joined(deviceId = "device-z", conversationId = CONVERSATION_ID, epoch = 5),
        )
        // Both local leaves agree, so the answer stands.
        assertEquals(MlsLeafEpochReach.BeforeThisLeafJoined, store.reachFor(CONVERSATION_ID, epoch = 2))

        // A row this account does not own makes the whole report untrustworthy, not partially usable.
        metadata.put(MetadataEntity(name = "mls_leaf_processing/device-x", value = "{\"ownerId\":\"owner-b\"}"))
        assertEquals(MlsLeafEpochReach.Unknown, store.reachFor(CONVERSATION_ID, epoch = 2))
    }

    @Test
    fun fullBoundedLedgerReportsPossibleTruncationEvenBeforeOverflow() = runTest {
        val store = RoomMlsLeafProcessingStore(FakeMetadataDao()) { "owner-a" }
        repeat(64) { index ->
            store.record(MlsLeafProcessingEvent.Joined(deviceId, "conversation-$index", index.toLong() + 1))
        }
        val full = store.status(deviceId) as MlsLeafProcessingStatus.Available
        assertEquals(64, full.record?.conversations?.size)
        assertEquals(true, full.record?.mayBeTruncated)
        store.record(MlsLeafProcessingEvent.Joined(deviceId, "overflow", 100))
        val overflow = store.status(deviceId) as MlsLeafProcessingStatus.Available
        assertEquals(64, overflow.record?.conversations?.size)
        assertEquals(true, overflow.record?.mayBeTruncated)
    }

    @Test
    fun malformedLedgerRowsAreNeitherUsedNorOverwritten() = runTest {
        val metadata = FakeMetadataDao()
        val store = RoomMlsLeafProcessingStore(metadata) { "owner-a" }
        val rows = listOf(
            """[{"conversationId":"conversation-a","joinedEpoch":1},{"conversationId":"conversation-a","joinedEpoch":9}]""",
            """[{"conversationId":"conversation-a","joinedEpoch":-1}]""",
            """[{"conversationId":"conversation-a","processedMessages":-1}]""",
            """[{"conversationId":"bad/name","joinedEpoch":1}]""",
            (0..64).joinToString(prefix = "[", postfix = "]") { """{"conversationId":"conversation-$it"}""" },
        )
        for (entries in rows) {
            val name = "mls_leaf_processing/$deviceId"
            val raw = """{"ownerId":"owner-a","deviceId":"$deviceId","conversations":$entries}"""
            metadata.put(MetadataEntity(name, raw))
            assertEquals(MlsLeafProcessingStatus.Unavailable, store.status(deviceId))
            assertEquals(MlsLeafEpochReach.Unknown, store.reachFor(CONVERSATION_ID, 1))
            assertEquals(MlsLeafProcessingMutation.Conflict, store.record(joined(5)))
            assertEquals(raw, metadata.get(name))
        }
    }

    @Test
    fun metadataCancellationPropagatesEvenAfterAWriteWasApplied() = runTest {
        val underlying = FakeMetadataDao()
        var cancelGet = true
        var cancelWrite = false
        var cancelObserve = false
        val metadata = object : MetadataDao by underlying {
            override suspend fun get(name: String): String? {
                if (cancelGet) throw CancellationException("read cancelled")
                return underlying.get(name)
            }
            override suspend fun put(entry: MetadataEntity) {
                underlying.put(entry)
                if (cancelWrite) throw CancellationException("write reply lost")
            }
            override fun observeByPrefix(prefix: String): Flow<List<MetadataEntity>> =
                if (cancelObserve) flow { throw CancellationException("observation cancelled") }
                else underlying.observeByPrefix(prefix)
        }
        val store = RoomMlsLeafProcessingStore(metadata) { "owner-a" }
        assertFailsWith<CancellationException> { store.status(deviceId) }
        assertFailsWith<CancellationException> { store.record(joined(5)) }
        cancelGet = false
        cancelWrite = true
        assertFailsWith<CancellationException> { store.record(joined(5)) }
        assertTrue(underlying.get("mls_leaf_processing/$deviceId") != null)
        cancelObserve = true
        assertFailsWith<CancellationException> { store.reachFor(CONVERSATION_ID, 1) }
    }

    @Test
    fun theUnavailableDefaultChangesNothingAndClaimsNothing() = runTest {
        assertEquals(MlsLeafProcessingMutation.Unavailable, UnavailableMlsLeafProcessingStore.record(joined(epoch = 5)))
        assertEquals(MlsLeafProcessingStatus.Unavailable, UnavailableMlsLeafProcessingStore.status(deviceId))
        assertEquals(MlsLeafEpochReach.Unknown, UnavailableMlsLeafProcessingStore.reachFor(CONVERSATION_ID, epoch = 5))
    }

    private suspend fun leafEntry(store: MlsLeafProcessingStore): MlsLeafConversationProcessing {
        val available = requireNotNull(store.status(deviceId) as? MlsLeafProcessingStatus.Available) {
            "The ledger must answer for a signed-in owner"
        }
        return requireNotNull(available.record?.conversationFor(CONVERSATION_ID)) {
            "The recorded conversation must come back"
        }
    }

    private fun joined(epoch: Long): MlsLeafProcessingEvent =
        MlsLeafProcessingEvent.Joined(deviceId = deviceId, conversationId = CONVERSATION_ID, epoch = epoch)

    private fun processed(epoch: Long): MlsLeafProcessingEvent =
        MlsLeafProcessingEvent.Processed(deviceId = deviceId, conversationId = CONVERSATION_ID, epoch = epoch)

    private fun refused(epoch: Long): MlsLeafProcessingEvent = MlsLeafProcessingEvent.Refused(
        deviceId = deviceId,
        conversationId = CONVERSATION_ID,
        epoch = epoch,
        reason = MlsLeafRefusalReason.GroupStateUnavailable,
    )

    private companion object {
        const val CONVERSATION_ID = "conversation-a"
        const val LATE_CONVERSATION_ID = "conversation-b"
    }
}
