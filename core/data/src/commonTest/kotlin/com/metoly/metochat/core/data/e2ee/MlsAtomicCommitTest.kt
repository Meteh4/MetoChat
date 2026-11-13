@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.data.message.Delivery
import com.metoly.metochat.core.data.message.MlsOutboxEnvelope
import com.metoly.metochat.core.data.message.OutboxRecord
import com.metoly.metochat.core.database.LocalTransactions
import com.metoly.metochat.core.database.dao.MlsStorageRecordDao
import com.metoly.metochat.core.database.entity.MlsStorageRecordEntity
import com.metoly.metochat.core.database.entity.OutboxEntity
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.OutgoingMessage
import com.metoly.metochat.core.model.message.OutgoingMessageStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield

class MlsAtomicCommitTest {

    @Test
    fun nativeCandidateDetachesEveryFfiByteBufferBeforeTheResultIsCleared() {
        val plaintext = byteArrayOf(1, 2)
        val authenticatedData = byteArrayOf(3, 4)
        val serializedState = byteArrayOf(5, 6)
        val preDigest = byteArrayOf(7, 8)
        val postDigest = byteArrayOf(9, 10)
        val contentDigest = byteArrayOf(11, 12)
        val candidate = MlsNativeReceiveCandidate(
            operationId = "operation-1",
            plaintext = plaintext,
            authenticatedData = authenticatedData,
            epoch = 3,
            serializedGroupState = serializedState,
            preStateDigest = preDigest,
            postStateDigest = postDigest,
            contentDigest = contentDigest,
        )

        listOf(plaintext, authenticatedData, serializedState, preDigest, postDigest, contentDigest)
            .forEach { it.fill(0) }

        assertTrue(candidate.plaintext.contentEquals(byteArrayOf(1, 2)))
        assertTrue(candidate.authenticatedData.contentEquals(byteArrayOf(3, 4)))
        assertTrue(candidate.serializedGroupState.contentEquals(byteArrayOf(5, 6)))
        assertTrue(candidate.preStateDigest.contentEquals(byteArrayOf(7, 8)))
        assertTrue(candidate.postStateDigest.contentEquals(byteArrayOf(9, 10)))
        assertTrue(candidate.contentDigest.contentEquals(byteArrayOf(11, 12)))
    }

    @Test
    fun stateMessageAndDedupeAreWrittenInOneTransactionAndInOrder() = runTest {
        val log = mutableListOf<String>()
        val transactions = RecordingTransactions(log)
        val store = RecordingAtomicStore(log)
        val coordinator = coordinator(transactions, store)

        assertEquals(MlsAtomicCommitResult.Applied, coordinator.commit(request()))
        assertEquals(1, transactions.writes)
        assertEquals(listOf("state", "message", "dedupe"), log)
        assertTrue(store.receivedGroupAccess)
    }

    @Test
    fun messageRefusalRollsBackTheStatePartAndNeverLeavesAmarker() = runTest {
        val log = mutableListOf<String>()
        val transactions = RecordingTransactions(log)
        val store = RecordingAtomicStore(log).also {
            it.refusedPart = MlsAtomicCommitPart.CanonicalMessage
        }
        val result = coordinator(transactions, store).commit(request())

        assertEquals(
            MlsAtomicCommitResult.Refused(
                MlsAtomicCommitRefusal.Write(
                    MlsAtomicCommitPart.CanonicalMessage,
                    MlsAtomicCommitWriteRefusal.ConstraintViolation,
                ),
            ),
            result,
        )
        assertEquals(1, transactions.writes)
        assertTrue(log.isEmpty(), "the transaction must roll back the earlier group-state write")
    }

