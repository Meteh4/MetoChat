@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.MlsProtocolBytes
import com.metoly.metochat.core.crypto.MlsTransportContext
import com.metoly.metochat.core.crypto.MlsTransportEnvelope
import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.message.Delivery
import com.metoly.metochat.core.data.message.DeliveryUnknownException
import com.metoly.metochat.core.data.message.FakeMessageRemoteDataSource
import com.metoly.metochat.core.data.message.MessagePreparationException
import com.metoly.metochat.core.data.message.MlsOutboxEnvelope
import com.metoly.metochat.core.data.user.DeviceIdentity
import com.metoly.metochat.core.model.user.DevicePlatform
import com.metoly.metochat.core.model.user.LocalDeviceInfo
import com.metoly.metochat.core.model.user.UserId
import kotlin.io.encoding.Base64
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
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield

class MlsAtomicCommitTest {

    @Test
    fun blankMessageKindRefusesBeforeNativePreparationAndClearsPlaintext() = runTest {
        val native = RecordingOutgoingAdapter(confirm = true)
        val sender = MlsOutgoingMessageSender(
            native = native,
            atomicCommit = coordinator(
                RecordingTransactions(mutableListOf()),
                RecordingAtomicStore(mutableListOf()),
                RecordingAtomicOutbox(mutableListOf()),
            ),
            remote = FakeMessageRemoteDataSource(),
            owner = FakeLocalDataOwner("owner-a"),
            identity = TestOutgoingIdentity,
            lifecycle = RecordingOutgoingLifecycle(CONVERSATION_ID.encodeToByteArray()),
        )
        val plaintext = byteArrayOf(31, 32)

        assertEquals(
            MlsOutgoingCommitResult.Refused,
            sender.prepareAndCommit(outgoingRecord(), plaintext, "  "),
        )
        assertTrue(plaintext.all { it == 0.toByte() })
        assertEquals(0, native.prepareCalls)
    }

