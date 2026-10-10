@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.chat.impl.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.onFailure
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import com.metoly.metochat.core.domain.message.MessageActionPolicy
import com.metoly.metochat.core.domain.message.TypingTimings
import com.metoly.metochat.core.model.giphy.GiphyError
import com.metoly.metochat.core.model.giphy.GiphySticker
import com.metoly.metochat.core.model.message.GiphyStickerIds
import com.metoly.metochat.core.domain.validation.MessageDraftValidator
import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.media.DeviceMedia
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.media.MediaLibraryError
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.media.RecordingError
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.message.OutgoingMessageStatus
import com.metoly.metochat.core.model.message.ReplyPreview
import com.metoly.metochat.core.model.message.toReplyPreview
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.ui.paging.LoadMoreController
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.core.ui.time.MetoDateTimeFormatter
import com.metoly.metochat.feature.chat.impl.ui.model.AttachSource
import com.metoly.metochat.feature.chat.impl.ui.model.ChatItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.ComposerModeUi
import com.metoly.metochat.feature.chat.impl.ui.model.GiphyStickerAssetErrorUi
import com.metoly.metochat.feature.chat.impl.ui.model.GiphyStickerAssetUi
import com.metoly.metochat.feature.chat.impl.ui.model.GiphyStickerPickerErrorUi
import com.metoly.metochat.feature.chat.impl.ui.model.GiphyStickerPickerUiState
import com.metoly.metochat.feature.chat.impl.ui.model.GiphyStickerUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageActionsUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageDeletionUi
import com.metoly.metochat.feature.chat.impl.ui.model.RecentMediaUi
import com.metoly.metochat.feature.chat.impl.ui.model.RecordingUi
import com.metoly.metochat.feature.chat.impl.ui.model.StagedAttachmentUi
import com.metoly.metochat.feature.chat.impl.ui.model.attachmentKindOf
import com.metoly.metochat.feature.chat.impl.ui.model.buildChatItems
import com.metoly.metochat.feature.chat.impl.ui.model.buildDrafts
import com.metoly.metochat.feature.chat.impl.ui.model.toChatPeerUi
import com.metoly.metochat.feature.chat.impl.ui.model.toRecentMediaItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.toReplyUi
import com.metoly.metochat.feature.chat.impl.ui.typing.toTypingSignals
import kotlin.time.Clock
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/** What is known about the conversation itself. */
@Serializable
private sealed interface ConversationState {

    @Serializable
    data object Loading : ConversationState

    @Serializable
    data object Unavailable : ConversationState

    @Serializable
    data class Loaded(val preview: ConversationPreview) : ConversationState
}

private data class LoadedGiphyRendition(
    val mediaBytes: ByteArray,
    val fallbackUrls: List<String>,
)

/**
 * State that only this screen changes (composer, document opening, message and chat actions).
 *
 * @property replyTo what the next message quotes; set together with [ComposerModeUi.Replying].
 * @property recentMedia the recent photos of the attachment panel.
 * @property importingRecentMedia recent photos being prepared before they are staged.
 */
@Serializable
private data class LocalState(
    val attachments: ImmutableList<StagedAttachmentUi> = persistentListOf(),
    val openingDocumentKey: String? = null,
    val composerMode: ComposerModeUi = ComposerModeUi.Compose,
    val replyTo: ReplyPreview? = null,
    val messageActions: MessageActionsUi? = null,
    val messageDeletion: MessageDeletionUi? = null,
    val isDeleteChatDialogVisible: Boolean = false,
    val isDeletingChat: Boolean = false,
    val recentMedia: RecentMediaUi = RecentMediaUi.Hidden,
    val importingRecentMedia: ImmutableList<String> = persistentListOf(),
    val giphyStickerPicker: GiphyStickerPickerUiState = GiphyStickerPickerUiState(),
    val giphyStickerAssets: ImmutableList<GiphyStickerAssetUi> = persistentListOf(),
)

/** [LocalState] with the paging status and connectivity. */
@Serializable
private data class ScreenState(
    val local: LocalState,
    val loadOlderStatus: LoadMoreStatus,
    val isOffline: Boolean,
    val isScreenVisible: Boolean,
)

/** The message list part of [ChatUiState]. */
@Serializable
private data class MessagesState(
    val isLoaded: Boolean = false,
    val items: ImmutableList<ChatItemUi> = persistentListOf(),
    val canLoadOlder: Boolean = false,
)