    @Test
    fun dedupeRefusalRollsBackStateAndCanonicalMessageTogether() = runTest {
        val log = mutableListOf<String>()
        val transactions = RecordingTransactions(log)
        val store = RecordingAtomicStore(log).also {
            it.refusedPart = MlsAtomicCommitPart.DedupeMarker
        }
        val result = coordinator(transactions, store).commit(request())

        assertEquals(
            MlsAtomicCommitResult.Refused(
                MlsAtomicCommitRefusal.Write(
                    MlsAtomicCommitPart.DedupeMarker,
                    MlsAtomicCommitWriteRefusal.AlreadyExists,
                ),
            ),
            result,
        )
        assertTrue(log.isEmpty(), "a marker conflict must not leave state or message effects committed")
    }

    @Test
    fun incomingPlaintextIsReleasedOnlyAfterAtomicCommitAndThenCleared() = runTest {
        val plaintext = byteArrayOf(42, 7)
        var released = false

        val result = coordinator(RecordingTransactions(mutableListOf()), RecordingAtomicStore(mutableListOf()))
            .commitAcceptedReceiveAndRelease(request(), plaintext) { bytes ->
                released = true
                assertTrue(bytes.contentEquals(byteArrayOf(42, 7)))
                "rendered"
            }

        assertEquals(MlsIncomingReceiveResult.Released("rendered"), result)
        assertTrue(released)
        assertTrue(plaintext.all { it == 0.toByte() }, "plaintext must be cleared after release")
    }

    @Test
    fun refusedOrReplayedReceiveNeverReleasesPlaintext() = runTest {
        val refusedPlaintext = byteArrayOf(1, 2, 3)
        val refusingStore = RecordingAtomicStore(mutableListOf()).also {
            it.refusedPart = MlsAtomicCommitPart.CanonicalMessage
        }
        var refusedRelease = false
        val refused = coordinator(RecordingTransactions(mutableListOf()), refusingStore)
            .commitAcceptedReceiveAndRelease(request(), refusedPlaintext) {
                refusedRelease = true
                Unit
            }

        assertIs<MlsIncomingReceiveResult.Refused>(refused)
        assertTrue(!refusedRelease)
        assertTrue(refusedPlaintext.all { it == 0.toByte() })

        val replayedPlaintext = byteArrayOf(4, 5, 6)
        val replayingStore = RecordingAtomicStore(mutableListOf()).also {
            it.lookupResult = MlsIncomingDedupeLookup.Existing(request().canonicalMessage)
        }
        var replayedRelease = false
        val replayed = coordinator(RecordingTransactions(mutableListOf()), replayingStore)
            .commitAcceptedReceiveAndRelease(request(), replayedPlaintext) {
                replayedRelease = true
                Unit
            }

        assertIs<MlsIncomingReceiveResult.Replayed>(replayed)
        assertTrue(!replayedRelease)
        assertTrue(replayedPlaintext.all { it == 0.toByte() })
    }

    @Test
    fun receivePathDoesNotProcessOrReleaseUntilRecoveryIsReady() = runTest {
        val transactions = RecordingTransactions(mutableListOf())
        val atomic = RecordingAtomicStore(mutableListOf())
        val coordinator = coordinator(transactions, atomic)
        val startup = MlsReceiveRecoveryStartup(
            recovery = MlsReceiveRecoveryPort { MlsRecoveryRun.Completed(emptyList()) },
        )
        val path = MlsIncomingReceivePath(startup, coordinator)

        val blockedPlaintext = byteArrayOf(8, 8)
        val blocked = path.commitAcceptedReceiveAndRelease(request(), blockedPlaintext) { "must-not-run" }
        assertEquals(MlsIncomingReceiveResult.RecoveryNotReady, blocked)
        assertTrue(blockedPlaintext.all { it == 0.toByte() })
        assertEquals(0, transactions.writes)
        assertTrue(atomic.writes.isEmpty())

        startup.runAtStartup(object : MlsProviderStateReader {
            override suspend fun read(localDeviceId: String, groupId: ByteArray): MlsProviderStateRead =
                MlsProviderStateRead.Unavailable

            override suspend fun checkAvailability(): MlsProviderStateAvailability =
                MlsProviderStateAvailability.Available
        })
        val readyPlaintext = byteArrayOf(9, 9)
        val ready = path.commitAcceptedReceiveAndRelease(request(), readyPlaintext) { bytes ->
            assertTrue(bytes.contentEquals(byteArrayOf(9, 9)))
            "released"
        }
        assertEquals(MlsIncomingReceiveResult.Released("released"), ready)
        assertTrue(readyPlaintext.all { it == 0.toByte() })
        assertEquals(1, transactions.writes)
    }