    @Test
    fun outgoingRefusesWithoutAnOpaqueLifecycleGroupIdInsteadOfUsingTheConversationUuid() = runTest {
        val native = RecordingOutgoingAdapter(confirm = true)
        val sender = MlsOutgoingMessageSender(
            native = native,
            atomicCommit = coordinator(
                RecordingTransactions(mutableListOf()),
                RecordingAtomicStore(mutableListOf()),
                RecordingAtomicOutbox(mutableListOf()),
            ),
            remote = FakeMessageRemoteDataSource(),
            owner = FakeLocalDataOwner("owner-a"),
            identity = TestOutgoingIdentity,
        )
        val plaintext = byteArrayOf(33, 34)

        // P03-048: an unresolved group is its own outcome, so the caller can keep the message blocked
        // instead of reading a security refusal as an ordinary encryption error.
        assertEquals(
            MlsOutgoingCommitResult.GroupUnresolved,
            sender.prepareAndCommit(outgoingRecord(), plaintext, "text"),
        )
        assertTrue(plaintext.all { it == 0.toByte() })
        assertEquals(0, native.prepareCalls)
    }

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
    fun outgoingCandidateDetachesEveryFfiByteBufferBeforeTheResultIsCleared() {
        val serializedMessage = byteArrayOf(13, 14)
        val authenticatedData = byteArrayOf(15, 16)
        val serializedState = byteArrayOf(17, 18)
        val preDigest = byteArrayOf(19, 20)
        val postDigest = byteArrayOf(21, 22)
        val contentDigest = byteArrayOf(23, 24)
        val candidate = MlsNativeOutgoingCandidate(
            operationId = "operation-outgoing-1",
            serializedMessage = serializedMessage,
            authenticatedData = authenticatedData,
            epoch = 3,
            serializedGroupState = serializedState,
            preStateDigest = preDigest,
            postStateDigest = postDigest,
            contentDigest = contentDigest,
        )

        listOf(serializedMessage, authenticatedData, serializedState, preDigest, postDigest, contentDigest)
            .forEach { it.fill(0) }

        assertTrue(candidate.serializedMessage.contentEquals(byteArrayOf(13, 14)))
        assertTrue(candidate.authenticatedData.contentEquals(byteArrayOf(15, 16)))
        assertTrue(candidate.serializedGroupState.contentEquals(byteArrayOf(17, 18)))
        assertTrue(candidate.preStateDigest.contentEquals(byteArrayOf(19, 20)))
        assertTrue(candidate.postStateDigest.contentEquals(byteArrayOf(21, 22)))
        assertTrue(candidate.contentDigest.contentEquals(byteArrayOf(23, 24)))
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
        val atomicLog = mutableListOf<String>()
        val atomic = RecordingAtomicStore(atomicLog)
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
        assertTrue(atomicLog.isEmpty())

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
        assertTrue(
            envelope.matches(
                GROUP_ID,
                9L,
                MLS_MESSAGE,
                MLS_AAD,
                expectedTransport = "transport",
                expectedSerializedGroupState = MLS_STATE,
            ),
        )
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
    fun outgoingRetryCannotReplaceAnAlreadyBoundNativeStateFence() = runTest {
        val log = mutableListOf<String>()
        val existing = outgoingRecord().copy(
            delivery = outgoingRecord().delivery.copy(
                mlsEnvelope = MlsOutboxEnvelope(
                    GROUP_ID,
                    9L,
                    MLS_MESSAGE,
                    MLS_AAD,
                    "",
                    CLIENT_ID,
                    ByteArray(32) { 1 },
                    byteArrayOf(1, 2) + ByteArray(32) { 1 },
                ),
            ),
        )

        assertEquals(
            MlsAtomicCommitResult.Refused(
                MlsAtomicCommitRefusal.Write(
                    MlsAtomicCommitPart.Outbox,
                    MlsAtomicCommitWriteRefusal.ConstraintViolation,
                ),
            ),
            coordinator(
                RecordingTransactions(log),
                RecordingAtomicStore(log),
                RecordingAtomicOutbox(log),
            ).commitOutgoing(outgoingRequest(), existing),
        )
        assertTrue(log.isEmpty())
    }

    @Test
    fun outgoingCandidateWithAFalsePostFenceIsDiscardedBeforeTheAtomicWrite() = runTest {
        val exact = withExactEnvelope()
        val native = RecordingOutgoingAdapter(confirm = true).also {
            it.candidate = MlsNativeOutgoingCandidate(
                operationId = "operation-invalid-fence",
                serializedMessage = exact.copySerializedMessage(),
                authenticatedData = exact.copyAuthenticatedData(),
                epoch = exact.epoch,
                serializedGroupState = exact.copySerializedGroupState(),
                preStateDigest = ByteArray(32) { 1 },
                postStateDigest = ByteArray(32) { 9 },
                contentDigest = exact.copySerializedMessageDigest(),
            )
        }
        val sender = MlsOutgoingMessageSender(
            native = native,
            atomicCommit = coordinator(
                RecordingTransactions(mutableListOf()),
                RecordingAtomicStore(mutableListOf()),
                RecordingAtomicOutbox(mutableListOf()),
            ),
            remote = FakeMessageRemoteDataSource(),
            owner = FakeLocalDataOwner("owner-a"),
            identity = TestOutgoingIdentity,
            lifecycle = RecordingOutgoingLifecycle(CONVERSATION_ID.encodeToByteArray()),
        )
        val plaintext = byteArrayOf(25, 26)

        assertEquals(
            MlsOutgoingCommitResult.Refused,
            sender.prepareAndCommit(outgoingRecord(), plaintext, "text"),
        )
        assertTrue(plaintext.all { it == 0.toByte() })
        assertEquals(1, native.prepareCalls)
        assertEquals(1, native.discardCalls)
    }

    @Test
    fun unapprovedCredentialCheckpointStopsBeforeNativeApplicationEncryption() = runTest {
        val native = RecordingOutgoingAdapter(confirm = true)
        val sender = MlsOutgoingMessageSender(
            native = native,
            atomicCommit = coordinator(
                RecordingTransactions(mutableListOf()),
                RecordingAtomicStore(mutableListOf()),
                RecordingAtomicOutbox(mutableListOf()),
            ),
            remote = FakeMessageRemoteDataSource(),
            owner = FakeLocalDataOwner("owner-a"),
            identity = TestOutgoingIdentity,
            lifecycle = RecordingOutgoingLifecycle(
                groupId = CONVERSATION_ID.encodeToByteArray(),
                credentialReview = true,
            ),
        )
        val plaintext = byteArrayOf(29, 30)

        assertEquals(
            MlsOutgoingCommitResult.CredentialChangeBlocked,
            sender.prepareAndCommit(outgoingRecord(), plaintext, "text"),
        )
        assertTrue(plaintext.all { it == 0.toByte() })
        assertEquals(0, native.prepareCalls)
    }

    @Test
    fun outgoingCandidateWithStaleEpochIsDiscardedBeforeTheAtomicWrite() = runTest {
        val exact = withExactEnvelope()
        val native = RecordingOutgoingAdapter(confirm = true).also {
            it.candidate = MlsNativeOutgoingCandidate(
                operationId = "operation-stale-epoch",
                serializedMessage = exact.copySerializedMessage(),
                authenticatedData = exact.copyAuthenticatedData(),
                epoch = exact.epoch - 1,
                serializedGroupState = exact.copySerializedGroupState(),
                preStateDigest = ByteArray(32) { 1 },
                postStateDigest = ByteArray(32) { 8 },
                contentDigest = exact.copySerializedMessageDigest(),
            )
        }
        val sender = MlsOutgoingMessageSender(
            native = native,
            atomicCommit = coordinator(
                RecordingTransactions(mutableListOf()),
                RecordingAtomicStore(mutableListOf()),
                RecordingAtomicOutbox(mutableListOf()),
            ),
            remote = FakeMessageRemoteDataSource(),
            owner = FakeLocalDataOwner("owner-a"),
            identity = TestOutgoingIdentity,
            lifecycle = RecordingOutgoingLifecycle(CONVERSATION_ID.encodeToByteArray()),
        )

        assertEquals(
            MlsOutgoingCommitResult.Refused,
            sender.prepareAndCommit(outgoingRecord(), byteArrayOf(27, 28), "text"),
        )
        assertEquals(1, native.prepareCalls)
        assertEquals(1, native.discardCalls)
    }

    @Test
    fun outgoingUncertainLocalCommitQuarantinesSenderWithoutDiscardingCandidate() = runTest {
        for (failure in listOf(IllegalStateException("lost response"), CancellationException("lost response"))) {
            val log = mutableListOf<String>()
            val transactions = RecordingTransactions(log).also { it.failureAfterWrite = failure }
            val outbox = RecordingAtomicOutbox(log)
            val exact = withExactEnvelope(clientId = "other-client")
            val native = RecordingOutgoingAdapter(confirm = true).also {
                it.candidate = exact.asCandidate("operation-uncertain")
            }
            val lifecycle = RecordingOutgoingLifecycle(CONVERSATION_ID.encodeToByteArray())
            val remote = FakeMessageRemoteDataSource().also { it.mlsSenderId = "owner-a" }
            val sender = MlsOutgoingMessageSender(
                native = native,
                atomicCommit = coordinator(transactions, RecordingAtomicStore(log), outbox),
                remote = remote,
                owner = FakeLocalDataOwner("owner-a"),
                identity = TestOutgoingIdentity,
                lifecycle = lifecycle,
            )
            val authorized = withExactEnvelope()
            assertIs<MlsOutgoingCommitResult.Committed>(
                sender.prepareAndCommit(outgoingRecord(authorized), byteArrayOf(3), "text"),
            )
            val record = outgoingRecord().let {
                it.copy(message = it.message.copy(clientId = ClientMessageId("other-client")))
            }
            val firstPlaintext = byteArrayOf(4, 5)
            if (failure is CancellationException) {
                try {
                    sender.prepareAndCommit(record, firstPlaintext, "text")
                    error("cancellation must propagate")
                } catch (_: CancellationException) {
                    // The fake persisted the outbox before losing the result.
                }
            } else {
                assertEquals(MlsOutgoingCommitResult.LocalCommitUnknown, sender.prepareAndCommit(record, firstPlaintext, "text"))
            }
            assertNotNull(outbox.record?.delivery?.mlsEnvelope)
            assertEquals(listOf("state", "outbox"), log)
            assertEquals(0, native.discardCalls)
            assertTrue(sender.isLocalCommitUncertain())
            assertTrue(firstPlaintext.all { it == 0.toByte() })
            val calls = lifecycle.calls
            val retryPlaintext = byteArrayOf(6)
            assertEquals(MlsOutgoingCommitResult.LocalCommitUnknown, sender.prepareAndCommit(record, retryPlaintext, "text"))
            assertTrue(retryPlaintext.all { it == 0.toByte() })
            assertEquals(1, native.prepareCalls)
            assertEquals(calls, lifecycle.calls)
            val submitFailure = try {
                sender.submit(CONVERSATION_ID, CLIENT_ID, authorized, "text", null)
                null
            } catch (failure: MessagePreparationException) {
                failure
            }
            assertNotNull(submitFailure)
            assertTrue(remote.sentMlsRequests.isEmpty())
        }
    }

    @Test
    fun outgoingExplicitLocalRefusalAlsoRetainsCandidateAndBlocksRetry() = runTest {
        val log = mutableListOf<String>()
        val native = RecordingOutgoingAdapter(confirm = true).also {
            it.candidate = withExactEnvelope().asCandidate("operation-refused")
        }
        val store = RecordingAtomicStore(log).also { it.refusedPart = MlsAtomicCommitPart.GroupState }
        val sender = MlsOutgoingMessageSender(
            native = native,
            atomicCommit = coordinator(RecordingTransactions(log), store, RecordingAtomicOutbox(log)),
            remote = FakeMessageRemoteDataSource(),
            owner = FakeLocalDataOwner("owner-a"),
            identity = TestOutgoingIdentity,
            lifecycle = RecordingOutgoingLifecycle(CONVERSATION_ID.encodeToByteArray()),
        )
        assertEquals(MlsOutgoingCommitResult.LocalCommitUnknown, sender.prepareAndCommit(outgoingRecord(), byteArrayOf(1), "text"))
        assertEquals(MlsOutgoingCommitResult.LocalCommitUnknown, sender.prepareAndCommit(outgoingRecord(), byteArrayOf(2), "text"))
        assertEquals(1, native.prepareCalls)
        assertEquals(0, native.discardCalls)
        assertTrue(sender.isLocalCommitUncertain())
    }

    private fun MlsOutboxEnvelope.asCandidate(operationId: String) = MlsNativeOutgoingCandidate(
        operationId = operationId,
        serializedMessage = copySerializedMessage(),
        authenticatedData = copyAuthenticatedData(),
        epoch = epoch,
        serializedGroupState = copySerializedGroupState(),
        preStateDigest = ByteArray(32) { 1 },
        postStateDigest = ByteArray(32) { 8 },
        contentDigest = copySerializedMessageDigest(),
    )

    @Test
    fun outgoingPreparationCopiesTheCandidateBeforeItsFfiBuffersAreCleared() = runTest {
        val exact = withExactEnvelope()
        val candidate = MlsNativeOutgoingCandidate(
            operationId = "operation-prepare",
            serializedMessage = exact.copySerializedMessage(),
            authenticatedData = exact.copyAuthenticatedData(),
            epoch = exact.epoch,
            serializedGroupState = exact.copySerializedGroupState(),
            preStateDigest = ByteArray(32) { 1 },
            postStateDigest = ByteArray(32) { 8 },
            contentDigest = exact.copySerializedMessageDigest(),
        )
        val native = RecordingOutgoingAdapter(confirm = true).also { it.candidate = candidate }
        val remote = FakeMessageRemoteDataSource().also { it.mlsSenderId = "owner-a" }
        val sender = MlsOutgoingMessageSender(
            native = native,
            atomicCommit = coordinator(
                RecordingTransactions(mutableListOf()),
                RecordingAtomicStore(mutableListOf()),
                RecordingAtomicOutbox(mutableListOf()),
            ),
            remote = remote,
            owner = FakeLocalDataOwner("owner-a"),
            identity = TestOutgoingIdentity,
            lifecycle = RecordingOutgoingLifecycle(CONVERSATION_ID.encodeToByteArray()),
        )
        val plaintext = byteArrayOf(17, 18)

        val result = sender.prepareAndCommit(outgoingRecord(), plaintext, "text")
        val committed = assertIs<MlsOutgoingCommitResult.Committed>(result)
        assertTrue(!sender.isLocalCommitUncertain())

        assertTrue(plaintext.all { it == 0.toByte() })
        assertTrue(candidate.serializedMessage.all { it == 0.toByte() })
        assertTrue(candidate.authenticatedData.all { it == 0.toByte() })
        assertTrue(candidate.serializedGroupState.all { it == 0.toByte() })
        assertTrue(committed.envelope.matches(
            exact.copyGroupId(),
            exact.epoch,
            exact.copySerializedMessage(),
            exact.copyAuthenticatedData(),
            expectedTransport = exact.transport,
            expectedSerializedGroupState = exact.copySerializedGroupState(),
        ))
        val tampered = MlsOutboxEnvelope(
            committed.envelope.copyGroupId(),
            committed.envelope.epoch,
            committed.envelope.copySerializedMessage(),
            committed.envelope.copyAuthenticatedData(),
            "tampered-transport",
            committed.envelope.clientMessageId,
            committed.envelope.copySerializedMessageDigest(),
            committed.envelope.copySerializedGroupState(),
        )
        val tamperedFailure = try {
            sender.submit(CONVERSATION_ID, CLIENT_ID, tampered, "text", null)
            null
        } catch (failure: MessagePreparationException) {
            failure
        }
        assertIs<MessagePreparationException>(tamperedFailure)
        assertIs<MlsOutgoingCommitResult.Committed>(
            sender.prepareAndCommit(outgoingRecord(committed.envelope), byteArrayOf(19), "text"),
        )
        sender.submit(CONVERSATION_ID, CLIENT_ID, committed.envelope, "text", null)
        assertEquals(exact.transport, remote.sentMlsRequests.single().transport)
    }

    @Test
    fun outgoingBindsNativeTransportAndAadToTheLifecycleOpaqueGroupId() = runTest {
        val opaqueGroupId = OPAQUE_GROUP_ID.copyOf()
        val exact = withExactEnvelope(opaqueGroupId)
        val native = RecordingOutgoingAdapter(confirm = true).also {
            it.candidate = MlsNativeOutgoingCandidate(
                operationId = "operation-opaque-group",
                serializedMessage = exact.copySerializedMessage(),
                authenticatedData = exact.copyAuthenticatedData(),
                epoch = exact.epoch,
                serializedGroupState = exact.copySerializedGroupState(),
                preStateDigest = ByteArray(32) { 1 },
                postStateDigest = ByteArray(32) { 8 },
                contentDigest = exact.copySerializedMessageDigest(),
            )
        }
        val lifecycle = RecordingOutgoingLifecycle(opaqueGroupId)
        val remote = FakeMessageRemoteDataSource().also { it.mlsSenderId = "owner-a" }
        val sender = MlsOutgoingMessageSender(
            native = native,
            atomicCommit = coordinator(
                RecordingTransactions(mutableListOf()),
                RecordingAtomicStore(mutableListOf()),
                RecordingAtomicOutbox(mutableListOf()),
            ),
            remote = remote,
            owner = FakeLocalDataOwner("owner-a"),
            identity = TestOutgoingIdentity,
            lifecycle = lifecycle,
        )

        val committed = assertIs<MlsOutgoingCommitResult.Committed>(
            sender.prepareAndCommit(outgoingRecord(), byteArrayOf(17, 18), "text"),
        )
        val preparedGroupId = assertNotNull(native.preparedGroupId)
        assertEquals(16, preparedGroupId.size)
        assertTrue(preparedGroupId.contentEquals(opaqueGroupId))
        assertEquals(1, lifecycle.calls)
        assertTrue(committed.envelope.copyGroupId().contentEquals(opaqueGroupId))

        val encoded = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
            .decode(committed.envelope.transport)
        val parsed = MlsTransportEnvelope.parse(
            encoded = encoded,
            authenticatedAccountId = UserId("owner-a"),
            expectedConversationId = ConversationId(CONVERSATION_ID),
        )
        val parsedGroupId = parsed.context.copyGroupId()
        val parsedAad = parsed.context.authenticatedData()
        assertTrue(parsedGroupId.contentEquals(opaqueGroupId))
        assertTrue(parsedAad.contentEquals(committed.envelope.copyAuthenticatedData()))
        parsedGroupId.fill(0)
        parsedAad.fill(0)
        encoded.fill(0)

        sender.submit(CONVERSATION_ID, CLIENT_ID, committed.envelope, "text", null)
        assertEquals(exact.transport, remote.sentMlsRequests.single().transport)
        assertTrue(native.confirmedGroupIds.single().contentEquals(opaqueGroupId))
    }

    @Test
    fun outgoingRestartConfirmsTheSameOpaqueGroupIdStoredByTheDurableEnvelope() = runTest {
        val exact = withExactEnvelope(OPAQUE_GROUP_ID)
        val native = RecordingOutgoingAdapter(confirm = true)
        val lifecycle = RecordingOutgoingLifecycle(OPAQUE_GROUP_ID)
        val sender = MlsOutgoingMessageSender(
            native = native,
            atomicCommit = coordinator(
                RecordingTransactions(mutableListOf()),
                RecordingAtomicStore(mutableListOf()),
            ),
            remote = FakeMessageRemoteDataSource(),
            owner = FakeLocalDataOwner("owner-a"),
            identity = TestOutgoingIdentity,
            lifecycle = lifecycle,
        )

        val result = sender.prepareAndCommit(outgoingRecord(exact), byteArrayOf(19), "text")

        assertIs<MlsOutgoingCommitResult.Committed>(result)
        assertEquals(1, lifecycle.calls)
        assertEquals(1, native.confirmCalls)
        assertTrue(native.confirmedGroupIds.single().contentEquals(OPAQUE_GROUP_ID))
    }

    @Test
    fun outgoingProviderPendingRetriesTheSameInMemoryCandidateOnlyForTheSameEnvelope() = runTest {
        val exact = withExactEnvelope()
        val native = RecordingOutgoingAdapter(confirm = false).also {
            it.candidate = MlsNativeOutgoingCandidate(
                operationId = "operation-pending",
                serializedMessage = exact.copySerializedMessage(),
                authenticatedData = exact.copyAuthenticatedData(),
                epoch = exact.epoch,
                serializedGroupState = exact.copySerializedGroupState(),
                preStateDigest = ByteArray(32) { 1 },
                postStateDigest = ByteArray(32) { 8 },
                contentDigest = exact.copySerializedMessageDigest(),
            )
            it.commitResult = false
        }
        val sender = MlsOutgoingMessageSender(
            native = native,
            atomicCommit = coordinator(
                RecordingTransactions(mutableListOf()),
                RecordingAtomicStore(mutableListOf()),
                RecordingAtomicOutbox(mutableListOf()),
            ),
            remote = FakeMessageRemoteDataSource(),
            owner = FakeLocalDataOwner("owner-a"),
            identity = TestOutgoingIdentity,
            lifecycle = RecordingOutgoingLifecycle(CONVERSATION_ID.encodeToByteArray()),
        )

        val pending = sender.prepareAndCommit(outgoingRecord(), byteArrayOf(8), "text")
        val pendingEnvelope = assertIs<MlsOutgoingCommitResult.ProviderPending>(pending).envelope
        val changedState = exact.copySerializedGroupState().also { it[33] = 7 }
        val changedEnvelope = MlsOutboxEnvelope(
            exact.copyGroupId(),
            exact.epoch,
            exact.copySerializedMessage(),
            exact.copyAuthenticatedData(),
            exact.transport,
            exact.clientMessageId,
            exact.copySerializedMessageDigest(),
            changedState,
        )
        val changed = sender.prepareAndCommit(outgoingRecord(changedEnvelope), byteArrayOf(9), "text")
        assertIs<MlsOutgoingCommitResult.ProviderPending>(changed)
        native.commitResult = true

        val retried = sender.prepareAndCommit(
            outgoingRecord(pendingEnvelope),
            byteArrayOf(9),
            "text",
        )

        assertIs<MlsOutgoingCommitResult.Committed>(retried)
        assertEquals(1, native.confirmCalls)
    }

    @Test
    fun outgoingRestartOnlyConfirmsAnExactStatusTwoFence() = runTest {
        val remote = FakeMessageRemoteDataSource().also { it.mlsSenderId = "owner-a" }
        val native = RecordingOutgoingAdapter(confirm = false)
        val exactEnvelope = withExactEnvelope()
        val sender = MlsOutgoingMessageSender(
            native = native,
            atomicCommit = coordinator(RecordingTransactions(mutableListOf()), RecordingAtomicStore(mutableListOf())),
            remote = remote,
            owner = FakeLocalDataOwner("owner-a"),
            identity = TestOutgoingIdentity,
            lifecycle = RecordingOutgoingLifecycle(CONVERSATION_ID.encodeToByteArray()),
        )
        val plaintext = byteArrayOf(42, 43)

        val pending = sender.prepareAndCommit(outgoingRecord(exactEnvelope), plaintext, "text")

        assertIs<MlsOutgoingCommitResult.ProviderPending>(pending)
        assertTrue(plaintext.all { it == 0.toByte() })
        assertEquals(1, native.confirmCalls)
        assertTrue(remote.sentMlsRequests.isEmpty())

        native.confirm = true
        val committed = sender.prepareAndCommit(outgoingRecord(exactEnvelope), byteArrayOf(1), "text")
        assertIs<MlsOutgoingCommitResult.Committed>(committed)
        val result = sender.submit(
            conversationId = CONVERSATION_ID,
            clientMessageId = CLIENT_ID,
            envelope = assertIs<MlsOutgoingCommitResult.Committed>(committed).envelope,
            kind = "text",
            replyToId = null,
        )
        assertEquals(exactEnvelope.transport, remote.sentMlsRequests.single().transport)
        assertEquals("client-mls", remote.sentClientIds.last())
        assertEquals("client-mls", result.clientId)
    }

    @Test
    fun previouslyIssuedSubmitCapabilityIsConsumedWhenVerdictPreflightRefusesOrThrows() = runTest {
        for (failure in listOf(false, true)) {
            val remote = FakeMessageRemoteDataSource().also { it.mlsSenderId = "owner-a" }
            val native = RecordingOutgoingAdapter(confirm = true)
            val exact = withExactEnvelope()
            val lifecycle = RecordingOutgoingLifecycle(CONVERSATION_ID.encodeToByteArray())
            val sender = MlsOutgoingMessageSender(
                native = native,
                atomicCommit = coordinator(RecordingTransactions(mutableListOf()), RecordingAtomicStore(mutableListOf())),
                remote = remote,
                owner = FakeLocalDataOwner("owner-a"),
                identity = TestOutgoingIdentity,
                lifecycle = lifecycle,
            )
            val prepared = assertIs<MlsOutgoingCommitResult.Committed>(
                sender.prepareAndCommit(outgoingRecord(exact), byteArrayOf(1), "text"),
            )
            if (failure) lifecycle.submitFailure = IllegalStateException("unreadable verdict") else lifecycle.submitAllowed = false
            assertFailsWith<MessagePreparationException> {
                sender.submit(CONVERSATION_ID, CLIENT_ID, prepared.envelope, "text", null, confirmBeforeSubmit = true)
            }
            assertEquals(1, lifecycle.submitChecks)
            assertTrue(remote.confirmedMlsRequests.isEmpty())
            assertTrue(remote.committedMlsConfirmations.isEmpty())
            assertTrue(remote.sentMlsRequests.isEmpty())
            lifecycle.submitFailure = null
            lifecycle.submitAllowed = true
            assertFailsWith<MessagePreparationException> {
                sender.submit(CONVERSATION_ID, CLIENT_ID, prepared.envelope, "text", null)
            }
            assertEquals(1, lifecycle.submitChecks) // capability was consumed
            assertTrue(remote.sentMlsRequests.isEmpty())
            // The durable exact envelope can later go through the normal preparation/recovery route.
            assertIs<MlsOutgoingCommitResult.Committed>(sender.prepareAndCommit(outgoingRecord(exact), byteArrayOf(2), "text"))
        }
    }

    @Test
    fun submitVerdictCancellationPropagatesAndConsumesCapability() = runTest {
        val remote = FakeMessageRemoteDataSource().also { it.mlsSenderId = "owner-a" }
        val exact = withExactEnvelope()
        val lifecycle = RecordingOutgoingLifecycle(CONVERSATION_ID.encodeToByteArray())
        val sender = MlsOutgoingMessageSender(
            native = RecordingOutgoingAdapter(confirm = true),
            atomicCommit = coordinator(RecordingTransactions(mutableListOf()), RecordingAtomicStore(mutableListOf())),
            remote = remote,
            owner = FakeLocalDataOwner("owner-a"),
            identity = TestOutgoingIdentity,
            lifecycle = lifecycle,
        )
        val prepared = assertIs<MlsOutgoingCommitResult.Committed>(
            sender.prepareAndCommit(outgoingRecord(exact), byteArrayOf(1), "text"),
        )
        lifecycle.submitFailure = CancellationException("verdict cancelled")
        assertFailsWith<CancellationException> { sender.submit(CONVERSATION_ID, CLIENT_ID, prepared.envelope, "text", null) }
        lifecycle.submitFailure = null
        assertFailsWith<MessagePreparationException> { sender.submit(CONVERSATION_ID, CLIENT_ID, prepared.envelope, "text", null) }
        assertEquals(1, lifecycle.submitChecks)
        assertTrue(remote.confirmedMlsRequests.isEmpty())
        assertTrue(remote.committedMlsConfirmations.isEmpty())
        assertTrue(remote.sentMlsRequests.isEmpty())
    }

    @Test
    fun anUnknownMlsResponseStopsRetryAndTheNextAttemptConfirmsBeforeReusingExactTransport() = runTest {
        val remote = FakeMessageRemoteDataSource().also { it.mlsSenderId = "owner-a" }
        val native = RecordingOutgoingAdapter(confirm = true)
        val exactEnvelope = withExactEnvelope()
        val sender = MlsOutgoingMessageSender(
            native = native,
            atomicCommit = coordinator(RecordingTransactions(mutableListOf()), RecordingAtomicStore(mutableListOf())),
            remote = remote,
            owner = FakeLocalDataOwner("owner-a"),
            identity = TestOutgoingIdentity,
            lifecycle = RecordingOutgoingLifecycle(CONVERSATION_ID.encodeToByteArray()),
        )

        val first = assertIs<MlsOutgoingCommitResult.Committed>(
            sender.prepareAndCommit(outgoingRecord(exactEnvelope), byteArrayOf(1), "text"),
        )
        remote.sendError = IllegalStateException("lost response")
        val unknown = try {
            sender.submit(CONVERSATION_ID, CLIENT_ID, first.envelope, "text", null)
            null
        } catch (error: Throwable) {
            error
        }
        assertIs<DeliveryUnknownException>(unknown)
        assertEquals(1, remote.confirmedMlsRequests.size)

        // The one-shot capability is consumed on an uncertain send. A direct second submit
        // cannot bypass the recovery path and therefore cannot resend without exact confirmation.
        val bypass = try {
            sender.submit(CONVERSATION_ID, CLIENT_ID, first.envelope, "text", null)
            null
        } catch (error: Throwable) {
            error
        }
        assertIs<MessagePreparationException>(bypass)
        assertEquals(0, remote.sentMlsRequests.size)

        remote.sendError = null
        val resumed = assertIs<MlsOutgoingCommitResult.Committed>(
            sender.prepareAndCommit(outgoingRecord(exactEnvelope), byteArrayOf(2), "text"),
        )
        val result = sender.submit(
            CONVERSATION_ID,
            CLIENT_ID,
            resumed.envelope,
            "text",
            null,
            confirmBeforeSubmit = true,
        )

        assertEquals(2, remote.confirmedMlsRequests.size)
        val confirmationRequest = remote.confirmedMlsRequests.last()
        assertEquals(exactEnvelope.transport, confirmationRequest.transport)
        assertEquals(exactEnvelope.epoch, confirmationRequest.epoch)
        assertEquals(exactEnvelope.clientMessageId, result.clientId)
        assertEquals(exactEnvelope.transport, remote.sentMlsRequests.single().transport)
        assertEquals(0, native.prepareCalls, "recovery must not re-encrypt at a new epoch")
    }

    @Test
    fun outgoingRestartRejectsAChangedDurableTransportBeforeTheProviderFence() = runTest {
        val native = RecordingOutgoingAdapter(confirm = true)
        val sender = MlsOutgoingMessageSender(
            native = native,
            atomicCommit = coordinator(RecordingTransactions(mutableListOf()), RecordingAtomicStore(mutableListOf())),
            remote = FakeMessageRemoteDataSource(),
            owner = FakeLocalDataOwner("owner-a"),
            identity = TestOutgoingIdentity,
            lifecycle = RecordingOutgoingLifecycle(CONVERSATION_ID.encodeToByteArray()),
        )

        val exact = withExactEnvelope()
        val tampered = MlsOutboxEnvelope(
            exact.copyGroupId(),
            exact.epoch,
            exact.copySerializedMessage(),
            exact.copyAuthenticatedData(),
            "tampered-transport",
            exact.clientMessageId,
            exact.copySerializedMessageDigest(),
            exact.copySerializedGroupState(),
        )
        val result = sender.prepareAndCommit(
            outgoingRecord(tampered),
            byteArrayOf(4),
            "text",
        )

        assertIs<MlsOutgoingCommitResult.ProviderPending>(result)
        assertEquals(0, native.confirmCalls)
    }

    @Test
    fun outgoingAtomicCommitRejectsAStoredDigestThatDoesNotMatchSerializedBytes() = runTest {
        val result = coordinator(
            RecordingTransactions(mutableListOf()),
            RecordingAtomicStore(mutableListOf()),
        ).commitOutgoing(
            outgoingRequest(serializedMessageDigest = ByteArray(32) { 42 }),
            outgoingRecord(),
        )

        assertEquals(MlsAtomicCommitResult.Refused(MlsAtomicCommitRefusal.InvalidInput), result)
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

    private fun outgoingRequest(
        message: ByteArray = MLS_MESSAGE,
        serializedMessageDigest: ByteArray = MlsTransportEnvelope.serializedMessageDigest(message),
    ) = MlsAtomicOutgoingRequest(
        localDeviceId = "device-a",
        groupId = GROUP_ID,
        serializedGroupState = MlsSerializedGroupState(MLS_STATE),
        conversationId = CONVERSATION_ID,
        clientMessageId = CLIENT_ID,
        epoch = 9L,
        serializedMessage = message,
        authenticatedData = MLS_AAD,
        transport = "transport",
        serializedMessageDigest = serializedMessageDigest,
    )

    private fun outgoingRecord(envelope: MlsOutboxEnvelope? = null) = OutboxRecord(
        message = OutgoingMessage(
            clientId = ClientMessageId(CLIENT_ID),
            conversationId = ConversationId(CONVERSATION_ID),
            content = MessageContent.Text("the plaintext stays behind the outbox seal"),
            createdAt = Instant.fromEpochSeconds(1),
            status = OutgoingMessageStatus.Sending,
        ),
        delivery = Delivery(
            draft = MessageDraft.Text("the plaintext stays behind the outbox seal"),
            mlsEnvelope = envelope,
        ),
    )

    private fun withExactEnvelope(
        groupId: ByteArray = CONVERSATION_ID.encodeToByteArray(),
        clientId: String = CLIENT_ID,
    ): MlsOutboxEnvelope {
        val context = MlsTransportContext(
            accountId = UserId("owner-a"),
            conversationId = ConversationId(CONVERSATION_ID),
            groupId = groupId,
            senderDeviceId = "device-a",
            clientMessageId = clientId,
            epoch = 9L,
        )
        val transportEnvelope = MlsTransportEnvelope(context, MlsProtocolBytes(MLS_MESSAGE))
        val transport = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(transportEnvelope.encode())
        return MlsOutboxEnvelope(
            groupId,
            9L,
            MLS_MESSAGE,
            transportEnvelope.authenticatedData(),
            transport,
            clientId,
            MlsTransportEnvelope.serializedMessageDigest(MLS_MESSAGE),
            MLS_STATE,
        )
    }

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
        val MLS_STATE = byteArrayOf(1, 2) + ByteArray(32) { 8 }
        val OPAQUE_GROUP_ID = byteArrayOf(
            0xB4.toByte(), 0x9E.toByte(), 0xBA.toByte(), 0xB6.toByte(),
            0x32.toByte(), 0x76.toByte(), 0x4E.toByte(), 0xA2.toByte(),
            0x2A.toByte(), 0xE6.toByte(), 0x31.toByte(), 0xAC.toByte(),
            0x6A.toByte(), 0xCE.toByte(), 0x9E.toByte(), 0xF3.toByte(),
        )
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
    var failureAfterWrite: Throwable? = null

    override suspend fun <R> write(block: suspend () -> R): R {
        writes++
        val before = log.toList()
        val result = try {
            block()
        } catch (failure: Throwable) {
            log.clear()
            log += before
            throw failure
        }
        // Models a transaction which committed but whose acknowledgment was lost.
        failureAfterWrite?.let { throw it }
        return result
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

private class RecordingOutgoingLifecycle(
    private val groupId: ByteArray,
    private val credentialReview: Boolean = false,
) : MlsOutgoingLifecycle {
    var calls: Int = 0
    var submitAllowed: Boolean = true
    var submitFailure: Throwable? = null
    var submitChecks: Int = 0

    override suspend fun maySubmitPreparedMessage(conversationId: String, accountId: String, deviceId: String): Boolean {
        submitChecks++
        submitFailure?.let { throw it }
        return submitAllowed
    }

    override suspend fun ensureConversation(conversationId: String): MlsOutgoingConversation {
        calls++
        return MlsOutgoingConversation(
            groupId = groupId,
            checkpoint = MlsCommittedLeafSetCheckpoint(
                epoch = 9L,
                leaves = listOf(
                    MlsCommittedLeaf(
                        accountId = "owner-a",
                        deviceId = "device-a",
                        keyVersion = 1,
                        signingKeyFingerprint = "test-fingerprint",
                    ),
                ),
                credentialReviewDeviceIds = if (credentialReview) setOf("device-a") else emptySet(),
            ),
        )
    }
}

private class RecordingOutgoingAdapter(
    var confirm: Boolean,
) : MlsNativeOutgoingAdapter {
    override val enabled: Boolean = true
    var prepareCalls: Int = 0
    var confirmCalls: Int = 0
    var commitResult: Boolean = true
    var discardCalls: Int = 0
    var candidate: MlsNativeOutgoingCandidate? = null
    var preparedGroupId: ByteArray? = null
    val confirmedGroupIds = mutableListOf<ByteArray>()

    override suspend fun prepare(
        accountId: String,
        conversationId: String,
        localDeviceId: String,
        clientMessageId: String,
        groupId: ByteArray,
        plaintext: ByteArray,
    ): MlsNativeOutgoingCandidate? {
        prepareCalls++
        preparedGroupId = groupId.copyOf()
        return candidate
    }

    override suspend fun commit(operationId: String): Boolean = commitResult

    override suspend fun confirmCommitted(groupId: ByteArray, serializedGroupState: ByteArray): Boolean {
        confirmCalls++
        confirmedGroupIds += groupId.copyOf()
        return confirm
    }

    override suspend fun discard(operationId: String): Boolean {
        discardCalls++
        return true
    }
}

private object TestOutgoingIdentity : DeviceIdentity {
    override fun deviceInfo(): LocalDeviceInfo = LocalDeviceInfo(
        deviceId = "device-a",
        deviceName = "test-device",
        platform = DevicePlatform.ANDROID,
    )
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
