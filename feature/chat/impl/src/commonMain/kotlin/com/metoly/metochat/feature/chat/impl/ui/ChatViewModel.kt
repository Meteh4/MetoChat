@file:Suppress("RedundantSuppression", "SpellCheckingInspection")
@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.chat.impl.ui

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.onFailure
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.crypto.TrustDecision
import com.metoly.metochat.core.domain.device.MlsDeviceComparison
import com.metoly.metochat.core.domain.device.MlsDeviceComparisonFailure
import com.metoly.metochat.core.domain.message.MessageActionPolicy
import com.metoly.metochat.core.domain.message.MessageLinks
import com.metoly.metochat.core.domain.message.MessageMentions
import com.metoly.metochat.core.domain.message.TypingTimings
import com.metoly.metochat.core.domain.qrcode.QrCodeScanner
import com.metoly.metochat.core.domain.qrcode.QrCodeScannerCallback
import com.metoly.metochat.core.domain.validation.MessageDraftValidator
import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.core.domain.validation.MessageValidator
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationKind
import com.metoly.metochat.core.model.conversation.ConversationParticipant
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.media.RecordingError
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.ComposerDraft
import com.metoly.metochat.core.model.message.MentionMember
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.message.OutgoingMessageStatus
import com.metoly.metochat.core.model.message.ReplyPreview
import com.metoly.metochat.core.model.message.isDeleted
import com.metoly.metochat.core.model.message.toReplyPreview
import com.metoly.metochat.core.model.sticker.StickerBackupStatus
import com.metoly.metochat.core.model.sticker.StickerLibraryError
import com.metoly.metochat.core.model.sticker.StickerPack
import com.metoly.metochat.core.model.sticker.StickerRef
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.ui.paging.LoadMoreController
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.core.ui.time.MetoDateTimeFormatter
import com.metoly.metochat.core.ui.time.PresenceStatusLabel
import com.metoly.metochat.core.ui.time.presenceStatusFlow
import com.metoly.metochat.feature.chat.impl.ui.attachment.editor.videoSendNotice
import com.metoly.metochat.feature.chat.impl.ui.media.MediaDownloadUi
import com.metoly.metochat.feature.chat.impl.ui.media.MediaDownloads
import com.metoly.metochat.feature.chat.impl.ui.media.fileKey
import com.metoly.metochat.feature.chat.impl.ui.model.AttachSource
import com.metoly.metochat.feature.chat.impl.ui.model.AttachmentKind
import com.metoly.metochat.feature.chat.impl.ui.model.ChatHeaderCache
import com.metoly.metochat.feature.chat.impl.ui.model.ChatItemIdentityCache
import com.metoly.metochat.feature.chat.impl.ui.model.onlineMemberCount
import com.metoly.metochat.feature.chat.impl.ui.model.ChatItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.ComposerLinkPreviewUi
import com.metoly.metochat.feature.chat.impl.ui.model.ComposerModeUi
import com.metoly.metochat.feature.chat.impl.ui.model.ConversationRenderContext
import com.metoly.metochat.feature.chat.impl.ui.model.ImageEditsUi
import com.metoly.metochat.feature.chat.impl.ui.model.MediaEditorUi
import com.metoly.metochat.feature.chat.impl.ui.model.MediaFileUi
import com.metoly.metochat.feature.chat.impl.ui.model.MentionCandidateUi
import com.metoly.metochat.feature.chat.impl.ui.model.MentionCandidatesCache
import com.metoly.metochat.feature.chat.impl.ui.model.MessageActionsUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageDeletionAnimationUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageDeletionUi
import com.metoly.metochat.feature.chat.impl.ui.model.RecordingUi
import com.metoly.metochat.feature.chat.impl.ui.model.StagedAttachmentUi
import com.metoly.metochat.feature.chat.impl.ui.model.StickerAssetUi
import com.metoly.metochat.feature.chat.impl.ui.model.StickerPackUi
import com.metoly.metochat.feature.chat.impl.ui.model.VideoFrameUi
import com.metoly.metochat.feature.chat.impl.ui.model.VideoPreviewUi
import com.metoly.metochat.feature.chat.impl.ui.model.attachmentKindOf
import com.metoly.metochat.feature.chat.impl.ui.model.buildChatItems
import com.metoly.metochat.feature.chat.impl.ui.model.buildDrafts
import com.metoly.metochat.feature.chat.impl.ui.model.outgoingItemKey
import com.metoly.metochat.feature.chat.impl.ui.model.relevantOnlineUserIds
import com.metoly.metochat.feature.chat.impl.ui.model.toChatHeaderUi
import com.metoly.metochat.feature.chat.impl.ui.model.toConversationRenderContext
import com.metoly.metochat.feature.chat.impl.ui.model.toDomain
import com.metoly.metochat.feature.chat.impl.ui.model.toLinkPreviewUi
import com.metoly.metochat.feature.chat.impl.ui.model.toMentionCandidates
import com.metoly.metochat.feature.chat.impl.ui.model.toReplyUi
import com.metoly.metochat.feature.chat.impl.ui.model.toUi
import com.metoly.metochat.feature.chat.impl.ui.model.updateOutgoingProgressRows
import com.metoly.metochat.feature.chat.impl.ui.model.validRecentStickerRefs
import com.metoly.metochat.feature.chat.impl.ui.sticker.BoundedLruCache
import com.metoly.metochat.feature.chat.impl.ui.sticker.stickerMimeTypeOf
import com.metoly.metochat.feature.chat.impl.ui.typing.toTypingSignals
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlin.uuid.Uuid
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

private fun Throwable.mlsUiFailureCode(): String = when (this) {
    is kotlinx.coroutines.CancellationException -> "cancelled"
    is IllegalArgumentException -> "invalid_input"
    else -> "unexpected_failure"
}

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

/**
 * State that only this screen changes (composer, document opening, message and chat actions).
 *
 * @property replyTo what the next message quotes. It is the source of truth for replying: the
 *   [ComposerModeUi.Replying] the screen shows is built from it ([composerModeOf]).
 * @property search what the user is searching for in this chat, and what that found.
 * @property pendingJumpMessageId the message the timeline must scroll to after a search result was
 *   picked; `null` while there is nothing to jump to.
 * @property votingPollIds polls whose vote is on its way to the server.
 * @property videoPreviews what was read of the staged videos for the editor's video tools, by key.
 */
@Serializable
private data class LocalState(
    val attachments: ImmutableList<StagedAttachmentUi> = persistentListOf(),
    val openingDocumentKey: String? = null,
    val composerMode: ComposerModeUi = ComposerModeUi.Compose,
    val composerLinkPreview: ComposerLinkPreviewUi? = null,
    val dismissedLinkPreviewUrl: String? = null,
    val replyTo: ReplyPreview? = null,
    val messageActions: MessageActionsUi? = null,
    val messageDeletion: MessageDeletionUi? = null,
    val messageDeletionAnimations: ImmutableList<MessageDeletionAnimationUi> = persistentListOf(),
    val isMuteDialogVisible: Boolean = false,
    val isDeleteChatDialogVisible: Boolean = false,
    val isDeletingChat: Boolean = false,
    /** Legacy pairwise chat-key state; it is deliberately distinct from the MLS directory state below. */
    val security: ChatSecurityUi? = null,
    val mlsComparisons: ImmutableList<MlsDeviceComparisonUi> = persistentListOf(),
    val isMlsComparisonDialogVisible: Boolean = false,
    val isMlsComparisonsLoading: Boolean = false,
    val isMlsComparisonsLoaded: Boolean = false,
    val mlsComparisonFailure: MlsDeviceComparisonFailure? = null,
    val markingMlsPeerDeviceId: String? = null,
    /** The chat is end-to-end encrypted, peer key or not: what the screen must not do in it. */
    val isEncrypted: Boolean = false,
    val isSecurityDialogVisible: Boolean = false,
    val isSafetyNumberMismatch: Boolean = false,
    /** The "safety number changed" dialog is open (a new peer key is waiting for an answer). */
    val isPeerKeyChangeDialogVisible: Boolean = false,
    val isPeerKeyChangeMismatch: Boolean = false,
    /** The changed number the user already answered "not now" to, so it does not reopen. */
    val dismissedPeerKeyChange: String? = null,
    val stickerAssets: ImmutableList<StickerAssetUi> = persistentListOf(),
    val activeStickerPackId: String? = null,
    val stickerEditor: StickerEditorUi? = null,
    val mediaEditor: MediaEditorUi? = null,
    val pendingJumpMessageId: String? = null,
    val votingPollIds: ImmutableList<String> = persistentListOf(),
    val videoPreviews: ImmutableList<VideoPreviewUi> = persistentListOf(),
)

/** [LocalState] with screen-level controls. */
@Serializable
private data class ScreenState(val local: LocalState)

private data class ChatSecurityInputs(
    val security: ChatSecurityUi?,
    val isEncrypted: Boolean,
    val mlsComparisons: ImmutableList<MlsDeviceComparisonUi>,
    val isMlsComparisonDialogVisible: Boolean,
    val isMlsComparisonsLoading: Boolean,
    val isMlsComparisonsLoaded: Boolean,
    val mlsComparisonFailure: MlsDeviceComparisonFailure?,
    val markingMlsPeerDeviceId: String?,
    val isDialogVisible: Boolean,
    val isSafetyNumberMismatch: Boolean,
    val isPeerKeyChangeMismatch: Boolean,
    val isPeerKeyChangeDialogVisible: Boolean,
)

private fun chatSecurityInputsOf(local: LocalState): ChatSecurityInputs = ChatSecurityInputs(
    security = local.security,
    isEncrypted = local.isEncrypted,
    mlsComparisons = local.mlsComparisons,
    isMlsComparisonDialogVisible = local.isMlsComparisonDialogVisible,
    isMlsComparisonsLoading = local.isMlsComparisonsLoading,
    isMlsComparisonsLoaded = local.isMlsComparisonsLoaded,
    mlsComparisonFailure = local.mlsComparisonFailure,
    markingMlsPeerDeviceId = local.markingMlsPeerDeviceId,
    isDialogVisible = local.isSecurityDialogVisible,
    isSafetyNumberMismatch = local.isSafetyNumberMismatch,
    isPeerKeyChangeMismatch = local.isPeerKeyChangeMismatch,
    isPeerKeyChangeDialogVisible = local.isPeerKeyChangeDialogVisible,
)

private fun chatSecurityStateOf(inputs: ChatSecurityInputs): ChatSecurityStateUi = ChatSecurityStateUi(
    isEncrypted = inputs.isEncrypted,
    mlsComparisons = inputs.mlsComparisons,
    isMlsComparisonDialogVisible = inputs.isMlsComparisonDialogVisible,
    isMlsComparisonsLoading = inputs.isMlsComparisonsLoading,
    isMlsComparisonsLoaded = inputs.isMlsComparisonsLoaded,
    mlsComparisonFailure = inputs.mlsComparisonFailure,
    markingMlsPeerDeviceId = inputs.markingMlsPeerDeviceId,
    security = inputs.security?.let { security ->
        security.copy(
            isDialogVisible = inputs.isDialogVisible,
            isMismatch = inputs.isSafetyNumberMismatch || security.isRejected,
            isKeyChangeMismatch = inputs.isPeerKeyChangeMismatch,
            isKeyChangeDialogVisible = inputs.isPeerKeyChangeDialogVisible,
        )
    },
)

/** The on-device sticker library as the picker shows it: packs, recents and the backup status. */
@Immutable
@Serializable
internal data class ChatStickerLibraryState(
    val packs: ImmutableList<StickerPackUi> = persistentListOf(),
    val recents: ImmutableList<StickerRef> = persistentListOf(),
    val backupStatus: StickerBackupStatus = StickerBackupStatus.UpToDate,
)

/**
 * The message list part of [ChatUiState].
 *
 * @property viewerId the signed-in user, which tells an own message from someone else's.
 */
@Serializable
internal data class MessagesState(
    val isLoaded: Boolean = false,
    val items: ImmutableList<ChatItemUi> = persistentListOf(),
    val canLoadOlder: Boolean = false,
    val viewerId: String? = null,
    /** Timeline identity for index reuse; version changes only when a key/type/server ID changes. */
    val itemIndexOwner: String = "",
    val itemIndexRevision: Long = 0L,
    /** Version of the message facts consumed by the deletion-burst bookkeeping. */
    val burstRevision: Long = 0L,
    /** Decrypted stored messages, kept in memory only for the encrypted chat's device search. */
    val searchableMessages: ImmutableList<Message> = persistentListOf(),
) {
    /**
     * Both immutable lists are canonicalized by their producers when their contents are unchanged.
     * Identity checks therefore make StateFlow's comparison independent of the loaded history size;
     * a newly produced list is a new frame even when its rows happen to be value-equal.
     */
    override fun equals(other: Any?): Boolean =
        other is MessagesState &&
            isLoaded == other.isLoaded &&
            items === other.items &&
            canLoadOlder == other.canLoadOlder &&
            viewerId == other.viewerId &&
            itemIndexOwner == other.itemIndexOwner &&
            itemIndexRevision == other.itemIndexRevision &&
            burstRevision == other.burstRevision &&
            searchableMessages === other.searchableMessages

    /** List hashes are intentionally omitted; hashing the timeline would walk the full window. */
    override fun hashCode(): Int {
        var result = isLoaded.hashCode()
        result = 31 * result + canLoadOlder.hashCode()
        result = 31 * result + (viewerId?.hashCode() ?: 0)
        result = 31 * result + itemIndexOwner.hashCode()
        result = 31 * result + itemIndexRevision.hashCode()
        result = 31 * result + burstRevision.hashCode()
        return result
    }
}

/**
 * Everything except the timeline that [buildChatItems] needs. Kept separate so the cheap inputs
 * are deduplicated before the expensive pass, and so the number of loaded messages never enters
 * an equality check.
 */
private data class MessageRenderInputs(
    val peerState: Pair<UserId?, Instant?>?,
    val senderNames: Map<String, String>,
    val mentionNames: Map<String, String>,
    val members: List<ConversationParticipant>,
    val tick: Int,
)

/**
 * The cheap key of a render pass. Every field is either a reference or a small value: none of them
 * scales with the number of loaded messages, so detecting an unchanged render costs O(1) instead
 * of rebuilding N rows and comparing them twice (F03/F07). The opened-message list identity also
 * proves when a retry tick changed no visible plaintext, allowing the mapper to be skipped safely.
 */
private data class RenderSnapshot(
    val timeline: MessageTimeline,
    val inputs: MessageRenderInputs,
    val today: LocalDate,
    val zone: TimeZone,
    val failures: Map<MessageId, MessageError>,
    val openedMessages: List<Message>,
    val state: MessagesState,
)