    @Test
    fun invalidCrossGroupMessageRefusesBeforeOpeningAWriteTransaction() = runTest {
        val log = mutableListOf<String>()
        val transactions = RecordingTransactions(log)
        val store = RecordingAtomicStore(log)
        val groupId = byteArrayOf(1, 2, 3)
        val invalid = request(groupId = groupId, messageGroupId = byteArrayOf(9))

        assertEquals(
            MlsAtomicCommitResult.Refused(MlsAtomicCommitRefusal.InvalidInput),
            coordinator(transactions, store).commit(invalid),
        )
        assertEquals(0, transactions.writes)
        assertTrue(log.isEmpty())
    }

    @Test
    fun existingCanonicalMessageReplaysWithoutOpeningTransactionOrWritingState() = runTest {
        val log = mutableListOf<String>()
        val transactions = RecordingTransactions(log)
        val store = RecordingAtomicStore(log).also {
            it.lookupResult = MlsIncomingDedupeLookup.Existing(request().canonicalMessage)
        }

        val result = coordinator(transactions, store).commit(request())
        val replayed = assertIs<MlsAtomicCommitResult.Replayed>(result)

        assertTrue(replayed.canonicalMessage.copyCiphertext().contentEquals(byteArrayOf(7, 8, 9)))
        assertEquals(0, transactions.writes, "a replay must not open the state/message transaction")
        assertTrue(log.isEmpty(), "a replay must not write group state or canonical data")
        assertTrue(!store.receivedGroupAccess)
    }

    @Test
    fun conflictingCanonicalIdentityRefusesBeforeOpeningTransaction() = runTest {
        val log = mutableListOf<String>()
        val transactions = RecordingTransactions(log)
        val store = RecordingAtomicStore(log).also {
            it.lookupResult = MlsIncomingDedupeLookup.Refused(
                MlsAtomicCommitWriteRefusal.ConstraintViolation,
            )
        }

        assertEquals(
            MlsAtomicCommitResult.Refused(
                MlsAtomicCommitRefusal.Write(
                    MlsAtomicCommitPart.DedupeMarker,
                    MlsAtomicCommitWriteRefusal.ConstraintViolation,
                ),
            ),
            coordinator(transactions, store).commit(request()),
        )
        assertEquals(0, transactions.writes)
        assertTrue(log.isEmpty())
    }

    @Test
    fun concurrentSameCanonicalMessageCommitsStateOnlyOnceAndReplaysSecondCall() = runTest {
        val transactions = RecordingTransactions(mutableListOf())
        val store = ConcurrentAtomicStore()
        val coordinator = coordinator(transactions, store)
        val first = async { coordinator.commit(request()) }

        store.groupWriteStarted.await()
        val second = async { coordinator.commit(request()) }
        yield()
        assertTrue(!second.isCompleted, "the second receive must wait behind the same group admission")

        store.releaseGroupWrite.complete(Unit)
        assertEquals(MlsAtomicCommitResult.Applied, first.await())
        assertIs<MlsAtomicCommitResult.Replayed>(second.await())
        assertEquals(1, store.groupStateWrites)
        assertEquals(1, transactions.writes)
    }

    @Test
    fun outgoingStateAndExactMlsPayloadAreWrittenInOneTransaction() = runTest {
        val log = mutableListOf<String>()
        val transactions = RecordingTransactions(log)
        val outbox = RecordingAtomicOutbox(log)
        val coordinator = coordinator(transactions, RecordingAtomicStore(log), outbox)
        val request = outgoingRequest()

        assertEquals(MlsAtomicCommitResult.Applied, coordinator.commitOutgoing(request, outgoingRecord()))
        assertEquals(1, transactions.writes)
        assertEquals(listOf("state", "outbox"), log)
        val envelope = assertNotNull(outbox.record?.delivery?.mlsEnvelope)
        assertTrue(envelope.matches(GROUP_ID, 9L, MLS_MESSAGE, MLS_AAD))
    }

