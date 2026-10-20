@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.conversations.impl.ui.model

import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.ui.paging.ConversationSearchState

/**
 * What the Chats tab lists, and whether that is the server's answer to a term (R-PAGE-8).
 *
 * @property list the rows to show, with their own paging.
 * @property isServerAnswer the rows are the server's matches for a term, so the device's own text
 *   match must not run over them: the server found them on the newest message's text, which the
 *   formatted preview on a row no longer holds.
 */
internal data class DisplayedConversations(
    val list: PagedList<ConversationPreview>,
    val isServerAnswer: Boolean,
)

/**
 * The list under the search bar, in the one order the rules allow: **online the term is the
 * server's question**, offline it is matched against the pages the device holds (R-PAGE-8, §8.8).
 *
 * The four moments, in order: no term is the list itself; matches are the server's answer; while a
 * term is still being answered the list is *not known* ([PagedList.isLoaded] is false, so the
 * screen shows placeholders instead of "no chats match"); online with no matches is the server
 * saying so — the empty result, never a hunt through the stored pages; and only offline do the
 * stored pages answer.
 */
internal fun displayedConversations(
    stored: PagedList<ConversationPreview>,
    search: ConversationSearchState,
    isOnline: Boolean,
): DisplayedConversations = when {
    !search.isActive -> DisplayedConversations(list = stored, isServerAnswer = false)
    search.conversations.isNotEmpty() -> DisplayedConversations(
        // The order and the set are the server's; the row itself comes from the store when it is
        // there, because the answer is a snapshot and the store has moved on — a chat opened from
        // the results must not come back still wearing its unread badge, and a muted chat must
        // look muted.
        list = PagedList(
            items = search.conversations.freshenedWith(stored.items),
            hasMore = search.hasMore,
            isLoaded = true,
        ),
        isServerAnswer = true,
    )
    // The server has not answered yet: not "no chats match", just not known.
    !search.isLoaded -> DisplayedConversations(list = PagedList(), isServerAnswer = true)
    // The server answered and found nothing. Hunting the stored pages would answer a question the
    // server already answered, with rows it deliberately left out.
    isOnline -> DisplayedConversations(
        list = PagedList(isLoaded = true),
        isServerAnswer = true,
    )
    // Offline: the pages on the device, matched on the device.
    else -> DisplayedConversations(list = stored, isServerAnswer = false)
}

/**
 * `true` while the rows the user sees are the server's answer, which is what decides where "more"
 * goes: the next page of matches, or the next page of the stored list. The stored pages are the
 * offline answer, so a search that fell back to the device keeps the pager's own paging.
 */
internal fun isServerAnswering(search: ConversationSearchState, isOnline: Boolean): Boolean = when {
    !search.isActive -> false
    search.conversations.isNotEmpty() -> true
    else -> search.isLoaded && isOnline
}

/**
 * The search's rows, in the search's order, each replaced by the stored copy of the same chat when
 * the device has one: the stored copy is where a read cursor, a mute or a new message has landed
 * since the server was asked.
 */
private fun List<ConversationPreview>.freshenedWith(stored: List<ConversationPreview>): List<ConversationPreview> {
    if (stored.isEmpty()) return this
    val byId = stored.associateBy { it.id }
    return map { preview -> byId[preview.id] ?: preview }
}
