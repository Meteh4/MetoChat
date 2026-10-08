@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.conversations.impl.ui

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.feature.conversations.impl.ui.model.ConversationItemUi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/**
 * @property isLoading true until the list is known (stored or fetched); afterwards the last list
 * stays visible while it is refreshed in the background.
 * @property canLoadMore more conversations can be shown (stored, or on the server while online).
 * @property isOffline the device has no connection: stored data is shown, changes wait.
 */
@Immutable
@Serializable
internal data class ConversationsUiState(
    val isLoading: Boolean = true,
    val conversations: ImmutableList<ConversationItemUi> = persistentListOf(),
    val canLoadMore: Boolean = false,
    val loadMoreStatus: LoadMoreStatus = LoadMoreStatus.Idle,
    val isOffline: Boolean = false,
)

/** User actions of the Chats tab. */
@Serializable
internal sealed interface ConversationsAction {

    /** The list was scrolled near its end. */
    @Serializable
    data object LoadMore : ConversationsAction

    @Serializable
    data object RetryLoadMore : ConversationsAction
}

/** One-off events for the Chats tab. */
@Serializable
internal sealed interface ConversationsEffect {

    @Serializable
    data class ShowLoadError(val error: ConversationError) : ConversationsEffect
}
