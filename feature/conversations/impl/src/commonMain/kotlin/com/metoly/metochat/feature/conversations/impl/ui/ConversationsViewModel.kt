package com.metoly.metochat.feature.conversations.impl.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.conversation.usecase.ObserveConversationsUseCase
import com.metoly.metochat.core.domain.presence.usecase.ObserveOnlineUsersUseCase
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.ui.time.MetoDateTimeFormatter
import com.metoly.metochat.feature.conversations.impl.ui.model.toItemUi
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.datetime.TimeZone
import kotlin.time.Clock

/**
 * Live chat list. Conversations and presence are both realtime streams combined into one
 * [state]; nothing is collected imperatively, and the streams stop shortly after the tab leaves
 * the screen while the last state stays available for an instant return.
 */
internal class ConversationsViewModel(
    observeConversations: ObserveConversationsUseCase,
    observeOnlineUsers: ObserveOnlineUsersUseCase,
    private val clock: Clock,
    private val timeZone: () -> TimeZone = { TimeZone.currentSystemDefault() },
) : ViewModel() {

    private val _effects = Channel<ConversationsEffect>(Channel.BUFFERED)
    val effects: Flow<ConversationsEffect> = _effects.receiveAsFlow()

    /** Keeps showing the last good list when a refresh fails, and reports the failure once. */
    private val conversations: Flow<List<ConversationPreview>> = flow {
        var lastLoaded: List<ConversationPreview>? = null
        observeConversations().collect { result ->
            when (result) {
                is AppResult.Success -> {
                    lastLoaded = result.data
                    emit(result.data)
                }
                is AppResult.Failure -> {
                    _effects.send(ConversationsEffect.ShowLoadError(result.error))
                    emit(lastLoaded.orEmpty())
                }
            }
        }
    }

    val state: StateFlow<ConversationsUiState> =
        combine(conversations, observeOnlineUsers()) { previews, onlineUserIds ->
            val zone = timeZone()
            val today = MetoDateTimeFormatter.localDate(clock.now(), zone)
            ConversationsUiState(
                isLoading = false,
                conversations = previews.map { it.toItemUi(onlineUserIds, zone, today) }.toImmutableList(),
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), ConversationsUiState())

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
