@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.conversations.impl.ui

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.feature.conversations.impl.ui.model.ConversationItemUi
import com.metoly.metochat.feature.conversations.impl.ui.model.ConversationListFilter
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/**
 * @property isLoading true until the list is known (stored or fetched); afterward, the last list
 * stays visible while it is refreshed in the background.
 * @property isListLoaded the list on screen is known — stored, or answered by the server. Offline
 *   with nothing stored it is `false`, and an empty list then means "not known", not "empty".
 * @property canLoadMore more conversations can be shown (stored, or on the server while online).
 * @property isOffline the device has no connection: stored data is shown, changes wait.
 * @property pendingDeletion the chat whose deletion the user asked for in its menu, waiting for
 *   the confirmation dialog.
 * @property isDeleting that chat is being deleted.
 * @property query the term the typing settled on (R-PERF-10); already folded and matched against
 *   the rows (R-COMP-53). The field's keystrokes live in the screen's `TextFieldState`.
 * @property filter the filter pill that is chosen. The Archive pill is a list of its own, not a
 *   narrowing of the chat list (ADR 0033).
 * @property isSearchOpen the search bar holds the top chrome's place.
 * @property isSearchFailed the server could not answer the term (R-PAGE-8): the screen says so
 *   and offers a retry, instead of wearing the empty result a real "nothing matches" wears.
 */
@Immutable
@Serializable
internal data class ConversationsUiState(
    val isLoading: Boolean = true,
    val isListLoaded: Boolean = false,
    val conversations: ImmutableList<ConversationItemUi> = persistentListOf(),
    val canLoadMore: Boolean = false,
    val loadMoreStatus: LoadMoreStatus = LoadMoreStatus.Idle,
    val isOffline: Boolean = false,
    val pendingDeletion: ConversationDeletionUi? = null,
    val isDeleting: Boolean = false,
    val query: String = "",
    val filter: ConversationListFilter = ConversationListFilter.All,
    val isSearchOpen: Boolean = false,
    val isSearchFailed: Boolean = false,
) {
    /** The Archive pill is chosen: the rows are the archived chats (ADR 0033). */
    val isArchiveSelected: Boolean
        get() = filter == ConversationListFilter.Archived

    /**
     * The list is **narrowed**: a filter pill of the chat list, or a term. Its empty state then
     * answers "no chats match", with a way back — never the "no chats yet" of a fresh account.
     *
     * The Archive is not a narrowing but a list of its own ([isArchiveSelected]), so it has an
     * empty state of its own and is left out here; a term typed inside it still narrows it.
     */
    val isFiltering: Boolean
        get() = (filter != ConversationListFilter.All && !isArchiveSelected) || query.isNotBlank()

    /** Only a known-empty, online All list can welcome someone to their first conversation. */
    val isWelcomeEmpty: Boolean
        get() = !isLoading && isListLoaded && conversations.isEmpty() &&
            !isFiltering && !isArchiveSelected && !isOffline && !isSearchFailed
}

/** A chat waiting for the user to confirm its deletion; [title] names the peer in the dialog. */
@Immutable
@Serializable
internal data class ConversationDeletionUi(val conversationId: String, val title: String)

/** User actions of the Chats tab. */
@Serializable
internal sealed interface ConversationsAction {

    /** Re-subscribe to the first page when this tab resumes, even if a Realtime signal was missed. */
    @Serializable
    data object Resumed : ConversationsAction

    /** The list was scrolled near its end. */
    @Serializable
    data object LoadMore : ConversationsAction

    @Serializable
    data object RetryLoadMore : ConversationsAction

    /** Long press on a chat: asks to confirm deleting it. */
    @Serializable
    data class RequestDeletion(val conversationId: String, val title: String) : ConversationsAction

    @Serializable
    data object ConfirmDeletion : ConversationsAction

    @Serializable
    data object DismissDeletion : ConversationsAction

    /**
     * "Pin" / "Unpin" in a chat's menu: pins the chat so it leads the list, or unpins it
     * ([pinned] is the state the user asked for, not the current one).
     */
    @Serializable
    data class SetPinned(val conversationId: String, val pinned: Boolean) : ConversationsAction

    /**
     * "Archive" / "Unarchive" in a chat's menu: puts the chat in the Archive, or brings it back to
     * the chat list ([archived] is the state the user asked for, not the current one — ADR 0033).
     */
    @Serializable
    data class SetArchived(val conversationId: String, val archived: Boolean) : ConversationsAction

    /** The search button was tapped: the search bar takes the top chrome's place. */
    @Serializable
    data object OpenSearch : ConversationsAction

    /** Search dismissed: the query is cleared with it; a filter pill the user chose stays. */
    @Serializable
    data object CloseSearch : ConversationsAction

    /** The typing settled on a term (R-PERF-10). The list filters as it lands. */
    @Serializable
    data class SearchQueryChanged(val query: String) : ConversationsAction

    /** A filter pill was chosen. */
    @Serializable
    data class SelectFilter(val filter: ConversationListFilter) : ConversationsAction

    /** "Clear search and filters" on the empty result: back to the plain list. */
    @Serializable
    data object ClearSearchAndFilters : ConversationsAction
}

/** One-off events for the Chats tab. */
@Serializable
internal sealed interface ConversationsEffect {

    @Serializable
    data class ShowLoadError(val error: ConversationError) : ConversationsEffect

    @Serializable
    data class ShowDeleteError(val error: ConversationError) : ConversationsEffect

    /** Pinning (or unpinning) the chat failed; the row went back to how it was. */
    @Serializable
    data class ShowPinError(val error: ConversationError) : ConversationsEffect

    /** Archiving (or unarchiving) the chat failed; the row went back to the list it was in. */
    @Serializable
    data class ShowArchiveError(val error: ConversationError) : ConversationsEffect

    /**
     * The chat was archived ([archived] `true`) or brought back: the row left the list, so the
     * screen confirms it and offers to undo it — the archive is meant to feel reversible.
     */
    @Serializable
    data class ConversationArchived(val conversationId: String, val archived: Boolean) : ConversationsEffect
}
