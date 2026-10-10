package com.metoly.metochat.feature.chat.impl.ui.starred

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.message.usecase.LoadStarredMessagesUseCase
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import kotlin.time.Instant
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Pages through the starred messages; each page continues after the last message shown. */
internal class StarredMessagesViewModel(
    private val loadStarredMessages: LoadStarredMessagesUseCase,
) : ViewModel() {

    private val _state = MutableStateFlow(StarredMessagesUi())
    val state: StateFlow<StarredMessagesUi> = _state.asStateFlow()

    private var isRequestRunning = false

    init {
        loadPage(before = null)
    }

    fun onAction(action: StarredMessagesAction) {
        when (action) {
            StarredMessagesAction.LoadMore -> if (_state.value.canLoadMore) loadPage(cursor())
            StarredMessagesAction.Retry -> loadPage(cursor())
        }
    }

    /** The send time of the oldest message shown, or `null` before the first page arrived. */
    private fun cursor(): Instant? = _state.value.items.lastOrNull()?.sentAt

    private fun loadPage(before: Instant?) {
        if (isRequestRunning) return
        isRequestRunning = true
        _state.update { it.copy(isLoading = true, hasFailed = false) }
        viewModelScope.launch {
            when (val result = loadStarredMessages(before)) {
                is AppResult.Success -> _state.update { state ->
                    state.copy(
                        items = (state.items + result.data.map { it.toUi() }).toImmutableList(),
                        canLoadMore = result.data.isNotEmpty(),
                    )
                }
                is AppResult.Failure -> _state.update { it.copy(hasFailed = true) }
            }
            _state.update { it.copy(isLoading = false) }
            isRequestRunning = false
        }
    }

    private fun Message.toUi(): StarredMessageUi = StarredMessageUi(
        messageId = id.value,
        conversationId = conversationId.value,
        text = (content as? MessageContent.Text)?.body,
        sentAt = sentAt,
    )
}
