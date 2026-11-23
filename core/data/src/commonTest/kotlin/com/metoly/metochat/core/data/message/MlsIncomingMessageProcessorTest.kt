@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.crypto.MlsProtocolBytes
import com.metoly.metochat.core.crypto.MlsTransportContext
import com.metoly.metochat.core.crypto.MlsTransportEnvelope
import com.metoly.metochat.core.data.e2ee.MlsForkHold
import com.metoly.metochat.core.data.e2ee.MlsIncomingLifecycle
import com.metoly.metochat.core.data.e2ee.MlsIncomingReceiveResult
import com.metoly.metochat.core.data.e2ee.MlsAtomicCommitPart
import com.metoly.metochat.core.data.e2ee.MlsAtomicCommitRefusal
import com.metoly.metochat.core.data.e2ee.MlsAtomicCommitWriteRefusal
import com.metoly.metochat.core.data.e2ee.MlsLeafEpochReach
import com.metoly.metochat.core.data.e2ee.MlsLeafProcessingEvent
import com.metoly.metochat.core.data.e2ee.MlsLeafProcessingStatus
import com.metoly.metochat.core.data.e2ee.MlsNativeApplicationReceiver
import com.metoly.metochat.core.data.e2ee.RoomMlsLeafProcessingStore
import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.fake.FakeMetadataDao
import com.metoly.metochat.core.data.user.DeviceIdentity
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.SealedContent
import com.metoly.metochat.core.model.user.DevicePlatform
import com.metoly.metochat.core.model.user.LocalDeviceInfo
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.message.dto.MessageDto
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest

class MlsIncomingMessageProcessorTest {

    @Test
    fun authenticatedCrossAccountTransportUsesTheRowSenderAndReleasesDecodedContent() = runTest {
        val context = SealedContent.Context(conversationId = CONVERSATION, clientId = CLIENT)
        val plaintext = SealedContent.encode(MessageContent.Text("from MLS"), context)
        val envelope = MlsTransportEnvelope(
            context = MlsTransportContext(
                accountId = UserId(OWNER),
                conversationId = ConversationId(CONVERSATION),
                groupId = byteArrayOf(0, 4, 9),
                senderDeviceId = "sender-device",
                clientMessageId = CLIENT,
                epoch = 0L,
            ),
            message = MlsProtocolBytes(byteArrayOf(7, 8, 9)),
        )
        val encoded = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(envelope.encode())
        val receiver = RecordingReceiver(plaintext)
        val processor = DefaultMlsIncomingMessageProcessor(
            receiver = receiver,
            // The envelope binds the authenticated sender account, while this installation belongs
            // to a different recipient account. Parsing must use the server-authenticated row sender,
            // not the local receiver owner.
            owner = FakeLocalDataOwner(RECIPIENT),
            identity = TestIdentity,
            lifecycle = AcceptingMlsIncomingLifecycle,
        )

        val message = processor.process(dto(encoded), existing = null)

        assertEquals(MessageContent.Text("from MLS"), message.content)
        assertEquals("device-a", receiver.localDeviceId)
        assertTrue(receiver.groupId.contentEquals(byteArrayOf(0, 4, 9)))
        assertEquals(MESSAGE_ID, receiver.canonicalId)
        assertEquals("text", receiver.eventKind)
    }

    @Test
    fun serializedMessageDigestMismatchNeverReleasesMlsContent() = runTest {
        val envelope = MlsTransportEnvelope(
            context = MlsTransportContext(
                accountId = UserId(OWNER),
                conversationId = ConversationId(CONVERSATION),
                groupId = byteArrayOf(0, 4, 9),
                senderDeviceId = "sender-device",
                clientMessageId = CLIENT,
                epoch = 0L,
            ),
            message = MlsProtocolBytes(byteArrayOf(7, 8, 9)),
        )
        val transport = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(envelope.encode())
        val processor = DefaultMlsIncomingMessageProcessor(
            receiver = RecordingReceiver(byteArrayOf()),
            owner = FakeLocalDataOwner(OWNER),
            identity = TestIdentity,
        )

        val message = processor.process(
            dto(transport).copy(mlsMessageDigest = "A".repeat(43)),
            existing = null,
        )

        // P03-047: the row stays sealed. Rewriting it to "needs a newer version" would both say the
        // wrong thing and persist it, so a leaf that could open the message later never gets the chance.
        assertIs<MessageContent.Encrypted>(message.content)
    }

