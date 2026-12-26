@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.conversations.impl.ui.model

import com.metoly.metochat.core.model.conversation.ConversationList

/**
 * Which chats the Chats tab shows: everything, only the ones with unread messages, only the
 * silenced ones — or the Archive, which is not a narrowing of that list but a list of its own. The
 * solid pills at the top of the list pick one — the tabs of the list (R-COMP-53, R-COMP-54).
 *
 * [Archived] is the one entry that is not a narrowing of the chat list but another list of the
 * repository (`observeConversations(ConversationList.Archive)`, ADR 0033): an archived chat is in the
 * Archive and in no other pill, so the rows it shows are already exactly the archived ones.
 */
internal enum class ConversationListFilter {
    All,
    Unread,
    Muted,
    Archived,
}

/**
 * Which of the repository's lists the chosen pill shows (ADR 0033). The pills that narrow the chat
 * list all read the same one; only the Archive reads the other.
 */
internal fun ConversationListFilter.toConversationList(): ConversationList = when (this) {
    ConversationListFilter.All, ConversationListFilter.Unread, ConversationListFilter.Muted -> ConversationList.Chats
    ConversationListFilter.Archived -> ConversationList.Archive
}

/**
 * The chats [query] and [filter] pick out of this list, keeping the order they were given. A blank
 * query is not a search — it is the list itself — and the two narrowings combine: a term is
 * searched inside the filtered set.
 *
 * The query is matched against what a row shows: the peer's display name, their handle and the
 * newest message's text. Matching folds case the Turkish way (`searchFold`), so "İstanbul",
 * "Istanbul" and "ıstanbul" all find the same chat. A leading "@" is ignored — the same tolerance
 * the people search applies, so a handle pasted with its "@" still matches.
 */
internal fun List<ConversationItemUi>.filteredBy(
    query: String,
    filter: ConversationListFilter,
): List<ConversationItemUi> {
    val term = conversationSearchTerm(query)
    return this.filter { item ->
        val kept = when (filter) {
            ConversationListFilter.All -> true
            ConversationListFilter.Unread -> item.unreadBadge != null
            ConversationListFilter.Muted -> item.isMuted
            // The archived rows are the Archive's own list; a second pass would only drop rows the
            // list already picked (ADR 0033).
            ConversationListFilter.Archived -> true
        }
        kept && (term.isEmpty() || item.matches(term))
    }
}

/** What a row answers to: its peer's display name, its handle, and the newest message's text. */
private fun ConversationItemUi.matches(term: String): Boolean =
    (fullName ?: "").searchFold().contains(term) ||
        nickname.searchFold().contains(term) ||
        (lastMessage?.text ?: "").searchFold().contains(term)

/** The term a row must match: what was typed, read the way the people search reads it, folded. */
private fun conversationSearchTerm(query: String): String =
    query.trim().removePrefix("@").trim().take(MAX_QUERY_LENGTH).searchFold()

/** 64 characters, the same generous cap the server puts on a people search. */
private const val MAX_QUERY_LENGTH = 64

/**
 * Case-folded for matching, the Turkish way: "İ", "I" and "ı" all become "i", so the dotted and
 * dotless i never hide a chat from a query typed the other way. A plain `lowercase` would map "İ"
 * to "i" plus a combining dot and silently break the match.
 */
internal fun String.searchFold(): String = buildString(length) {
    for (char in this@searchFold) {
        append(
            when (char) {
                'İ', 'I', 'ı' -> 'i'
                else -> char.lowercaseChar()
            },
        )
    }
}
