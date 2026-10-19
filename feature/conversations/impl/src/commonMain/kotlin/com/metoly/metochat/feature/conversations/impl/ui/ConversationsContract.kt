@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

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
 * @property isLoading true until the list is known (stored or fetched); afterward, the last list
 * stays visible while it is refreshed in the background.
 * @property canLoadMore more conversations can be shown (stored, or on the server while online).
 * @property isOffline the device has no connection: stored data is shown, changes wait.
 * @property pendingDeletion the chat the user long-pressed, asked to confirm its deletion.
 * @property isDeleting that chat is being deleted.
 */
@Immutable
@Serializable
internal data class ConversationsUiState(
    val isLoading: Boolean = true,
    val conversations: ImmutableList<ConversationItemUi> = persistentListOf(),
    val canLoadMore: Boolean = false,
    val loadMoreStatus: LoadMoreStatus = LoadMoreStatus.Idle,
    val isOffline: Boolean = false,
    val pendingDeletion: ConversationDeletionUi? = null,
    val isDeleting: Boolean = false,
)

/** A chat waiting for the user to confirm its deletion; [title] names the peer in the dialog. */
@Immutable
@Serializable
internal data class ConversationDeletionUi(val conversationId: String, val title: String)

/** User actions of the Chats tab. */
@Serializable
internal sealed interface ConversationsAction {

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
}

/** One-off events for the Chats tab. */
@Serializable
internal sealed interface ConversationsEffect {

    @Serializable
    data class ShowLoadError(val error: ConversationError) : ConversationsEffect

    @Serializable
    data class ShowDeleteError(val error: ConversationError) : ConversationsEffect
}
