@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.crypto

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.user.UserId
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals

public class MlsTransportEnvelopeTest {
    private val context = MlsTransportContext(
        accountId = UserId("account-A"),
        conversationId = ConversationId("conv-A"),
        groupId = byteArrayOf(0x00, 0x7f, 0xff.toByte()),
        senderDeviceId = "device-7",
        clientMessageId = "client-9",
        epoch = 7L,
    )

    @Test
    public fun versionedEnvelopePreservesOpaqueMessageBytesAndRoutingFields() {
        val message = byteArrayOf(0x00, 0x80.toByte(), 0xff.toByte(), 0x01)
        val envelope = MlsTransportEnvelope(context, MlsProtocolBytes(message))

        val encoded = envelope.encode()
        assertContentEquals(
            byteArrayOf(0x4d, 0x54, 0x43, 0x4d, 0x02, 0x00, 0x01) +
                field("conv-A") +
                field(byteArrayOf(0x00, 0x7f, 0xff.toByte())) +
                field("device-7") +
                field("client-9") +
                field(byteArrayOf(0, 0, 0, 0, 0, 0, 0, 7)) +
                field(message),
            encoded,
        )
        assertContentEquals(message, envelope.copyMessage().copyBytes())
        assertContentEquals(context.authenticatedData(), envelope.authenticatedData())
        assertContentEquals(
            byteArrayOf(
                0xcf.toByte(), 0xe2.toByte(), 0xa5.toByte(), 0x7f, 0xb2.toByte(), 0x5c, 0xf3.toByte(), 0x77,
                0x2b, 0x5a, 0xc4.toByte(), 0x99.toByte(), 0xea.toByte(), 0x03, 0xca.toByte(), 0xba.toByte(),
                0x2f, 0x06, 0x6a, 0x39, 0x6b, 0x1e, 0x52, 0xd3.toByte(), 0x74, 0x3f, 0x8a.toByte(),
                0x20, 0x5d, 0xe4.toByte(), 0x1f, 0x19,
            ),
            envelope.copySerializedMessageDigest(),
        )
    }

    @Test
    public fun parserRoundTripsEnvelopeWithoutChangingProtocolBytesOrAad() {
        val original = MlsTransportEnvelope(context, MlsProtocolBytes(byteArrayOf(0, 1, 0xff.toByte())))
        val parsed = parse(original.encode())

        assertEquals(context, parsed.context)
        assertContentEquals(original.copyMessage().copyBytes(), parsed.copyMessage().copyBytes())
        assertContentEquals(original.authenticatedData(), parsed.authenticatedData())
    }

    @Test
    public fun receiverAccountIsSuppliedLocallyAndWrongConversationIsRefused() {
        val original = MlsTransportEnvelope(context, MlsProtocolBytes(byteArrayOf(1, 2, 3)))
        val encoded = original.encode()
        val otherAccount = MlsTransportEnvelope.parse(
            encoded,
            UserId("account-B"),
            context.conversationId,
        )

        assertNotEquals(original.authenticatedData().toList(), otherAccount.authenticatedData().toList())
        assertFailure(MlsTransportEnvelopeFailure.WrongConversation) {
            MlsTransportEnvelope.parse(encoded, context.accountId, ConversationId("conv-B"))
        }
        assertFailure(MlsTransportEnvelopeFailure.WrongEpoch) {
            MlsTransportEnvelope.parse(encoded, context.accountId, context.conversationId, expectedEpoch = 8L)
        }
    }

    @Test
    public fun parserRejectsTruncationAndTrailingDataBeforeReturningAnEnvelope() {
        val encoded = MlsTransportEnvelope(context, MlsProtocolBytes(byteArrayOf(1, 2, 3))).encode()

        for (size in 0 until encoded.size) {
            assertFailure(MlsTransportEnvelopeFailure.Malformed) {
                parse(encoded.copyOf(size))
            }
        }
        assertFailure(MlsTransportEnvelopeFailure.Malformed) {
            parse(encoded + byteArrayOf(0))
        }
    }

