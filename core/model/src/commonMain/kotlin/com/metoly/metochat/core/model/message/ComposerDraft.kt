@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.message

import kotlinx.serialization.Serializable

/**
 * What the composer of one conversation holds and has not sent yet (ADR 0034).
 *
 * It is the user's own writing, kept on this device only: nobody else sees a draft, and it is not
 * an [OutgoingMessage] — nothing of it is sent, retried or ordered by the outbox.
 *
 * @property text the message field exactly as it was left (not trimmed: the next keystroke
 *   continues it).
 * @property replyTo the message the next send would quote, `null` when the composer is not
 *   replying.
 */
@Serializable
public data class ComposerDraft(
    val text: String = "",
    val replyTo: ReplyPreview? = null,
) {

    /** Nothing worth keeping: no text (blank included) and no reply. */
    public val isEmpty: Boolean
        get() = text.isBlank() && replyTo == null
}
