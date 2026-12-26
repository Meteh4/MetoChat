@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.network.message.dto.MessageDto

/**
 * Whether a send RPC's returned row is the row this delivery attempted to store.
 *
 * A deduplicated RPC can return an older row for the same client id. The delivery is only
 * confirmed when the conversation, sender, client id, kind and quoted message all match the
 * attempt being committed; otherwise the outbox record is kept and the row is not shown as this
 * attempt's confirmed message.
 */
internal fun MessageDto.confirmsDelivery(
    conversationId: String,
    senderId: String,
    clientMessageId: String,
    kind: String,
    delivery: Delivery,
): Boolean =
    this.conversationId == conversationId &&
        this.senderId == senderId &&
        clientId == clientMessageId &&
        this.kind == kind &&
        replyToId == delivery.replyTo?.messageId?.value
