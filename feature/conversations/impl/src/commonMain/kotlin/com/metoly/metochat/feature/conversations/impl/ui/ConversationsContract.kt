@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.conversations.impl.ui

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.feature.conversations.impl.ui.model.ConversationItemUi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/**
 * @property isLoading true until the first result arrives; afterwards the last list stays visible
 * while it is refreshed in the background.
 */
@Immutable
@Serializable
internal data class ConversationsUiState(
    val isLoading: Boolean = true,
    val conversations: ImmutableList<ConversationItemUi> = persistentListOf(),
)

/** One-off events for the Chats tab. */
@Serializable
internal sealed interface ConversationsEffect {

    @Serializable
    data class ShowLoadError(val error: ConversationError) : ConversationsEffect
}
