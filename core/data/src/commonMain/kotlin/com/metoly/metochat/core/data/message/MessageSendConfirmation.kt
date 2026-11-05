@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.network.message.dto.MessageDto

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

    val sealed = delivery.sealedContent ?: return !isEncrypted
    return isEncrypted && body == null &&
        ciphertext == sealed.ciphertext && nonce == sealed.nonce && senderKeyId == sealed.senderKeyId &&
        signature == sealed.signature && groupEpoch?.toLong() == sealed.groupEpoch
}
