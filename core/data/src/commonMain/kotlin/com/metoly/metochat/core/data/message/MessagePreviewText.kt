@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.model.message.MessageContent

/**
 * The text a content carries that is safe to show in a one-line preview: a body, a caption or a
 * place name. Kinds without one (a voice note, a sticker, a poll, a system event) return an
 * empty string, and the caller falls back to the kind's own wording.
 *
 * Shared by the chat list and the locally built push preview, so both surfaces say exactly the
 * same thing for the same content.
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
    MessageContent.Deleted,
    MessageContent.Unsupported,
    -> ""
}