    @Test
    fun malformedMlsTransportNeverFallsBackToLegacyPlaintext() = runTest {
        val processor = DefaultMlsIncomingMessageProcessor(
            receiver = RecordingReceiver(byteArrayOf()),
            owner = FakeLocalDataOwner(OWNER),
            identity = TestIdentity,
        )

        val message = processor.process(dto("not-a-transport"), existing = null)

        assertIs<MessageContent.Encrypted>(message.content)
    }

    @Test
    fun aTransportThisBuildCannotParseIsTheOnlyUpgradeRefusal() = runTest {
        val envelope = MlsTransportEnvelope(
            context = MlsTransportContext(
                accountId = UserId(OWNER),
                conversationId = ConversationId(CONVERSATION),
                groupId = byteArrayOf(0, 4, 9),
                senderDeviceId = "sender-device",
                clientMessageId = CLIENT,
                epoch = 0L,
            ),
            message = MlsProtocolBytes(byteArrayOf(7, 8, 9)),
        )
        // The envelope's own version byte, raised past what this build parses.
        val bytes = envelope.encode()
        bytes[ENVELOPE_VERSION_OFFSET] = (bytes[ENVELOPE_VERSION_OFFSET].toInt() + 1).toByte()
        val transport = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(bytes)
        val processor = DefaultMlsIncomingMessageProcessor(
            receiver = RecordingReceiver(byteArrayOf()),
            owner = FakeLocalDataOwner(OWNER),
            identity = TestIdentity,
            lifecycle = AcceptingMlsIncomingLifecycle,
        )

        val message = processor.process(dto(transport), existing = null)

        // A format this build genuinely cannot read is the one case that may say "newer version".
        assertEquals(MessageContent.Unsupported, message.content)
    }

    @Test
    fun aMessageFromBeforeThisLeafJoinedStaysSealedAndSaysSoToTheLedger() = runTest {
        val context = MlsTransportContext(
            accountId = UserId(OWNER),
            conversationId = ConversationId(CONVERSATION),
            groupId = byteArrayOf(0, 4, 9),
            senderDeviceId = "sender-device",
            clientMessageId = CLIENT,
            epoch = PRE_JOIN_EPOCH,
        )
        val envelope = MlsTransportEnvelope(
            context = context,
            message = MlsProtocolBytes(byteArrayOf(7, 8, 9)),
        )
        val transport = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(envelope.encode())
        val digest = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(envelope.copySerializedMessageDigest())
        val metadata = FakeMetadataDao()
        val leafProcessing = RoomMlsLeafProcessingStore(metadata) { OWNER }
        // This installation joined at a later epoch than the row it is now being handed.
        leafProcessing.record(
            MlsLeafProcessingEvent.Joined(
                deviceId = "device-a",
                conversationId = CONVERSATION,
                epoch = JOINED_EPOCH,
            ),
        )
        val processor = DefaultMlsIncomingMessageProcessor(
            receiver = RefusingReceiver(),
            owner = FakeLocalDataOwner(OWNER),
            identity = TestIdentity,
            lifecycle = AcceptingMlsIncomingLifecycle,
            leafProcessing = leafProcessing,
        )

        val message = processor.process(
            dto(transport).copy(mlsEpoch = PRE_JOIN_EPOCH, mlsMessageDigest = digest),
            existing = null,
        )

        assertIs<MessageContent.Encrypted>(message.content)
        assertEquals(MlsLeafEpochReach.BeforeThisLeafJoined, leafProcessing.reachFor(CONVERSATION, PRE_JOIN_EPOCH))
        val recorded = leafProcessing.status("device-a")
        assertIs<MlsLeafProcessingStatus.Available>(recorded)
        val entry = requireNotNull(recorded.record?.conversationFor(CONVERSATION)) {
            "The refusal must reach the leaf ledger"
        }
        assertEquals(1, entry.refusedMessages)
        assertEquals(0, entry.processedMessages)
    }

