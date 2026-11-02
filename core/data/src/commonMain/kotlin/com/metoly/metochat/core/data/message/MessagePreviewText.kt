@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.model.message.MessageContent

/**
 * The text a content carries that is safe to show in a one-line preview: a body, a caption or a
 * place name. Kinds without one (a voice note, a sticker, a poll, a seal we could not open) return
 * an empty string, and the caller falls back to the kind's own wording.
 *
 * Shared by the chat list (ADR 0048 §2.10) and the locally decrypted push preview (ADR 0050), so
 * both surfaces say exactly the same thing for the same opened content. It is a pure mapping: the
 * content is already plaintext in memory, and nothing here stores it.
 */
internal fun MessageContent.previewText(): String = when (this) {
    is MessageContent.Text -> body
    is MessageContent.Image -> caption.orEmpty()
    is MessageContent.MultiImage -> caption.orEmpty()
    is MessageContent.Video -> caption.orEmpty()
    is MessageContent.AudioFile -> caption.orEmpty()
    is MessageContent.Document -> caption.orEmpty()
    is MessageContent.Location -> label.orEmpty()
    is MessageContent.Audio,
    is MessageContent.Sticker,
    is MessageContent.Poll,
    is MessageContent.System,
    is MessageContent.Reaction,
    is MessageContent.Edit,
    is MessageContent.Retraction,
    is MessageContent.PollVote,
    is MessageContent.Encrypted,
    MessageContent.Deleted,
    MessageContent.Unsupported,
    -> ""
}
