@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.model.message.GroupMembershipEvent
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent

/** Text-only, in-memory rendering of an already authenticated and projected native MLS page set.
 * No media bytes, media Storage URLs/paths, inline group-photo data or temporary plaintext files. */
internal object MlsLocalTranscript {
    const val MAX_ROWS = 10_000 // includes suppressed metadata and mutation wires
    const val MAX_OPENED_CONTENT_BYTES = 8_000_000L // don't retain 10k media envelopes in memory
    private const val MAX_CHARACTERS = 2_000_000 // bounded before the OS-selected file is written

    class TooLarge : Exception("Local MLS transcript exceeds the in-memory export limit")

    fun render(conversationId: String, newestFirst: List<Message>): String {
        val text = StringBuilder(
            "MetoChat local MLS transcript\n" +
                "Conversation: $conversationId\n" +
                "Only completed messages on this installation. Attachments are not included.\n" +
                "This file is readable plaintext; keep it private.\n\n",
        )
        if (text.length > MAX_CHARACTERS) throw TooLarge()
        for (message in newestFirst.asReversed()) {
            if (message.conversationId.value != conversationId) throw MlsContentRejected()
            text.append('[').append(message.sentAt).append("] ")
                .append(message.senderId.value).append(": ")
                .append(body(message.content))
            message.replyTo?.let { text.append("\n  Reply to ").append(it.messageId.value) }
            if (message.editedAt != null) text.append("\n  (edited)")
            if (message.reactions.isNotEmpty()) {
                text.append("\n  Reactions: ")
                text.append(message.reactions.joinToString(", ") { "${it.userId.value} ${it.emoji}" })
            }
            text.append("\n\n")
            if (text.length > MAX_CHARACTERS) throw TooLarge()
        }
        return text.toString()
    }

    private fun body(content: MessageContent): String = when (content) {
        is MessageContent.Text -> content.body
        is MessageContent.Image -> attachment("Photo", content.caption)
        is MessageContent.MultiImage -> attachment("Photos (${content.images.size})", content.caption)
        is MessageContent.Video -> attachment("Video", content.caption)
        is MessageContent.Audio -> "Voice message [attachment not included]"
        is MessageContent.AudioFile -> attachment("Audio file", content.caption)
        is MessageContent.Document -> attachment("Document: ${content.document.fileName}", content.caption)
        is MessageContent.Sticker -> "Sticker [attachment not included]"
        is MessageContent.Location -> "Location: ${content.point.latitude}, ${content.point.longitude}" +
            (content.label?.let { " — $it" } ?: "")
        is MessageContent.Poll -> buildString {
            append("Poll: ").append(content.poll.question)
            for (option in content.poll.options) {
                append("\n  - ").append(option.text)
                if (content.poll.votesAvailable) append(" (").append(option.votes).append(" votes)")
            }
        }
        is MessageContent.System -> when (content.event.kind) {
            GroupMembershipEvent.Kind.TitleChanged -> "Group title changed: ${content.event.newTitle}"
            GroupMembershipEvent.Kind.PhotoChanged ->
                if (content.event.newPhoto == null) "Group photo removed"
                else "Group photo updated [photo not included]"
            // A native MLS application message may never forge legacy membership activity.
            else -> throw MlsContentRejected()
        }
        MessageContent.Deleted -> "[Deleted for everyone]"
        // Mutation events have already been applied to their targets; unknown or unopened
        // ciphertext cannot be silently presented as if this were a complete readable export.
        is MessageContent.Reaction, is MessageContent.Edit, is MessageContent.Retraction,
        is MessageContent.PollVote, is MessageContent.Encrypted, MessageContent.Unsupported ->
            throw MlsContentRejected()
    }.replace("\r\n", "\n").replace('\r', '\n').replace("\n", "\n  ")

    private fun attachment(kind: String, caption: String?): String =
        "$kind [attachment not included]" + (caption?.let { " — $it" } ?: "")
}