/**
 * One conversation (MVI): every source is a live stream (conversation, messages, typing, presence)
 * combined into a single [state]. The streams stop shortly after the screen goes away and the
 * message cache in the repository makes a return instant.
 *
 * Messages are marked as read only while the screen is visible, and the composer text never
 * enters the state (R-PERF-10): only "has text" edits arrive, to drive the typing indicator.
 *
 * Picked files wait in [ChatUiState.attachments] until sent. A voice recording in progress is
 * published separately in [recording] (it changes ten times per second and must not rebuild the
 * whole screen state).
 *
 * Message actions (reply, edit, react, delete) are offered by [MessageActionPolicy] from the
 * stored message; the server checks them again, and a refusal is shown as an error. Replying and
 * editing are composer modes ([ChatUiState.composerMode]): the next send quotes, or saves the edit.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
internal class ChatViewModel(
    private val conversationId: ConversationId,
    private val useCases: ChatUseCases,
    private val clock: Clock,
    private val timeZone: () -> TimeZone = { TimeZone.currentSystemDefault() },
    mappingDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    private val log = Logger.withTag("ChatViewModel")

    private val _effects = Channel<ChatEffect>(Channel.BUFFERED)
    val effects: Flow<ChatEffect> = _effects.receiveAsFlow()

    private val isVisible = MutableStateFlow(false)
    private val localState = MutableStateFlow(LocalState())
    private val _recording = MutableStateFlow<RecordingUi?>(null)
    private var recordingJob: Job? = null

    /** The voice recording in progress, `null` when not recording. */
    val recording: StateFlow<RecordingUi?> = _recording.asStateFlow()
    /** The recent photos last loaded, by id (what [ChatAction.ToggleRecentMedia] imports). */
    private var recentDeviceMedia: Map<String, DeviceMedia> = emptyMap()
    private var recentMediaJob: Job? = null
    private var giphySearchJob: Job? = null
    private val giphyStickerPreviewJobs = mutableMapOf<String, Job>()
    private val giphyStickerAssetJobs = mutableMapOf<String, Job>()
    private val composerEdits = MutableSharedFlow<Boolean>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    private val olderMessages = LoadMoreController(
        scope = viewModelScope,
        load = { useCases.loadOlderMessages(conversationId) },
        onFailure = { error -> _effects.send(ChatEffect.ShowMessageError(error)) },
    )

    /** Screen-local state with the paging status and connectivity, which change rarely. */
    private val screen: Flow<ScreenState> = combine(
        localState,
        olderMessages.status,
        useCases.observeConnectivity().onStart { emit(true) },
        isVisible,
    ) { local, loadOlderStatus, isOnline, isScreenVisible ->
        ScreenState(local, loadOlderStatus, isOffline = !isOnline, isScreenVisible = isScreenVisible)
    }

    /**
     * Keeps the last good value when a refresh fails, and reports the failure once. A state flow,
     * so the value survives the pause while the screen is away (see [state]).
     */
    private val conversation: StateFlow<ConversationState> = flow {
        useCases.observeConversation(conversationId).collect { result ->
            when (result) {
                is AppResult.Success -> emit(result.data?.let { ConversationState.Loaded(it) } ?: ConversationState.Unavailable)
                is AppResult.Failure -> _effects.send(ChatEffect.ShowConversationError(result.error))
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), ConversationState.Loading)

    private val timeline: SharedFlow<MessageTimeline> = flow {
        useCases.observeMessages(conversationId).collect { result ->
            when (result) {
                is AppResult.Success -> emit(result.data)
                is AppResult.Failure -> _effects.send(ChatEffect.ShowMessageError(result.error))
            }
        }
    }.shareIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), replay = 1)

    private val peerLastReadAt = conversation.map { (it as? ConversationState.Loaded)?.preview?.peerLastReadAt }.distinctUntilChanged()

    /**
     * A state flow rather than `onStart { emit(MessagesState()) }`: when the streams restart after
     * the screen was away (media viewer, app in the background), the chat keeps showing its
     * messages instead of flashing the loading placeholder, which would also recreate the list
     * and lose the reading position.
     */
    private val messages: StateFlow<MessagesState> = combine(timeline, peerLastReadAt) { timeline, readAt ->
        val zone = timeZone()
        MessagesState(
            isLoaded = timeline.isLoaded,
            items = buildChatItems(
                timeline = timeline,
                peerLastReadAt = readAt,
                timeZone = zone,
                today = MetoDateTimeFormatter.localDate(clock.now(), zone),
            ),
            canLoadOlder = timeline.hasOlderMessages,
        )
    }
        .flowOn(mappingDispatcher)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), MessagesState())

    private val peerId: Flow<UserId?> = conversation.map { (it as? ConversationState.Loaded)?.preview?.peer?.id }.distinctUntilChanged()

    private val isPeerOnline: Flow<Boolean> = peerId.flatMapLatest { id ->
        if (id == null) {
            emptyFlow()
        } else {
            useCases.observeOnlineUsers().map { online -> id in online }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), false)

    private val isPeerTyping: Flow<Boolean> = useCases.observeTypingUsers(conversationId)
        .map { it.isNotEmpty() }
        .distinctUntilChanged()
        .onStart { emit(false) }

    val state: StateFlow<ChatUiState> = combine(
        conversation,
        messages,
        isPeerOnline,
        isPeerTyping,
        screen,
    ) { conversation, messages, online, typing, screen ->
        val local = screen.local
        val loaded = conversation as? ConversationState.Loaded
        val empty = messages.items.isEmpty()
        ChatUiState(
            peer = loaded?.preview?.peer?.toChatPeerUi(),
            isPeerOnline = online,
            isPeerTyping = typing,
            isUnavailable = conversation is ConversationState.Unavailable && empty,
            isLoading = !messages.isLoaded && empty && conversation !is ConversationState.Unavailable,
            items = messages.items,
            canLoadOlder = messages.canLoadOlder,
            loadOlderStatus = screen.loadOlderStatus,
            attachments = local.attachments,
            canRecordVoice = useCases.media.startVoiceRecording.isSupported,
            openingDocumentKey = local.openingDocumentKey,
            isOffline = screen.isOffline,
            composerMode = local.composerMode,
            messageActions = local.messageActions,
            messageDeletion = local.messageDeletion,
            isDeleteChatDialogVisible = local.isDeleteChatDialogVisible,
            isDeletingChat = local.isDeletingChat,
            recentMedia = local.recentMedia,
            selectedRecentMedia = local.attachments.mapNotNull { it.libraryId }.toImmutableList(),
            importingRecentMedia = local.importingRecentMedia,
            giphyStickerPicker = local.giphyStickerPicker,
            giphyStickerAssets = local.giphyStickerAssets,
            isScreenVisible = screen.isScreenVisible,
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        ChatUiState(canRecordVoice = useCases.media.startVoiceRecording.isSupported),
    )

    init {
        markAsReadWhileVisible()
        publishTypingSignals()
    }

    fun onAction(action: ChatAction) {
        when (action) {
            is ChatAction.SendMessage -> send(action.text)
            is ChatAction.SendSticker -> sendOne(action.draft)
            is ChatAction.SendGiphySticker -> sendGiphySticker(action)
            ChatAction.OpenStickerPicker -> openGiphyStickerPicker()
            is ChatAction.SearchGiphyStickers -> searchGiphyStickers(action.query)
            ChatAction.DismissStickerPicker -> dismissGiphyStickerPicker()
            is ChatAction.RegisterGiphyAction -> registerGiphyAction(action.url)
            is ChatAction.LoadGiphyStickerPreview -> loadGiphyStickerPreview(action.id, action.url)
            is ChatAction.FallbackGiphyStickerPreview -> fallbackGiphyStickerPreview(action.id)
            is ChatAction.UnloadGiphyStickerPreview -> unloadGiphyStickerPreview(action.id, action.url)
            is ChatAction.LoadGiphyStickerAsset -> loadGiphyStickerAsset(action.messageKey, action.id)
            is ChatAction.FallbackGiphyStickerAsset -> fallbackGiphyStickerAsset(action.messageKey, action.id)
            is ChatAction.UnloadGiphyStickerAsset -> unloadGiphyStickerAsset(action.messageKey)
            is ChatAction.SendPoll -> sendOne(action.draft)
            is ChatAction.VoteOnPoll -> votePoll(action.messageId, action.optionIds)
            is ChatAction.InputChanged -> composerEdits.tryEmit(action.hasText)
            is ChatAction.AttachFiles -> attach(action.files, action.source, action.unreadableCount)
            is ChatAction.RemoveAttachment -> removeAttachment(action.key)
            ChatAction.StartRecording -> startRecording()
            is ChatAction.StopRecording -> stopRecording(send = action.send)
            ChatAction.MicrophonePermissionDenied -> emit(ChatEffect.ShowRecordingError(RecordingError.PermissionDenied))
            is ChatAction.PrepareAudio -> prepareAudio(action.key, action.source)
            is ChatAction.OpenDocument -> openDocument(action)
            ChatAction.DocumentNotOpenable -> emit(ChatEffect.ShowNoAppForDocument)
            ChatAction.LoadOlderMessages -> olderMessages.loadMore()
            ChatAction.RetryLoadOlderMessages -> olderMessages.retry()
            is ChatAction.RetryMessage -> useCases.retryMessage(conversationId, ClientMessageId(action.clientId))
            is ChatAction.DeleteMessage -> useCases.discardMessage(conversationId, ClientMessageId(action.clientId))
            is ChatAction.OpenMessageActions -> openMessageActions(action.key)
            ChatAction.DismissMessageActions -> localState.update { it.copy(messageActions = null) }
            is ChatAction.ToggleReaction -> toggleReaction(action.messageId, action.emoji)
            is ChatAction.ToggleStar -> toggleStar(action.messageId, action.starred)
            is ChatAction.StartReply -> startReply(action.key)
            is ChatAction.StartEdit -> startEdit(action.messageId)
            ChatAction.CancelComposerMode -> localState.update { it.copy(composerMode = ComposerModeUi.Compose, replyTo = null) }
            is ChatAction.RequestMessageDeletion -> requestMessageDeletion(action.key)
            is ChatAction.ConfirmMessageDeletion -> deleteMessage(forEveryone = action.forEveryone)
            ChatAction.DismissMessageDeletion -> localState.update { it.copy(messageDeletion = null) }
            ChatAction.RequestChatDeletion -> localState.update { it.copy(isDeleteChatDialogVisible = true) }
            ChatAction.ConfirmChatDeletion -> deleteChat()
            ChatAction.DismissChatDeletion -> localState.update { local ->
                if (local.isDeletingChat) local else local.copy(isDeleteChatDialogVisible = false)
            }
            ChatAction.LoadRecentMedia -> loadRecentMedia()
            ChatAction.PhotoAccessDenied -> localState.update { it.copy(recentMedia = RecentMediaUi.NeedsAccess(isDenied = true)) }
            is ChatAction.ToggleRecentMedia -> toggleRecentMedia(action.id)
            is ChatAction.VisibilityChanged -> {
                isVisible.value = action.isVisible
                // Back from the system settings or another app: the access or the photos may have changed.
                if (action.isVisible && localState.value.recentMedia != RecentMediaUi.Hidden) loadRecentMedia()
                if (!action.isVisible) {
                    composerEdits.tryEmit(false)
                    // Leaving the screen (or the app) never records or sends behind the user's back.
                    stopRecording(send = false)
                    clearGiphyStickerPreviews()
                    clearGiphyStickerAssets()
                }
            }
        }
    }

    /** Sends one message that is not staged (a sticker or a poll), validated like any message; the reply it quotes is used up. */
    private fun sendOne(draft: MessageDraft) {
        val normalized = MessageDraftValidator.normalize(draft)
        MessageDraftValidator.validate(normalized)?.let { error ->
            emit(ChatEffect.ShowMessageError(error))
            return
        }
        useCases.sendMessage(conversationId, normalized, replyTo = localState.value.replyTo)
            .onFailure { error -> emit(ChatEffect.ShowMessageError(error)) }
        localState.update { it.copy(replyTo = null) }
    }

    private fun openGiphyStickerPicker() {
        localState.update { it.copy(giphyStickerPicker = GiphyStickerPickerUiState(isLoading = true)) }
        searchGiphyStickers("")
    }

    /** Exact user query, capped at the provider's 50-character maximum. */
    private fun searchGiphyStickers(query: String) {
        val exactQuery = query.take(MAX_GIPHY_QUERY_LENGTH)
        clearGiphyStickerPreviews()
        giphySearchJob?.cancel()
        localState.update { local ->
            local.copy(
                giphyStickerPicker = GiphyStickerPickerUiState(query = exactQuery, isLoading = true),
            )
        }
        giphySearchJob = viewModelScope.launch {
            if (exactQuery.isNotEmpty()) delay(GIPHY_SEARCH_DEBOUNCE_MILLIS)
            if (localState.value.giphyStickerPicker.query != exactQuery) return@launch
            when (val result = useCases.giphy.search(exactQuery)) {
                is AppResult.Success -> {
                    val stickers = result.data
                        .filter { GiphyStickerIds.isValid(it.id) }
                        .map(GiphySticker::toPickerUi)
                        .toImmutableList()
                    localState.update { local ->
                        if (local.giphyStickerPicker.query != exactQuery) local else {
                            local.copy(
                                giphyStickerPicker = local.giphyStickerPicker.copy(
                                    stickers = stickers,
                                    isLoading = false,
                                    error = null,
                                ),
                            )
                        }
                    }
                }
                is AppResult.Failure -> localState.update { local ->
                    if (local.giphyStickerPicker.query != exactQuery) local else {
                        local.copy(
                            giphyStickerPicker = local.giphyStickerPicker.copy(
                                isLoading = false,
                                error = result.error.toPickerError(),
                            ),
                        )
                    }
                }
            }
        }
    }

    private fun dismissGiphyStickerPicker() {
        clearGiphyStickerPreviews()
        giphySearchJob?.cancel()
        giphySearchJob = null
        localState.update { it.copy(giphyStickerPicker = GiphyStickerPickerUiState()) }
    }

    private fun sendGiphySticker(action: ChatAction.SendGiphySticker) {
        if (!GiphyStickerIds.isValid(action.id)) {
            sendOne(MessageDraft.GiphySticker(action.id))
            return
        }
        sendOne(MessageDraft.GiphySticker(action.id))
        action.onClickUrl?.let(::registerGiphyAction)
        action.onSendUrl?.let(::registerGiphyAction)
    }

    private fun registerGiphyAction(url: String) {
        if (url.isBlank()) return
        viewModelScope.launch {
            useCases.giphy.registerAction(url).onFailure { error ->
                log.w { "GIPHY analytics registration failed: $error" }
            }
        }
    }

    private fun loadGiphyStickerPreview(id: String, url: String) {
        if (!isVisible.value || url.isBlank()) return
        val result = localState.value.giphyStickerPicker.stickers.firstOrNull {
            it.id == id && it.previewUrl == url
        } ?: return
        if (result.isLoading || result.mediaBytes != null) return

        giphyStickerPreviewJobs.remove(id)?.cancel()
        localState.update { local ->
            local.copy(
                giphyStickerPicker = local.giphyStickerPicker.copy(
                    stickers = local.giphyStickerPicker.stickers.map { sticker ->
                        if (sticker.id == id) sticker.copy(isLoading = true, isUnavailable = false) else sticker
                    }.toImmutableList(),
                ),
            )
        }
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            when (val mediaResult = useCases.giphy.loadMedia(url)) {
                is AppResult.Failure -> localState.update { local ->
                    local.copy(
                        giphyStickerPicker = local.giphyStickerPicker.copy(
                            stickers = local.giphyStickerPicker.stickers.map { sticker ->
                                if (sticker.id != id || sticker.previewUrl != url || !sticker.isLoading) sticker
                                else sticker.previewFallbackUrl?.let { fallbackUrl ->
                                    sticker.copy(
                                        previewUrl = fallbackUrl,
                                        previewFallbackUrl = null,
                                        isLoading = false,
                                        mediaBytes = null,
                                    )
                                } ?: sticker.copy(isLoading = false, isUnavailable = true)
                            }.toImmutableList(),
                        ),
                    )
                }
                is AppResult.Success -> {
                    val stillRequested = isVisible.value && localState.value.giphyStickerPicker.stickers.any {
                        it.id == id && it.previewUrl == url && it.isLoading
                    }
                    if (!stillRequested) return@launch
                    localState.update { local ->
                        local.copy(
                            giphyStickerPicker = local.giphyStickerPicker.copy(
                                stickers = local.giphyStickerPicker.stickers.map { sticker ->
                                    if (sticker.id == id && sticker.previewUrl == url) {
                                        sticker.copy(isLoading = false, isUnavailable = false, mediaBytes = mediaResult.data)
                                    } else sticker
                                }.toImmutableList(),
                            ),
                        )
                    }
                    result.onLoadUrl?.let(::registerGiphyAction)
                }
            }
        }
        giphyStickerPreviewJobs[id] = job
        job.invokeOnCompletion {
            if (giphyStickerPreviewJobs[id] === job) giphyStickerPreviewJobs.remove(id)
        }
        job.start()
    }

    private fun fallbackGiphyStickerPreview(id: String) {
        val sticker = localState.value.giphyStickerPicker.stickers.firstOrNull { it.id == id } ?: return
        val fallbackUrl = sticker.previewFallbackUrl
        if (fallbackUrl == null) {
            localState.update { local ->
                local.copy(
                    giphyStickerPicker = local.giphyStickerPicker.copy(
                        stickers = local.giphyStickerPicker.stickers.map { item ->
                            if (item.id == id) item.copy(isUnavailable = true, isLoading = false, mediaBytes = null) else item
                        }.toImmutableList(),
                    ),
                )
            }
            return
        }
        giphyStickerPreviewJobs.remove(id)?.cancel()
        localState.update { local ->
            local.copy(
                giphyStickerPicker = local.giphyStickerPicker.copy(
                    stickers = local.giphyStickerPicker.stickers.map { item ->
                        if (item.id == id) item.copy(
                            previewUrl = fallbackUrl,
                            previewFallbackUrl = null,
                            isLoading = false,
                            isUnavailable = false,
                            mediaBytes = null,
                        ) else item
                    }.toImmutableList(),
                ),
            )
        }
    }

    private fun unloadGiphyStickerPreview(id: String, url: String) {
        val requested = localState.value.giphyStickerPicker.stickers.any {
            it.id == id && it.previewUrl == url
        }
        if (!requested) return
        giphyStickerPreviewJobs.remove(id)?.cancel()
        localState.update { local ->
            local.copy(
                giphyStickerPicker = local.giphyStickerPicker.copy(
                    stickers = local.giphyStickerPicker.stickers.map { sticker ->
                        if (sticker.id == id && sticker.previewUrl == url) {
                            sticker.copy(isLoading = false, mediaBytes = null)
                        } else sticker
                    }.toImmutableList(),
                ),
            )
        }
    }

    private fun clearGiphyStickerPreviews() {
        giphyStickerPreviewJobs.values.forEach { it.cancel() }
        giphyStickerPreviewJobs.clear()
        localState.update { local ->
            local.copy(
                giphyStickerPicker = local.giphyStickerPicker.copy(
                    stickers = local.giphyStickerPicker.stickers.map { it.copy(isLoading = false, mediaBytes = null) }.toImmutableList(),
                ),
            )
        }
    }

    private fun loadGiphyStickerAsset(messageKey: String, id: String) {
        if (!isVisible.value || !GiphyStickerIds.isValid(id)) return
        val existing = localState.value.giphyStickerAssets.firstOrNull { it.messageKey == messageKey }
        if (existing?.id == id && (existing.isLoading || existing.mediaBytes != null)) return

        giphyStickerAssetJobs.remove(messageKey)?.cancel()
        localState.update { local ->
            local.copy(
                giphyStickerAssets = local.giphyStickerAssets
                    .filterNot { it.messageKey == messageKey }
                    .plus(GiphyStickerAssetUi(messageKey = messageKey, id = id, title = "", isLoading = true))
                    .toImmutableList(),
            )
        }
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            when (val stickerResult = useCases.giphy.getById(id)) {
                is AppResult.Failure -> setGiphyAssetError(messageKey, id, stickerResult.error)
                is AppResult.Success -> {
                    val sticker = stickerResult.data
                    val mediaUrls = listOfNotNull(sticker.mediaUrl) + sticker.fallbackMediaUrls
                    if (mediaUrls.isEmpty()) {
                        log.w { "GIPHY sticker id=$id resolved without a supported WebP rendition" }
                        setGiphyAssetError(messageKey, id, GiphyError.Unavailable, sticker)
                        return@launch
                    }
                    when (val mediaResult = loadGiphyRendition(mediaUrls)) {
                        is AppResult.Failure -> setGiphyAssetError(messageKey, id, mediaResult.error, sticker)
                        is AppResult.Success -> {
                            val stillRequested = isVisible.value && localState.value.giphyStickerAssets.any {
                                it.messageKey == messageKey && it.id == id && it.isLoading
                            }
                            if (!stillRequested) return@launch
                            localState.update { local ->
                                local.copy(
                                    giphyStickerAssets = local.giphyStickerAssets.map { asset ->
                                        if (asset.messageKey == messageKey && asset.id == id) {
                                            GiphyStickerAssetUi(
                                                messageKey = messageKey,
                                                id = id,
                                                title = sticker.title,
                                                attributionName = sticker.attributionName,
                                                mediaBytes = mediaResult.data.mediaBytes,
                                                fallbackMediaUrls = mediaResult.data.fallbackUrls,
                                            )
                                        } else asset
                                    }.toImmutableList(),
                                )
                            }
                            sticker.analytics?.onLoadUrl?.let(::registerGiphyAction)
                        }
                    }
                }
            }
        }
        giphyStickerAssetJobs[messageKey] = job
        job.invokeOnCompletion {
            if (giphyStickerAssetJobs[messageKey] === job) giphyStickerAssetJobs.remove(messageKey)
        }
        job.start()
    }

    private fun fallbackGiphyStickerAsset(messageKey: String, id: String) {
        if (!isVisible.value) return
        val asset = localState.value.giphyStickerAssets.firstOrNull { it.messageKey == messageKey && it.id == id } ?: return
        val fallbackUrls = asset.fallbackMediaUrls
        if (fallbackUrls.isEmpty()) {
            log.w { "GIPHY sticker id=$id could not be decoded and no lower-size WebP rendition remains" }
            localState.update { local ->
                local.copy(
                    giphyStickerAssets = local.giphyStickerAssets.map { current ->
                        if (current.messageKey == messageKey && current.id == id) {
                            current.copy(mediaBytes = null, isLoading = false, error = GiphyStickerAssetErrorUi.Unavailable)
                        } else current
                    }.toImmutableList(),
                )
            }
            return
        }

        giphyStickerAssetJobs.remove(messageKey)?.cancel()
        localState.update { local ->
            local.copy(
                giphyStickerAssets = local.giphyStickerAssets.map { current ->
                    if (current.messageKey == messageKey && current.id == id) {
                        current.copy(mediaBytes = null, isLoading = true, error = null, fallbackMediaUrls = emptyList())
                    } else current
                }.toImmutableList(),
            )
        }
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            when (val result = loadGiphyRendition(fallbackUrls)) {
                is AppResult.Failure -> setGiphyAssetError(messageKey, id, result.error)
                is AppResult.Success -> {
                    val stillRequested = isVisible.value && localState.value.giphyStickerAssets.any {
                        it.messageKey == messageKey && it.id == id && it.isLoading
                    }
                    if (!stillRequested) return@launch
                    localState.update { local ->
                        local.copy(
                            giphyStickerAssets = local.giphyStickerAssets.map { current ->
                                if (current.messageKey == messageKey && current.id == id) {
                                    current.copy(
                                        mediaBytes = result.data.mediaBytes,
                                        fallbackMediaUrls = result.data.fallbackUrls,
                                        isLoading = false,
                                        error = null,
                                    )
                                } else current
                            }.toImmutableList(),
                        )
                    }
                }
            }
        }
        giphyStickerAssetJobs[messageKey] = job
        job.invokeOnCompletion {
            if (giphyStickerAssetJobs[messageKey] === job) giphyStickerAssetJobs.remove(messageKey)
        }
        job.start()
    }

    private suspend fun loadGiphyRendition(urls: List<String>): AppResult<LoadedGiphyRendition, GiphyError> {
        var lastError: GiphyError = GiphyError.Unavailable
        for (index in urls.indices) {
            when (val result = useCases.giphy.loadMedia(urls[index])) {
                is AppResult.Success -> return AppResult.Success(
                    LoadedGiphyRendition(mediaBytes = result.data, fallbackUrls = urls.drop(index + 1)),
                )
                is AppResult.Failure -> {
                    lastError = result.error
                    if (result.error == GiphyError.NotConfigured) return AppResult.Failure(lastError)
                }
            }
        }
        return AppResult.Failure(lastError)
    }

    private fun setGiphyAssetError(
        messageKey: String,
        id: String,
        error: GiphyError,
        sticker: GiphySticker? = null,
    ) {
        if (!isVisible.value) return
        log.w { "GIPHY sticker id=$id unavailable in message bubble: $error" }
        localState.update { local ->
            local.copy(
                giphyStickerAssets = local.giphyStickerAssets.map { asset ->
                    if (asset.messageKey == messageKey && asset.id == id && asset.isLoading) {
                        GiphyStickerAssetUi(
                            messageKey = messageKey,
                            id = id,
                            title = sticker?.title.orEmpty(),
                            attributionName = sticker?.attributionName,
                            error = error.toAssetError(),
                        )
                    } else asset
                }.toImmutableList(),
            )
        }
    }

    private fun unloadGiphyStickerAsset(messageKey: String) {
        giphyStickerAssetJobs.remove(messageKey)?.cancel()
        localState.update { local ->
            local.copy(giphyStickerAssets = local.giphyStickerAssets.filterNot { it.messageKey == messageKey }.toImmutableList())
        }
    }

    private fun clearGiphyStickerAssets() {
        giphyStickerAssetJobs.values.forEach { it.cancel() }
        giphyStickerAssetJobs.clear()
        localState.update { it.copy(giphyStickerAssets = persistentListOf()) }
    }

    /**
     * Sends the staged files (photos as one album, every video and document on its own, [text] as
     * the caption of the first) or [text] alone. Everything is validated before anything is sent,
     * so a send never goes out half.
     */
    private fun send(text: String) {
        val local = localState.value
        (local.composerMode as? ComposerModeUi.Editing)?.let { editing ->
            saveEdit(editing, text)
            return
        }
        val drafts = buildDrafts(local.attachments, text)
            .map(MessageDraftValidator::normalize)
        if (drafts.isEmpty()) {
            emit(ChatEffect.ShowMessageError(MessageError.Blank))
            return
        }
        drafts.firstNotNullOfOrNull(MessageDraftValidator::validate)?.let { error ->
            emit(ChatEffect.ShowMessageError(error))
            return
        }
        // Only the first message of a send quotes (an album and its caption are one message).
        drafts.forEachIndexed { index, draft ->
            useCases.sendMessage(conversationId, draft, replyTo = local.replyTo.takeIf { index == 0 })
                .onFailure { error -> emit(ChatEffect.ShowMessageError(error)) }
        }
        localState.update { it.copy(attachments = persistentListOf(), composerMode = ComposerModeUi.Compose, replyTo = null) }
        composerEdits.tryEmit(false)
    }

    /** Saves an edit; when it fails the edit (and its text) come back, so nothing typed is lost. */
    private fun saveEdit(editing: ComposerModeUi.Editing, text: String) {
        localState.update { it.copy(composerMode = ComposerModeUi.Compose) }
        composerEdits.tryEmit(false)
        val message = storedMessage(MessageId(editing.messageId))
        if (message != null && MessageActionPolicy.editableText(message) == text.trim()) return
        viewModelScope.launch {
            useCases.editMessage(conversationId, MessageId(editing.messageId), text, editing.isCaption).onFailure { error ->
                localState.update { local ->
                    if (local.composerMode == ComposerModeUi.Compose) local.copy(composerMode = editing, replyTo = null) else local
                }
                emit(ChatEffect.FillComposer(text))
                emit(ChatEffect.ShowMessageError(error))
            }
        }
    }

    private fun openMessageActions(key: String) {
        val current = timeline.replayCache.lastOrNull() ?: return
        val stored = current.messages.firstOrNull { it.itemKey() == key }
        val actions = if (stored != null) {
            val viewer = current.viewerId
            MessageActionsUi(
                key = key,
                messageId = stored.id.value,
                clientId = stored.clientId.value,
                reactions = if (MessageActionPolicy.canReact(stored)) QuickReactions else persistentListOf(),
                selectedReaction = stored.reactions.firstOrNull { it.userId == viewer }?.emoji,
                canReply = MessageActionPolicy.canReply(stored),
                canEdit = MessageActionPolicy.canEdit(stored, viewer, clock.now()),
                copyText = MessageActionPolicy.copyableText(stored),
                canOpenInViewer = stored.content.isSound(),
                canDelete = true,
                isStarred = stored.isStarred,
            )
        } else {
            // Not stored yet: it can only be copied, or thrown away once it failed.
            val outgoing = current.outgoing.firstOrNull { "${current.viewerId.value}:${it.clientId.value}" == key } ?: return
            MessageActionsUi(
                key = key,
                messageId = null,
                clientId = outgoing.clientId.value,
                copyText = MessageActionPolicy.copyableText(outgoing.content),
                canOpenInViewer = outgoing.content.isSound(),
                canDelete = outgoing.status is OutgoingMessageStatus.Failed,
            )
        }
        localState.update { it.copy(messageActions = actions) }
    }

    /** Voice messages and audio files play in place; the actions sheet opens them in the viewer. */
    private fun MessageContent.isSound(): Boolean = this is MessageContent.Audio || this is MessageContent.AudioFile

    private fun toggleReaction(messageId: String, emoji: String) {
        localState.update { it.copy(messageActions = null) }
        val current = timeline.replayCache.lastOrNull() ?: return
        val message = current.messages.firstOrNull { it.id.value == messageId } ?: return
        if (!MessageActionPolicy.canReact(message)) return
        val mine = message.reactions.firstOrNull { it.userId == current.viewerId }?.emoji
        viewModelScope.launch {
            useCases.setMessageReaction(conversationId, message.id, emoji.takeUnless { it == mine })
                .onFailure { error -> emit(ChatEffect.ShowMessageError(error)) }
        }
    }

    private fun votePoll(messageId: String, optionIds: List<String>) {
        viewModelScope.launch {
            useCases.voteOnPoll(conversationId, MessageId(messageId), optionIds)
                .onFailure { error -> emit(ChatEffect.ShowMessageError(error)) }
        }
    }

    private fun toggleStar(messageId: String, starred: Boolean) {
        localState.update { it.copy(messageActions = null) }
        viewModelScope.launch {
            useCases.setMessageStar(conversationId, MessageId(messageId), starred)
                .onFailure { error -> emit(ChatEffect.ShowMessageError(error)) }
        }
    }

    private fun startReply(key: String) {
        localState.update { it.copy(messageActions = null) }
        val current = timeline.replayCache.lastOrNull() ?: return
        val message = current.messages.firstOrNull { it.itemKey() == key } ?: return
        if (!MessageActionPolicy.canReply(message)) return
        val preview = message.toReplyPreview()
        val wasEditing = localState.value.composerMode is ComposerModeUi.Editing
        localState.update { it.copy(composerMode = ComposerModeUi.Replying(preview.toReplyUi(current.viewerId)), replyTo = preview) }
        // The field held the edited text, which is not a reply.
        if (wasEditing) emit(ChatEffect.FillComposer(""))
    }

    private fun startEdit(messageId: String) {
        localState.update { it.copy(messageActions = null) }
        val current = timeline.replayCache.lastOrNull() ?: return
        val message = current.messages.firstOrNull { it.id.value == messageId } ?: return
        if (!MessageActionPolicy.canEdit(message, current.viewerId, clock.now())) {
            emit(ChatEffect.ShowMessageError(MessageError.ActionNotAllowed))
            return
        }
        localState.update {
            it.copy(
                composerMode = ComposerModeUi.Editing(
                    messageId = messageId,
                    isCaption = message.content !is MessageContent.Text,
                    original = message.toReplyPreview().toReplyUi(current.viewerId),
                ),
                replyTo = null,
            )
        }
        emit(ChatEffect.FillComposer(MessageActionPolicy.editableText(message)))
    }

    private fun requestMessageDeletion(key: String) {
        val actions = localState.value.messageActions
        localState.update { it.copy(messageActions = null) }
        val current = timeline.replayCache.lastOrNull() ?: return
        val message = current.messages.firstOrNull { it.itemKey() == key }
        if (message == null) {
            // A failed message that never reached the server is simply thrown away.
            actions?.takeIf { it.key == key && it.canDelete }?.let { useCases.discardMessage(conversationId, ClientMessageId(it.clientId)) }
            return
        }
        val deletion = MessageDeletionUi(
            messageId = message.id.value,
            canDeleteForEveryone = MessageActionPolicy.canDeleteForEveryone(message, current.viewerId, clock.now()),
        )
        localState.update { it.copy(messageDeletion = deletion) }
    }

    private fun deleteMessage(forEveryone: Boolean) {
        val deletion = localState.value.messageDeletion ?: return
        // A reply to (or an edit of) the deleted message makes no sense any more.
        val mode = localState.value.composerMode
        val affected = when (mode) {
            is ComposerModeUi.Replying -> mode.reply.messageId == deletion.messageId
            is ComposerModeUi.Editing -> mode.messageId == deletion.messageId
            ComposerModeUi.Compose -> false
        }
        localState.update { local ->
            if (affected) {
                local.copy(messageDeletion = null, composerMode = ComposerModeUi.Compose, replyTo = null)
            } else {
                local.copy(messageDeletion = null)
            }
        }
        if (affected && mode is ComposerModeUi.Editing) emit(ChatEffect.FillComposer(""))
        val messageId = MessageId(deletion.messageId)
        viewModelScope.launch {
            val result = if (forEveryone && deletion.canDeleteForEveryone) {
                useCases.deleteMessageForEveryone(conversationId, messageId)
            } else {
                useCases.deleteMessagesForMe(conversationId, listOf(messageId))
            }
            result.onFailure { error -> emit(ChatEffect.ShowMessageError(error)) }
        }
    }

    private fun deleteChat() {
        if (localState.value.isDeletingChat) return
        localState.update { it.copy(isDeletingChat = true) }
        viewModelScope.launch {
            when (val result = useCases.deleteConversation(conversationId)) {
                is AppResult.Success -> {
                    localState.update { it.copy(isDeletingChat = false, isDeleteChatDialogVisible = false) }
                    emit(ChatEffect.ChatDeleted)
                }
                is AppResult.Failure -> {
                    localState.update { it.copy(isDeletingChat = false, isDeleteChatDialogVisible = false) }
                    emit(ChatEffect.ShowConversationError(result.error))
                }
            }
        }
    }

    private fun storedMessage(id: MessageId): Message? = timeline.replayCache.lastOrNull()?.messages?.firstOrNull { it.id == id }

    /** Stages picked files, leaving out duplicates, files over the size limit and any beyond the count limit. */
    private fun attach(files: List<LocalFile>, source: AttachSource, unreadableCount: Int, libraryId: String? = null) {
        var problem: MessageError? = if (unreadableCount > 0) MessageError.FileUnreadable else null
        localState.update { local ->
            val current = local.attachments
            val (tooLarge, fitting) = files.partition { it.sizeBytes > MessageLimits.MAX_FILE_BYTES }
            if (tooLarge.isNotEmpty()) problem = MessageError.FileTooLarge(MessageLimits.MAX_FILE_BYTES)
            val fresh = fitting.filter { file -> current.none { it.key == file.uri } }.distinctBy { it.uri }
            val room = (MessageLimits.MAX_IMAGES - current.size).coerceAtLeast(0)
            if (fresh.size > room) problem = MessageError.TooManyFiles(MessageLimits.MAX_IMAGES)
            val added = fresh.take(room).map { file ->
                StagedAttachmentUi(
                    file = file,
                    kind = attachmentKindOf(file, source),
                    libraryId = libraryId,
                )
            }
            local.copy(attachments = (current + added).toImmutableList())
        }
        problem?.let { emit(ChatEffect.ShowMessageError(it)) }
    }

    private fun removeAttachment(key: String) {
        localState.update { local -> local.copy(attachments = local.attachments.filterNot { it.key == key }.toImmutableList()) }
    }

    /**
     * Loads the newest photos of the device for the attachment panel. Whatever is shown (photos,
     * the access request) stays while it is refreshed, so reopening the panel does not flash
     * placeholders.
     */
    private fun loadRecentMedia() {
        if (!useCases.media.loadRecentDeviceMedia.isSupported) return
        recentMediaJob?.cancel()
        recentMediaJob = viewModelScope.launch {
            localState.update { local ->
                if (local.recentMedia == RecentMediaUi.Hidden) local.copy(recentMedia = RecentMediaUi.Loading) else local
            }
            val result = useCases.media.loadRecentDeviceMedia()
            if (result is AppResult.Success) recentDeviceMedia = result.data.items.associateBy { it.id }
            val recent = when (result) {
                is AppResult.Success -> RecentMediaUi.Loaded(
                    items = result.data.items.map { it.toRecentMediaItemUi() }.toImmutableList(),
                    isLimited = result.data.isLimited,
                )
                is AppResult.Failure -> when (result.error) {
                    MediaLibraryError.AccessDenied -> RecentMediaUi.NeedsAccess(
                        // A refusal reported by the system stays until the settings change.
                        isDenied = (localState.value.recentMedia as? RecentMediaUi.NeedsAccess)?.isDenied == true,
                    )
                    MediaLibraryError.Unsupported -> RecentMediaUi.Hidden
                    MediaLibraryError.Unavailable, MediaLibraryError.Unknown -> {
                        log.w { "The recent photos could not be loaded: ${result.error}" }
                        RecentMediaUi.Loaded(items = persistentListOf(), isLimited = false)
                    }
                }
            }
            localState.update { it.copy(recentMedia = recent) }
        }
    }

    /** Stages recent photo [id] (preparing its file first), or removes it when it is staged. */
    private fun toggleRecentMedia(id: String) {
        val local = localState.value
        local.attachments.firstOrNull { it.libraryId == id }?.let { staged ->
            removeAttachment(staged.key)
            return
        }
        if (id in local.importingRecentMedia) return
        val media = recentDeviceMedia[id] ?: return
        localState.update { it.copy(importingRecentMedia = (it.importingRecentMedia + id).toImmutableList()) }
        viewModelScope.launch {
            val result = try {
                useCases.media.importDeviceMedia(media)
            } finally {
                localState.update { it.copy(importingRecentMedia = (it.importingRecentMedia - id).toImmutableList()) }
            }
            when (result) {
                is AppResult.Success -> attach(listOf(result.data), AttachSource.Media, unreadableCount = 0, libraryId = id)
                is AppResult.Failure -> emit(ChatEffect.ShowMediaLibraryError(result.error))
            }
        }
    }

    private fun startRecording() {
        if (recordingJob?.isActive == true) return
        recordingJob = viewModelScope.launch {
            useCases.media.startVoiceRecording().onFailure { error ->
                emit(ChatEffect.ShowRecordingError(error))
                return@launch
            }
            val startedAt = clock.now()
            val levels = ArrayDeque<Float>(RECORDING_LEVELS)
            _recording.value = RecordingUi(elapsedMillis = 0, levels = persistentListOf())
            useCases.media.startVoiceRecording.levels.collect { level ->
                if (levels.size == RECORDING_LEVELS) levels.removeFirst()
                levels.addLast(level)
                val elapsed = clock.now() - startedAt
                _recording.value = RecordingUi(elapsedMillis = elapsed.inWholeMilliseconds, levels = levels.toImmutableList())
                if (elapsed >= MessageLimits.MAX_VOICE_DURATION) stopRecording(send = true)
            }
        }
    }

    /** Ends the recording; does nothing when not recording. */
    private fun stopRecording(send: Boolean) {
        val job = recordingJob ?: return
        recordingJob = null
        _recording.value = null
        viewModelScope.launch {
            // Stops reading levels; when called from the level collector itself, it ends there.
            job.cancelAndJoin()
            if (send) {
                val replyTo = localState.value.replyTo
                localState.update { it.copy(composerMode = ComposerModeUi.Compose, replyTo = null) }
                useCases.media.sendVoiceRecording(conversationId, replyTo).onFailure { error ->
                    emit(ChatEffect.ShowRecordingError(error))
                }
            } else {
                useCases.media.cancelVoiceRecording()
            }
        }
    }

    private fun prepareAudio(key: String, source: MediaSource) {
        viewModelScope.launch {
            when (val result = useCases.media.getPlayableUrl(source)) {
                is AppResult.Success -> emit(ChatEffect.PlayAudio(key = key, uri = result.data))
                is AppResult.Failure -> emit(ChatEffect.AudioUnavailable(key = key, error = result.error))
            }
        }
    }

    private fun openDocument(action: ChatAction.OpenDocument) {
        if (localState.value.openingDocumentKey != null) return
        localState.update { it.copy(openingDocumentKey = action.key) }
        viewModelScope.launch {
            try {
                when (val result = useCases.media.getOpenableFile(action.source, action.fileName)) {
                    is AppResult.Success -> emit(ChatEffect.OpenFile(result.data))
                    is AppResult.Failure -> emit(ChatEffect.ShowMediaError(result.error))
                }
            } finally {
                localState.update { it.copy(openingDocumentKey = null) }
            }
        }
    }

    private fun emit(effect: ChatEffect) {
        _effects.trySend(effect)
    }

    /**
     * While the screen is visible and the conversation has unread messages, moves the read cursor
     * to the newest stored message. Debounced, so a burst of messages costs one request.
     */
    private fun markAsReadWhileVisible() {
        viewModelScope.launch {
            isVisible
                .flatMapLatest { visible ->
                    if (!visible) {
                        emptyFlow()
                    } else {
                        combine(
                            conversation.map { (it as? ConversationState.Loaded)?.preview?.unreadCount ?: 0 },
                            timeline.map { it.messages.firstOrNull()?.id },
                        ) { unread, newestId -> newestId?.takeIf { unread > 0 } }
                    }
                }
                .filterNotNull()
                .distinctUntilChanged()
                .debounce(MARK_READ_DEBOUNCE_MILLIS)
                .collect { newestId -> markAsRead(newestId) }
        }
    }

    private suspend fun markAsRead(messageId: MessageId) {
        // Not shown to the user: the next visible change retries.
        useCases.markConversationRead(conversationId, messageId).onFailure { error ->
            log.w { "Marking the conversation as read failed: $error" }
        }
    }

    private fun publishTypingSignals() {
        viewModelScope.launch {
            composerEdits
                .toTypingSignals(idle = TypingTimings.IDLE, heartbeat = TypingTimings.HEARTBEAT)
                .collect { isTyping -> useCases.setTyping(conversationId, isTyping) }
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L

        val QuickReactions: ImmutableList<String> = MessageActionPolicy.QUICK_REACTIONS.toImmutableList()
        const val MARK_READ_DEBOUNCE_MILLIS = 300L
        const val GIPHY_SEARCH_DEBOUNCE_MILLIS = 350L

        /** Level bars of the live recording meter. */
        const val RECORDING_LEVELS = 32
    }
}