    @Test
    public fun parserRejectsUnknownVersionSuiteAndInvalidUtf8WithoutFallback() {
        val encoded = MlsTransportEnvelope(context, MlsProtocolBytes(byteArrayOf(1))).encode()
        val unknownVersion = encoded.copyOf().also { it[4] = 3 }
        val unknownSuite = encoded.copyOf().also { it[6] = 2 }
        val invalidUtf8 = encoded.copyOf().also { it[11] = 0xff.toByte() }

        assertFailure(MlsTransportEnvelopeFailure.UnsupportedVersion) {
            parse(unknownVersion)
        }
        assertFailure(MlsTransportEnvelopeFailure.UnsupportedCiphersuite) {
            parse(unknownSuite)
        }
        assertFailure(MlsTransportEnvelopeFailure.Malformed) {
            parse(invalidUtf8)
        }
    }

    @Test
    public fun parserRefusesOversizedEnvelopeAndDeclaredFieldBeforeCopyingIt() {
        val encoded = MlsTransportEnvelope(context, MlsProtocolBytes(byteArrayOf(1))).encode()
        val tooLarge = ByteArray(1_048_577)
        val impossibleFieldLength = encoded.copyOf().also {
            for (index in 7..10) it[index] = 0xff.toByte()
        }

        assertFailure(MlsTransportEnvelopeFailure.Oversized) {
            parse(tooLarge)
        }
        assertFailure(MlsTransportEnvelopeFailure.Oversized) {
            parse(impossibleFieldLength)
        }
    }

    @Test
    public fun authenticatedDataChangesForEveryRoutingIdentity() {
        val original = context.authenticatedData()
        val changed = listOf(
            MlsTransportContext(UserId("account-B"), ConversationId("conv-A"), context.copyGroupId(), "device-7", "client-9", 7L),
            MlsTransportContext(UserId("account-A"), ConversationId("conv-B"), context.copyGroupId(), "device-7", "client-9", 7L),
            MlsTransportContext(UserId("account-A"), ConversationId("conv-A"), byteArrayOf(0x01), "device-7", "client-9", 7L),
            MlsTransportContext(UserId("account-A"), ConversationId("conv-A"), context.copyGroupId(), "device-8", "client-9", 7L),
            MlsTransportContext(UserId("account-A"), ConversationId("conv-A"), context.copyGroupId(), "device-7", "client-10", 7L),
            MlsTransportContext(UserId("account-A"), ConversationId("conv-A"), context.copyGroupId(), "device-7", "client-9", 8L),
        )

        changed.forEach { assertNotEquals(original.toList(), it.authenticatedData().toList()) }
    }

    @Test
    public fun routingAndMessageInputsAreDefensivelyCopied() {
        val sourceGroup = byteArrayOf(1, 2, 3)
        val sourceMessage = byteArrayOf(4, 5, 6)
        val ownedContext = MlsTransportContext(
            UserId("account"),
            ConversationId("conv"),
            sourceGroup,
            "device",
            "client",
            2L,
        )
        val envelope = MlsTransportEnvelope(ownedContext, MlsProtocolBytes(sourceMessage))
        val before = envelope.encode()
        sourceGroup[0] = 99
        sourceMessage[0] = 99

        assertContentEquals(before, envelope.encode())
        val copiedGroup = ownedContext.copyGroupId()
        copiedGroup[0] = 0
        assertContentEquals(before, envelope.encode())
    }

    private fun parse(encoded: ByteArray): MlsTransportEnvelope =
        MlsTransportEnvelope.parse(encoded, context.accountId, context.conversationId)

    private fun assertFailure(
        expected: MlsTransportEnvelopeFailure,
        block: () -> Unit,
    ) {
        val exception = assertFailsWith<MlsTransportEnvelopeException> { block() }
        assertEquals(expected, exception.failure)
    }

    private fun field(value: String): ByteArray = field(value.encodeToByteArray())

    private fun field(value: ByteArray): ByteArray =
        byteArrayOf(
            (value.size ushr 24).toByte(),
            (value.size ushr 16).toByte(),
            (value.size ushr 8).toByte(),
            value.size.toByte(),
        ) + value
}
