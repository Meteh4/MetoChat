@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.chat.impl.ui

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.feature.chat.impl.ui.model.ChatItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.ChatPeerUi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/**
 * @property peer `null` until the conversation is loaded.
 * @property isUnavailable the conversation does not exist or the user left it.
 * @property isLoading no messages to show yet (first load).
 * @property items newest first.
 */
@Immutable
@Serializable
internal data class ChatUiState(
    val peer: ChatPeerUi? = null,
    val isPeerOnline: Boolean = false,
    val isPeerTyping: Boolean = false,
    val isUnavailable: Boolean = false,
    val isLoading: Boolean = true,
    val items: ImmutableList<ChatItemUi> = persistentListOf(),
    val canLoadOlder: Boolean = false,
    val isLoadingOlder: Boolean = false,
)

@Serializable
internal sealed interface ChatAction {

    @Serializable
    data class SendMessage(val text: String) : ChatAction

    /** The composer text changed (not stored: R-PERF-10); drives the typing indicator. */
    @Serializable
    data class InputChanged(val hasText: Boolean) : ChatAction

    @Serializable
    data object LoadOlderMessages : ChatAction

    @Serializable
    data class RetryMessage(val clientId: String) : ChatAction

    @Serializable
    data class DeleteMessage(val clientId: String) : ChatAction

    /** The screen is resumed (`true`) or paused; messages are marked as read only while visible. */
    @Serializable
    data class VisibilityChanged(val isVisible: Boolean) : ChatAction
}

@Serializable
internal sealed interface ChatEffect {

    @Serializable
    data class ShowMessageError(val error: MessageError) : ChatEffect

    @Serializable
    data class ShowConversationError(val error: ConversationError) : ChatEffect
}
