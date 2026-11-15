@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.crypto.MlsTransportEnvelope
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.message.dto.MessageDto
import kotlin.io.encoding.Base64

/**
 * A deduplicated RPC can return an older row for this client id, even if the just-attempted send
 * used a different encryption mode. Confirm the actual row before removing the durable outbox
 * record; a server response by itself is not evidence that our ciphertext was stored.
 *
 * This checks consistency, not authenticity against a dishonest server. Readers still verify
 * ciphertext and signatures, and release builds require database-level plaintext rejection.
 */
internal fun MessageDto.confirmsDelivery(
    conversationId: String,
    senderId: String,
    clientMessageId: String,
    kind: String,
    delivery: Delivery,
): Boolean {
    if (this.conversationId != conversationId || this.senderId != senderId ||
        clientId != clientMessageId || this.kind != kind ||
        replyToId != delivery.replyTo?.messageId?.value
    ) return false

    val mls = delivery.mlsEnvelope
    if (mls != null) {
        return confirmsMlsDelivery(
            conversationId = conversationId,
            senderId = senderId,
            clientMessageId = clientMessageId,
            kind = kind,
            delivery = delivery,
        )
    }
    val sealed = delivery.sealedContent ?: return !isEncrypted
    return isEncrypted && body == null &&
        ciphertext == sealed.ciphertext && nonce == sealed.nonce && senderKeyId == sealed.senderKeyId &&
        signature == sealed.signature && groupEpoch?.toLong() == sealed.groupEpoch
}

/** Confirms the exact opaque MLS transport, never merely an encrypted row with the same client id. */
internal fun MessageDto.confirmsMlsDelivery(
    conversationId: String,
    senderId: String,
    clientMessageId: String,
    kind: String,
    delivery: Delivery,
): Boolean {
    val envelope = delivery.mlsEnvelope ?: return false
    val expectedGroupIdBytes = envelope.copyGroupId()
    val expectedMessageDigestBytes = envelope.copySerializedMessageDigest()
    val validBindingSizes = expectedGroupIdBytes.size in 1..255 && expectedMessageDigestBytes.size == 32
    val expectedGroupId = try {
        runCatching { Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(expectedGroupIdBytes) }.getOrNull()
    } finally {
        expectedGroupIdBytes.fill(0)
    }
    val expectedMessageDigest = try {
        runCatching { Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(expectedMessageDigestBytes) }.getOrNull()
    } finally {
        expectedMessageDigestBytes.fill(0)
    }
    if (!validBindingSizes ||
        envelope.transport.isBlank() ||
        envelope.clientMessageId != clientMessageId ||
        expectedGroupId.isNullOrBlank() ||
        expectedMessageDigest.isNullOrBlank() ||
        this.conversationId != conversationId ||
        this.senderId != senderId ||
        clientId != clientMessageId ||
        this.kind != kind ||
        replyToId != delivery.replyTo?.messageId?.value ||
        !isEncrypted ||
        body != null ||
        ciphertext != null ||
        nonce != null ||
        senderKeyId != null ||
        signature != null ||
        groupEpoch != null ||
        mlsTransport != envelope.transport ||
        mlsGroupId != expectedGroupId ||
        mlsEpoch != envelope.epoch ||
        mlsMessageDigest != expectedMessageDigest
    ) return false

    // The opaque string must still be a canonical transport envelope for this exact row. This is
    // a final client-side binding check in addition to the durable-row equality above; malformed or
    // legacy strings never become accepted merely because a server returned the same client id.
    val encoded = runCatching {
        Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).decode(envelope.transport)
    }.getOrNull() ?: return false
    return try {
        var serializedMessage: ByteArray? = null
        var parsedMessage: ByteArray? = null
        var expectedGroupId: ByteArray? = null
        var parsedGroupId: ByteArray? = null
        var expectedAad: ByteArray? = null
        var parsedAad: ByteArray? = null
        var parsedMessageDigest: ByteArray? = null
        try {
            val parsed = MlsTransportEnvelope.parse(
                encoded = encoded,
                authenticatedAccountId = UserId(senderId),
                expectedConversationId = ConversationId(conversationId),
                expectedEpoch = envelope.epoch,
            )
            // Keep every copy inside one cleanup scope. Parsing or copying can refuse before the
            // final comparison; those paths must not leave decoded MLS bytes or AAD in temporary
            // buffers merely because a later field was malformed.
            serializedMessage = envelope.copySerializedMessage()
            parsedMessage = parsed.copyMessage().copyBytes()
            expectedGroupId = envelope.copyGroupId()
            parsedGroupId = parsed.context.copyGroupId()
            expectedAad = envelope.copyAuthenticatedData()
            parsedAad = parsed.authenticatedData()
            parsedMessageDigest = parsed.copySerializedMessageDigest()
            val expectedMessage = checkNotNull(serializedMessage)
            val actualMessage = checkNotNull(parsedMessage)
            val expectedGroup = checkNotNull(expectedGroupId)
            val actualGroup = checkNotNull(parsedGroupId)
            val expectedAuthenticatedData = checkNotNull(expectedAad)
            val actualAuthenticatedData = checkNotNull(parsedAad)
            val actualMessageDigest = checkNotNull(parsedMessageDigest)
            parsed.context.clientMessageId == clientMessageId &&
                parsed.context.epoch == envelope.epoch &&
                actualGroup.contentEquals(expectedGroup) &&
                actualMessage.contentEquals(expectedMessage) &&
                Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(actualMessageDigest) ==
                    expectedMessageDigest &&
                actualAuthenticatedData.contentEquals(expectedAuthenticatedData)
        } finally {
            serializedMessage?.fill(0)
            parsedMessage?.fill(0)
            expectedGroupId?.fill(0)
            parsedGroupId?.fill(0)
            expectedAad?.fill(0)
            parsedAad?.fill(0)
            parsedMessageDigest?.fill(0)
        }
    } catch (_: Exception) {
        false
    } finally {
        encoded.fill(0)
    }
}
