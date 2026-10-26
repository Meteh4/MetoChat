@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.model.media.FileKey
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.ReplyPreview
import kotlinx.serialization.Serializable

/**
 * How far the delivery of one unconfirmed message got; stored in the outbox so that it resumes
 * where it stopped after an app restart.
 *
 * @property plan `null` until the files are prepared.
 * @property uploadedPaths files already in Storage.
 * @property committing `send_message` was called at least once: the server may have stored the
 *   message, so it can no longer be discarded.
 * @property replyTo the message being quoted (also shown on the outgoing bubble after a restart).
 * @property mediaKeys the key of every file uploaded as ciphertext (ADR 0048 §2.6), by Storage
 *   path. Stored here — before the object is uploaded — so a retry re-seals with the same key and a
 *   restart can still finish the message; a key that is lost turns its object into garbage.
 */
@Serializable
internal data class Delivery(
    val draft: MessageDraft,
    val plan: DeliveryPlan? = null,
    val uploadedPaths: Set<String> = emptySet(),
    val committing: Boolean = false,
    val replyTo: ReplyPreview? = null,
    val mediaKeys: Map<String, FileKey> = emptyMap(),
)
