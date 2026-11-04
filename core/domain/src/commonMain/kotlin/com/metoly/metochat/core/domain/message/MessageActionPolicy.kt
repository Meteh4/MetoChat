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

    /**
     * Upper bound of `message_reactions_emoji_check` (`char_length(emoji) between 1 and 16`),
     * measured in Unicode scalar code points rather than UTF-16 code units.
     */
    public const val MAX_REACTION_CODE_POINTS: Int = 16

    /** Maximum number of recently used reactions remembered per account on device. */
    public const val MAX_RECENT_REACTIONS: Int = 24

    /** Counts Unicode code points across multiplatform targets to match PostgreSQL `char_length`. */
    public fun codePointCount(text: String): Int = EmojiGraphemeParser.codePointCount(text)

    /** Normalizes variation selectors so identical BMP emojis (`❤` vs `❤️`) share one canonical key. */
    public fun canonicalizeReactionEmoji(emoji: String): String = EmojiGraphemeParser.canonicalize(emoji)

    /** Splits a pure emoji sequence into individual UAX #29 emoji grapheme clusters (`1..16` code points). */
    public fun splitEmojiGraphemes(text: String): List<String> = EmojiGraphemeParser.splitClusters(text)

    /**
     * Enforces both PostgreSQL's `message_reactions_emoji_check` (`1..16` code points, no whitespace)
     * and single-emoji grapheme integrity so multi-emoji strings (`"🔥🔥"`) cannot become one chip.
     */
    public fun isValidReactionEmoji(emoji: String): Boolean =
        emoji.isNotEmpty() &&
            emoji.none(Char::isWhitespace) &&
            codePointCount(emoji) in 1..MAX_REACTION_CODE_POINTS &&
            splitEmojiGraphemes(emoji).size == 1

    /**
     * Quick reactions shown at the top of the actions sheet: the default six, with the viewer's
     * active custom emoji replacing the final slot so it stays visible and one-tap removable.
     */
    public fun quickReactionsFor(selectedReaction: String?): List<String> {
        val canonical = selectedReaction?.let(::canonicalizeReactionEmoji)
        return if (
            canonical == null ||
            canonical in QUICK_REACTIONS ||
            !isValidReactionEmoji(canonical)
        ) {
            QUICK_REACTIONS
        } else {
            QUICK_REACTIONS.dropLast(1) + canonical
        }
    }

    /** Inserts [emoji] at the front of the account's recent reactions without duplicates. */
    public fun recordRecentReaction(existing: List<String>, emoji: String): List<String> {
        val canonical = canonicalizeReactionEmoji(emoji)
        if (!isValidReactionEmoji(canonical)) return existing.take(MAX_RECENT_REACTIONS)
        return buildList {
            add(canonical)
            for (item in existing) {
                val normalizedItem = canonicalizeReactionEmoji(item)
                if (normalizedItem != canonical && isValidReactionEmoji(normalizedItem)) {
                    add(normalizedItem)
                    if (size == MAX_RECENT_REACTIONS) break
                }
            }
        }
    }

    public fun canReply(message: Message): Boolean = !message.isRecoveredArchive && message.isActive

    public fun canReact(message: Message): Boolean = !message.isRecoveredArchive && message.isActive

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
    public fun canForward(message: Message): Boolean = !message.isRecoveredArchive && message.isActive

    /** Text messages and media with a caption (which can be added, changed or removed). */
    public fun canEdit(message: Message, viewerId: UserId, now: Instant): Boolean =
        !message.isRecoveredArchive && message.senderId == viewerId &&
            message.content.isEditable && now - message.sentAt < EDIT_WINDOW

    public fun canDeleteForEveryone(message: Message, viewerId: UserId, now: Instant): Boolean =
        !message.isRecoveredArchive && message.senderId == viewerId &&
            message.isActive && now - message.sentAt < DELETE_FOR_EVERYONE_WINDOW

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
        is MessageContent.Reaction, is MessageContent.Edit, is MessageContent.Retraction, is MessageContent.PollVote,
        MessageContent.Unsupported, MessageContent.Deleted,
        -> null
        // An undecrypted row has no text this device can read (ADR 0048).
        is MessageContent.Encrypted -> null
    }

    /** The current text or caption, the starting point of an edit. */
    public fun editableText(message: Message): String = copyableText(message).orEmpty()

    private val Message.isActive: Boolean
        get() = content != MessageContent.Deleted && content != MessageContent.Unsupported &&
            content !is MessageContent.System && content !is MessageContent.Reaction &&
            content !is MessageContent.Edit && content !is MessageContent.Retraction &&
            content !is MessageContent.PollVote

    private val MessageContent.isEditable: Boolean
        get() = when (this) {
            is MessageContent.Text, is MessageContent.Image, is MessageContent.MultiImage,
            is MessageContent.Video, is MessageContent.AudioFile, is MessageContent.Document,
            -> true
            is MessageContent.Audio, is MessageContent.Location, is MessageContent.Sticker, is MessageContent.Poll,
            is MessageContent.System, is MessageContent.Reaction, is MessageContent.Edit,
            is MessageContent.Retraction, is MessageContent.PollVote, MessageContent.Unsupported, MessageContent.Deleted, is MessageContent.Encrypted,
            -> false
        }
}
