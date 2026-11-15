@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.crypto.MlsProtocolBytes
import com.metoly.metochat.core.crypto.MlsTransportContext
import com.metoly.metochat.core.crypto.MlsTransportEnvelope
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.model.message.ReplyPreview
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.message.dto.MessageDto
import com.metoly.metochat.core.network.message.dto.MessageKindDto
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

class MessageSendConfirmationTest {

    private val row = MessageDto(
        id = "row-1",
        conversationId = "conversation-1",
        senderId = "account-1",
        clientId = "client-1",
        kind = MessageKindDto.TEXT,
        createdAt = Instant.fromEpochSeconds(1),
    )
    private val groupCiphertext = MessageContent.Encrypted(
        ciphertext = "exact-ciphertext",
        nonce = "exact-nonce",
        senderKeyId = "exact-sender-key",
        signature = "exact-signature",
        groupEpoch = 7L,
    )

    private fun confirms(response: MessageDto, delivery: Delivery): Boolean = response.confirmsDelivery(
        conversationId = "conversation-1",
        senderId = "account-1",
        clientMessageId = "client-1",
        kind = MessageKindDto.TEXT,
        delivery = delivery,
    )

    @Test
    fun groupConfirmationRequiresTheExactDurableCiphertextSignatureAndEpoch() {
        val delivery = Delivery(
            draft = MessageDraft.Text("hidden"),
            sealedContent = groupCiphertext,
            sealedGroupIntent = true,
        )
        val matching = row.copy(
            isEncrypted = true,
            ciphertext = groupCiphertext.ciphertext,
            nonce = groupCiphertext.nonce,
            senderKeyId = groupCiphertext.senderKeyId,
            signature = groupCiphertext.signature,
            groupEpoch = 7,
        )

        assertTrue(confirms(matching, delivery))
        assertFalse(confirms(row.copy(body = "old plaintext"), delivery))
        assertFalse(confirms(matching.copy(ciphertext = "different"), delivery))
        assertFalse(confirms(matching.copy(nonce = "different"), delivery))
        assertFalse(confirms(matching.copy(senderKeyId = "different"), delivery))
        assertFalse(confirms(matching.copy(signature = null), delivery))
        assertFalse(confirms(matching.copy(groupEpoch = 8), delivery))
        assertFalse(confirms(matching.copy(body = "also plaintext"), delivery))
        assertFalse(confirms(matching.copy(isEncrypted = false), delivery))
    }

    @Test
    fun directConfirmationRequiresTheExactDurableCiphertextAndNoGroupFields() {
        val direct = groupCiphertext.copy(signature = null, groupEpoch = null)
        val delivery = Delivery(draft = MessageDraft.Text("hidden"), sealedContent = direct)
        val matching = row.copy(
            isEncrypted = true,
            ciphertext = direct.ciphertext,
            nonce = direct.nonce,
            senderKeyId = direct.senderKeyId,
        )

        assertTrue(confirms(matching, delivery))
        assertFalse(confirms(matching.copy(ciphertext = "another attempt"), delivery))
        assertFalse(confirms(matching.copy(signature = "group-signature"), delivery))
        assertFalse(confirms(matching.copy(groupEpoch = 7), delivery))
        assertFalse(confirms(matching.copy(clientId = "another-message"), delivery))
        assertFalse(confirms(matching.copy(conversationId = "another-chat"), delivery))
        assertFalse(confirms(matching.copy(senderId = "another-account"), delivery))
        assertFalse(confirms(matching.copy(kind = MessageKindDto.IMAGE), delivery))
    }

    @Test
    fun directAndGroupConfirmationsRequireTheDurableReplyTarget() {
        val quote = ReplyPreview(MessageId("quoted-id"), UserId("other-account"), MessageKind.Text, "Question?")
        for (sealed in listOf(groupCiphertext, groupCiphertext.copy(signature = null, groupEpoch = null))) {
            val delivery = Delivery(draft = MessageDraft.Text("answer"), sealedContent = sealed, replyTo = quote)
            val matching = row.copy(
                isEncrypted = true,
                ciphertext = sealed.ciphertext,
                nonce = sealed.nonce,
                senderKeyId = sealed.senderKeyId,
                signature = sealed.signature,
                groupEpoch = sealed.groupEpoch?.toInt(),
                replyToId = quote.messageId.value,
            )
            assertTrue(confirms(matching, delivery))
            assertFalse(confirms(matching.copy(replyToId = null), delivery))
            assertFalse(confirms(matching.copy(replyToId = "another-quoted-id"), delivery))
            assertFalse(confirms(matching, delivery.copy(replyTo = null)))
        }
    }

