@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.message

import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.user.UserId
import kotlinx.serialization.Serializable

/**
 * What a reply shows of the message it quotes.
 *
 * @property kind [MessageKind.Deleted] once the quoted message was deleted for everyone.
 * @property text the beginning of its text, caption or location name; empty when it has none.
 * @property fileName name of a quoted document.
 * @property durationMillis length of a quoted voice message or video.
 * @property thumbnail first photo, or the poster frame of a video.
 */
@Serializable
public data class ReplyPreview(
    val messageId: MessageId,
    val senderId: UserId,
    val kind: MessageKind,
    val text: String = "",
    val fileName: String? = null,
    val durationMillis: Long? = null,
    val thumbnail: MediaSource? = null,
)

/** The quote of this message shown above a reply to it. */
public fun Message.toReplyPreview(maxTextLength: Int = ReplyPreviewDefaults.MAX_TEXT_LENGTH): ReplyPreview {
    val content = this.content
    val text = when (content) {
        is MessageContent.Text -> {
            val previewTitle = linkPreview?.title?.trim()?.takeIf { it.isNotEmpty() }
            if (previewTitle != null && isSingleHttpToken(content.body)) previewTitle else content.body
        }
        is MessageContent.Image -> content.caption
        is MessageContent.MultiImage -> content.caption
        is MessageContent.Video -> content.caption
        is MessageContent.AudioFile -> content.caption
        is MessageContent.Document -> content.caption
        is MessageContent.Location -> content.label
        is MessageContent.Audio, is MessageContent.Sticker, is MessageContent.Poll, is MessageContent.System,
        is MessageContent.Reaction, is MessageContent.Edit, is MessageContent.Retraction,
        is MessageContent.PollVote, MessageContent.Unsupported, MessageContent.Deleted,
        // A quote shows nothing of a row this device has not decrypted (ADR 0048).
        is MessageContent.Encrypted,
        -> null
    }
    return ReplyPreview(
        messageId = id,
        senderId = senderId,
        kind = content.kind,
        text = text.orEmpty().take(maxTextLength),
        fileName = when (content) {
            is MessageContent.Document -> content.document.fileName
            is MessageContent.AudioFile -> content.audio.fileName
            else -> null
        },
        durationMillis = when (content) {
            is MessageContent.Audio -> content.audio.durationMillis
            is MessageContent.AudioFile -> content.audio.durationMillis
            is MessageContent.Video -> content.video.durationMillis
            else -> null
        },
        thumbnail = when (content) {
            is MessageContent.Image -> content.image.source
            is MessageContent.MultiImage -> content.images.firstOrNull()?.source
            is MessageContent.Video -> content.video.thumbnail
            is MessageContent.Sticker -> (content.art as? StickerArt.Uploaded)?.image?.source
            else -> null
        },
    )
}

public object ReplyPreviewDefaults {
    /** The server shortens quoted texts to the same length. */
    public const val MAX_TEXT_LENGTH: Int = 200
}

private fun isSingleHttpToken(raw: String): Boolean {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed.any(Char::isWhitespace)) return false
    return trimmed.startsWith("https://", ignoreCase = true) || trimmed.startsWith("http://", ignoreCase = true)
}