    @Test
    fun outgoingOutboxRefusalRollsBackTheCandidateState() = runTest {
        val log = mutableListOf<String>()
        val transactions = RecordingTransactions(log)
        val outbox = RecordingAtomicOutbox(log).also {
            it.refused = MlsAtomicCommitWriteRefusal.OwnerChanged
        }
        val coordinator = coordinator(transactions, RecordingAtomicStore(log), outbox)

        assertEquals(
            MlsAtomicCommitResult.Refused(
                MlsAtomicCommitRefusal.Write(
                    MlsAtomicCommitPart.Outbox,
                    MlsAtomicCommitWriteRefusal.OwnerChanged,
                ),
            ),
            coordinator.commitOutgoing(outgoingRequest(), outgoingRecord()),
        )
        assertEquals(1, transactions.writes)
        assertTrue(log.isEmpty(), "an outbox refusal must roll back the state write")
    }

    @Test
    fun outgoingStateRefusalNeverWritesTheOutbox() = runTest {
        val log = mutableListOf<String>()
        val transactions = RecordingTransactions(log)
        val store = RecordingAtomicStore(log).also {
            it.refusedPart = MlsAtomicCommitPart.GroupState
        }
        val outbox = RecordingAtomicOutbox(log)
        val coordinator = coordinator(transactions, store, outbox)

        assertEquals(
            MlsAtomicCommitResult.Refused(
                MlsAtomicCommitRefusal.Write(
                    MlsAtomicCommitPart.GroupState,
                    MlsAtomicCommitWriteRefusal.ConstraintViolation,
                ),
            ),
            coordinator.commitOutgoing(outgoingRequest(), outgoingRecord()),
        )
        assertTrue(log.isEmpty())
        assertTrue(outbox.record == null, "the outbox must not be inserted after state refusal")
    }

    @Test
    fun outgoingRetryCannotReplaceAnAlreadyBoundMlsPayload() = runTest {
        val log = mutableListOf<String>()
        val transactions = RecordingTransactions(log)
        val outbox = RecordingAtomicOutbox(log)
        val firstRequest = outgoingRequest()
        val existing = outgoingRecord().copy(
            delivery = outgoingRecord().delivery.copy(
                mlsEnvelope = MlsOutboxEnvelope(GROUP_ID, 9L, MLS_MESSAGE, MLS_AAD),
            ),
        )
        val different = outgoingRequest(message = byteArrayOf(99))

        assertEquals(
            MlsAtomicCommitResult.Refused(
                MlsAtomicCommitRefusal.Write(
                    MlsAtomicCommitPart.Outbox,
                    MlsAtomicCommitWriteRefusal.ConstraintViolation,
                ),
            ),
            coordinator(transactions, RecordingAtomicStore(log), outbox).commitOutgoing(different, existing),
        )
        assertTrue(log.isEmpty())
        assertTrue(firstRequest.copySerializedMessage().contentEquals(MLS_MESSAGE))
    }

    private suspend fun coordinator(
        transactions: RecordingTransactions,
        store: MlsAtomicCommitStore,
        outbox: MlsAtomicOutboxWriter? = null,
    ): MlsAtomicCommitCoordinator = MlsAtomicCommitCoordinator(
        groupState = MlsGroupStateStorage(primitive()),
        transactions = transactions,
        store = store,
        outbox = outbox,
    )

    private fun outgoingRequest(message: ByteArray = MLS_MESSAGE) = MlsAtomicOutgoingRequest(
        localDeviceId = "device-a",
        groupId = GROUP_ID,
        serializedGroupState = MlsSerializedGroupState(byteArrayOf(8, 8, 8)),
        conversationId = CONVERSATION_ID,
        clientMessageId = CLIENT_ID,
        epoch = 9L,
        serializedMessage = message,
        authenticatedData = MLS_AAD,
    )

