@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.forward

import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.connectivity.usecase.ObserveConnectivityUseCase
import com.metoly.metochat.core.domain.conversation.usecase.ObserveConversationsUseCase
import com.metoly.metochat.core.domain.conversation.usecase.LoadMoreConversationsUseCase
import com.metoly.metochat.core.domain.message.usecase.ForwardMessageUseCase
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationKind
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.message.MessageId
import kotlin.time.Clock
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
internal class ForwardViewModel(
    private val sourceConversationId: String,
    private val sourceMessageId: String,
    private val observeConversations: ObserveConversationsUseCase,
    private val loadMoreConversations: LoadMoreConversationsUseCase,
    private val forwardMessage: ForwardMessageUseCase,
    private val observeConnectivity: ObserveConnectivityUseCase,
    private val clock: Clock,
) : ViewModel() {

    private val log = Logger.withTag("ForwardViewModel")

    private val _effects = Channel<ForwardEffect>(Channel.BUFFERED)
    val effects = _effects.receiveAsFlow()

    private val queryFlow = MutableStateFlow("")
    private val isForwardingFlow = MutableStateFlow<Pair<Boolean, String?>>(false to null)
    private val errorFlow = MutableStateFlow<String?>(null)

    private val isOfflineFlow = observeConnectivity()
        .map { isOnline -> !isOnline }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    // Conversations list – like the main list, offline-first.
    private val conversationsFlow = observeConversations()
        .map { result ->
            when (result) {
                is AppResult.Success -> result.data.items.map { it.toTarget() }
                is AppResult.Failure -> {
                    log.w { "Observing conversations for forward failed: ${result.error}" }
                    emptyList()
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val isLoadingFlow = conversationsFlow.map { it.isEmpty() }
        // Keep loading briefly to avoid flash when cache already has data
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    val state: StateFlow<ForwardUiState> = combine(
        conversationsFlow,
        queryFlow.debounce(200.milliseconds),
        isForwardingFlow,
        errorFlow,
        isLoadingFlow,
        isOfflineFlow,
    ) { conversations, query, forwarding, error, isLoading, isOffline ->
        val normalized = query.trim().lowercase()
        val filtered = if (normalized.isEmpty()) conversations else conversations.filter {
            it.title.lowercase().contains(normalized) ||
                (it.subtitle?.lowercase()?.contains(normalized) == true)
        }
        ForwardUiState(
            isLoading = isLoading && conversations.isEmpty(),
            targets = conversations.toImmutableList(),
            filteredTargets = filtered.toImmutableList(),
            query = query,
            isForwarding = forwarding.first,
            forwardingTargetId = forwarding.second,
            error = error,
            isOffline = isOffline,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ForwardUiState(isLoading = true))

    fun onAction(action: ForwardAction) {
        when (action) {
            is ForwardAction.QueryChanged -> queryFlow.value = action.query
            is ForwardAction.SelectTarget -> forwardTo(action.conversationId)
            ForwardAction.Retry -> viewModelScope.launch { loadMoreConversations() }
            ForwardAction.Dismiss -> { /* handled by navigation */ }
        }
    }

    fun loadMore() {
        viewModelScope.launch { loadMoreConversations() }
    }

    private fun forwardTo(targetConversationId: String) {
        if (isForwardingFlow.value.first) return
        isForwardingFlow.value = true to targetConversationId
        errorFlow.value = null
        viewModelScope.launch {
            val result = forwardMessage(
                sourceId = MessageId(sourceMessageId),
                targetConversationId = ConversationId(targetConversationId),
            )
            isForwardingFlow.value = false to null
            when (result) {
                is AppResult.Success -> _effects.send(ForwardEffect.Forwarded(targetConversationId))
                is AppResult.Failure -> {
                    val message = result.error.toString()
                    errorFlow.value = message
                    _effects.send(ForwardEffect.ShowError(message))
                    log.w { "Forwarding message $sourceMessageId to $targetConversationId failed: ${result.error}" }
                }
            }
        }
    }

    private fun ConversationPreview.toTarget(): ForwardTargetUi = when (kind) {
        ConversationKind.Direct -> {
            val peer = requireNotNull(peer) { "Direct conversation without peer" }
            ForwardTargetUi(
                conversationId = id.value,
                title = peer.displayName,
                subtitle = lastMessage?.let { lastMessageSubtitle(it) },
                avatarUrl = peer.avatarUrl,
                photoPath = null,
                isGroup = false,
                isOnline = false,
            )
        }
        ConversationKind.Group -> ForwardTargetUi(
            conversationId = id.value,
            title = title ?: "Group",
            subtitle = lastMessage?.let { lastMessageSubtitle(it) } ?: participantCountText(),
            avatarUrl = null,
            photoPath = groupPhotoPath,
            isGroup = true,
        )
    }

    private fun ConversationPreview.participantCountText(): String = "${participants.size} members"

    private fun lastMessageSubtitle(last: LastMessagePreview): String = when {
        last.text.isNotBlank() -> last.text
        last.fileName != null -> last.fileName
        last.attachmentCount > 0 -> "${last.attachmentCount} attachments"
        else -> last.kind.name
    }
}
