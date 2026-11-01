@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message

import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.isDeleted

/**
 * The readable text a message search matches and shows (R-PAGE-8, ADR 0054).
 *
 * Server search matches the message body/caption and unfurled link metadata. An encrypted chat
 * cannot ask the server to match ciphertext, so its device search uses this same text after the
 * timeline or protected MLS history has been opened locally. A row that is still sealed, deleted,
 * unsupported or has no
 * readable text never matches.
 */
public object MessageSearchText {

    /** The search box and `search_messages` both cap the term at this length. */
    public const val MAX_QUERY_LENGTH: Int = 64

    /** Trims and caps a typed term; a blank term is not a query. */
    public fun normalizeQuery(query: String): String = query.trim().take(MAX_QUERY_LENGTH)

    /** Whether [message] has readable text containing the normalized [query], case-insensitively. */
    public fun matches(message: Message, query: String): Boolean {
        val term = normalizeQuery(query)
        if (term.isEmpty() || message.isDeleted || message.content is MessageContent.Encrypted) return false
        return searchableTexts(message).any { it.contains(term, ignoreCase = true) }
    }

    /** The snippet a search result shows, or `null` when the message has no readable text. */
    public fun snippet(message: Message): String? = when (val content = message.content) {
        is MessageContent.Text -> {
            val previewTitle = message.linkPreview?.title?.trim()?.takeIf { it.isNotEmpty() }
            if (previewTitle != null && !content.body.contains(previewTitle, ignoreCase = true)) {
                "$previewTitle · ${content.body}"
            } else {
                content.body
            }
        }
        is MessageContent.Image -> content.caption
        is MessageContent.MultiImage -> content.caption
        is MessageContent.Video -> content.caption
        is MessageContent.AudioFile -> content.caption
        is MessageContent.Document -> content.caption
        is MessageContent.Location -> content.label
        is MessageContent.Poll -> content.poll.question
        else -> null
    }

    private fun searchableTexts(message: Message): List<String> = buildList {
        snippet(message)?.takeIf { it.isNotBlank() }?.let(::add)
        message.linkPreview?.let { preview ->
            preview.title?.takeIf { it.isNotBlank() }?.let(::add)
            preview.description?.takeIf { it.isNotBlank() }?.let(::add)
            preview.siteName?.takeIf { it.isNotBlank() }?.let(::add)
            preview.domain.takeIf { it.isNotBlank() }?.let(::add)
        }
    }
}