    private fun outgoingRecord() = OutboxRecord(
        message = OutgoingMessage(
            clientId = ClientMessageId(CLIENT_ID),
            conversationId = ConversationId(CONVERSATION_ID),
            content = MessageContent.Text("the plaintext stays behind the outbox seal"),
            createdAt = Instant.fromEpochSeconds(1),
            status = OutgoingMessageStatus.Sending,
        ),
        delivery = Delivery(draft = MessageDraft.Text("the plaintext stays behind the outbox seal")),
    )

    private fun request(
        groupId: ByteArray = byteArrayOf(1, 2, 3),
        messageGroupId: ByteArray = groupId,
    ): MlsAtomicCommitRequest {
        val message = MlsCanonicalMessageRecord(
            conversationId = "conversation-a",
            canonicalId = "canonical-1",
            eventKind = "application",
            epoch = 4,
            groupId = messageGroupId,
            ciphertext = byteArrayOf(7, 8, 9),
            authenticatedData = byteArrayOf(6),
        )
        return MlsAtomicCommitRequest(
            localDeviceId = "device-a",
            groupId = groupId,
            serializedGroupState = MlsSerializedGroupState(byteArrayOf(5, 4, 3)),
            canonicalMessage = message,
            dedupeMarker = MlsDedupeMarker(
                canonicalId = "canonical-1",
                groupId = groupId,
                digest = ByteArray(32) { 1 },
            ),
        )
    }

    private companion object {
        val GROUP_ID = byteArrayOf(1, 2, 3)
        val MLS_MESSAGE = byteArrayOf(11, 12, 13)
        val MLS_AAD = byteArrayOf(21, 22)
        const val CONVERSATION_ID = "conversation-mls"
        const val CLIENT_ID = "client-mls"

        suspend fun primitive(): MlsStoragePrimitives = MlsStoragePrimitives(
            records = ProtectedRecordStore(
                vault = InMemorySecretVault(),
                crypto = CryptoPlatform(),
            ),
            dao = NoopMlsStorageRecordDao,
            transactions = NoopTransactions,
            ownerId = { "owner-a" },
        )
    }
}

private class RecordingTransactions(
    private val log: MutableList<String>,
) : LocalTransactions {
    var writes: Int = 0

    override suspend fun <R> write(block: suspend () -> R): R {
        writes++
        val before = log.toList()
        return try {
            block()
        } catch (failure: Throwable) {
            log.clear()
            log += before
            throw failure
        }
    }
}

private class RecordingAtomicStore(
    private val log: MutableList<String>,
) : MlsAtomicCommitStore {
    var refusedPart: MlsAtomicCommitPart? = null
    var receivedGroupAccess: Boolean = false
    var lookupResult: MlsIncomingDedupeLookup = MlsIncomingDedupeLookup.Missing

    override suspend fun lookupDedupe(request: MlsAtomicCommitRequest): MlsIncomingDedupeLookup = lookupResult

    override suspend fun writeGroupState(
        access: MlsGroupStateAccess,
        state: MlsSerializedGroupState,
    ): MlsAtomicCommitWriteResult {
        receivedGroupAccess = true
        return write(MlsAtomicCommitPart.GroupState)
    }

    override suspend fun writeCanonicalMessage(
        message: MlsCanonicalMessageRecord,
    ): MlsAtomicCommitWriteResult = write(MlsAtomicCommitPart.CanonicalMessage)

    override suspend fun writeDedupeMarker(
        marker: MlsDedupeMarker,
    ): MlsAtomicCommitWriteResult = write(MlsAtomicCommitPart.DedupeMarker)

    private fun write(part: MlsAtomicCommitPart): MlsAtomicCommitWriteResult {
        if (refusedPart == part) {
            return MlsAtomicCommitWriteResult.Refused(
                if (part == MlsAtomicCommitPart.DedupeMarker) {
                    MlsAtomicCommitWriteRefusal.AlreadyExists
                } else {
                    MlsAtomicCommitWriteRefusal.ConstraintViolation
                },
            )
        }
        log += when (part) {
            MlsAtomicCommitPart.GroupState -> "state"
            MlsAtomicCommitPart.CanonicalMessage -> "message"
            MlsAtomicCommitPart.DedupeMarker -> "dedupe"
            MlsAtomicCommitPart.Outbox -> "outbox"
            MlsAtomicCommitPart.Journal -> "journal"
        }
        return MlsAtomicCommitWriteResult.Applied
    }
}