    @Test
    fun mlsConfirmationRequiresTheExactOpaqueTransportAndParsedProjection() {
        val envelope = mlsEnvelope()
        val delivery = Delivery(
            draft = MessageDraft.Text("hidden MLS content"),
            replyTo = null,
            mlsEnvelope = envelope,
        )
        val matching = row.copy(
            isEncrypted = true,
            mlsTransport = envelope.transport,
            mlsGroupId = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(envelope.copyGroupId()),
            mlsEpoch = envelope.epoch,
            mlsMessageDigest = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(envelope.copySerializedMessageDigest()),
        )

        assertTrue(confirms(matching, delivery))
        assertFalse(confirms(matching.copy(mlsTransport = envelope.transport + "x"), delivery))
        assertFalse(confirms(matching.copy(mlsGroupId = null), delivery))
        assertFalse(confirms(matching.copy(mlsGroupId = "different-group"), delivery))
        assertFalse(confirms(matching.copy(mlsEpoch = null), delivery))
        assertFalse(confirms(matching.copy(mlsEpoch = envelope.epoch + 1), delivery))
        assertFalse(confirms(matching.copy(mlsMessageDigest = null), delivery))
        assertFalse(confirms(matching.copy(mlsMessageDigest = "different-digest"), delivery))
        assertFalse(confirms(matching.copy(clientId = "different-client"), delivery))
        assertFalse(confirms(matching.copy(conversationId = "another-chat"), delivery))
        assertFalse(confirms(matching.copy(senderId = "another-account"), delivery))
        assertFalse(confirms(matching.copy(kind = MessageKindDto.IMAGE), delivery))
        assertFalse(confirms(matching.copy(isEncrypted = false), delivery))
        assertFalse(confirms(matching.copy(ciphertext = "legacy"), delivery))

        val differentMessage = MlsOutboxEnvelope(
            envelope.copyGroupId(),
            envelope.epoch,
            byteArrayOf(99, 98, 97),
            envelope.copyAuthenticatedData(),
            envelope.transport,
            envelope.clientMessageId,
            envelope.copySerializedMessageDigest(),
            envelope.copySerializedGroupState(),
        )
        assertFalse(confirms(matching, delivery.copy(mlsEnvelope = differentMessage)))

        val incompleteDigest = MlsOutboxEnvelope(
            envelope.copyGroupId(),
            envelope.epoch,
            envelope.copySerializedMessage(),
            envelope.copyAuthenticatedData(),
            envelope.transport,
            envelope.clientMessageId,
            ByteArray(31),
            envelope.copySerializedGroupState(),
        )
        assertFalse(confirms(matching, delivery.copy(mlsEnvelope = incompleteDigest)))

        val wrongDigest = ByteArray(32) { 42 }
        val wrongDigestEnvelope = MlsOutboxEnvelope(
            envelope.copyGroupId(),
            envelope.epoch,
            envelope.copySerializedMessage(),
            envelope.copyAuthenticatedData(),
            envelope.transport,
            envelope.clientMessageId,
            wrongDigest,
            envelope.copySerializedGroupState(),
        )
        assertFalse(
            confirms(
                matching.copy(
                    mlsMessageDigest = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(wrongDigest),
                ),
                delivery.copy(mlsEnvelope = wrongDigestEnvelope),
            ),
        )
    }

    @Test
    fun malformedOrWrongContextMlsTransportIsNeverConfirmed() {
        val envelope = mlsEnvelope()
        val delivery = Delivery(draft = MessageDraft.Text("hidden"), mlsEnvelope = envelope)
        val matching = row.copy(isEncrypted = true, mlsTransport = envelope.transport)
        val decoded = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).decode(envelope.transport)
        decoded[0] = 0
        val malformed = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(decoded)
        decoded.fill(0)

        val malformedEnvelope = MlsOutboxEnvelope(
            envelope.copyGroupId(),
            envelope.epoch,
            envelope.copySerializedMessage(),
            envelope.copyAuthenticatedData(),
            malformed,
            envelope.clientMessageId,
            envelope.copySerializedMessageDigest(),
            envelope.copySerializedGroupState(),
        )
        assertFalse(
            confirms(
                matching.copy(mlsTransport = malformed),
                delivery.copy(mlsEnvelope = malformedEnvelope),
            ),
        )
    }

    private fun mlsEnvelope(): MlsOutboxEnvelope {
        val groupId = byteArrayOf(9, 8, 7)
        val context = MlsTransportContext(
            accountId = UserId("account-1"),
            conversationId = ConversationId("conversation-1"),
            groupId = groupId,
            senderDeviceId = "device-1",
            clientMessageId = "client-1",
            epoch = 3L,
        )
        val message = byteArrayOf(4, 5, 6)
        val transportEnvelope = MlsTransportEnvelope(context, MlsProtocolBytes(message))
        return MlsOutboxEnvelope(
            storedGroupId = groupId,
            epoch = 3L,
            storedSerializedMessage = message,
            storedAuthenticatedData = transportEnvelope.authenticatedData(),
            transport = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(transportEnvelope.encode()),
            clientMessageId = "client-1",
            storedSerializedMessageDigest = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
                .decode("eHx5jjmlvBkQzYejay4Q_QICqD47trAF2oNHI"),
            storedSerializedGroupState = byteArrayOf(1, 2) + ByteArray(32) { 4 },
        )
    }

    @Test
    fun legacyConfirmationCannotConsumeAnEncryptedRow() {
        val delivery = Delivery(draft = MessageDraft.Text("pre-release plaintext"))

        assertTrue(confirms(row.copy(body = "pre-release plaintext"), delivery))
        assertFalse(confirms(row.copy(isEncrypted = true), delivery))
        assertFalse(confirms(row.copy(conversationId = "another-chat"), delivery))
    }
}