/**
 * One conversation (MVI): every source is a live stream (conversation, messages, typing, presence)
 * combined into a single [state]. The streams stop shortly after the screen goes away and the
 * repository and the account's opening snapshot make a return instant.
 *
 * Messages are marked as read only while the screen is visible, and the composer text never
 * enters the state (R-PERF-10): its edits arrive to drive the typing indicator and are written to
 * the chat's draft after a pause, so that leaving the chat loses nothing (ADR 0034).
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
    /** Where the files this conversation shows are for this device; the bubbles read it directly. */
    val downloads: MediaDownloads,
    /**
     * Outlives this screen: a download the user asked for, and the last keystrokes of a draft, are
     * not thrown away by a back press.
     */
    private val applicationScope: CoroutineScope,
    private val timeZone: () -> TimeZone = { TimeZone.currentSystemDefault() },
    /** Timeline mapping runs here, off the UI thread. */
    private val mappingDispatcher: CoroutineDispatcher = Dispatchers.Default,
    /** Recent renderable timelines of this account, shared with the next opening of the route. */
    private val openingCache: ChatOpeningCache = ChatOpeningCache(currentUserId = { null }),
    /** Ephemeral message-jump and share requests from other destinations. */
    private val chatIntents: ChatOpenIntents = ChatOpenIntents(),
    private val stickerHandoff: ChatStickerHandoff = ChatStickerHandoff(),
    /**
     * The camera, for reading the peer's safety number off their screen instead of typing thirty-two
     * characters by hand (ADR 0048 §2.2). Platforms without a scanner UI bind an implementation
     * that reports `isAvailable = false` and the dialog hides the action.
     */
    private val qrCodeScanner: QrCodeScanner = UnavailableQrCodeScanner,
) : ViewModel() {

    private val log = Logger.withTag("ChatViewModel")

    private val _effects = Channel<ChatEffect>(Channel.BUFFERED)
    val effects: Flow<ChatEffect> = _effects.receiveAsFlow()

    private val isVisible = MutableStateFlow(false)
    val isScreenVisible: StateFlow<Boolean> = isVisible
    private val localState = MutableStateFlow(LocalState())

    /** Original sticker bytes are observed separately by mounted sticker UI, not chat state. */
    val stickerAssets: StateFlow<ImmutableList<StickerAssetUi>> = localState
        .map { it.stickerAssets }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, localState.value.stickerAssets)

    /** Poll rows alone observe the in-flight vote indicator. */
    val votingPollIds: StateFlow<ImmutableList<String>> = localState
        .map { it.votingPollIds }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, persistentListOf())

    /** The document row alone observes its temporary download/opening indicator. */
    val openingDocumentKey: StateFlow<String?> = localState
        .map { it.openingDocumentKey }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, localState.value.openingDocumentKey)

    /** Confirmed deletions are consumed only by the timeline's one-shot motion effects. */
    val messageDeletionAnimations: StateFlow<ImmutableList<MessageDeletionAnimationUi>> = localState
        .map { it.messageDeletionAnimations }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, localState.value.messageDeletionAnimations)

    /** Sticker editing can change frequently and is rendered only by the editor overlay. */
    val stickerEditor: StateFlow<StickerEditorUi?> = localState
        .map { it.stickerEditor }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, localState.value.stickerEditor)

    /** Media editing is rendered by its full-screen overlay, not the chat timeline. */
    val mediaEditor: StateFlow<MediaEditorUi?> = localState
        .map { it.mediaEditor }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, localState.value.mediaEditor)

    /** Staged files, their previews and the send gate are observed only by composer/editor UI. */
    val stagedAttachments: StateFlow<ChatStagedAttachmentsUi> = localState
        .map(::stagedAttachmentsOf)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, stagedAttachmentsOf(localState.value))

    /** A one-shot request observed by the search-to-timeline jump effect. */
    val pendingJumpMessageId: StateFlow<String?> = localState
        .map { it.pendingJumpMessageId }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, localState.value.pendingJumpMessageId)

    /** Link unfurl status is a composer-only update; the timeline does not subscribe to it. */
    val composerLinkPreview: StateFlow<ComposerLinkPreviewUi?> = localState
        .map { it.composerLinkPreview }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, localState.value.composerLinkPreview)

    /** The last sticker pack is read only when the user opens the picker. */
    val activeStickerPackId: StateFlow<String?> = localState
        .map { it.activeStickerPackId }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, localState.value.activeStickerPackId)

    /** Visibility and progress of the whole-chat deletion confirmation, used only by its dialog. */
    val chatDeletionDialog: StateFlow<ChatDeletionDialogUi> = localState
        .map { ChatDeletionDialogUi(isVisible = it.isDeleteChatDialogVisible, isDeleting = it.isDeletingChat) }
        .distinctUntilChanged()
        .stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            ChatDeletionDialogUi(
                isVisible = localState.value.isDeleteChatDialogVisible,
                isDeleting = localState.value.isDeletingChat,
            ),
        )

    /** Mute-duration selection visibility is consumed only by its modal dialog. */
    val isMuteDialogVisible: StateFlow<Boolean> = localState
        .map { it.isMuteDialogVisible }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, localState.value.isMuteDialogVisible)
    private var nextMessageDeletionAnimationId = 0L
    private val stickerAssetJobs = mutableMapOf<String, Job>()
    // The latest choice made on a poll while its earlier vote is still on its way (see votePoll).
    private val waitingVotes = mutableMapOf<String, ImmutableList<String>>()

    /** One camera session per tap: a second tap while the scanner opens does nothing (R-FB-6). */
    private var scanActive: Boolean = false
    private var resolvingSendKey: Boolean = false
    // Serializes reaction toggles per message so rapid consecutive taps never reorder over the network.
    private val reactionLocks = mutableMapOf<String, Mutex>()
    // Lazy list rows are disposed while scrolling; keep a small byte cache so revisiting a sticker
    // does not reread its full file on every pass. It is cleared as soon as the chat is hidden.
    private val cachedStickerBytes = BoundedLruCache<MediaSource, ByteArray>(
        maxEntries = MAX_CACHED_STICKER_COUNT,
        maxWeight = MAX_CACHED_STICKER_BYTES,
        weightOf = { it.size.toLong() },
    )
    private val _recording = MutableStateFlow<RecordingUi?>(null)
    private var recordingJob: Job? = null
    /** The page of chat search results on its way, `null` when nothing is being searched. */

    /** The voice recording in progress, `null` when not recording. */
    val recording: StateFlow<RecordingUi?> = _recording.asStateFlow()
    private val composerEdits = MutableSharedFlow<Boolean>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /**
     * The draft this chat keeps on the device (ADR 0034). Only its latest value is held — the text
     * itself stays in the field (R-PERF-10) — so that leaving before the typing pause is over can
     * still write it.
     */
    private var pendingDraft: ComposerDraft? = null

    /** The text a restored draft put into the field, so that report is not taken for an edit. */
    private var restoredDraftText: String? = null
    private val draftReady = kotlinx.coroutines.CompletableDeferred<Unit>()
    private val incomingShareIds = mutableSetOf<String>()

    /** The debounced draft writes; [draftWriteLock] keeps them and the final flush in order. */
    private val draftUpdates = MutableSharedFlow<ComposerDraft>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val draftWriteLock = Mutex()
    private val composerLinkTexts = MutableSharedFlow<String>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private var composerUnfurlJob: Job? = null

    /** How many photos may be fetched at once; the rest of an album waits its turn. */
    private val automaticDownloads = Semaphore(AUTOMATIC_DOWNLOAD_CONCURRENCY)

    private val olderMessages = LoadMoreController(
        scope = viewModelScope,
        load = { useCases.loadOlderMessages(conversationId) },
        onFailure = { error -> _effects.send(ChatEffect.ShowMessageError(error)) },
    )

    /** The packs this device holds; the picker's sections, newest last. */
    private val stickerPacks: Flow<ImmutableList<StickerPackUi>> = useCases.stickers.observePacks()
        .map { packs -> packs.map(StickerPack::toUi).toImmutableList() }
        .catch { error ->
            log.w(error) { "Observing the local sticker library failed" }
            emit(persistentListOf())
        }

    /**
     * How far the private backup of the library is (ADR 0041). A failed read is reported as
     * up-to-date: the picker must not invent a warning, the sign-out guard reads the same value.
     */
    private val stickerBackupStatus: Flow<StickerBackupStatus> = useCases.stickers.observeBackupStatus()
        .catch { error ->
            log.w(error) { "Observing the sticker backup status failed" }
            emit(StickerBackupStatus.UpToDate)
        }

    /**
     * Sticker data stays out of chat UI state and is collected only while sticker UI is visible.
     * Recent uses are pruned when their pack or sticker no longer exists.
     */
    val stickerLibrary: StateFlow<ChatStickerLibraryState> = combine(
        stickerPacks,
        useCases.stickers.observeRecent().catch { emit(emptyList()) },
        stickerBackupStatus,
    ) { packs, recents, backupStatus ->
        val kept = validRecentStickerRefs(packs = packs, recents = recents)
        ChatStickerLibraryState(packs = packs, recents = kept.toImmutableList(), backupStatus = backupStatus)
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        ChatStickerLibraryState(),
    )

    /** Whether the signed-in user has blocked the peer of this direct chat (ADR 0029). */
    private val peerBlockedState = MutableStateFlow(false)
    val isPeerBlocked: StateFlow<Boolean> = peerBlockedState
    private val isOnline: StateFlow<Boolean> = useCases.observeConnectivity()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), true)
    val isOffline: StateFlow<Boolean> = isOnline
        .map { !it }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), false)
    val deviceCapabilities: StateFlow<ChatDeviceCapabilitiesUi> = MutableStateFlow(
        ChatDeviceCapabilitiesUi(
            canRecordVoice = useCases.media.startVoiceRecording.isSupported,
            canEditVideos = useCases.media.previewVideo.isSupported,
            canCompressVideos = useCases.media.compressVideo.isSupported,
        ),
    )
    private val recentReactions: StateFlow<ImmutableList<String>> =
        (useCases.observeRecentReactions?.invoke() ?: flowOf(emptyList()))
            .map { list -> list.filter(MessageActionPolicy::isValidReactionEmoji).toImmutableList() }
            .catch { emit(persistentListOf()) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), persistentListOf())

    private val screen: Flow<ScreenState> = localState.map(::ScreenState)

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

    /** Mute status is only consumed by the top bar, not by the aggregate chat screen. */
    val isMuted: StateFlow<Boolean> = conversation
        .map { state ->
            (state as? ConversationState.Loaded)?.preview?.mutedUntil?.let { it > clock.now() } ?: false
        }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), false)

    /** Archive membership is read only by the banner. */
    val isArchived: StateFlow<Boolean> = conversation
        .map { state -> (state as? ConversationState.Loaded)?.preview?.isArchived ?: false }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), false)

    private val timeline: SharedFlow<MessageTimeline> = flow {
        useCases.observeMessages(conversationId).collect { result ->
            when (result) {
                is AppResult.Success -> emit(result.data)
                is AppResult.Failure -> _effects.send(ChatEffect.ShowMessageError(result.error))
            }
        }
    }
        // Repository triggers can re-emit the exact same timeline instance. Identity comparison
        // skips that downstream work without a deep O(N) equality pass over message lists (F04).
        .distinctUntilChanged { previous, current -> previous === current }
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), replay = 1)

    /** One atomic projection for every conversation-derived input consumed by the row mapper. */
    private val conversationRenderContext: StateFlow<ConversationRenderContext> = conversation
        .map { state ->
            (state as? ConversationState.Loaded)?.preview?.toConversationRenderContext()
                ?: ConversationRenderContext()
        }
        .distinctUntilChanged()
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            ConversationRenderContext(),
        )

    /** One warning per chat; only a more serious newly discovered reason may supersede it. */
    private var reportedDecryptionReason: MessageError? = null

    /** Retry only missing first-contact state, not changed keys or wrong-device ciphertext. */
    private val hasPendingDecryption = MutableStateFlow(false)

    /**
     * Opens the sealed rows of this chat (ADR 0048 §2.3). Decryption is stateless and repeatable
     * — there is no ratchet state to burn — so the opener keeps what it opened and returns the
     * same plaintext on every later emission of the timeline.
     *
     * Every failed row stays visibly sealed, but one aggregate effect reports all of them instead
     * of filling the toast queue with an identical warning for every message.
     */
    private val sealedTimeline = openingCache.timelineOpener(conversationId, useCases.decryptMessage)

    /** Ticks whenever the timeline has to be opened again — see [refreshTicks] use in [messages]. */
    private val refreshTicks = MutableStateFlow(0)

    /** A warm snapshot for a returning chat, or the empty state before a cold chat's first read. */
    private val itemIndexOwner = "${conversationId.value}:${Uuid.random()}"
    private val initialMessages = (openingCache.initialMessages(conversationId) ?: MessagesState())
        .copy(itemIndexOwner = itemIndexOwner)
    private val rowIdentityCache = ChatItemIdentityCache(
        initialItems = initialMessages.items,
        initialIndexRevision = initialMessages.itemIndexRevision,
        initialBurstRevision = initialMessages.burstRevision,
    )

    /** The last render, so an unchanged pass can reuse its state (F03/F07). */
    private var lastRender: RenderSnapshot? = null

    /**
     * The small inputs of the row mapper, collected once instead of being cancelled and restarted
     * by flatMapLatest on every timeline emission. Their equality is independent of the number of
     * loaded messages: a change costs one O(group-size) compare, not an O(N) timeline scan (F03).
     */
    private val renderInputs: Flow<MessageRenderInputs> = combine(
        conversationRenderContext,
        // Bumped when a previously unavailable local key/participant may be ready.
        refreshTicks,
    ) { context, tick ->
        MessageRenderInputs(
            peerState = context.peerState,
            senderNames = context.senderNames,
            mentionNames = context.mentionNames,
            members = context.members,
            tick = tick,
        )
    }.distinctUntilChanged()

    /**
     * Starts with the last renderable state of this account's chat when the route is opened again.
     * The live flows still refresh it, but neither a new ViewModel nor a stream restart after the
     * media viewer or another app replaces known messages with the loading placeholder.
     */
    private val messages: StateFlow<MessagesState> = combine(
        timeline,
        renderInputs,
    ) { timeline, inputs -> renderMessages(timeline, inputs) }
        .flowOn(mappingDispatcher)
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialMessages,
        )

    /** The confirmation dialog reconciles against each completed timeline projection. */
    val messageDeletion: StateFlow<MessageDeletionUi?> = combine(
        localState.map { it.messageDeletion }.distinctUntilChanged(),
        messages,
        isOnline,
    ) { deletion, _, _ -> messageDeletionOf(deletion) }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            messageDeletionOf(localState.value.messageDeletion),
        )

    /** Open action sheets refresh after rows render, recents change, or eligibility time advances. */
    val messageActions: StateFlow<MessageActionsUi?> = combine(
        localState.map { it.messageActions }.distinctUntilChanged(),
        recentReactions,
        messages,
        isOnline,
    ) { actions, recents, _, _ -> messageActionsOf(actions, recents) }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            messageActionsOf(localState.value.messageActions, recentReactions.value),
        )

    /** Reply/edit mode is consumed only by the composer. */
    val composerMode: StateFlow<ComposerModeUi> = combine(
        localState,
        messages,
        conversationRenderContext,
    ) { local, messages, renderContext ->
        composerModeOf(
            local,
            viewerId = messages.viewerId?.let(::UserId),
            names = renderContext.senderNames,
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        composerModeOf(
            localState.value,
            viewerId = initialMessages.viewerId?.let(::UserId),
            names = conversationRenderContext.value.senderNames,
        ),
    )

    /** Older-page availability and progress are collected only by the message list. */
    val pagingState: StateFlow<ChatPagingUi> = combine(messages, olderMessages.status) { messages, status ->
        ChatPagingUi(canLoadOlder = messages.canLoadOlder, loadOlderStatus = status)
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        ChatPagingUi(canLoadOlder = initialMessages.canLoadOlder),
    )

    /**
     * Renders row models off the main thread. A key arriving from the directory can make unchanged
     * ciphertext readable (ADR 0048), so every non-progress timeline update still runs
     * `openWithFailures`; only a proven outbox-progress-only change bypasses that full pass.
     */
    private suspend fun renderMessages(
        timeline: MessageTimeline,
        inputs: MessageRenderInputs,
    ): MessagesState {
        val zone = timeZone()
        val today = MetoDateTimeFormatter.localDate(clock.now(), zone)
        val previous = lastRender
        if (previous != null &&
            previous.inputs == inputs &&
            previous.today == today &&
            previous.zone == zone
        ) {
            // A progress tick changes only the outbox row, not the stored message window or any
            // trust/render input. Patch those few immutable row entries directly instead of
            // reopening every sealed message and rebuilding the whole timeline (F03/F10).
            val progressItems = updateOutgoingProgressRows(
                previousTimeline = previous.timeline,
                nextTimeline = timeline,
                items = previous.state.items,
                outgoingItemIndices = rowIdentityCache.outgoingItemIndices(),
            )
            if (progressItems != null) {
                val updated = previous.state.copy(items = progressItems)
                openingCache.put(conversationId, updated)
                lastRender = previous.copy(timeline = timeline, state = updated)
                return updated
            }
        }
        // Each failure stays sealed. A new local pin, a peer row or one bounded retry
        // reopens it; successful rows continue to use the account-scoped plaintext cache.
        val opening = sealedTimeline.openWithFailures(timeline)
        val decrypted = opening.timeline
        hasPendingDecryption.value = MessageError.KeyUnavailable in opening.failures.values
        val reason = when {
            MessageError.KeyUntrusted in opening.failures.values -> MessageError.KeyUntrusted
            MessageError.DecryptionFailed in opening.failures.values -> MessageError.DecryptionFailed
            MessageError.KeyUnavailable in opening.failures.values -> MessageError.KeyUnavailable
            // P03-047: pre-join history is its own state, not a damaged or transient one. It is reported
            // after the urgent categories so a real key problem still leads, and it never enters
            // `hasPendingDecryption` above: there is nothing to wait for, and a new leaf must not be sold
            // a retry loop for a message that was never addressed to it.
            MessageError.HistoryBeforeThisDevice in opening.failures.values -> MessageError.HistoryBeforeThisDevice
            opening.failures.isNotEmpty() -> MessageError.DecryptionFailed
            else -> null
        }
        if (reason != null && reason != reportedDecryptionReason &&
            (reportedDecryptionReason == null || reportedDecryptionReason == MessageError.KeyUnavailable)
        ) {
            reportedDecryptionReason = reason
            _effects.trySend(ChatEffect.ShowDecryptionError(reason))
        }
        // openWithFailures has already run above, with its effects and failure reporting. Its
        // output depends only on the source timeline and local trust state: a new key, rejection or
        // invalidate() changes the opened frame/failures or bumps refreshTicks (inputs.tick).
        // Unchanged retry ticks can reuse mapped rows only when the opener returns the same opened
        // message frame; a newly readable row necessarily changes that frame and falls through.
        if (previous != null &&
            previous.timeline === timeline &&
            previous.failures == opening.failures &&
            previous.today == today &&
            previous.zone == zone
        ) {
            if (previous.inputs == inputs) return previous.state
            if (previous.inputs.copy(tick = inputs.tick) == inputs &&
                previous.openedMessages === decrypted.messages
            ) {
                lastRender = previous.copy(inputs = inputs, openedMessages = decrypted.messages)
                return previous.state
            }
        }
        val opened = MessagesState(
            isLoaded = timeline.isLoaded,
            items = buildChatItems(
                timeline = decrypted,
                peerLastReadAt = inputs.peerState?.second,
                timeZone = zone,
                today = today,
                senderNames = inputs.senderNames,
                mentionNames = inputs.mentionNames,
                groupMembers = inputs.members,
                rowIdentityCache = rowIdentityCache,
            ),
            canLoadOlder = timeline.hasOlderMessages,
            viewerId = timeline.viewerId.value,
            itemIndexOwner = itemIndexOwner,
            itemIndexRevision = rowIdentityCache.itemIndexRevision(),
            burstRevision = rowIdentityCache.burstRevision(),
            searchableMessages = if (previous?.openedMessages === decrypted.messages) {
                previous.state.searchableMessages
            } else {
                decrypted.messages.toImmutableList()
            },
        )
        openingCache.put(conversationId, opened)
        lastRender = RenderSnapshot(timeline, inputs, today, zone, opening.failures, decrypted.messages, opened)
        return opened
    }

    private val peerId: Flow<UserId?> = conversation
        .map { (it as? ConversationState.Loaded)?.preview?.peer?.id }
        .distinctUntilChanged()

    val peerPresenceStatus: StateFlow<PresenceStatusLabel?> = peerId.flatMapLatest { id ->
        if (id == null) {
            flowOf(null)
        } else {
            useCases.observeUserPresence(id).flatMapLatest { presence ->
                presenceStatusFlow(presence = presence, clock = clock)
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), null)

    /**
     * Presence is a global stream: any contact of the account coming online used to rebuild all
     * 50 `ChatUiState` fields and deep-compare the whole loaded message list, even when this chat
     * could not show the change (F13). Project the set onto the ids this header can actually
     * render, so `distinctUntilChanged` drops the unrelated presence emissions for good.
     *
     * A direct header ignores online ids entirely. A group header only counts its own participants
     * (`toChatHeaderUi`), so intersecting with `ConversationPreview.participants` cannot change
     * the resulting `onlineMemberCount`; the viewer is excluded by that same predicate.
     */
    private val relevantOnlineUsers: Flow<Set<UserId>> = combine(
        useCases.observeOnlineUsers().onStart { emit(emptySet()) },
        conversation,
    ) { onlineUsers, state ->
        val preview = (state as? ConversationState.Loaded)?.preview
        if (preview == null) return@combine emptySet<UserId>()
        preview.relevantOnlineUserIds(onlineUsers)
    }.distinctUntilChanged()

    val peerOnlineMemberCount: StateFlow<Int> = combine(
        relevantOnlineUsers,
        conversation,
        messages.map { it.viewerId?.let(::UserId) }.distinctUntilChanged(),
    ) { onlineUsers, state, viewerId ->
        (state as? ConversationState.Loaded)?.preview?.onlineMemberCount(onlineUsers, viewerId) ?: 0
    }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), 0)

    // The group member list is expensive to derive (name map, avatar map, one row per member and a
    // sort). It only depends on the conversation preview and the viewer, not on typing, presence,
    // uploads or polls, so one instance survives those emissions (F02).
    private val mentionCandidatesCache = MentionCandidatesCache<ConversationPreview> { preview, viewerId ->
        preview?.toMentionCandidates(viewerId) ?: persistentListOf()
    }
    val mentionCandidates: StateFlow<ImmutableList<MentionCandidateUi>> = combine(
        conversation,
        messages.map { it.viewerId?.let(::UserId) }.distinctUntilChanged(),
    ) { state, viewerId ->
        mentionCandidatesCache.of((state as? ConversationState.Loaded)?.preview, viewerId)
    }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), persistentListOf())

    // The aggregate header holds stable identity/profile fields; group presence is collected by
    // ChatTopBar from peerOnlineMemberCount, so online changes never rebuild ChatUiState (F13).
    private val noOnlineUsers = emptySet<UserId>()
    private val chatHeaderCache = ChatHeaderCache<ConversationPreview, Set<UserId>> { preview, _, viewerId ->
        preview?.toChatHeaderUi(onlineUserIds = noOnlineUsers, viewerId = viewerId)
    }

    val isPeerTyping: StateFlow<Boolean> = useCases.observeTypingUsers(conversationId)
        .map { it.isNotEmpty() }
        // Deduplicate the initial false too when the typing source starts empty (F13).
        .onStart { emit(false) }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), false)

    /** Safety-number presentation is consumed by the security controls and dialogs. */
    private val securityInputs = localState.map(::chatSecurityInputsOf).distinctUntilChanged()
    val securityState: StateFlow<ChatSecurityStateUi> = securityInputs
        .map(::chatSecurityStateOf)
        .stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            chatSecurityStateOf(chatSecurityInputsOf(localState.value)),
        )

    /** Loading/unavailable branches are independent from message-window updates. */
    val availabilityState: StateFlow<ChatAvailabilityUi> = combine(conversation, messages) { conversation, messages ->
        val empty = messages.items.isEmpty()
        ChatAvailabilityUi(
            isUnavailable = conversation is ConversationState.Unavailable && empty,
            isLoading = !messages.isLoaded && empty && conversation !is ConversationState.Unavailable,
        )
    }.distinctUntilChanged().stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        ChatAvailabilityUi(
            isLoading = !initialMessages.isLoaded && initialMessages.items.isEmpty(),
        ),
    )

    val state: StateFlow<ChatUiState> = combine(
        conversation,
        messages,
    ) { conversation, messages ->
        val loaded = conversation as? ConversationState.Loaded
        val viewerUserId = messages.viewerId?.let(::UserId)
        ChatUiState(
            peer = chatHeaderCache.of(loaded?.preview, noOnlineUsers, viewerUserId),
            items = messages.items,
            itemIndexOwner = messages.itemIndexOwner,
            itemIndexRevision = messages.itemIndexRevision,
            burstRevision = messages.burstRevision,
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        ChatUiState(
            items = initialMessages.items,
            itemIndexOwner = initialMessages.itemIndexOwner,
            itemIndexRevision = initialMessages.itemIndexRevision,
            burstRevision = initialMessages.burstRevision,
        ),
    )

    init {
        markAsReadWhileVisible()
        publishTypingSignals()
        trackActiveConversation()
        publishDownloadedFiles()
        followPeerRelationship()
        followEncryption()
        retrySealedFirstContact()
        restoreComposerDraft()
        answerOpenIntents()
        observeStickerHandoff()
        writeDraftWhileTyping()
        observeComposerLinks()
    }

    /**
     * Only a visible, online chat with a missing key/participant gets a few delayed reopening
     * passes. A recovered row cancels the timer; hiding the screen or losing connectivity stops it.
     * Pinning itself is separately throttled in the key manager, so many sealed rows cannot fan
     * out into many directory requests. No retry can accept a changed or rejected key.
     */
    private fun retrySealedFirstContact() {
        viewModelScope.launch {
            combine(isVisible, isOnline, hasPendingDecryption) { visible, online, pending ->
                visible && online && pending
            }.distinctUntilChanged().flatMapLatest { shouldRetry ->
                if (!shouldRetry) emptyFlow() else flow {
                    for (waitMillis in FIRST_CONTACT_RETRY_DELAYS_MILLIS) {
                        delay(waitMillis)
                        emit(Unit)
                    }
                }
            }.collect { refreshTicks.update { it + 1 } }
        }
    }

    /**
     * Puts back what this conversation's composer held when it was last left (ADR 0034): the text,
     * without opening the keyboard — the user came to read — and the reply it quoted.
     *
     * Only the [ComposerDraft.replyTo] is kept here: the quote's label is built where it is shown
     * ([composerModeOf]), from the member names and the newest copy of the quoted message, so a
     * draft restored before the group's members arrive still says who is quoted.
     */
    private fun restoreComposerDraft() {
        viewModelScope.launch {
            try {
                val draft = useCases.composerDraft.read(conversationId) ?: return@launch
                if (draft.isEmpty) return@launch
                pendingDraft = draft
                if (draft.text.isNotEmpty()) {
                    restoredDraftText = draft.text
                    emit(ChatEffect.RestoreComposerDraft(draft.text))
                    composerLinkTexts.tryEmit(draft.text)
                }
                val reply = draft.replyTo ?: return@launch
                localState.update { local ->
                    if (local.replyTo != null || local.composerMode is ComposerModeUi.Editing) local else local.copy(replyTo = reply)
                }
            } finally {
                draftReady.complete(Unit)
            }
        }
    }

    /**
     * Writes the draft once the user stops typing; an emptied composer is cleared at once, and a
     * write that is still running is superseded by the next one.
     */
    private fun writeDraftWhileTyping() {
        viewModelScope.launch {
            draftUpdates
                .debounce { draft -> if (draft.isEmpty) 0L else DRAFT_DEBOUNCE_MILLIS }
                .collectLatest { draft -> writeDraft(draft) }
        }
    }

    /**
     * Unfurls the first public URL typed in the composer on the server after a short typing pause
     * (ADR 0045). Clients never fetch HTML directly; offline and previewless links stay silent.
     */
    private fun observeComposerLinks() {
        val unfurlUseCase = useCases.unfurlLink ?: return
        viewModelScope.launch {
            composerLinkTexts
                .map { text -> MessageLinks.firstPreviewableUrl(text) }
                .distinctUntilChanged()
                .debounce { url -> if (url == null) 0L else COMPOSER_UNFURL_DEBOUNCE_MILLIS }
                .collectLatest { candidateUrl ->
                    composerUnfurlJob?.cancel()
                    composerUnfurlJob = null
                    val currentLocal = localState.value
                    if (
                        // An encrypted chat keeps its links on the device: unfurling would hand the
                        // URL to the server, which is exactly what the chat is sealed against
                        // (ADR 0048 §2.6). Asked of the key state rather than of the screen, so a
                        // URL typed before the conversation has loaded is not unfurled either.
                        useCases.security?.isEndToEnd(conversationId) == true ||
                        currentLocal.isEncrypted ||
                        useCases.sealed?.invoke(conversationId) == true ||
                        candidateUrl == null ||
                        currentLocal.composerMode is ComposerModeUi.Editing ||
                        currentLocal.attachments.isNotEmpty()
                    ) {
                        localState.update {
                            it.copy(
                                composerLinkPreview = null,
                                dismissedLinkPreviewUrl = if (candidateUrl == null) null else it.dismissedLinkPreviewUrl,
                            )
                        }
                        return@collectLatest
                    }

                    if (currentLocal.dismissedLinkPreviewUrl == candidateUrl) {
                        localState.update { it.copy(composerLinkPreview = null) }
                        return@collectLatest
                    }
                    // A brand-new URL replaces any previous dismissal.
                    val alreadyLoaded = (currentLocal.composerLinkPreview as? ComposerLinkPreviewUi.Loaded)
                        ?.takeIf { currentLocal.composerLinkPreview.url == candidateUrl }
                    if (alreadyLoaded != null || !isOnline.value) {
                        if (!isOnline.value && alreadyLoaded == null) {
                            localState.update { it.copy(composerLinkPreview = null, dismissedLinkPreviewUrl = null) }
                        }
                        return@collectLatest
                    }

                    val domain = MessageLinks.extractDisplayDomain(candidateUrl) ?: return@collectLatest
                    localState.update {
                        it.copy(
                            dismissedLinkPreviewUrl = null,
                            composerLinkPreview = ComposerLinkPreviewUi.Loading(url = candidateUrl, domain = domain),
                        )
                    }
                    val job = viewModelScope.launch {
                        val resolved = when (val result = unfurlUseCase(candidateUrl, conversationId)) {
                            is AppResult.Success -> result.data?.toLinkPreviewUi()
                            is AppResult.Failure -> null
                        }
                        localState.update { latest ->
                            if (latest.dismissedLinkPreviewUrl == candidateUrl) {
                                latest.copy(composerLinkPreview = null)
                            } else {
                                latest.copy(
                                    composerLinkPreview = resolved?.let { previewUi ->
                                        ComposerLinkPreviewUi.Loaded(url = candidateUrl, preview = previewUi)
                                    },
                                )
                            }
                        }
                    }
                    composerUnfurlJob = job
                }
        }
    }

    private fun dismissComposerLinkPreview() {
        composerUnfurlJob?.cancel()
        composerUnfurlJob = null
        val activeUrl = localState.value.composerLinkPreview?.url
            ?: pendingDraft?.text?.let(MessageLinks::firstPreviewableUrl)
        localState.update {
            it.copy(
                composerLinkPreview = null,
                dismissedLinkPreviewUrl = activeUrl,
            )
        }
    }

    /**
     * Writes the draft now instead of waiting for the typing pause: the screen is going away (back
     * press, another app, the process about to be killed) and this is the last chance to keep it.
     */
    private fun flushDraft() {
        pendingDraft?.let { draft -> applicationScope.launch { writeDraft(draft) } }
    }

    private suspend fun writeDraft(draft: ComposerDraft) {
        draftWriteLock.withLock {
            if (draft.isEmpty) {
                useCases.composerDraft.clear(conversationId)
            } else {
                useCases.composerDraft.save(conversationId, draft)
            }
        }
    }

    /**
     * Remembers [draft] as what this chat comes back to. Nothing is written while a message is
     * being edited: an edit is not a draft, and the stored one stays as it was.
     */
    private fun publishDraft(draft: ComposerDraft) {
        if (localState.value.composerMode is ComposerModeUi.Editing) return
        if (pendingDraft == draft) return
        pendingDraft = draft
        draftUpdates.tryEmit(draft)
    }

    /** The draft as the composer shows it: [text] from the field with the reply it quotes. */
    private fun draftOf(text: String): ComposerDraft = ComposerDraft(text = text, replyTo = localState.value.replyTo)

    /**
     * The composer mode as the field shows it. Replying is **computed**, not stored: what the chat
     * keeps is the [ReplyPreview] the next send uses ([LocalState.replyTo]), and the bar above the
     * field is built from the newest data — the group's member names, and the quoted message
     * itself when it is loaded, so a quote of an edited or deleted message says so (ADR 0034).
     */
    private fun composerModeOf(local: LocalState, viewerId: UserId?, names: Map<String, String>): ComposerModeUi {
        val mode = local.composerMode
        if (mode is ComposerModeUi.Editing) return mode
        val reply = local.replyTo ?: return ComposerModeUi.Compose
        val live = openedMessage(reply.messageId)
        val preview = live?.toReplyPreview() ?: reply
        return ComposerModeUi.Replying(preview.toReplyUi(viewerId ?: preview.senderId, names))
    }

    private fun stagedAttachmentsOf(local: LocalState): ChatStagedAttachmentsUi = ChatStagedAttachmentsUi(
        attachments = local.attachments,
        videoPreviews = local.videoPreviews,
        hasUnsendableVideo = local.attachments.any { attachment ->
            attachment.kind == AttachmentKind.Video &&
                videoSendNotice(
                    attachment = attachment,
                    preview = local.videoPreviews.firstOrNull { it.key == attachment.key },
                    canCompressVideos = useCases.media.compressVideo.isSupported,
                )?.isWarning == true
        },
    )

    /**
     * Keeps an open actions sheet truthful if the message turns into a tombstone or its 15-minute
     * edit window expires while the sheet is on screen (e.g. while waiting for a connection to
     * return, ADR 0005).
     */
    private fun messageActionsOf(
        actions: MessageActionsUi?,
        recentReactions: ImmutableList<String>,
    ): MessageActionsUi? {
        val current = actions ?: return null
        val messageId = current.messageId ?: return current
        val latest = timeline.replayCache.lastOrNull() ?: return current
        // The opened row, not the stored one: a sealed row reports no edit and no copy, and the
        // sheet would drop both while it is open.
        val live = openedMessage(MessageId(messageId)) ?: return current
        if (live.isDeleted) {
            return current.copy(
                reactions = persistentListOf(),
                recentReactions = persistentListOf(),
                selectedReaction = null,
                canReply = MessageActionPolicy.canReply(live),
                canForward = false,
                canEdit = false,
                copyText = null,
                primaryLinkUrl = null,
                canOpenInViewer = false,
            )
        }
        val canReact = MessageActionPolicy.canReact(live)
        val liveSelected = live.reactions.firstOrNull { it.userId == latest.viewerId }?.emoji
        val liveQuickReactions = if (canReact) {
            MessageActionPolicy.quickReactionsFor(liveSelected).toImmutableList()
        } else {
            persistentListOf()
        }
        val liveRecentReactions = if (canReact) recentReactions else persistentListOf()
        val canStillEdit = current.canEdit && MessageActionPolicy.canEdit(live, latest.viewerId, clock.now())
        if (
            canStillEdit == current.canEdit &&
            liveSelected == current.selectedReaction &&
            liveQuickReactions == current.reactions &&
            liveRecentReactions == current.recentReactions
        ) {
            return current
        }
        return current.copy(
            reactions = liveQuickReactions,
            recentReactions = liveRecentReactions,
            selectedReaction = liveSelected,
            canEdit = canStillEdit,
        )
    }

    /**
     * Drops "Delete for everyone" from an open deletion dialog if the message was already deleted
     * for everyone or its 48-hour window expired while the dialog was open, leaving "Delete for me".
     */
    private fun messageDeletionOf(deletion: MessageDeletionUi?): MessageDeletionUi? {
        val current = deletion ?: return null
        val latest = timeline.replayCache.lastOrNull() ?: return current
        val live = latest.messages.firstOrNull { it.id.value == current.messageId } ?: return current
        val canStillDeleteForEveryone = current.canDeleteForEveryone &&
            MessageActionPolicy.canDeleteForEveryone(live, latest.viewerId, clock.now())
        return if (canStillDeleteForEveryone == current.canDeleteForEveryone) {
            current
        } else {
            current.copy(canDeleteForEveryone = canStillDeleteForEveryone)
        }
    }

    /**
     * Leaves edit mode the way the composer was before it: the chat's draft is back in the field
     * (and empty when there was none), with the reply it quotes (ADR 0034).
     */
    private fun restoreDraftAfterEdit() {
        val draft = pendingDraft ?: ComposerDraft()
        localState.update { it.copy(replyTo = draft.replyTo) }
        emit(ChatEffect.RestoreComposerDraft(draft.text))
    }

    /** Whether the peer of a direct chat is blocked by the signed-in user, kept current (ADR 0029). */
    private fun followPeerRelationship() {
        viewModelScope.launch {
            conversation
                .map { (it as? ConversationState.Loaded)?.preview?.peer?.id }
                .distinctUntilChanged()
                .flatMapLatest { peerId ->
                    if (peerId == null) flowOf(null) else useCases.peer.observeRelationship(peerId)
                }
                .collect { result -> peerBlockedState.value = (result as? AppResult.Success)?.data?.isBlockedByMe == true }
        }
    }

    /**
     * Keeps what the chat says about its encryption current (ADR 0048 §2.2): the safety number
     * follows the conversation (a new chat pins its peer key on the first send, and the number is
     * there from then on) and disappears when the chat is not encrypted at all.
     */
    private fun followEncryption() {
        viewModelScope.launch {
            combine(
                conversation.map { state ->
                    val preview = (state as? ConversationState.Loaded)?.preview
                    Triple(preview?.peer?.id, preview?.lastMessage?.id, preview?.kind)
                }.distinctUntilChanged(),
                isOnline,
                useCases.security?.observeKeyChanges(conversationId) ?: flowOf(Unit),
            ) { chat, _, _ -> chat }
                .collect { (peerId, _, _) ->
                    val security = securityOf(peerId)
                    // Answered separately: a chat created as E2EE has no safety number until its
                    // peer key is pinned, and it is already encrypted for all that.
                    val isEncrypted = security != null ||
                        useCases.security?.isEndToEnd(conversationId) == true ||
                        useCases.sealed?.invoke(conversationId) == true
                    localState.update { local ->
                        val changed = security?.changedSafetyNumber
                        local.copy(
                            security = security,
                            isEncrypted = isEncrypted,
                            isSecurityDialogVisible = local.isSecurityDialogVisible && security != null && changed == null,
                            isPeerKeyChangeMismatch = local.isPeerKeyChangeMismatch &&
                                changed == local.security?.changedSafetyNumber,
                            // A new key opens the dialog by itself — the chat cannot be read until
                            // the user decides — but answering "not now" is remembered for it.
                            isPeerKeyChangeDialogVisible = local.isPeerKeyChangeDialogVisible ||
                                (changed != null && changed != local.dismissedPeerKeyChange),
                        )
                    }
                }
        }
    }

    /**
     * This chat's safety number, `null` until the peer identity and pinned key are both available.
     *
     * Asks the key directory first (throttled inside it), so a peer that reinstalled shows up as a
     * changed number instead of the chat going quietly dead (ADR 0048 §2.2).
     */
    private suspend fun securityOf(peerId: UserId?): ChatSecurityUi? {
        // While the conversation is opening, the encrypted pin can already be ready before its
        // contact row. Do not present that unresolved pair as a real identity mismatch.
        if (peerId == null) return null
        val security = useCases.security ?: return null
        val state = security.stateOf(conversationId, peerId) ?: return null
        return ChatSecurityUi(
            safetyNumber = state.safetyNumber,
            isVerified = state.isVerified,
            isRejected = state.isRejected,
            isPeerIdentified = state.isPeerIdentified,
            changedSafetyNumber = state.changedSafetyNumber,
            canScanSafetyNumber = qrCodeScanner.isAvailable,
        )
    }

    /** Load and show MLS device pairs independently from the legacy chat-key number and trust record. */
    private fun openMlsComparisonDialog() {
        localState.update { it.copy(isSecurityDialogVisible = false, isMlsComparisonDialogVisible = true) }
        val peerId = (conversation.value as? ConversationState.Loaded)?.preview?.peer?.id
        if (peerId == null) {
            localState.update {
                it.copy(
                    mlsComparisons = persistentListOf(),
                    isMlsComparisonsLoading = false,
                    isMlsComparisonsLoaded = true,
                    mlsComparisonFailure = MlsDeviceComparisonFailure.InvalidPeer,
                    markingMlsPeerDeviceId = null,
                )
            }
            return
        }
        loadMlsComparisons(peerId)
    }

    private fun loadMlsComparisons(peerId: UserId, showStaleError: Boolean = false) {
        val useCase = useCases.getMlsDeviceComparisons
        if (useCase == null) {
            localState.update {
                it.copy(
                    mlsComparisons = persistentListOf(),
                    isMlsComparisonsLoading = false,
                    isMlsComparisonsLoaded = true,
                    mlsComparisonFailure = MlsDeviceComparisonFailure.Unexpected,
                    markingMlsPeerDeviceId = null,
                )
            }
            return
        }
        localState.update {
            it.copy(
                mlsComparisons = persistentListOf(),
                isMlsComparisonsLoading = true,
                isMlsComparisonsLoaded = false,
                mlsComparisonFailure = null,
                markingMlsPeerDeviceId = null,
            )
        }
        viewModelScope.launch {
            val result: AppResult<List<MlsDeviceComparison>, MlsDeviceComparisonFailure> =
                suspendRunCatching { useCase(peerId.value) }.getOrElse { error ->
                    log.w { "Loading MLS peer comparisons failed code=${error.mlsUiFailureCode()}" }
                    AppResult.Failure(MlsDeviceComparisonFailure.Unexpected)
                }
            val activePeerId = (conversation.value as? ConversationState.Loaded)?.preview?.peer?.id
            if (activePeerId != peerId) return@launch
            when (result) {
                is AppResult.Success -> localState.update {
                    it.copy(
                        mlsComparisons = result.data.map { comparison ->
                            MlsDeviceComparisonUi(
                                localDeviceId = comparison.localDeviceId,
                                localKeyVersion = comparison.localKeyVersion,
                                peerDeviceId = comparison.peerDeviceId,
                                peerKeyVersion = comparison.peerKeyVersion,
                                peerFingerprint = comparison.peerFingerprint,
                                safetyNumber = comparison.safetyNumber,
                                assuranceLabelKey = comparison.assuranceLabelKey,
                                isVerified = comparison.isVerified,
                                canMarkCompared = comparison.canMarkCompared,
                            )
                        }.toImmutableList(),
                        isMlsComparisonsLoading = false,
                        isMlsComparisonsLoaded = true,
                        mlsComparisonFailure = if (showStaleError) {
                            MlsDeviceComparisonFailure.ComparisonChanged
                        } else {
                            null
                        },
                        markingMlsPeerDeviceId = null,
                    )
                }
                is AppResult.Failure -> localState.update {
                    it.copy(
                        mlsComparisons = persistentListOf(),
                        isMlsComparisonsLoading = false,
                        isMlsComparisonsLoaded = true,
                        mlsComparisonFailure = result.error,
                        markingMlsPeerDeviceId = null,
                    )
                }
            }
        }
    }

    private fun markMlsDeviceCompared(action: ChatAction.MarkMlsDeviceCompared) {
        val displayed = localState.value.mlsComparisons.firstOrNull { it.peerDeviceId == action.peerDeviceId } ?: return
        if (
            !displayed.canMarkCompared ||
            displayed.peerKeyVersion != action.peerKeyVersion ||
            displayed.peerFingerprint != action.peerFingerprint ||
            displayed.safetyNumber != action.safetyNumber
        ) return
        val peerId = (conversation.value as? ConversationState.Loaded)?.preview?.peer?.id ?: return
        val useCase = useCases.markMlsDeviceCompared ?: return
        localState.update {
            it.copy(markingMlsPeerDeviceId = action.peerDeviceId, mlsComparisonFailure = null)
        }
        viewModelScope.launch {
            val result: AppResult<Boolean, MlsDeviceComparisonFailure> = suspendRunCatching {
                useCase(
                    peerAccountId = peerId.value,
                    peerDeviceId = action.peerDeviceId,
                    peerKeyVersion = action.peerKeyVersion,
                    peerFingerprint = action.peerFingerprint,
                    safetyNumber = action.safetyNumber,
                )
            }.getOrElse { error ->
                log.w { "Recording MLS peer comparison failed code=${error.mlsUiFailureCode()}" }
                AppResult.Failure(MlsDeviceComparisonFailure.Unexpected)
            }
            when (result) {
                is AppResult.Success -> loadMlsComparisons(peerId, showStaleError = !result.data)
                is AppResult.Failure -> localState.update {
                    it.copy(
                        markingMlsPeerDeviceId = null,
                        mlsComparisonFailure = result.error,
                    )
                }
            }
        }
    }

    /** Open optional legacy details or the separate changed-key gate; an absent first key needs no QR. */
    private fun openSecurityDialog() {
        val current = localState.value.security
        if (current != null) {
            localState.update { local ->
                if (current.changedSafetyNumber != null) {
                    local.copy(isSecurityDialogVisible = false, isPeerKeyChangeDialogVisible = true)
                } else {
                    local.copy(isSecurityDialogVisible = true)
                }
            }
            return
        }
        viewModelScope.launch {
            val peerId = (conversation.value as? ConversationState.Loaded)?.preview?.peer?.id
            val resolved = suspendRunCatching { securityOf(peerId) }.getOrElse { error ->
                log.w { "Loading the first safety number failed code=${error.mlsUiFailureCode()}" }
                null
            }
            if (resolved == null) {
                if (useCases.getMlsDeviceComparisons != null) openMlsComparisonDialog()
                else emit(ChatEffect.EncryptionKeyPending)
            } else {
                localState.update { local ->
                    if (resolved.changedSafetyNumber != null) {
                        local.copy(security = resolved, isSecurityDialogVisible = false, isPeerKeyChangeDialogVisible = true)
                    } else {
                        local.copy(security = resolved, isSecurityDialogVisible = true)
                    }
                }
            }
        }
    }

    /** Hold the draft only when there is no pinned key, a mismatch, or a detected rotation. */
    private fun canSendWithPinnedKey(): Boolean {
        val local = localState.value
        val kind = (conversation.value as? ConversationState.Loaded)?.preview?.kind
        if ((!local.isEncrypted && local.security == null) || kind == ConversationKind.Group) return true
        val security = local.security
        if (security == null) {
            // A brand-new chat may still be fetching the peer's first key. Resolve it without
            // opening a mandatory QR dialog; a second tap is needed only if the key was not ready.
            if (!resolvingSendKey) {
                resolvingSendKey = true
                viewModelScope.launch {
                    try {
                        val peerId = (conversation.value as? ConversationState.Loaded)?.preview?.peer?.id
                        val resolved = suspendRunCatching { securityOf(peerId) }.getOrNull()
                        if (resolved == null) emit(ChatEffect.EncryptionKeyPending)
                        else localState.update { it.copy(security = resolved) }
                    } finally {
                        resolvingSendKey = false
                    }
                }
            }
            return false
        }
        if (security.changedSafetyNumber != null) {
            localState.update { it.copy(isSecurityDialogVisible = false, isPeerKeyChangeDialogVisible = true) }
            return false
        }
        if (!security.isPeerIdentified) {
            emit(ChatEffect.ShowMessageError(MessageError.VerificationRequired))
            return false
        }
        if (security.isRejected || local.isSafetyNumberMismatch) {
            openSecurityDialog()
            return false
        }
        // The first pinned directory key can be used for ciphertext without a comparison.
        // Security details explain TOFU; the repository checks the current key before each send.
        return true
    }

    /** A reported or typed mismatch also revokes an earlier verification, across restarts. */
    private fun reportSafetyNumberMismatch(changedKey: Boolean) {
        // Block the UI synchronously: a second Send tap must not race the durable trust write.
        localState.update { local ->
            local.copy(
                security = local.security?.copy(isVerified = false, isRejected = true),
                isSafetyNumberMismatch = !changedKey,
                isPeerKeyChangeMismatch = changedKey,
            )
        }
        viewModelScope.launch {
            val peerId = (conversation.value as? ConversationState.Loaded)?.preview?.peer?.id
            val security = useCases.security ?: return@launch
            val revoked = suspendRunCatching { security.reportMismatch(conversationId, peerId) }.getOrElse { error ->
                log.w { "Revoking a mismatched safety number failed code=${error.mlsUiFailureCode()}" }
                emit(ChatEffect.ShowMessageError(MessageError.Unknown))
                false
            }
            if (!revoked) {
                emit(ChatEffect.ShowMessageError(MessageError.VerificationRequired))
            } else {
                // Recheck previously opened rows against the rejected trust record; a cached
                // plaintext result must not bypass a safety-number rejection.
                sealedTimeline.invalidate()
                openingCache.remove(conversationId)
                refreshTicks.update { it + 1 }
            }
            val refreshed = suspendRunCatching { securityOf(peerId) }.getOrNull()
            localState.update { local ->
                local.copy(security = (refreshed ?: local.security)?.copy(isVerified = false, isRejected = true))
            }
        }
    }

    /** The only one-tap comparison is an explicit assertion in optional security details. */
    private fun recordManualComparison(shownSafetyNumber: String) {
        val local = localState.value
        val displayed = local.security ?: return
        if (!local.isSecurityDialogVisible || local.isSafetyNumberMismatch || displayed.isVerified ||
            displayed.isRejected || !displayed.isPeerIdentified || displayed.changedSafetyNumber != null ||
            displayed.safetyNumber != shownSafetyNumber
        ) return
        viewModelScope.launch {
            val security = useCases.security ?: return@launch
            val peerId = (conversation.value as? ConversationState.Loaded)?.preview?.peer?.id
            val saved = suspendRunCatching {
                security.recordManualComparison(conversationId, peerId, shownSafetyNumber)
            }.getOrElse { error ->
                log.w { "Recording the user's safety-number comparison failed code=${error.mlsUiFailureCode()}" }
                emit(ChatEffect.ShowMessageError(MessageError.Unknown))
                return@launch
            }
            val refreshed = suspendRunCatching { securityOf(peerId) }.getOrNull()
            localState.update { state ->
                state.copy(
                    security = refreshed ?: state.security,
                    isSecurityDialogVisible = !saved && state.isSecurityDialogVisible && refreshed?.changedSafetyNumber == null,
                    isPeerKeyChangeDialogVisible = state.isPeerKeyChangeDialogVisible || refreshed?.changedSafetyNumber != null,
                )
            }
            if (!saved) emit(ChatEffect.ShowMessageError(MessageError.VerificationRequired))
        }
    }

    /** Scan the peer's screen, or enter their number only after a reported mismatch. */
    private fun verifySafetyNumber(entered: String, fromScanner: Boolean = false) {
        val local = localState.value
        val displayed = local.security ?: return
        if (!local.isSecurityDialogVisible || displayed.changedSafetyNumber != null ||
            !displayed.isPeerIdentified ||
            (!fromScanner && !local.isSafetyNumberMismatch && !displayed.isRejected)
        ) return
        viewModelScope.launch {
            val security = useCases.security ?: return@launch
            val verify = useCases.verifySafetyNumber ?: return@launch
            val peerId = (conversation.value as? ConversationState.Loaded)?.preview?.peer?.id
            val current = suspendRunCatching { security.stateOf(conversationId, peerId) }.getOrElse { error ->
                log.w { "Refreshing the safety number before a peer comparison failed code=${error.mlsUiFailureCode()}" }
                emit(ChatEffect.ShowMessageError(MessageError.Unknown))
                return@launch
            } ?: return@launch
            if (!current.isPeerIdentified || current.changedSafetyNumber != null ||
                current.safetyNumber != displayed.safetyNumber
            ) {
                emit(ChatEffect.ShowMessageError(MessageError.VerificationRequired))
                return@launch
            }
            val fingerprint = security.fingerprintOf(conversationId, peerId) ?: return@launch
            if (fingerprint.fingerprint != displayed.safetyNumber) return@launch
            when (verify.verify(fingerprint, entered)) {
                TrustDecision.Trusted -> {
                    val saved = suspendRunCatching { verify.trustDevice(fingerprint, entered) }.getOrElse { error ->
                        log.w { "Saving safety-number verification failed code=${error.mlsUiFailureCode()}" }
                        emit(ChatEffect.ShowMessageError(MessageError.Unknown))
                        return@launch
                    }
                    if (saved != TrustDecision.Trusted) return@launch
                    val refreshed = securityOf(peerId)
                    localState.update { local ->
                        local.copy(
                            security = refreshed,
                            isSecurityDialogVisible = false,
                            isSafetyNumberMismatch = false,
                        )
                    }
                }
                // A mismatch is security-relevant even if this key was verified in the past.
                TrustDecision.Untrusted, TrustDecision.Unknown -> reportSafetyNumberMismatch(changedKey = false)
            }
        }
    }

    /**
     * Opens the camera to read the other phone's safety number, and compares what it read exactly
     * as if it had been typed (ADR 0048 §2.2).
     *
     * A code is untrusted input like any other: it goes through the same whole-number comparison,
     * so a code showing anything else — another chat's number, a truncated one, a QR of somebody's
     * website — is simply a mismatch. Cancellation stays quiet; permission denial and a missing
     * camera say so, and the field remains the fallback.
     */
    /** Reads one MLS QR and reports only equality; it never writes the comparison ledger. */
    private fun scanMlsSafetyNumber(action: ChatAction.ScanMlsSafetyNumber) {
        if (!qrCodeScanner.isAvailable) {
            _effects.trySend(ChatEffect.SafetyNumberScanUnavailable)
            return
        }
        if (scanActive) return
        scanActive = true
        val callback = object : QrCodeScannerCallback {
            private var finished: Boolean = false

            private fun finish(block: () -> Unit = {}) {
                if (finished) return
                finished = true
                scanActive = false
                block()
            }

            override fun onCode(value: String) = finish {
                val scanned = value.filter { it.isLetterOrDigit() }.uppercase()
                val expected = action.safetyNumber.filter { it.isLetterOrDigit() }.uppercase()
                _effects.trySend(
                    if (scanned.isNotEmpty() && scanned == expected) {
                        ChatEffect.MlsSafetyNumberMatched
                    } else {
                        ChatEffect.MlsSafetyNumberMismatch
                    },
                )
            }

            override fun onCancelled() = finish()

            override fun onPermissionDenied() = finish {
                _effects.trySend(ChatEffect.SafetyNumberScanUnavailable)
            }

            override fun onUnavailable() = finish {
                _effects.trySend(ChatEffect.SafetyNumberScanUnavailable)
            }
        }
        try {
            qrCodeScanner.startScan(
                accentArgb = action.accentArgb,
                title = action.title,
                subtitle = action.subtitle,
                cancelLabel = action.cancelLabel,
                callback = callback,
            )
        } catch (error: Exception) {
            scanActive = false
            log.w { "Opening the scanner for an MLS comparison failed code=${error.mlsUiFailureCode()}" }
            _effects.trySend(ChatEffect.SafetyNumberScanUnavailable)
        }
    }

    private fun scanSafetyNumber(action: ChatAction.ScanSafetyNumber) {
        if (!qrCodeScanner.isAvailable) {
            _effects.trySend(ChatEffect.SafetyNumberScanUnavailable)
            return
        }
        if (scanActive) return
        scanActive = true
        val callback = object : QrCodeScannerCallback {
            // Native scanner APIs can race success, dismissal and lifecycle callbacks; whichever
            // terminal answer arrives first owns this scan.
            private var finished: Boolean = false

            private fun finish(block: () -> Unit = {}) {
                if (finished) return
                finished = true
                scanActive = false
                block()
            }

            override fun onCode(value: String) = finish {
                val changedNumber = action.changedKeyNumber
                if (changedNumber != null) acceptPeerKeyChange(value, changedNumber)
                else verifySafetyNumber(value, fromScanner = true)
            }

            override fun onCancelled() = finish()

            override fun onPermissionDenied() = finish {
                _effects.trySend(ChatEffect.SafetyNumberScanUnavailable)
            }

            override fun onUnavailable() = finish {
                _effects.trySend(ChatEffect.SafetyNumberScanUnavailable)
            }
        }
        try {
            qrCodeScanner.startScan(
                accentArgb = action.accentArgb,
                title = action.title,
                subtitle = action.subtitle,
                cancelLabel = action.cancelLabel,
                callback = callback,
            )
        } catch (error: Exception) {
            // Service lookup and native presentation can both fail synchronously.
            scanActive = false
            log.w { "Opening the scanner for a safety number failed code=${error.mlsUiFailureCode()}" }
            _effects.trySend(ChatEffect.SafetyNumberScanUnavailable)
        }
    }

    /**
     * Re-pins only the candidate whose number was compared out of band. A mismatch or a directory
     * update leaves the previous key in place; a successful comparison also marks the new key as
     * verified for this peer (ADR 0048 §2.2).
     */
    private fun acceptPeerKeyChange(entered: String, shownSafetyNumber: String) {
        viewModelScope.launch {
            val security = useCases.security ?: return@launch
            val peerId = (conversation.value as? ConversationState.Loaded)?.preview?.peer?.id
            val accepted = suspendRunCatching {
                security.acceptKeyChange(conversationId, peerId, shownSafetyNumber, entered)
            }.getOrElse { error ->
                log.w { "Saving the verified peer key failed; keeping the comparison open code=${error.mlsUiFailureCode()}" }
                emit(ChatEffect.ShowMessageError(MessageError.Unknown))
                return@launch
            }
            if (!accepted) {
                val refreshed = securityOf(peerId)
                if (refreshed?.isRejected == true) {
                    // A failed comparison may have persisted an explicit rejection internally.
                    sealedTimeline.invalidate()
                    openingCache.remove(conversationId)
                    refreshTicks.update { it + 1 }
                }
                localState.update { local ->
                    local.copy(
                        security = refreshed,
                        isPeerKeyChangeDialogVisible = refreshed?.changedSafetyNumber != null,
                        isPeerKeyChangeMismatch = refreshed?.changedSafetyNumber != null,
                    )
                }
                return@launch
            }
            sealedTimeline.invalidate()
            openingCache.remove(conversationId)
            localState.update { local ->
                local.copy(
                    isPeerKeyChangeDialogVisible = false,
                    isPeerKeyChangeMismatch = false,
                    dismissedPeerKeyChange = null,
                    isSafetyNumberMismatch = false,
                )
            }
            val refreshed = securityOf(peerId)
            localState.update { local -> local.copy(security = refreshed) }
            // Everything that was sealed is opened again with the key just pinned.
            refreshTicks.update { it + 1 }
        }
    }

    /** What another screen asked of this chat, taken once and only while fresh. */
    private fun observeStickerHandoff() {
        viewModelScope.launch {
            stickerHandoff.observe(conversationId).collect { event ->
                when (event) {
                    is ChatStickerHandoff.Event.SelectPack ->
                        localState.update { it.copy(activeStickerPackId = event.packId) }
                    is ChatStickerHandoff.Event.ClearPack -> localState.update { state ->
                        if (state.activeStickerPackId == event.packId) state.copy(activeStickerPackId = null) else state
                    }
                    is ChatStickerHandoff.Event.Send -> sendSticker(event.draft, event.ref)
                    is ChatStickerHandoff.Event.CreateFromPhoto -> {
                        localState.update { it.copy(activeStickerPackId = event.packId) }
                        createStickerFromPhoto(event.packId, event.file)
                    }
                }
            }
        }
    }

    private fun answerOpenIntents() {
        viewModelScope.launch {
            draftReady.await()
            chatIntents.observe(conversationId).collect { intent ->
                when (intent) {
                    is ChatOpenIntent.Share -> {
                        // Acknowledgement comes *after* staging. The shell then removes only this share.
                        attach(intent.media, AttachSource.Media, unreadableCount = 0)
                        attach(intent.audio, AttachSource.Audio, unreadableCount = 0)
                        attach(intent.documents, AttachSource.Documents, unreadableCount = 0)
                        if (intent.text.isNotBlank()) {
                            val draft = pendingDraft?.text.orEmpty()
                            val combined = listOf(draft, intent.text).filter { it.isNotBlank() }.joinToString("\n")
                            emit(ChatEffect.FillComposer(combined))
                            composerLinkTexts.tryEmit(combined)
                            if (combined.length > MessageValidator.MAX_LENGTH) {
                                emit(ChatEffect.ShowMessageError(MessageError.TooLong(MessageValidator.MAX_LENGTH)))
                            }
                        }
                        incomingShareIds.add(intent.id)
                        chatIntents.acknowledgeShare(intent)
                    }
                    is ChatOpenIntent.JumpToMessage -> if (chatIntents.consume(intent, clock.now())) openSearchResult(intent.messageId)
                }
            }
        }
    }

    private fun unblockPeer() {
        val peerId = (conversation.value as? ConversationState.Loaded)?.preview?.peer?.id ?: return
        viewModelScope.launch {
            when (val result = useCases.peer.blockUser(peerId, blocked = false)) {
                is AppResult.Success -> {
                    peerBlockedState.value = false
                    emit(ChatEffect.PeerUnblocked)
                }
                is AppResult.Failure -> emit(ChatEffect.ShowConversationError(result.error.toConversationError()))
            }
        }
    }

    override fun onCleared() {
        // The user is no longer reading this conversation: it may be announced again.
        useCases.setActiveConversation(null)
        // The typing pause may not have elapsed when the screen closed: the last draft is written
        // in the scope that outlives it (ADR 0034).
        flushDraft()
        super.onCleared()
    }

    fun onAction(action: ChatAction) {
        when (action) {
            is ChatAction.SendMessage -> send(action.text)
            is ChatAction.SendSticker -> sendSticker(action.draft, action.ref)
            is ChatAction.LoadStickerAsset -> loadStickerAsset(action.messageKey, action.source)
            is ChatAction.UnloadStickerAsset -> unloadStickerAsset(action.messageKey)
            is ChatAction.SelectStickerPack -> localState.update { it.copy(activeStickerPackId = action.packId) }
            is ChatAction.CreateStickerPack -> createStickerPack(action.name)
            is ChatAction.DeleteStickerPack -> deleteStickerPack(action.packId)
            is ChatAction.RenameStickerPack -> renameStickerPack(action.packId, action.name)
            is ChatAction.SaveStickerToPack -> saveStickerToPack(action)
            is ChatAction.ImportStickerFiles -> importStickerFiles(action)
            is ChatAction.RemoveSticker -> removeSticker(action.packId, action.stickerId)
            ChatAction.RetryStickerBackup -> useCases.stickers.requestBackup()
            is ChatAction.CreateStickerFromPhoto -> createStickerFromPhoto(action.packId, action.file)
            ChatAction.RemoveStickerBackground -> removeStickerBackground()
            is ChatAction.SaveStickerEdits -> saveStickerEdits(action)
            ChatAction.CancelStickerEditor -> localState.update { it.copy(stickerEditor = null) }
            is ChatAction.SendPoll -> sendOne(action.draft)
            is ChatAction.VoteOnPoll -> votePoll(action.messageId, action.optionIds)
            is ChatAction.InputChanged -> {
                // A restored draft is put into the field once: that report is no edit, and there is
                // nothing new to save.
                val isRestored = action.text == restoredDraftText
                restoredDraftText = null
                composerLinkTexts.tryEmit(action.text)
                if (!isRestored) {
                    composerEdits.tryEmit(action.text.isNotBlank())
                    publishDraft(draftOf(action.text))
                }
            }
            is ChatAction.AttachFiles -> attach(action.files, action.source, action.unreadableCount)
            is ChatAction.RemoveAttachment -> removeAttachment(action.key)
            is ChatAction.MoveAttachment -> moveAttachment(action.key, action.toIndex)
            is ChatAction.OpenMediaEditor -> openMediaEditor(action.key)
            ChatAction.CloseMediaEditor -> localState.update { it.copy(mediaEditor = null) }
            is ChatAction.ApplyImageEdits -> applyImageEdits(action.key, action.edits, action.rendered)
            is ChatAction.ClearImageEdits -> clearImageEdits(action.key)
            is ChatAction.SetAttachmentQuality -> updateAttachment(action.key) { it.copy(quality = action.quality) }
            is ChatAction.SetVideoEdits -> updateAttachment(action.key) { it.copy(videoEdits = action.edits) }
            is ChatAction.LoadVideoPreview -> loadVideoPreview(action.key)
            ChatAction.StartRecording -> startRecording()
            is ChatAction.StopRecording -> stopRecording(send = action.send)
            ChatAction.MicrophonePermissionDenied -> emit(ChatEffect.ShowRecordingError(RecordingError.PermissionDenied))
            is ChatAction.DownloadMedia -> downloadMedia(action.source, action.file, action.isAutomatic)
            is ChatAction.PrepareAudio -> prepareAudio(action.key, action.source)
            is ChatAction.OpenDocument -> openDocument(action)
            ChatAction.DocumentNotOpenable -> emit(ChatEffect.ShowNoAppForDocument)
            ChatAction.LoadOlderMessages -> olderMessages.loadMore()
            ChatAction.RetryLoadOlderMessages -> olderMessages.retry()
            is ChatAction.RetryMessage -> {
                val failure = timeline.replayCache.lastOrNull()?.outgoing
                    ?.firstOrNull { it.clientId.value == action.clientId }
                    ?.status as? OutgoingMessageStatus.Failed
                if (failure?.error == MessageError.ConfirmationUnknown) {
                    // The original ciphertext may be lost, or the returned row may not match the
                    // send. Explain why this id stays stopped instead of flashing a spinner.
                    emit(ChatEffect.ShowMessageError(MessageError.ConfirmationUnknown))
                } else if (canSendWithPinnedKey()) {
                    useCases.retryMessage(conversationId, ClientMessageId(action.clientId))
                }
            }
            is ChatAction.DeleteMessage -> discardOutgoingMessage(ClientMessageId(action.clientId))
            is ChatAction.OpenMessageActions -> openMessageActions(action.key)
            is ChatAction.DeleteSelectedMessages -> deleteSelectedMessages(action.keys)
            is ChatAction.ToggleSelectedStars -> toggleSelectedStars(action.keys, action.starred)
            ChatAction.DismissMessageActions -> localState.update { it.copy(messageActions = null) }
            is ChatAction.ToggleReaction -> toggleReaction(action.messageId, action.emoji)
            is ChatAction.ToggleStar -> toggleStar(action.messageId, action.starred)
            is ChatAction.StartReply -> startReply(action.key)
            is ChatAction.StartEdit -> startEdit(action.messageId)
            ChatAction.CancelComposerMode -> {
                // Cancelling a reply keeps the text and drops the quote; leaving an edit puts the
                // chat's draft back, with the reply it quotes (ADR 0034).
                val wasEditing = localState.value.composerMode is ComposerModeUi.Editing
                val draft = if (wasEditing) pendingDraft else null
                localState.update { it.copy(composerMode = ComposerModeUi.Compose, replyTo = draft?.replyTo) }
                if (wasEditing) emit(ChatEffect.RestoreComposerDraft(draft?.text.orEmpty()))
                publishDraft(draftOf(draft?.text ?: pendingDraft?.text.orEmpty()))
                composerLinkTexts.tryEmit(draft?.text ?: pendingDraft?.text.orEmpty())
            }
            ChatAction.DismissComposerLinkPreview -> dismissComposerLinkPreview()
            is ChatAction.RequestMessageDeletion -> requestMessageDeletion(action.key)
            is ChatAction.ConfirmMessageDeletion -> deleteMessage(forEveryone = action.forEveryone)
            ChatAction.DismissMessageDeletion -> localState.update { it.copy(messageDeletion = null) }
            is ChatAction.MessageDeletionAnimationConsumed -> removeMessageDeletionAnimations(setOf(action.id))
            ChatAction.OpenMuteDialog -> localState.update { it.copy(isMuteDialogVisible = true) }
            ChatAction.DismissMuteDialog -> localState.update { it.copy(isMuteDialogVisible = false) }
            ChatAction.OpenSecurityDialog -> openSecurityDialog()
            ChatAction.OpenMlsComparisonDialog -> openMlsComparisonDialog()
            ChatAction.DismissMlsComparisonDialog -> localState.update { it.copy(isMlsComparisonDialogVisible = false) }
            is ChatAction.MarkMlsDeviceCompared -> markMlsDeviceCompared(action)
            ChatAction.DismissSecurityDialog -> localState.update {
                it.copy(isSecurityDialogVisible = false, isSafetyNumberMismatch = false)
            }
            ChatAction.ReportSafetyNumberMismatch ->
                reportSafetyNumberMismatch(changedKey = localState.value.isPeerKeyChangeDialogVisible)
            is ChatAction.RecordManualComparison -> recordManualComparison(action.shownSafetyNumber)
            is ChatAction.VerifySafetyNumber -> verifySafetyNumber(action.entered)
            is ChatAction.ScanSafetyNumber -> scanSafetyNumber(action)
            is ChatAction.ScanMlsSafetyNumber -> scanMlsSafetyNumber(action)
            is ChatAction.AcceptPeerKeyChange -> acceptPeerKeyChange(action.entered, action.shownSafetyNumber)
            ChatAction.DismissPeerKeyChange -> localState.update { local ->
                local.copy(
                    isPeerKeyChangeDialogVisible = false,
                    isPeerKeyChangeMismatch = false,
                    dismissedPeerKeyChange = local.security?.changedSafetyNumber,
                )
            }
            is ChatAction.MuteConversation -> setMuted(action.duration.endsAt(clock.now()))
            ChatAction.UnmuteConversation -> setMuted(null)
            ChatAction.UnarchiveConversation -> unarchive()
            ChatAction.RequestChatDeletion -> localState.update { it.copy(isDeleteChatDialogVisible = true) }
            ChatAction.ConfirmChatDeletion -> deleteChat()
            ChatAction.DismissChatDeletion -> localState.update { local ->
                if (local.isDeletingChat) local else local.copy(isDeleteChatDialogVisible = false)
            }
            ChatAction.OpenSearch -> openSearch()
            ChatAction.UnblockPeer -> unblockPeer()
            is ChatAction.OpenSearchResult -> openSearchResult(action.messageId)
            ChatAction.SearchJumpHandled -> localState.update { it.copy(pendingJumpMessageId = null) }
            is ChatAction.RequestForward -> requestForward(action.key)
            is ChatAction.VisibilityChanged -> {
                isVisible.value = action.isVisible
                if (!action.isVisible) {
                    unloadAllStickerAssets()
                    composerEdits.tryEmit(false)
                    // Leaving the screen (or the app) never records or sends behind the user's back.
                    stopRecording(send = false)
                    // The typing pause may still be running, and a background process may be killed:
                    // what was written is kept now (ADR 0034).
                    flushDraft()
                }
            }
        }
    }

    /** Sends one message that is not staged (a sticker or a poll), validated like any message; the reply it quotes is used up. */
    private fun sendOne(draft: MessageDraft) {
        if (!canSendWithPinnedKey()) return
        val normalized = MessageDraftValidator.normalize(draft)
        MessageDraftValidator.validate(normalized)?.let { error ->
            emit(ChatEffect.ShowMessageError(error))
            return
        }
        useCases.sendMessage(conversationId, normalized, replyTo = localState.value.replyTo)
            .onFailure { error -> emit(ChatEffect.ShowMessageError(error)) }
        localState.update { it.copy(replyTo = null) }
        // The reply is used up; what is left in the field is the draft.
        publishDraft(draftOf(pendingDraft?.text.orEmpty()))
    }

    /** A picked sticker goes out at once and is remembered among the recent ones. */
    private fun sendSticker(draft: MessageDraft, ref: StickerRef?) {
        sendOne(draft)
        if (ref != null) {
            viewModelScope.launch {
                try {
                    useCases.stickers.recordUse(ref)
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    log.w(error) { "Remembering a recent sticker failed" }
                }
            }
        }
    }

    /** Fetches source bytes while the message is visible and the list is idle, primarily for animated stickers. */
    private fun loadStickerAsset(messageKey: String, source: MediaSource) {
        if (!isVisible.value) return
        val current = localState.value.stickerAssets.firstOrNull { it.messageKey == messageKey }
        if (current?.source == source && (current.isLoading || current.mediaBytes != null)) return

        stickerAssetJobs.remove(messageKey)?.cancel()
        cachedStickerBytes.get(source)?.let { bytes ->
            val cached = StickerAssetUi(messageKey = messageKey, source = source, mediaBytes = bytes)
            localState.update { local ->
                local.copy(stickerAssets = (local.stickerAssets.filterNot { it.messageKey == messageKey } + cached).toImmutableList())
            }
            return
        }
        val loading = StickerAssetUi(messageKey = messageKey, source = source, isLoading = true)
        localState.update { local ->
            local.copy(
                stickerAssets = (local.stickerAssets.filterNot { it.messageKey == messageKey } + loading).toImmutableList(),
            )
        }
        val job = viewModelScope.launch {
            try {
                when (val result = useCases.stickers.loadImageBytes(source)) {
                    is AppResult.Success -> {
                        val asset = localState.value.stickerAssets.firstOrNull { it.messageKey == messageKey }
                        if (asset?.source == source) {
                            cachedStickerBytes.put(source, result.data)
                            localState.update { local ->
                                if (local.stickerAssets.none { it.messageKey == messageKey && it.source == source }) {
                                    local
                                } else {
                                    local.copy(
                                        stickerAssets = local.stickerAssets.map {
                                            if (it.messageKey == messageKey) it.copy(isLoading = false, mediaBytes = result.data) else it
                                        }.toImmutableList(),
                                    )
                                }
                            }
                        }
                    }
                    is AppResult.Failure -> clearStickerAsset(messageKey, source)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                log.w(error) { "Loading bytes for a visible sticker failed" }
                clearStickerAsset(messageKey, source)
            }
        }
        stickerAssetJobs[messageKey] = job
        job.invokeOnCompletion {
            if (stickerAssetJobs[messageKey] === job) stickerAssetJobs.remove(messageKey)
        }
    }

    private fun unloadStickerAsset(messageKey: String) {
        stickerAssetJobs.remove(messageKey)?.cancel()
        clearStickerAsset(messageKey)
    }

    private fun unloadAllStickerAssets() {
        stickerAssetJobs.values.forEach { it.cancel() }
        stickerAssetJobs.clear()
        cachedStickerBytes.clear()
        localState.update { it.copy(stickerAssets = persistentListOf()) }
    }

    private fun clearStickerAsset(messageKey: String, source: MediaSource? = null) {
        localState.update { local ->
            val remaining = local.stickerAssets.filterNot {
                it.messageKey == messageKey && (source == null || it.source == source)
            }
            if (remaining.size == local.stickerAssets.size) local
            else local.copy(stickerAssets = remaining.toImmutableList())
        }
    }

    private fun createStickerPack(name: String) {
        viewModelScope.launch {
            when (val result = useCases.stickers.createPack(name)) {
                is AppResult.Success -> localState.update { it.copy(activeStickerPackId = result.data.id) }
                is AppResult.Failure -> emit(ChatEffect.ShowStickerLibraryError(result.error))
            }
        }
    }

    private fun deleteStickerPack(packId: String) {
        viewModelScope.launch {
            when (val result = useCases.stickers.deletePack(packId)) {
                is AppResult.Success -> localState.update { local ->
                    if (local.activeStickerPackId == packId) local.copy(activeStickerPackId = null) else local
                }
                is AppResult.Failure -> emit(ChatEffect.ShowStickerLibraryError(result.error))
            }
        }
    }

    private fun renameStickerPack(packId: String, name: String) {
        viewModelScope.launch {
            when (val result = useCases.stickers.renamePack(packId, name)) {
                is AppResult.Success -> Unit
                is AppResult.Failure -> emit(ChatEffect.ShowStickerLibraryError(result.error))
            }
        }
    }

    private fun importStickerFiles(action: ChatAction.ImportStickerFiles) {
        if (action.files.isEmpty()) {
            if (action.unreadableCount > 0) emit(ChatEffect.ShowStickerLibraryError(StickerLibraryError.FileUnreadable))
            return
        }
        viewModelScope.launch {
            when (val result = useCases.stickers.importStickers(action.packId, action.files)) {
                is AppResult.Success -> emit(ChatEffect.StickersImported(action.files.size, action.unreadableCount))
                is AppResult.Failure -> emit(ChatEffect.ShowStickerLibraryError(result.error))
            }
        }
    }

    private fun removeSticker(packId: String, stickerId: String) {
        viewModelScope.launch {
            when (val result = useCases.stickers.removeSticker(packId, stickerId)) {
                is AppResult.Success -> emit(ChatEffect.StickerRemoved)
                is AppResult.Failure -> emit(ChatEffect.ShowStickerLibraryError(result.error))
            }
        }
    }

    /**
     * Keeps a sticker from the chat: its bytes (the ones already loaded for its bubble when there
     * are any) go into the pack under their own format, so an animated sticker stays animated.
     */
    private fun saveStickerToPack(action: ChatAction.SaveStickerToPack) {
        viewModelScope.launch {
            val packName = stickerPacks.first().firstOrNull { it.id == action.packId }?.name ?: return@launch
            val bytes = cachedStickerBytes.get(action.source)
                ?: when (val loaded = useCases.stickers.loadImageBytes(action.source)) {
                    is AppResult.Success -> loaded.data
                    is AppResult.Failure -> {
                        emit(ChatEffect.ShowStickerLibraryError(StickerLibraryError.FileUnreadable))
                        return@launch
                    }
                }
            val mimeType = stickerMimeTypeOf(bytes)
            if (mimeType == null) {
                emit(ChatEffect.ShowStickerLibraryError(StickerLibraryError.UnsupportedFile))
                return@launch
            }
            when (val saved = useCases.stickers.saveSticker(action.packId, action.name, mimeType, bytes)) {
                is AppResult.Success -> {
                    localState.update { it.copy(activeStickerPackId = action.packId) }
                    emit(ChatEffect.StickerAddedToPack(packName))
                }
                is AppResult.Failure -> emit(ChatEffect.ShowStickerLibraryError(saved.error))
            }
        }
    }

    private fun createStickerFromPhoto(packId: String, file: LocalFile) {
        viewModelScope.launch {
            when (val photo = useCases.stickers.loadPhoto(file)) {
                is AppResult.Failure -> emit(ChatEffect.ShowStickerLibraryError(photo.error))
                is AppResult.Success -> {
                    val name = file.name.substringAfterLast('/').substringBeforeLast('.').takeIf(String::isNotBlank) ?: "Sticker"
                    val editor = StickerEditorUi(
                        packId = packId,
                        name = name,
                        sourceBytes = photo.data,
                        sourceFile = file,
                        canAutoCutout = useCases.stickers.removeBackground.isSupported,
                    )
                    localState.update { it.copy(stickerEditor = editor) }
                }
            }
        }
    }

    /**
     * The automatic cutout runs on the original file and hands the editor a transparent PNG; the
     * editor turns it into a mask over its own canvas, so crop, strokes and undo keep working.
     */
    private fun removeStickerBackground() {
        val editor = localState.value.stickerEditor ?: return
        val file = editor.sourceFile ?: return
        if (editor.isCuttingOut || editor.isSaving || !editor.canAutoCutout) return
        localState.update { it.copy(stickerEditor = editor.copy(isCuttingOut = true)) }
        viewModelScope.launch {
            val result = useCases.stickers.removeBackground(file)
            localState.update { current ->
                val open = current.stickerEditor?.takeIf { it.packId == editor.packId } ?: return@update current
                val cutout = (result as? AppResult.Success)?.let { StickerCutoutUi(open.cutoutRevision(), it.data) }
                current.copy(stickerEditor = open.copy(isCuttingOut = false, cutout = cutout ?: open.cutout))
            }
            if (result is AppResult.Failure) emit(ChatEffect.ShowStickerLibraryError(result.error))
        }
    }

    private fun StickerEditorUi.cutoutRevision(): Int = (cutout?.revision ?: 0) + 1

    private fun saveStickerEdits(action: ChatAction.SaveStickerEdits) {
        val editor = localState.value.stickerEditor ?: return
        if (editor.packId != action.packId || editor.isSaving) return
        localState.update { it.copy(stickerEditor = editor.copy(isSaving = true)) }
        viewModelScope.launch {
            when (val saved = useCases.stickers.saveSticker(action.packId, action.name, "image/png", action.pngBytes)) {
                is AppResult.Success -> {
                    localState.update { it.copy(stickerEditor = null, activeStickerPackId = action.packId) }
                    emit(ChatEffect.StickerSaved(action.packId))
                }
                is AppResult.Failure -> {
                    localState.update { current ->
                        current.copy(stickerEditor = current.stickerEditor?.copy(isSaving = false))
                    }
                    emit(ChatEffect.ShowStickerLibraryError(saved.error))
                }
            }
        }
    }

    /**
     * Sends the staged files (photos as one album, every video and document on its own, [text] as
     * the caption of the first) or [text] alone. Everything is validated before anything is sent,
     * so a message never goes out half-sent.
     */
    private fun send(text: String) {
        if (!canSendWithPinnedKey()) return
        val local = localState.value
        (local.composerMode as? ComposerModeUi.Editing)?.let { editing ->
            saveEdit(editing, text)
            return
        }
        // The text is what mentions somebody (ADR 0040): a picked name is plain text once it is in
        // the field, so a draft or a restored draft needs no hidden selection to mean the same.
        val mentions = if (local.attachments.isEmpty()) mentionedUserIds(text) else emptyList()
        val firstUrl = if (local.attachments.isEmpty()) MessageLinks.firstPreviewableUrl(text) else null
        val isPreviewSuppressed = firstUrl != null && local.dismissedLinkPreviewUrl == firstUrl
        val optimisticPreview = (local.composerLinkPreview as? ComposerLinkPreviewUi.Loaded)
            ?.takeIf { firstUrl != null && !isPreviewSuppressed && it.url == firstUrl }
            ?.preview
            ?.toDomain()
        val drafts = buildDrafts(local.attachments, text)
            .map { draft ->
                if (draft is MessageDraft.Text) {
                    draft.copy(
                        mentions = mentions,
                        suppressLinkPreview = isPreviewSuppressed,
                        linkPreview = optimisticPreview,
                    )
                } else {
                    draft
                }
            }
            .map(MessageDraftValidator::normalize)
        if (drafts.isEmpty()) {
            emit(ChatEffect.ShowMessageError(MessageError.Blank))
            return
        }
        drafts.firstNotNullOfOrNull(MessageDraftValidator::validate)?.let { error ->
            emit(ChatEffect.ShowMessageError(error))
            return
        }
        composerUnfurlJob?.cancel()
        composerUnfurlJob = null
        // Only the first message of a send quotes (an album and its caption are one message).
        var allQueued = true
        drafts.forEachIndexed { index, draft ->
            useCases.sendMessage(conversationId, draft, replyTo = local.replyTo.takeIf { index == 0 })
                .onFailure { error ->
                    allQueued = false
                    emit(ChatEffect.ShowMessageError(error))
                }
        }
        if (allQueued) {
            incomingShareIds.forEach(chatIntents::completeShare)
            incomingShareIds.clear()
        }
        localState.update {
            it.copy(
                attachments = persistentListOf(),
                composerMode = ComposerModeUi.Compose,
                composerLinkPreview = null,
                dismissedLinkPreviewUrl = null,
                replyTo = null,
                mediaEditor = null,
                videoPreviews = persistentListOf(),
            )
        }
        composerEdits.tryEmit(false)
        composerLinkTexts.tryEmit("")
        // Sent: what the composer held is no longer a draft.
        publishDraft(draftOf(""))
    }

    /**
     * The members [text] calls by name, read from the loaded conversation (ADR 0040): only a group
     * has them, and an unloaded conversation mentions nobody — the server checks anyway.
     */
    private fun mentionedUserIds(text: String): List<UserId> {
        val preview = (conversation.value as? ConversationState.Loaded)?.preview ?: return emptyList()
        if (preview.kind != ConversationKind.Group) return emptyList()
        val viewer = messages.value.viewerId?.let(::UserId)
        val members = preview.participants.map { participant ->
            MentionMember(
                id = participant.profile.id,
                displayName = participant.profile.displayName,
                username = participant.profile.username,
            )
        }
        return MessageMentions.mentionedUserIds(text = text, members = members, viewerId = viewer)
    }

    /** Saves an edit; when it fails the edit (and its text) come back, so nothing typed is lost. */
    private fun saveEdit(editing: ComposerModeUi.Editing, text: String) {
        if (!isOnline.value) {
            emit(ChatEffect.FillComposer(text))
            emit(ChatEffect.ShowMessageError(MessageError.Network))
            return
        }
        localState.update { it.copy(composerMode = ComposerModeUi.Compose) }
        composerEdits.tryEmit(false)
        val message = openedMessage(MessageId(editing.messageId))
        if (message != null && MessageActionPolicy.editableText(message) == text.trim()) {
            // Nothing changed: the edit is simply over, and the field goes back to the draft.
            restoreDraftAfterEdit()
            return
        }
        viewModelScope.launch {
            when (val result = useCases.editMessage(MessageId(editing.messageId), text, editing.isCaption)) {
                // Saved: the field is the composer's again, showing the chat's draft (ADR 0034).
                is AppResult.Success -> restoreDraftAfterEdit()
                is AppResult.Failure -> {
                    localState.update { local ->
                        if (local.composerMode == ComposerModeUi.Compose) local.copy(composerMode = editing, replyTo = null) else local
                    }
                    emit(ChatEffect.FillComposer(text))
                    emit(ChatEffect.ShowMessageError(result.error))
                }
            }
        }
    }

    private fun openMessageActions(key: String) {
        val current = timeline.replayCache.lastOrNull() ?: return
        val stored = openedMessage(key)
        val actions = if (stored != null) {
            val viewer = current.viewerId
            val canReact = MessageActionPolicy.canReact(stored)
            val selectedReaction = stored.reactions.firstOrNull { it.userId == viewer }?.emoji
            val primaryLink = if (stored.isDeleted) {
                null
            } else {
                stored.linkPreview?.url
                    ?: (stored.content as? MessageContent.Text)?.let { MessageLinks.extractLinks(it.body).firstOrNull()?.url }
            }
            MessageActionsUi(
                key = key,
                messageId = stored.id.value,
                clientId = stored.clientId.value,
                reactions = if (canReact) {
                    MessageActionPolicy.quickReactionsFor(selectedReaction).toImmutableList()
                } else {
                    persistentListOf()
                },
                recentReactions = if (canReact) recentReactions.value else persistentListOf(),
                selectedReaction = selectedReaction,
                canReply = MessageActionPolicy.canReply(stored),
                canForward = MessageActionPolicy.canForward(stored),
                canEdit = MessageActionPolicy.canEdit(stored, viewer, clock.now()),
                copyText = MessageActionPolicy.copyableText(stored),
                primaryLinkUrl = primaryLink,
                canOpenInViewer = stored.content.isSound(),
                canDelete = true,
                isStarred = stored.isStarred,
            )
        } else {
            // Not stored yet: it can only be copied, or thrown away once it failed.
            val outgoing = current.outgoing.firstOrNull { current.outgoingItemKey(it) == key } ?: return
            val primaryLink = outgoing.linkPreview?.url
                ?: (outgoing.content as? MessageContent.Text)?.let { MessageLinks.extractLinks(it.body).firstOrNull()?.url }
            MessageActionsUi(
                key = key,
                messageId = null,
                clientId = outgoing.clientId.value,
                copyText = MessageActionPolicy.copyableText(outgoing.content),
                primaryLinkUrl = primaryLink,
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
        val canonical = MessageActionPolicy.canonicalizeReactionEmoji(emoji)
        val mine = message.reactions.firstOrNull { it.userId == current.viewerId }
            ?.emoji
            ?.let(MessageActionPolicy::canonicalizeReactionEmoji)
        val lock = reactionLocks.getOrPut(messageId) { Mutex() }
        viewModelScope.launch {
            lock.withLock {
                useCases.setMessageReaction(message.id, canonical.takeUnless { it == mine })
                    .onFailure { error -> emit(ChatEffect.ShowMessageError(error)) }
            }
        }
    }

    /**
     * One vote at a time per poll. A choice made while the earlier one is still on its way waits
     * and only the latest waiting choice is sent, so quick re-taps cannot overtake each other on
     * the server. The answer shows at once either way (the repository stores it before asking).
     */
    private fun votePoll(messageId: String, optionIds: ImmutableList<String>) {
        if (!canSendWithPinnedKey()) return
        if (messageId in localState.value.votingPollIds) {
            waitingVotes[messageId] = optionIds
            return
        }
        localState.update { it.copy(votingPollIds = (it.votingPollIds + messageId).toImmutableList()) }
        viewModelScope.launch {
            var choice: ImmutableList<String>? = optionIds
            while (choice != null) {
                useCases.voteOnPoll(conversationId, MessageId(messageId), choice).onFailure { error ->
                    waitingVotes.remove(messageId)
                    emit(ChatEffect.ShowMessageError(error))
                }
                choice = waitingVotes.remove(messageId)
            }
            localState.update { it.copy(votingPollIds = (it.votingPollIds - messageId).toImmutableList()) }
        }
    }

    private fun toggleStar(messageId: String, starred: Boolean) {
        localState.update { it.copy(messageActions = null) }
        viewModelScope.launch {
            useCases.setMessageStar(MessageId(messageId), starred)
                .onFailure { error -> emit(ChatEffect.ShowMessageError(error)) }
        }
    }

    private fun toggleSelectedStars(keys: List<String>, starred: Boolean) {
        if (keys.isEmpty()) return
        val selectedKeys = keys.toSet()
        val messages = timeline.replayCache.lastOrNull()?.messages
            ?.filter { it.itemKey() in selectedKeys }
            .orEmpty()
        if (messages.isEmpty()) return

        viewModelScope.launch {
            var firstError: MessageError? = null
            for (message in messages) {
                val result = useCases.setMessageStar(message.id, starred)
                if (result is AppResult.Failure && firstError == null) firstError = result.error
            }
            firstError?.let { emit(ChatEffect.ShowMessageError(it)) }
        }
    }

    private fun startReply(key: String) {
        localState.update { it.copy(messageActions = null) }
        val message = openedMessage(key) ?: return
        if (!MessageActionPolicy.canReply(message)) return
        val preview = message.toReplyPreview()
        val wasEditing = localState.value.composerMode is ComposerModeUi.Editing
        localState.update {
            it.copy(
                composerMode = ComposerModeUi.Compose,
                replyTo = preview,
            )
        }
        // An edit that turns into a reply gives the field back to the chat's draft.
        if (wasEditing) emit(ChatEffect.RestoreComposerDraft(pendingDraft?.text.orEmpty()))
        publishDraft(draftOf(pendingDraft?.text.orEmpty()))
    }

    private fun startEdit(messageId: String) {
        localState.update { it.copy(messageActions = null) }
        val current = timeline.replayCache.lastOrNull() ?: return
        val message = openedMessage(MessageId(messageId)) ?: return
        if (!MessageActionPolicy.canEdit(message, current.viewerId, clock.now())) {
            emit(ChatEffect.ShowMessageError(MessageError.ActionNotAllowed))
            return
        }
        if (!isOnline.value) {
            emit(ChatEffect.ShowMessageError(MessageError.Network))
            return
        }
        localState.update {
            it.copy(
                composerMode = ComposerModeUi.Editing(
                    messageId = messageId,
                    isCaption = message.content !is MessageContent.Text,
                    original = message.toReplyPreview().toReplyUi(current.viewerId),
                ),
                composerLinkPreview = null,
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
            // A failed message that never reached the server is simply thrown away. Route it
            // through the same explicit deletion signal as the bubble's direct delete action.
            actions?.takeIf { it.key == key && it.canDelete }
                ?.let { discardOutgoingMessage(ClientMessageId(it.clientId)) }
            return
        }
        val deletion = MessageDeletionUi(
            messageId = message.id.value,
            canDeleteForEveryone = MessageActionPolicy.canDeleteForEveryone(message, current.viewerId, clock.now()),
        )
        localState.update { it.copy(messageDeletion = deletion) }
    }

    private fun deleteMessage(forEveryone: Boolean) {
        val deletion = messageDeletionOf(localState.value.messageDeletion) ?: return
        if (forEveryone && deletion.canDeleteForEveryone && !isOnline.value) {
            emit(ChatEffect.ShowMessageError(MessageError.Network))
            return
        }
        // A reply to (or an edit of) the deleted message makes no sense anymore.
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
        val deletionForMe = !(forEveryone && deletion.canDeleteForEveryone)
        val key = if (deletionForMe) {
            timeline.replayCache.lastOrNull()?.messages
                ?.firstOrNull { it.id == messageId }
                ?.itemKey()
        } else {
            null
        }
        val animationId = key?.let { requestMessageDeletionAnimations(listOf(it))[it] }
        viewModelScope.launch {
            val result = if (forEveryone && deletion.canDeleteForEveryone) {
                useCases.deleteMessageForEveryone(messageId)
            } else {
                useCases.deleteMessagesForMe(listOf(messageId))
            }
            when (result) {
                is AppResult.Success -> animationId?.let { commitMessageDeletionAnimations(setOf(it)) }
                is AppResult.Failure -> {
                    animationId?.let { removeMessageDeletionAnimations(setOf(it)) }
                    emit(ChatEffect.ShowMessageError(result.error))
                }
            }
        }
    }

    private fun deleteSelectedMessages(keys: List<String>) {
        if (keys.isEmpty()) return
        val current = timeline.replayCache.lastOrNull() ?: return
        val selectedKeys = keys.toSet()
        val stored = current.messages.filter { it.itemKey() in selectedKeys }
        val failedOutgoing = current.outgoing.filter { outgoing ->
            outgoing.status is OutgoingMessageStatus.Failed &&
                current.outgoingItemKey(outgoing) in selectedKeys
        }
        if (stored.isEmpty() && failedOutgoing.isEmpty()) return

        val deletedIds = stored.map { it.id.value }.toSet()
        val mode = localState.value.composerMode
        val affected = when (mode) {
            is ComposerModeUi.Replying -> mode.reply.messageId in deletedIds
            is ComposerModeUi.Editing -> mode.messageId in deletedIds
            ComposerModeUi.Compose -> false
        }
        localState.update { local ->
            local.copy(
                messageActions = null,
                messageDeletion = null,
                composerMode = if (affected) ComposerModeUi.Compose else local.composerMode,
                replyTo = if (affected) null else local.replyTo,
            )
        }
        if (affected && mode is ComposerModeUi.Editing) emit(ChatEffect.FillComposer(""))

        val animationIdsByKey = requestMessageDeletionAnimations(
            stored.map { it.itemKey() } + failedOutgoing.map { current.outgoingItemKey(it) },
        )
        viewModelScope.launch {
            if (stored.isNotEmpty()) {
                val storedAnimationIds = stored.mapNotNull { animationIdsByKey[it.itemKey()] }.toSet()
                when (val result = useCases.deleteMessagesForMe(stored.map { it.id }.distinct())) {
                    is AppResult.Success -> commitMessageDeletionAnimations(storedAnimationIds)
                    is AppResult.Failure -> {
                        removeMessageDeletionAnimations(storedAnimationIds)
                        emit(ChatEffect.ShowMessageError(result.error))
                    }
                }
            }
            val discardedAnimationIds = failedOutgoing.mapNotNull { outgoing ->
                useCases.discardMessage(conversationId, outgoing.clientId)
                animationIdsByKey[current.outgoingItemKey(outgoing)]
            }.toSet()
            commitMessageDeletionAnimations(discardedAnimationIds)
        }
    }

    /**
     * A locally removed bubble only bursts for an explicit delete operation. The request is first
     * staged as uncommitted, then survives timeline updates until the operation succeeds or the list
     * acknowledges its animation.
     */
    private fun requestMessageDeletionAnimations(keys: Iterable<String>): Map<String, Long> {
        val requests = keys.distinct().map { key ->
            MessageDeletionAnimationUi(
                id = nextMessageDeletionAnimationId++,
                key = key,
            )
        }
        if (requests.isEmpty()) return emptyMap()
        localState.update { local ->
            local.copy(messageDeletionAnimations = (local.messageDeletionAnimations + requests).toImmutableList())
        }
        return requests.associate { it.key to it.id }
    }

    private fun commitMessageDeletionAnimations(ids: Set<Long>) {
        if (ids.isEmpty()) return
        localState.update { local ->
            val requests = local.messageDeletionAnimations.map { request ->
                if (request.id in ids) request.copy(isCommitted = true) else request
            }.toImmutableList()
            if (requests == local.messageDeletionAnimations) local
            else local.copy(messageDeletionAnimations = requests)
        }
    }

    private fun removeMessageDeletionAnimations(ids: Set<Long>) {
        if (ids.isEmpty()) return
        localState.update { local ->
            val requests = local.messageDeletionAnimations.filterNot { it.id in ids }.toImmutableList()
            if (requests == local.messageDeletionAnimations) local
            else local.copy(messageDeletionAnimations = requests)
        }
    }

    /** Discards an outbox row; a failed row is an explicit delete, a sending row remains a recall. */
    private fun discardOutgoingMessage(clientId: ClientMessageId) {
        val current = timeline.replayCache.lastOrNull()
        val outgoing = current?.outgoing?.firstOrNull { it.clientId == clientId }
        val animationId = if (current != null && outgoing != null && outgoing.status is OutgoingMessageStatus.Failed) {
            val key = current.outgoingItemKey(outgoing)
            requestMessageDeletionAnimations(listOf(key))[key]
        } else {
            null
        }
        useCases.discardMessage(conversationId, clientId)
        animationId?.let { commitMessageDeletionAnimations(setOf(it)) }
    }

    private fun deleteChat() {
        if (localState.value.isDeletingChat) return
        localState.update { it.copy(isDeletingChat = true) }
        viewModelScope.launch {
            when (val result = useCases.deleteConversation(conversationId)) {
                is AppResult.Success -> {
                    localState.update { it.copy(isDeletingChat = false, isDeleteChatDialogVisible = false) }
                    // The repository forgets the draft of the deleted chat with the rest of its
                    // stored data (ADR 0034); nothing is left to flush here either.
                    pendingDraft = null
                    emit(ChatEffect.ChatDeleted)
                }
                is AppResult.Failure -> {
                    localState.update { it.copy(isDeletingChat = false, isDeleteChatDialogVisible = false) }
                    emit(ChatEffect.ShowConversationError(result.error))
                }
            }
        }
    }

    /**
     * Silences notifications of this chat until [mutedUntil] (or switches them back on with `null`).
     * The server stores the mute per participant, so the state comes back through the conversation
     * stream and the chat list shows the muted chat as well.
     */
    private fun setMuted(mutedUntil: Instant?) {
        localState.update { it.copy(isMuteDialogVisible = false) }
        viewModelScope.launch {
            when (val result = useCases.setConversationMuted(conversationId, mutedUntil)) {
                is AppResult.Success -> emit(ChatEffect.ConversationMuteChanged(isMuted = mutedUntil != null))
                is AppResult.Failure -> emit(ChatEffect.ShowConversationError(result.error))
            }
        }
    }

    /**
     * Brings the chat back from the Archive (ADR 0033). Archiving is durable — a new message does
     * not undo it — so the banner in the chat is the user's way out, and the stored row moves back
     * to the chat list as the server confirms it.
     */
    private fun unarchive() {
        viewModelScope.launch {
            when (val result = useCases.setConversationArchived(conversationId, archived = false)) {
                is AppResult.Success -> Unit
                is AppResult.Failure -> emit(ChatEffect.ShowConversationError(result.error))
            }
        }
    }

    /** Reports the open chat, so its own new messages are not announced as notifications (ADR 0013). */
    private fun trackActiveConversation() {
        viewModelScope.launch {
            isVisible.collect { visible -> useCases.setActiveConversation(conversationId.takeIf { visible }) }
        }
    }

    /**
     * Opens the forward picker for the stored message of [key] (ADR 0005 §8). The picker forwards
     * and reports on its own; this screen only says which message it is about.
     */
    private fun requestForward(key: String) {
        val current = timeline.replayCache.lastOrNull() ?: return
        val stored = current.messages.firstOrNull { it.itemKey() == key } ?: return
        if (!MessageActionPolicy.canForward(stored)) {
            emit(ChatEffect.ShowMessageError(MessageError.ActionNotAllowed))
            return
        }
        localState.update { it.copy(messageActions = null) }
        emit(ChatEffect.RequestForward(stored.id.value))
    }

    /**
     * A stored message as this device reads it (ADR 0048): the opened rows the chat draws, so the
     * action policy sees the text a quote, an edit or a copy works on. Every chat seals its
     * messages now (ADR 0057), so asking the stored timeline would hand the policy a ciphertext —
     * and an edit or a copy the rules allow would never be offered at all.
     *
     * The stored timeline is the fallback for a row the opened page does not hold yet (a message
     * that arrived since the last emission) and for one nobody could open, which stays sealed.
     */
    private fun openedMessage(predicate: (Message) -> Boolean): Message? =
        messages.value.searchableMessages.firstOrNull(predicate)
            ?: timeline.replayCache.lastOrNull()?.messages?.firstOrNull(predicate)

    private fun openedMessage(id: MessageId): Message? = openedMessage { it.id == id }

    private fun openedMessage(key: String): Message? = openedMessage { it.itemKey() == key }

    /**
     * Stages picked files, leaving out duplicates, files over the size limit and any beyond the
     * count limit. Photos and videos from the pickers and the camera open the media editor on the
     * first of them (ADR 0024).
     */
    private fun attach(files: List<LocalFile>, source: AttachSource, unreadableCount: Int) {
        var problem: MessageError? = if (unreadableCount > 0) MessageError.FileUnreadable else null
        localState.update { local ->
            val current = local.attachments
            val (tooLarge, fitting) = files.partition { it.sizeBytes > sizeLimitOf(it, source) }
            val rejected = tooLarge.minByOrNull { sizeLimitOf(it, source) }
            if (rejected != null) problem = tooLargeErrorOf(rejected, source)
            val fresh = fitting.filter { file -> current.none { it.key == file.uri } }.distinctBy { it.uri }
            val room = (MessageLimits.MAX_IMAGES - current.size).coerceAtLeast(0)
            if (fresh.size > room) problem = MessageError.TooManyFiles(MessageLimits.MAX_IMAGES)
            val added = fresh.take(room).map { file ->
                StagedAttachmentUi(file = file, kind = attachmentKindOf(file, source))
            }
            val pickedMedia = added.firstOrNull { it.isMedia }?.takeIf { source == AttachSource.Media }
            val editor = when {
                pickedMedia == null -> local.mediaEditor
                local.mediaEditor != null -> local.mediaEditor.focusing(pickedMedia.key)
                else -> MediaEditorUi(focusKey = pickedMedia.key)
            }
            local.copy(attachments = (current + added).toImmutableList(), mediaEditor = editor)
        }
        localState.value.attachments.filter { it.kind == AttachmentKind.Video }.forEach { loadVideoPreview(it.key) }
        problem?.let { emit(ChatEffect.ShowMessageError(it)) }
    }

    /** Removes a staged file; the media editor closes with the last photo or video it could show. */
    private fun removeAttachment(key: String) {
        localState.update { local ->
            val remaining = local.attachments.filterNot { it.key == key }.toImmutableList()
            local.copy(
                attachments = remaining,
                mediaEditor = local.mediaEditor?.takeIf { remaining.any { it.isMedia } },
                videoPreviews = local.videoPreviews.filterNot { it.key == key }.toImmutableList(),
            )
        }
    }

    /**
     * A picked video may be larger than a message's file where videos are reduced before they are
     * sent (ADR 0028); a device that sends videos as picked — the Desktop — must fit the limit at
     * the pick, which on it is the only gate there is (ADR 0044).
     */
    private fun sizeLimitOf(file: LocalFile, source: AttachSource): Long =
        if (isVideo(file, source)) useCases.media.compressVideo.maxSourceBytes else MessageLimits.MAX_FILE_BYTES

    /**
     * Why [file] was left out: a video that cannot be reduced on this device is not a file that
     * happens to be large — nothing can be done about it here, and the words say so (ADR 0044).
     */
    private fun tooLargeErrorOf(file: LocalFile, source: AttachSource): MessageError =
        if (isVideo(file, source) && !useCases.media.compressVideo.isSupported) {
            MessageError.VideoTooLargeAsPicked(MessageLimits.MAX_FILE_BYTES)
        } else {
            MessageError.FileTooLarge(sizeLimitOf(file, source))
        }

    private fun isVideo(file: LocalFile, source: AttachSource): Boolean =
        attachmentKindOf(file, source) == AttachmentKind.Video

    /**
     * Reads a staged video for the editor's video tools (frames for the trim strip and the tiles,
     * length, picture size) once; a video that is no longer staged when the reading ends is
     * dropped. Nothing is read where videos cannot be edited.
     */
    private fun loadVideoPreview(key: String) {
        if (!useCases.media.previewVideo.isSupported) return
        val attachment = localState.value.attachments.firstOrNull { it.key == key } ?: return
        if (localState.value.videoPreviews.any { it.key == key }) return
        localState.update { local ->
            local.copy(videoPreviews = (local.videoPreviews + VideoPreviewUi(key, isLoading = true)).toImmutableList())
        }
        viewModelScope.launch {
            val preview = useCases.media.previewVideo(
                uri = attachment.source.uri,
                frameCount = VideoPreviewUi.FRAME_COUNT,
                frameMaxDimension = VideoPreviewUi.FRAME_MAX_DIMENSION,
            )
            val loaded = VideoPreviewUi(
                key = key,
                durationMillis = preview.durationMillis,
                width = preview.width,
                height = preview.height,
                frames = preview.frames.map(::VideoFrameUi).toImmutableList(),
            )
            localState.update { local ->
                if (local.attachments.none { it.key == key }) return@update local
                val previews = local.videoPreviews.map { if (it.key == key) loaded else it }
                local.copy(videoPreviews = previews.toImmutableList())
            }
        }
    }

    private fun moveAttachment(key: String, toIndex: Int) {
        localState.update { local ->
            val attachments = local.attachments.toMutableList()
            val from = attachments.indexOfFirst { it.key == key }
            if (from < 0) return@update local
            val moved = attachments.removeAt(from)
            attachments.add(toIndex.coerceIn(0, attachments.size), moved)
            local.copy(attachments = attachments.toImmutableList())
        }
    }

    private fun openMediaEditor(key: String?) {
        localState.update { local ->
            val target = local.attachments.firstOrNull { it.key == key && it.isMedia }
                ?: local.attachments.firstOrNull { it.isMedia }
                ?: return@update local
            local.copy(mediaEditor = local.mediaEditor?.focusing(target.key) ?: MediaEditorUi(focusKey = target.key))
        }
    }

    /** The rendered copy replaces the file that is sent; the picked photo stays as the original. */
    private fun applyImageEdits(key: String, edits: ImageEditsUi, rendered: LocalFile) {
        updateAttachment(key) { it.copy(file = rendered, original = it.source, edits = edits) }
    }

    private fun clearImageEdits(key: String) {
        updateAttachment(key) { it.copy(file = it.source, original = null, edits = null) }
    }

    private inline fun updateAttachment(key: String, crossinline change: (StagedAttachmentUi) -> StagedAttachmentUi) {
        localState.update { local ->
            local.copy(attachments = local.attachments.map { if (it.key == key) change(it) else it }.toImmutableList())
        }
    }

    private fun startRecording() {
        if (!canSendWithPinnedKey()) return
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
            if (send && !canSendWithPinnedKey()) {
                useCases.media.cancelVoiceRecording()
                return@launch
            }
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

    /** What this device already holds is ready to play: bubbles show it without asking again. */
    private fun publishDownloadedFiles() {
        viewModelScope.launch {
            useCases.media.observeStoredMedia()
                .catch { error -> log.w(error) { "Observing the downloaded files failed" } }
                .collect { files -> downloads.publish(files) }
        }
    }

    /**
     * Fetches a message's file onto this device, so it plays, opens and shows offline. The work
     * runs in [applicationScope] rather than this screen's: leaving the chat does not throw away a
     * download the user asked for, and the state that outlives it lives in [downloads] with it.
     *
     * A file that is here, or already arriving, is ignored: a bubble recomposing, an album
     * scrolling past twice and two messages sharing one file all ask for the same download once.
     */
    private fun downloadMedia(source: MediaSource, file: MediaFileUi, isAutomatic: Boolean) {
        // A file the user picked is on the device already: there is nothing to fetch.
        if (source !is MediaSource.Remote) return
        val key = source.fileKey
        if (downloads.isBusy(key) || downloads.stateOf(source) is MediaDownloadUi.Downloaded) return
        downloads.begin(key)
        applicationScope.launch {
            var settled = false
            try {
                val result = if (isAutomatic) automaticDownloads.withPermit { fetch(source, file) } else fetch(source, file)
                when (result) {
                    is AppResult.Success -> {
                        settled = true
                        downloads.complete(key, result.data)
                    }
                    is AppResult.Failure -> {
                        settled = true
                        downloads.fail(key)
                        // A photo nobody asked for fails quietly: its bubble offers the download again.
                        if (!isAutomatic) _effects.send(ChatEffect.ShowMediaError(result.error))
                    }
                }
            } finally {
                if (!settled) downloads.fail(key)
            }
        }
    }

    /**
     * One download, reporting how far it is into [downloads]. The report is written from the
     * download's own thread because snapshot state is safe to write anywhere. A tick that would
     * not move the ring is dropped there, so a fast download does not redraw its bubble hundreds
     * of times (R-PERF-9).
     */
    private suspend fun fetch(source: MediaSource, file: MediaFileUi) = useCases.media.downloadMedia(
        source = source,
        fileName = file.fileName,
        kind = file.kind,
        mimeType = file.mimeType,
        sizeBytes = file.sizeBytes,
        onProgress = { fraction -> downloads.progress(source.fileKey, fraction) },
    )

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

    /** Search owns its route; the chat only handles navigation and result jumps. */
    private fun openSearch() { emit(ChatEffect.OpenSearch) }

    private fun openSearchResult(messageId: String) {
        localState.update { it.copy(pendingJumpMessageId = messageId) }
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
                .debounce(MARK_READ_DEBOUNCE_MILLIS.milliseconds)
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
        private val FIRST_CONTACT_RETRY_DELAYS_MILLIS = listOf(1_000L, 2_000L, 4_000L)

        val QuickReactions: ImmutableList<String> = MessageActionPolicy.QUICK_REACTIONS.toImmutableList()
        const val MARK_READ_DEBOUNCE_MILLIS = 300L

        /** How long the user must stop typing before the draft of this chat is written (ADR 0034). */
        private const val DRAFT_DEBOUNCE_MILLIS = 400L

        /** Typing pause before asking `unfurl-link` for a live composer link preview (ADR 0045). */
        private const val COMPOSER_UNFURL_DEBOUNCE_MILLIS = 450L

        /** Level bars of the live recording meter. */
        const val RECORDING_LEVELS = 32

        /** How many photos a scroll through an album may fetch at once; the rest wait their turn. */
        private const val AUTOMATIC_DOWNLOAD_CONCURRENCY = 2

        /** Raw sticker image bytes retained across virtualized row recycling (bounded to 8 MiB). */
        private const val MAX_CACHED_STICKER_BYTES = 8L * 1024 * 1024
        private const val MAX_CACHED_STICKER_COUNT = 8
    }
}

/** The list key of a stored message (see [buildChatItems]). */
private fun Message.itemKey(): String = "${senderId.value}:${clientId.value}"

/** A friendship failure as the chat tells failures: the connection, the session, or nothing specific. */
private fun FriendError.toConversationError(): ConversationError = when (this) {
    FriendError.Network -> ConversationError.Network
    FriendError.SessionExpired -> ConversationError.SessionExpired
    FriendError.Blocked -> ConversationError.Blocked
    else -> ConversationError.Unknown
}

/**
 * The scanner a chat has when none was injected (previews, tests): this platform's camera is not
 * offered, so the safety-number dialog keeps the typed comparison and shows no Scan action. The app
 * wires the real one in [ChatFeatureModule].
 */
private object UnavailableQrCodeScanner : QrCodeScanner {

    override val isAvailable: Boolean = false

    override fun startScan(
        accentArgb: Long,
        title: String,
        subtitle: String,
        cancelLabel: String,
        callback: QrCodeScannerCallback,
    ) = callback.onUnavailable()
}
