@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.model.message.ReplyPreview
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.message.dto.MessageDto
import com.metoly.metochat.core.network.message.dto.MessageKindDto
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
    fun legacyConfirmationCannotConsumeAnEncryptedRow() {
        val delivery = Delivery(draft = MessageDraft.Text("pre-release plaintext"))

        assertTrue(confirms(row.copy(body = "pre-release plaintext"), delivery))
        assertFalse(confirms(row.copy(isEncrypted = true), delivery))
        assertFalse(confirms(row.copy(conversationId = "another-chat"), delivery))
    }
}
