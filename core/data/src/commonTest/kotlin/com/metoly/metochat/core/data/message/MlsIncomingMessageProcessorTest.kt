@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.crypto.MlsProtocolBytes
import com.metoly.metochat.core.crypto.MlsTransportContext
import com.metoly.metochat.core.crypto.MlsTransportEnvelope
import com.metoly.metochat.core.data.e2ee.MlsIncomingLifecycle
import com.metoly.metochat.core.data.e2ee.MlsIncomingReceiveResult
import com.metoly.metochat.core.data.e2ee.MlsNativeApplicationReceiver
import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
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

        assertEquals(MessageContent.Unsupported, message.content)
    }

    @Test
    fun malformedMlsTransportNeverFallsBackToLegacyPlaintext() = runTest {
        val processor = DefaultMlsIncomingMessageProcessor(
            receiver = RecordingReceiver(byteArrayOf()),
            owner = FakeLocalDataOwner(OWNER),
            identity = TestIdentity,
        )

        val message = processor.process(dto("not-a-transport"), existing = null)

        assertEquals(MessageContent.Unsupported, message.content)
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
