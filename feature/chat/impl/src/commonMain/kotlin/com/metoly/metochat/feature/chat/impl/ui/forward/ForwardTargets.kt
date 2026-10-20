@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.forward

import com.metoly.metochat.core.model.conversation.ConversationKind
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.ui.paging.ConversationSearchState

/**
 * What the picker lists, and whether that is the server's answer to a term (R-PAGE-8).
 *
 * @property targets the rows to show.
 * @property canLoadMore another page can be asked for: the pager's own, or the search's.
 * @property isLoaded the list is known; `false` means placeholders, never "no chats".
 * @property isServerAnswer the rows are the server's matches for a term, so the device's own text
 *   match must not run over them again, and "more" is the next page of matches.
 */
internal data class DisplayedForwardTargets(
    val targets: List<ForwardTargetUi>,
    val canLoadMore: Boolean,
    val isLoaded: Boolean,
    val isServerAnswer: Boolean,
)

/**
 * A chat as a row of the picker, named the way the app names chats everywhere: a person by their
 * display name, else their handle; a group by its own title, which the row words when it is empty.
 */
internal fun ConversationPreview.toForwardTargetUi(): ForwardTargetUi = when (kind) {
    ConversationKind.Direct -> {
        val profile = peer
        ForwardTargetUi(
            conversationId = id.value,
            title = profile?.let { it.displayName?.takeIf(String::isNotBlank) ?: "@${it.username}" }.orEmpty(),
            handle = profile?.let { "@${it.username}" },
            avatarUrl = profile?.avatarUrl,
        )
    }
    ConversationKind.Group -> ForwardTargetUi(
        conversationId = id.value,
        title = title.orEmpty(),
        memberCount = participants.size,
        photoPath = groupPhotoPath,
        isGroup = true,
    )
}

/**
 * The chats under the search box, in the one order the rules allow: **online the term is the
 * server's question**, offline it is matched against the pages the device holds (R-PAGE-8, §8.8).
 *
 * The five moments, in order: no term is the stored list; matches are the server's answer; while a
 * term is still being answered the list is *not known*; online with no matches is the server saying
 * so — the empty result, never a hunt through the stored pages; and only offline do the stored
 * pages answer, matched on the device.
 */
internal fun displayedForwardTargets(
    stored: PagedList<ConversationPreview>,
    search: ConversationSearchState,
    isOnline: Boolean,
): DisplayedForwardTargets = when {
    !search.isActive -> DisplayedForwardTargets(
        targets = stored.items.map { it.toForwardTargetUi() },
        canLoadMore = stored.hasMore,
        isLoaded = stored.isLoaded,
        isServerAnswer = false,
    )

    search.conversations.isNotEmpty() -> DisplayedForwardTargets(
        targets = search.conversations.freshenedWith(stored.items).map { it.toForwardTargetUi() },
        canLoadMore = search.hasMore,
        isLoaded = true,
        isServerAnswer = true,
    )

    // The server has not answered yet: not "no chats match", just not known.
    !search.isLoaded -> DisplayedForwardTargets(
        targets = emptyList(),
        canLoadMore = false,
        isLoaded = false,
        isServerAnswer = true,
    )

    // The server answered and found nothing. Hunting the stored pages would answer a question the
    // server already answered, with rows it deliberately left out.
    isOnline -> DisplayedForwardTargets(
        targets = emptyList(),
        canLoadMore = false,
        isLoaded = true,
        isServerAnswer = true,
    )

    // Offline: the pages on the device, matched on the device.
    else -> DisplayedForwardTargets(
        targets = stored.items.map { it.toForwardTargetUi() }.matching(search.query),
        canLoadMore = stored.hasMore,
        isLoaded = stored.isLoaded,
        isServerAnswer = false,
    )
}

/**
 * `true` while the rows the user sees are the server's answer, which is what decides where "more"
 * and the retry go: the next page of matches, or the next page of the stored list.
 */
internal fun isServerAnswering(search: ConversationSearchState, isOnline: Boolean): Boolean = when {
    !search.isActive -> false
    search.conversations.isNotEmpty() -> true
    else -> search.isLoaded && isOnline
}

/**
 * The stored chats that answer an already normalized [normalizedQuery]: the name or the handle
 * contains it, case-insensitively. Only the offline answer runs this (R-PAGE-8).
 */
internal fun List<ForwardTargetUi>.matching(normalizedQuery: String): List<ForwardTargetUi> {
    if (normalizedQuery.isEmpty()) return this
    return filter { target ->
        target.title.contains(normalizedQuery, ignoreCase = true) ||
            target.handle?.contains(normalizedQuery, ignoreCase = true) == true
    }
}

/**
 * The search's rows, in the search's order, each replaced by the stored copy of the same chat when
 * the device has one: the answer is a snapshot, and the store is where a new message, a mute or a
 * group photo taken since then has landed.
 */
private fun List<ConversationPreview>.freshenedWith(stored: List<ConversationPreview>): List<ConversationPreview> {
    if (stored.isEmpty()) return this
    val byId = stored.associateBy { it.id }
    return map { preview -> byId[preview.id] ?: preview }
}
