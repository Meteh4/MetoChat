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
    val isCreating: Boolean = false,
    val canLoadMore: Boolean = false,
    val loadMoreStatus: LoadMoreStatus = LoadMoreStatus.Idle,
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