    @Test
    fun aReleasedMessageAdvancesTheLedgerOfTheLeafThatOpenedIt() = runTest {
        val plaintext = SealedContent.encode(
            MessageContent.Text("from MLS"),
            SealedContent.Context(conversationId = CONVERSATION, clientId = CLIENT),
        )
        val context = MlsTransportContext(
            accountId = UserId(OWNER),
            conversationId = ConversationId(CONVERSATION),
            groupId = byteArrayOf(0, 4, 9),
            senderDeviceId = "sender-device",
            clientMessageId = CLIENT,
            epoch = PROCESSED_EPOCH,
        )
        val envelope = MlsTransportEnvelope(context = context, message = MlsProtocolBytes(byteArrayOf(7, 8, 9)))
        val transport = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(envelope.encode())
        val digest = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(envelope.copySerializedMessageDigest())
        val leafProcessing = RoomMlsLeafProcessingStore(FakeMetadataDao()) { OWNER }
        val processor = DefaultMlsIncomingMessageProcessor(
            receiver = RecordingReceiver(plaintext),
            owner = FakeLocalDataOwner(OWNER),
            identity = TestIdentity,
            lifecycle = AcceptingMlsIncomingLifecycle,
            leafProcessing = leafProcessing,
        )

        val message = processor.process(
            dto(transport).copy(mlsEpoch = PROCESSED_EPOCH, mlsMessageDigest = digest),
            existing = null,
        )

        assertEquals(MessageContent.Text("from MLS"), message.content)
        assertEquals(
            MlsLeafEpochReach.Reachable,
            leafProcessing.reachFor(CONVERSATION, PROCESSED_EPOCH),
        )
        val entry = requireNotNull(
            (leafProcessing.status("device-a") as MlsLeafProcessingStatus.Available).record?.conversationFor(CONVERSATION),
        ) { "The opened epoch must reach the leaf ledger" }
        assertEquals(PROCESSED_EPOCH, entry.lastProcessedEpoch)
        assertEquals(1, entry.processedMessages)
        assertEquals(0, entry.refusedMessages)
    }

    @Test
    fun aRowHeldByARecordedForkStaysSealedAndIsReportedUnderItsOwnReason() = runTest {
        val leafProcessing = RoomMlsLeafProcessingStore(FakeMetadataDao()) { OWNER }
        leafProcessing.record(MlsLeafProcessingEvent.Joined("device-a", CONVERSATION, JOINED_EPOCH))
        val receiver = CountingReceiver()
        val lifecycle = BlockedLifecycle(MlsForkHold.Suspected)
        val processor = DefaultMlsIncomingMessageProcessor(
            receiver = receiver,
            owner = FakeLocalDataOwner(OWNER),
            identity = TestIdentity,
            lifecycle = lifecycle,
            leafProcessing = leafProcessing,
        )

        val message = processor.process(dto("opaque-transport").copy(mlsEpoch = JOINED_EPOCH), existing = null)

        assertIs<MessageContent.Encrypted>(message.content)
        assertEquals(0, receiver.calls, "a held row is never handed to native")
        assertEquals(listOf(CONVERSATION), lifecycle.holdQueries)
        val entry = requireNotNull(
            (leafProcessing.status("device-a") as MlsLeafProcessingStatus.Available).record?.conversationFor(CONVERSATION),
        )
        assertEquals(1, entry.refusedMessages)
    }

    @Test
    fun aTransientCatchUpFailureStaysUnlabelled() = runTest {
        val leafProcessing = RoomMlsLeafProcessingStore(FakeMetadataDao()) { OWNER }
        leafProcessing.record(MlsLeafProcessingEvent.Joined("device-a", CONVERSATION, JOINED_EPOCH))
        val processor = DefaultMlsIncomingMessageProcessor(
            receiver = CountingReceiver(),
            owner = FakeLocalDataOwner(OWNER),
            identity = TestIdentity,
            lifecycle = BlockedLifecycle(MlsForkHold.None),
            leafProcessing = leafProcessing,
        )

        val message = processor.process(dto("opaque-transport").copy(mlsEpoch = JOINED_EPOCH), existing = null)

        assertIs<MessageContent.Encrypted>(message.content)
        val entry = requireNotNull(
            (leafProcessing.status("device-a") as MlsLeafProcessingStatus.Available).record?.conversationFor(CONVERSATION),
        )
        assertEquals(0, entry.refusedMessages, "an ordinary late catch-up must not read as a refusal")
    }

    @Test
    fun aHeldRowKeepsContentThisDeviceAlreadyReleased() = runTest {
        val processor = DefaultMlsIncomingMessageProcessor(
            receiver = CountingReceiver(),
            owner = FakeLocalDataOwner(OWNER),
            identity = TestIdentity,
            lifecycle = BlockedLifecycle(MlsForkHold.Suspected),
        )
        val earlier = processor.process(dto("opaque-transport"), existing = null)
            .copy(content = MessageContent.Text("already read"))

        val message = processor.process(dto("opaque-transport"), existing = earlier)

        assertEquals(MessageContent.Text("already read"), message.content)
    }

