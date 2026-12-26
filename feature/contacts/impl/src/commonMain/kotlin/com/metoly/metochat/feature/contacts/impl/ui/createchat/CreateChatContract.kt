@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.contacts.impl.ui.createchat

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.feature.contacts.impl.ui.model.ContactUi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

@Immutable
@Serializable
internal data class CreateChatUiState(
    val isLoading: Boolean = true,
    val friends: ImmutableList<FriendOptionUi> = persistentListOf(),
    val selectedFriendId: String? = null,
    val selectedFriend: FriendOptionUi? = null,
    val isCreating: Boolean = false,
    val canLoadMore: Boolean = false,
    val loadMoreStatus: LoadMoreStatus = LoadMoreStatus.Idle,
    /** The device knows at least one friend: without any, the sheet offers to find one (R-FB-7). */
    val hasFriends: Boolean = false,
    /** The normalized term the shown results belong to; empty means the whole friend list. */
    val searchQuery: String = "",
) {
    val canCreate: Boolean get() = selectedFriendId != null && !isCreating
}

@Immutable
@Serializable
internal data class FriendOptionUi(
    val contact: ContactUi,
    val isOnline: Boolean,
)

@Serializable
internal sealed interface CreateChatAction {

    /** Single choice: clicking the selected friend clears the selection. */
    @Serializable
    data class FriendClicked(val friendId: String) : CreateChatAction

    @Serializable
    data object CreateClicked : CreateChatAction

    /** The search box settled on this query (`MetoUserSearch.DEBOUNCE_MILLIS` after the last edit). */
    @Serializable
    data class SearchQueryChanged(val query: String) : CreateChatAction

    /** The friend list was scrolled near its end. */
    @Serializable
    data object LoadMore : CreateChatAction

    @Serializable
    data object RetryLoadMore : CreateChatAction
}

@Serializable
internal sealed interface CreateChatEffect {

    @Serializable
    data class ChatCreated(val conversationId: String) : CreateChatEffect

    @Serializable
    data class ShowFriendsError(val error: FriendError) : CreateChatEffect

    @Serializable
    data class ShowCreateError(val error: ConversationError) : CreateChatEffect
}
