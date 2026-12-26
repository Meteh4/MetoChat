@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.ReplyPreview
import kotlinx.serialization.Serializable

/**
 * How far the delivery of one unconfirmed message got; stored in the outbox so that it resumes
 * where it stopped after an app restart.
 *
 * @property plan `null` until the files are prepared.
 * @property uploadedPaths files already in Storage.
 * @property committing an RPC is in flight: the server may store the message. A failed attempt
 *   clears this flag so the user can manage the draft.
 * @property replyTo the message being quoted (also shown on the outgoing bubble after a restart).
 */
@Serializable
internal data class Delivery(
    val draft: MessageDraft,
    val plan: DeliveryPlan? = null,
    val uploadedPaths: Set<String> = emptySet(),
    val committing: Boolean = false,
    val replyTo: ReplyPreview? = null,
)
