@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message

import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.user.UserId
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * Which actions a stored message offers. Mirrors the checks of the database RPCs
 * (`supabase/migrations/20261011120000_message_actions.sql`), which stay authoritative: the device
 * clock may be off, so an action offered here can still be refused ([com.metoly.metochat.core.model.message.MessageError.ActionNotAllowed]).
 */
public object MessageActionPolicy {

    /** How long after sending the sender can change the text or caption. */
    public val EDIT_WINDOW: Duration = 15.minutes

    /** How long after sending the sender can delete a message for everyone. */
    public val DELETE_FOR_EVERYONE_WINDOW: Duration = 48.hours

    /** Emoji offered for one-tap reactions, in display order. */
    public val QUICK_REACTIONS: List<String> = listOf("👍", "❤️", "😂", "😮", "😢", "🙏")

    public fun canReply(message: Message): Boolean = message.isActive

    public fun canReact(message: Message): Boolean = message.isActive

    /**
     * Whether a stored message can be forwarded into another conversation.
     *
     * Mirrors the server's `forward_message` checks: any participant can forward any active message
     * they can read (not deleted, unsupported or system). No time window; the target must be a
     * conversation of the forwarder. The server re-validates and may still refuse with
     * [com.metoly.metochat.core.model.message.MessageError.ActionNotAllowed].
     *
     * UX: "Forward" is the everyday alternative to "Copy" (ADR 0005 §8). It keeps the same content
     * kind and, for media, reuses the stored bytes (Storage copy or same path + RLS) so the
     * target sees the same file without the sender re-uploading.
     */
    public fun canForward(message: Message): Boolean = message.isActive

    /** Text messages and media with a caption (which can be added, changed or removed). */
    public fun canEdit(message: Message, viewerId: UserId, now: Instant): Boolean =
        message.senderId == viewerId && message.content.isEditable && now - message.sentAt < EDIT_WINDOW

    public fun canDeleteForEveryone(message: Message, viewerId: UserId, now: Instant): Boolean =
        message.senderId == viewerId && message.isActive && now - message.sentAt < DELETE_FOR_EVERYONE_WINDOW

    /** The text that "copy" puts on the clipboard, `null` when the message has none. */
    public fun copyableText(message: Message): String? = copyableText(message.content)

    /** The text that "copy" puts on the clipboard (also for messages not stored yet). */
    public fun copyableText(content: MessageContent): String? = when (content) {
        is MessageContent.Text -> content.body
        is MessageContent.Image -> content.caption
        is MessageContent.MultiImage -> content.caption
        is MessageContent.Video -> content.caption
        is MessageContent.AudioFile -> content.caption
        is MessageContent.Document -> content.caption
        is MessageContent.Location -> content.label
        is MessageContent.Audio, is MessageContent.Sticker, is MessageContent.Poll, is MessageContent.System,
        MessageContent.Unsupported, MessageContent.Deleted,
        -> null
    }

    /** The current text or caption, the starting point of an edit. */
    public fun editableText(message: Message): String = copyableText(message).orEmpty()

    private val Message.isActive: Boolean
        get() = content != MessageContent.Deleted && content != MessageContent.Unsupported && content !is MessageContent.System

    private val MessageContent.isEditable: Boolean
        get() = when (this) {
            is MessageContent.Text, is MessageContent.Image, is MessageContent.MultiImage,
            is MessageContent.Video, is MessageContent.AudioFile, is MessageContent.Document,
            -> true
            is MessageContent.Audio, is MessageContent.Location, is MessageContent.Sticker, is MessageContent.Poll,
            is MessageContent.System, MessageContent.Unsupported, MessageContent.Deleted,
            -> false
        }
}