private class RecordingAtomicOutbox(
    private val log: MutableList<String>,
) : MlsAtomicOutboxWriter {
    var refused: MlsAtomicCommitWriteRefusal? = null
    var record: OutboxRecord? = null
    private var pending: OutboxRecord? = null

    override suspend fun <T> withPreparedAtomicCommit(
        record: OutboxRecord,
        block: suspend (MlsPreparedOutboxWrite) -> T,
    ): T? {
        pending = record
        return block(
            MlsPreparedOutboxWrite(
                ownerId = "owner-a",
                generation = 0L,
                entity = OutboxEntity(
                    clientId = record.message.clientId.value,
                    conversationId = record.message.conversationId.value,
                    createdAtMicros = 1L,
                    contentJson = "sealed1:opaque",
                    failureJson = null,
                    deliveryJson = "",
                ),
            ),
        )
    }

    override suspend fun writePreparedWithinTransaction(
        prepared: MlsPreparedOutboxWrite,
    ): MlsAtomicCommitWriteResult {
        val refusal = refused
        if (refusal != null) return MlsAtomicCommitWriteResult.Refused(refusal)
        record = pending
        log += "outbox"
        return MlsAtomicCommitWriteResult.Applied
    }
}

private class ConcurrentAtomicStore : MlsAtomicCommitStore {
    val groupWriteStarted = CompletableDeferred<Unit>()
    val releaseGroupWrite = CompletableDeferred<Unit>()
    var groupStateWrites: Int = 0
    private var committed: Boolean = false

    override suspend fun lookupDedupe(request: MlsAtomicCommitRequest): MlsIncomingDedupeLookup =
        if (committed) {
            MlsIncomingDedupeLookup.Existing(request.canonicalMessage)
        } else {
            MlsIncomingDedupeLookup.Missing
        }

    override suspend fun writeGroupState(
        access: MlsGroupStateAccess,
        state: MlsSerializedGroupState,
    ): MlsAtomicCommitWriteResult {
        groupStateWrites++
        groupWriteStarted.complete(Unit)
        releaseGroupWrite.await()
        return MlsAtomicCommitWriteResult.Applied
    }

    override suspend fun writeCanonicalMessage(
        message: MlsCanonicalMessageRecord,
    ): MlsAtomicCommitWriteResult = MlsAtomicCommitWriteResult.Applied

    override suspend fun writeDedupeMarker(
        marker: MlsDedupeMarker,
    ): MlsAtomicCommitWriteResult {
        committed = true
        return MlsAtomicCommitWriteResult.Applied
    }
}

private object NoopTransactions : LocalTransactions {
    override suspend fun <R> write(block: suspend () -> R): R = block()
}

private object NoopMlsStorageRecordDao : MlsStorageRecordDao {
    override suspend fun read(ownerId: String, label: String, recordKey: String): MlsStorageRecordEntity? = null
    override suspend fun readList(ownerId: String, label: String, recordKey: String): List<MlsStorageRecordEntity> = emptyList()
    override suspend fun nextItemIndex(ownerId: String, label: String, recordKey: String): Long = 0L
    override suspend fun write(record: MlsStorageRecordEntity) = Unit
    override suspend fun delete(ownerId: String, label: String, recordKey: String) = Unit
    override suspend fun deleteListItem(ownerId: String, label: String, recordKey: String, itemIndex: Long) = Unit
}