    private fun dto(transport: String) = MessageDto(
        id = MESSAGE_ID,
        conversationId = CONVERSATION,
        senderId = OWNER,
        clientId = CLIENT,
        kind = "text",
        isEncrypted = true,
        mlsTransport = transport,
        mlsGroupId = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
            .encode(byteArrayOf(0, 4, 9)),
        mlsEpoch = 0L,
        mlsMessageDigest = "ZqZ1cVH47lXbEncWx-Pc4L6AdLZOIO2lQuXB5GypxB4",
        createdAt = Instant.fromEpochSeconds(1),
    )

    private companion object {
        const val OWNER = "owner"
        const val RECIPIENT = "recipient"
        const val CONVERSATION = "conversation"
        const val CLIENT = "client"
        const val MESSAGE_ID = "message-id"

        /** The version byte sits right after the `MTCM` magic in the serialized envelope. */
        const val ENVELOPE_VERSION_OFFSET = 4
        const val PRE_JOIN_EPOCH = 4L
        const val JOINED_EPOCH = 9L
        const val PROCESSED_EPOCH = 6L
    }
}

private object TestIdentity : DeviceIdentity {
    override fun deviceInfo(): LocalDeviceInfo = LocalDeviceInfo(
        deviceId = "device-a",
        deviceName = "test",
        platform = DevicePlatform.ANDROID,
    )
}

private object AcceptingMlsIncomingLifecycle : MlsIncomingLifecycle {
    override suspend fun synchronizeAcceptedEvents(conversationId: String): Boolean = true
}

/** Catch-up refuses; [hold] says whether the refusal is the recorded fork or an ordinary delay. */
private class BlockedLifecycle(private val hold: MlsForkHold) : MlsIncomingLifecycle {
    val holdQueries = mutableListOf<String>()
    override suspend fun synchronizeAcceptedEvents(conversationId: String): Boolean = false
    override suspend fun forkHold(conversationId: String): MlsForkHold {
        holdQueries += conversationId
        return hold
    }
}

private class CountingReceiver : MlsNativeApplicationReceiver {
    var calls = 0
    override suspend fun <T> processNativeApplication(
        localDeviceId: String,
        groupId: ByteArray,
        conversationId: String,
        canonicalId: String,
        eventKind: String,
        serializedMessage: ByteArray,
        expectedEpoch: Long?,
        expectedAuthenticatedData: ByteArray?,
        release: suspend (ByteArray) -> T,
    ): MlsIncomingReceiveResult<T> {
        calls++
        return MlsIncomingReceiveResult.RecoveryNotReady
    }
}

private class RecordingReceiver(
    private val plaintext: ByteArray,
) : MlsNativeApplicationReceiver {
    lateinit var localDeviceId: String
    lateinit var groupId: ByteArray
    lateinit var canonicalId: String
    lateinit var eventKind: String

    override suspend fun <T> processNativeApplication(
        localDeviceId: String,
        groupId: ByteArray,
        conversationId: String,
        canonicalId: String,
        eventKind: String,
        serializedMessage: ByteArray,
        expectedEpoch: Long?,
        expectedAuthenticatedData: ByteArray?,
        release: suspend (ByteArray) -> T,
    ): MlsIncomingReceiveResult<T> {
        this.localDeviceId = localDeviceId
        this.groupId = groupId.copyOf()
        this.canonicalId = canonicalId
        this.eventKind = eventKind
        return MlsIncomingReceiveResult.Released(release(plaintext.copyOf()))
    }
}

/** A staged receive that refuses: no plaintext release, no state advancement. */
private class RefusingReceiver : MlsNativeApplicationReceiver {
    override suspend fun <T> processNativeApplication(
        localDeviceId: String,
        groupId: ByteArray,
        conversationId: String,
        canonicalId: String,
        eventKind: String,
        serializedMessage: ByteArray,
        expectedEpoch: Long?,
        expectedAuthenticatedData: ByteArray?,
        release: suspend (ByteArray) -> T,
    ): MlsIncomingReceiveResult<T> = MlsIncomingReceiveResult.Refused(
        MlsAtomicCommitRefusal.Write(
            MlsAtomicCommitPart.GroupState,
            MlsAtomicCommitWriteRefusal.Unavailable,
        ),
    )
}