private const val MAX_GIPHY_QUERY_LENGTH = 50

private fun GiphySticker.toPickerUi(): GiphyStickerUi = GiphyStickerUi(
    id = id,
    title = title,
    previewUrl = previewUrl,
    previewFallbackUrl = previewFallbackUrl,
    attributionName = attributionName,
    isUnavailable = previewUrl == null,
    attributionUrl = attributionUrl,
    onLoadUrl = analytics?.onLoadUrl,
    onClickUrl = analytics?.onClickUrl,
    onSendUrl = analytics?.onSendUrl,
)

private fun GiphyError.toPickerError(): GiphyStickerPickerErrorUi = when (this) {
    GiphyError.NotConfigured -> GiphyStickerPickerErrorUi.NotConfigured
    GiphyError.RateLimited -> GiphyStickerPickerErrorUi.RateLimited
    else -> GiphyStickerPickerErrorUi.Unavailable
}

private fun GiphyError.toAssetError(): GiphyStickerAssetErrorUi = when (this) {
    GiphyError.NotConfigured -> GiphyStickerAssetErrorUi.NotConfigured
    GiphyError.NotFound -> GiphyStickerAssetErrorUi.NotFound
    else -> GiphyStickerAssetErrorUi.Unavailable
}

/** The list key of a stored message (see [buildChatItems]). */
private fun Message.itemKey(): String = "${senderId.value}:${clientId.value}"
