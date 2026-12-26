@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.media

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.connectivity.usecase.ObserveConnectivityUseCase
import com.metoly.metochat.core.domain.conversation.usecase.ObserveConversationUseCase
import com.metoly.metochat.core.domain.media.usecase.GetOpenableFileUseCase
import com.metoly.metochat.core.domain.media.usecase.GetPlayableUrlUseCase
import com.metoly.metochat.core.domain.media.usecase.ObserveStoredMediaUseCase
import com.metoly.metochat.core.domain.media.usecase.SaveMediaToDeviceUseCase
import com.metoly.metochat.core.domain.message.MessageActionPolicy
import com.metoly.metochat.core.domain.message.source
import com.metoly.metochat.core.domain.message.usecase.DeleteMessageForEveryoneUseCase
import com.metoly.metochat.core.domain.message.usecase.DeleteMessagesForMeUseCase
import com.metoly.metochat.core.domain.message.usecase.LoadOlderMessagesUseCase
import com.metoly.metochat.core.domain.message.usecase.ObserveConversationMediaUseCase
import com.metoly.metochat.core.domain.message.usecase.SendMessageUseCase
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.media.MediaSaveError
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.ConversationMedia
import com.metoly.metochat.core.model.message.ConversationMediaItem
import com.metoly.metochat.core.model.message.MediaFile
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.isVisual
import com.metoly.metochat.core.model.message.toReplyPreview
import com.metoly.metochat.core.ui.time.MetoDateTimeFormatter
import com.metoly.metochat.feature.chat.impl.ui.model.documentDetails
import com.metoly.metochat.feature.chat.impl.ui.model.toChatPeerUi
import com.metoly.metochat.feature.chat.impl.ui.model.toGroupMemberNames
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.TimeZone
import kotlinx.serialization.Serializable

/** What the media viewer needs, grouped to keep the ViewModel constructor readable. */
internal class MediaViewerUseCases(
    val observeConversationMedia: ObserveConversationMediaUseCase,
    val observeConversation: ObserveConversationUseCase,
    val observeStoredMedia: ObserveStoredMediaUseCase,
    val loadOlderMessages: LoadOlderMessagesUseCase,
    val getPlayableUrl: GetPlayableUrlUseCase,
    val getOpenableFile: GetOpenableFileUseCase,
    val saveMediaToDevice: SaveMediaToDeviceUseCase,
    val sendMessage: SendMessageUseCase,
    val deleteMessageForEveryone: DeleteMessageForEveryoneUseCase,
    val deleteMessagesForMe: DeleteMessagesForMeUseCase,
    val observeConnectivity: ObserveConnectivityUseCase,
)

/**
 * Every photo, video, voice message and audio file of a conversation, opened at file [startPosition] of message
 * [startClientId] (PROJECT_RULES §11.6).
 *
 * - **Pages** are a live view of the conversation's messages (`ObserveConversationMediaUseCase`):
 *   new media, deletions and confirmations of sent messages show up while the viewer is open.
 * - **Older media** load as the user nears the oldest page: older *messages* are loaded page by
 *   page (the chat shares them) until new media appear or the conversation's start is reached.
 *   A failure stops loading until the user moves to another page, so it never loops.
 * - **Videos and sound** need a temporary streaming URL, fetched when their page first shows.
 * - **Actions** (save, share, delete, reply) work on the page the user acts on. Photos and videos
 *   are saved to the gallery; sound is saved where the user chooses.
 */
internal class MediaViewerViewModel(
    private val conversationId: ConversationId,
    private val startClientId: String,
    private val startPosition: Int,
    private val useCases: MediaViewerUseCases,
    private val clock: Clock,
    private val timeZone: () -> TimeZone = { TimeZone.currentSystemDefault() },
) : ViewModel() {

    private val log = Logger.withTag("MediaViewerViewModel")

    private val _effects = Channel<MediaViewerEffect>(Channel.BUFFERED)
    val effects: Flow<MediaViewerEffect> = _effects.receiveAsFlow()

    /** The latest media of the conversation; `null` until the first emission. */
    private val media = MutableStateFlow<ConversationMedia?>(null)
    private val mediaItemIndex = ConversationMediaItemIndex()
    /** The Storage paths this device already saved to its gallery, per the store's records. */
    private val savedPaths = MutableStateFlow<Set<String>>(emptySet())
    private val conversationNames = MutableStateFlow(ConversationNames())
    private val playbacks = MutableStateFlow<Map<String, ResolvedPlayback>>(emptyMap())
    private val local = MutableStateFlow(LocalState())

    /** Index of the opened item, fixed once found: the pager starts there. */
    private val startPage = MutableStateFlow<Int?>(null)
    private var startLookups = 0

    private var currentKey: String? = null
    private var olderJob: Job? = null
    private var mediaObserver: Job? = null
    private val resolving = mutableSetOf<String>()
    // Per-page generations survive source replacement without unrelated pages completing a retry.
    private val playbackRevisions = mutableMapOf<String, Long>()
    private val pendingForcedResolutions = mutableSetOf<String>()
    private var olderFailed = false
    private var fruitlessLoads = 0

    val state: StateFlow<MediaViewerUiState> = combine(
        // One flow of five is all `combine` takes: the media and the store's answer about it travel together.
        combine(media, savedPaths) { current, saved -> MediaAndSaved(current, saved) },
        conversationNames,
        playbacks,
        local,
        startPage,
    ) { bundle, names, resolved, screen, start ->
        val current = bundle.media
        if (current == null || start == null) {
            MediaViewerUiState(
                isLoading = screen.initialError == null, initialError = screen.initialError,
                peerName = names.conversationName, isOffline = screen.isOffline,
            )
        } else {
            MediaViewerUiState(
                isLoading = false,
                pages = current.toPages(resolved, names.senderNames, bundle.savedPaths),
                startPage = start,
                peerName = names.conversationName,
                deletion = deletionOf(screen.deletion, current),
                busyKeys = screen.busyKeys.toImmutableList(),
                isOffline = screen.isOffline,
            )
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, MediaViewerUiState())

    init {
        viewModelScope.launch {
            useCases.observeConnectivity().collect { isOnline ->
                local.update { it.copy(isOffline = !isOnline) }
            }
        }
        observeMedia()
        viewModelScope.launch {
            useCases.observeStoredMedia()
                .catch { error -> log.w(error) { "Observing the saved files failed" } }
                .collect { files -> savedPaths.value = files.filter { it.savedToDevice }.map { it.path }.toSet() }
        }
        viewModelScope.launch {
            useCases.observeConversation(conversationId).collect { result ->
                val preview = (result as? AppResult.Success)?.data ?: return@collect
                conversationNames.value = ConversationNames(
                    conversationName = preview.peer?.toChatPeerUi()?.title ?: preview.title.orEmpty(),
                    senderNames = preview.toGroupMemberNames(),
                )
            }
        }
    }

    private fun observeMedia() {
        mediaObserver?.cancel()
        mediaObserver = viewModelScope.launch {
            useCases.observeConversationMedia(conversationId)
                .catch {
                    log.w { "Observing media failed" }
                    emit(AppResult.Failure(MessageError.Unknown))
                }
                .collect { result ->
                    when (result) {
                        is AppResult.Success -> onMedia(result.data)
                        is AppResult.Failure -> if (startPage.value == null) {
                            olderJob?.cancel()
                            local.update { it.copy(initialError = result.error) }
                        } else {
                            _effects.send(MediaViewerEffect.ShowMessageError(result.error))
                        }
                    }
                }
        }
    }

    private fun retryOpening() {
        if (startPage.value != null) return
        olderJob?.cancel()
        olderJob = null
        startLookups = 0
        local.update { it.copy(initialError = null) }
        val latest = media.value
        observeMedia()
        if (latest != null) findStart(latest)
    }

    fun onAction(action: MediaViewerAction) {
        when (action) {
            is MediaViewerAction.PageSettled -> onPageSettled(action.key)
            is MediaViewerAction.ResolvePlayback -> resolvePlayback(action.key, force = action.force)
            MediaViewerAction.RetryOpening -> retryOpening()
            is MediaViewerAction.Save -> save(action.key)
            MediaViewerAction.SaveAccessDenied -> emit(MediaViewerEffect.SaveAccessDenied)
            is MediaViewerAction.Share -> share(action.key)
            is MediaViewerAction.Delete -> askToDelete(action.key)
            is MediaViewerAction.ConfirmDeletion -> delete(action.forEveryone)
            MediaViewerAction.DismissDeletion -> local.update { it.copy(deletion = null) }
            is MediaViewerAction.SendReply -> reply(action.key, action.text)
        }
    }

    private suspend fun onMedia(latest: ConversationMedia) {
        val previousCount = media.value?.items?.size ?: 0
        media.value = latest
        if (latest.items.size > previousCount) fruitlessLoads = 0

        when {
            startPage.value == null && (local.value.initialError == null || latest.indexOfStart() >= 0) -> findStart(latest)
            startPage.value == null -> Unit
            // The last photo was deleted (here or on another device).
            latest.isLoaded && latest.items.isEmpty() -> _effects.send(MediaViewerEffect.Close)
            else -> maybeLoadOlder()
        }
    }

    /**
     * The opened item is normally among the loaded messages (it was tapped in the chat). If not
     * (e.g. the viewer was restored after the app had been killed), older messages are loaded a
     * few times. If it still cannot be found, show an error rather than a different item.
     */
    private fun findStart(latest: ConversationMedia) {
        val index = latest.indexOfStart()
        when {
            index >= 0 -> {
                startAt(index)
                maybeLoadOlder()
            }
            // The timeline is not complete enough to conclude that the target is missing yet.
            !latest.isLoaded -> Unit
            olderJob?.isActive == true -> Unit
            else -> olderJob = viewModelScope.launch { lookFurtherForStart() }
        }
    }

    private suspend fun lookFurtherForStart() {
        while (startPage.value == null) {
            val latest = media.value ?: return
            val index = latest.indexOfStart()
            when {
                index >= 0 -> startAt(index)
                latest.hasOlderMessages && startLookups < MAX_START_LOOKUPS -> {
                    startLookups++
                    when (val result = useCases.loadOlderMessages(conversationId)) {
                        is AppResult.Success -> withTimeoutOrNull(OLDER_PAGE_WAIT) { media.first { it !== latest } }
                        is AppResult.Failure -> {
                            local.update { it.copy(initialError = result.error) }
                            return
                        }
                    }
                }
                else -> {
                    // The bounded search is not proof of absence when older messages still exist.
                    val error = if (latest.hasOlderMessages) MessageError.Unknown else MessageError.MessageNotFound
                    local.update { it.copy(initialError = error) }
                    return
                }
            }
        }
        // Opened near the oldest page: carry on as usual (this job is the older-loading one).
        while (shouldLoadOlder()) loadOlderPage()
    }

    private fun ConversationMedia.indexOfStart(): Int =
        mediaItemIndex.indexOf(items, "$startClientId:$startPosition") ?: -1

    private fun startAt(index: Int) {
        currentKey = media.value?.items?.getOrNull(index)?.key
        local.update { it.copy(initialError = null) }
        startPage.value = index
    }

    private fun onPageSettled(key: String) {
        currentKey = key
        // A new page is a new attempt after a failure or a long run without media.
        olderFailed = false
        fruitlessLoads = 0
        maybeLoadOlder()
    }

    private fun maybeLoadOlder() {
        if (olderJob?.isActive == true || !shouldLoadOlder()) return
        olderJob = viewModelScope.launch {
            while (shouldLoadOlder()) loadOlderPage()
        }
    }

    /** While the user is within [PREFETCH_DISTANCE] pages of the oldest one and more may exist. */
    private fun shouldLoadOlder(): Boolean {
        val latest = media.value ?: return false
        if (startPage.value == null || !latest.hasOlderMessages || olderFailed || fruitlessLoads >= MAX_FRUITLESS_LOADS) return false
        val index = currentKey?.let { mediaItemIndex.indexOf(latest.items, it) } ?: -1
        return index < 0 || latest.items.lastIndex - index <= PREFETCH_DISTANCE
    }

    private suspend fun loadOlderPage() {
        val before = media.value ?: return
        when (val result = useCases.loadOlderMessages(conversationId)) {
            is AppResult.Success -> {
                // Wait briefly for the page to arrive: a page without media changes nothing.
                withTimeoutOrNull(OLDER_PAGE_WAIT) { media.first { it !== before } }
                if ((media.value?.items?.size ?: 0) <= before.items.size) fruitlessLoads++
            }
            is AppResult.Failure -> {
                olderFailed = true
                log.w { "Loading older media failed: ${result.error}" }
            }
        }
    }

    private fun item(key: String): ConversationMediaItem? = media.value?.let { mediaItemIndex.item(it.items, key) }

    private fun resolvePlayback(key: String, force: Boolean = false) {
        val item = item(key) ?: return
        val cached = playbacks.value[key]
        if (item.file is MediaFile.Photo || (!force && cached?.let { it.source == item.source && it.uri != null } == true)) return
        if (!resolving.add(key)) {
            if (force) pendingForcedResolutions.add(key)
            return
        }
        val revision = (playbackRevisions[key] ?: 0L) + if (force) 1L else 0L
        playbackRevisions[key] = revision
        // Clear an earlier failure while this explicit retry is in flight.
        playbacks.update { it - key }
        viewModelScope.launch {
            try {
                val resolved = try {
                    when (val result = useCases.getPlayableUrl(item.source, forceRefresh = force)) {
                        is AppResult.Success -> ResolvedPlayback(source = item.source, uri = result.data, revision = revision)
                        is AppResult.Failure -> ResolvedPlayback(source = item.source, uri = null, revision = revision)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    log.w { "Resolving media playback failed" }
                    ResolvedPlayback(source = item.source, uri = null, revision = revision)
                }
                // The page can be confirmed or replaced while its URL is being fetched.
                if (this@MediaViewerViewModel.item(key)?.source == item.source) playbacks.update { it + (key to resolved) }
            } finally {
                resolving.remove(key)
            }
            // A send can replace a temporary local source while the old request was in flight.
            val current = this@MediaViewerViewModel.item(key)
            val forceAgain = pendingForcedResolutions.remove(key)
            if (current != null && (forceAgain || current.source != item.source)) {
                resolvePlayback(key, force = forceAgain)
            }
        }
    }

    private fun save(key: String) {
        val item = item(key) ?: return
        if (!item.file.isVisual) return saveFileAs(key, item)
        if (!markBusy(key)) return
        viewModelScope.launch {
            val result = useCases.saveMediaToDevice(item, item.localFileName(timeZone()))
            markIdle(key)
            emit(
                when (result) {
                    is AppResult.Success -> MediaViewerEffect.Saved
                    is AppResult.Failure -> MediaViewerEffect.SaveFailed(result.error)
                },
            )
        }
    }

    /** Sound has no gallery: the screen asks the user where to put the (downloaded) file. */
    private fun saveFileAs(key: String, item: ConversationMediaItem) {
        if (!markBusy(key)) return
        viewModelScope.launch {
            val fileName = item.localFileName(timeZone())
            val result = useCases.getOpenableFile(item.source, fileName)
            markIdle(key)
            emit(
                when (result) {
                    is AppResult.Success -> MediaViewerEffect.SaveFileAs(result.data, fileName)
                    is AppResult.Failure -> MediaViewerEffect.SaveFailed(result.error.toSaveError())
                },
            )
        }
    }

    private fun share(key: String) {
        val item = item(key) ?: return
        if (!markBusy(key)) return
        viewModelScope.launch {
            val result = useCases.getOpenableFile(item.source, item.localFileName(timeZone()))
            markIdle(key)
            emit(
                when (result) {
                    is AppResult.Success -> MediaViewerEffect.ShareFile(result.data)
                    is AppResult.Failure -> MediaViewerEffect.ShareFailed
                },
            )
        }
    }

    /** `false` when [key] is already busy. */
    private fun markBusy(key: String): Boolean {
        if (key in local.value.busyKeys) return false
        local.update { it.copy(busyKeys = it.busyKeys + key) }
        return true
    }

    private fun markIdle(key: String) {
        local.update { it.copy(busyKeys = it.busyKeys - key) }
    }

    private fun askToDelete(key: String) {
        val item = item(key) ?: return
        val message = item.message ?: return
        val viewer = media.value?.viewerId ?: return
        local.update {
            it.copy(
                deletion = MediaDeletionUi(
                    key = key,
                    messageId = message.id.value,
                    canDeleteForEveryone = MessageActionPolicy.canDeleteForEveryone(message, viewer, clock.now()),
                    albumSize = item.fileCount,
                ),
            )
        }
    }

    private fun deletionOf(deletion: MediaDeletionUi?, current: ConversationMedia?): MediaDeletionUi? {
        val active = deletion ?: return null
        val latest = current ?: media.value ?: return active
        val message = mediaItemIndex.item(latest.items, active.key)?.message ?: return active
        val canStillDeleteForEveryone = active.canDeleteForEveryone &&
            MessageActionPolicy.canDeleteForEveryone(message, latest.viewerId, clock.now())
        return if (canStillDeleteForEveryone == active.canDeleteForEveryone) {
            active
        } else {
            active.copy(canDeleteForEveryone = canStillDeleteForEveryone)
        }
    }

    private fun delete(forEveryone: Boolean) {
        val deletion = deletionOf(local.value.deletion, media.value) ?: return
        if (forEveryone && deletion.canDeleteForEveryone && local.value.isOffline) {
            emit(MediaViewerEffect.ShowMessageError(MessageError.Network))
            return
        }
        local.update { it.copy(deletion = null) }
        viewModelScope.launch {
            val messageId = MessageId(deletion.messageId)
            val result = if (forEveryone && deletion.canDeleteForEveryone) {
                useCases.deleteMessageForEveryone(messageId)
            } else {
                useCases.deleteMessagesForMe(listOf(messageId))
            }
            // On success the pages update by themselves.
            if (result is AppResult.Failure) emit(MediaViewerEffect.ShowMessageError(result.error))
        }
    }

    private fun reply(key: String, text: String) {
        if (local.value.replySubmitted) return
        val item = item(key) ?: return
        val message = item.message ?: return
        if (text.isBlank() || !MessageActionPolicy.canReply(message)) return
        // The quote shows the photo the user replied to, not the album's first one.
        val preview = message.toReplyPreview().let { quote ->
            if (item.file is MediaFile.Photo) quote.copy(thumbnail = item.source) else quote
        }
        when (val result = useCases.sendMessage(conversationId, text, preview)) {
            is AppResult.Success -> {
                local.update { it.copy(replySubmitted = true) }
                emit(MediaViewerEffect.ReplySent)
            }
            is AppResult.Failure -> emit(MediaViewerEffect.ShowMessageError(result.error))
        }
    }

    private fun emit(effect: MediaViewerEffect) {
        viewModelScope.launch { _effects.send(effect) }
    }

    private fun ConversationMedia.toPages(
        playbacks: Map<String, ResolvedPlayback>,
        senderNames: Map<String, String>,
        savedPaths: Set<String>,
    ) = run {
        val zone = timeZone()
        val today = MetoDateTimeFormatter.localDate(clock.now(), zone)
        items.map { item ->
            val message = item.message
            MediaPageUi(
                key = item.key,
                isMine = item.senderId == viewerId,
                senderName = senderNames[item.senderId.value],
                sentDay = MetoDateTimeFormatter.messageDay(MetoDateTimeFormatter.localDate(item.sentAt, zone), today),
                sentTime = MetoDateTimeFormatter.time(item.sentAt, zone),
                content = item.toContent(playbacks[item.key]?.takeIf { it.source == item.source }),
                canReply = message != null && MessageActionPolicy.canReply(message),
                canDelete = message != null,
                // The store keys a file by its Storage path, which is how the chat keys it too.
                isSavedToDevice = item.source.fileKey in savedPaths,
            )
        }.toImmutableList()
    }

    private fun ConversationMediaItem.toContent(playback: ResolvedPlayback?): MediaContentUi {
        val isUnavailable = playback != null && playback.uri == null
        return when (val file = file) {
            is MediaFile.Photo -> MediaContentUi.Photo(file.image.source, file.image.width, file.image.height)
            is MediaFile.Video -> MediaContentUi.Video(
                thumbnail = file.video.thumbnail,
                playableUri = playback?.uri,
                isUnavailable = isUnavailable,
                playbackRevision = playback?.revision ?: 0,
            )
            is MediaFile.Voice -> MediaContentUi.Audio(
                isVoice = true,
                fileName = null,
                durationMillis = file.audio.durationMillis.takeIf { it > 0 },
                details = "",
                waveform = file.audio.waveform.toImmutableList(),
                playableUri = playback?.uri,
                isUnavailable = isUnavailable,
                playbackRevision = playback?.revision ?: 0,
            )
            is MediaFile.Audio -> MediaContentUi.Audio(
                isVoice = false,
                fileName = file.audio.fileName,
                durationMillis = file.audio.durationMillis,
                details = documentDetails(file.audio.fileName, file.audio.sizeBytes),
                waveform = persistentListOf(),
                playableUri = playback?.uri,
                isUnavailable = isUnavailable,
                playbackRevision = playback?.revision ?: 0,
            )
        }
    }

    private fun MediaError.toSaveError(): MediaSaveError = when (this) {
        MediaError.Network -> MediaSaveError.Network
        MediaError.NotFound -> MediaSaveError.NotFound
        MediaError.SessionExpired, MediaError.Unknown -> MediaSaveError.Unknown
    }

    /** The streaming URL of a video or sound page; [uri] `null`: it could not be fetched. */
    @Serializable
    private data class ResolvedPlayback(val source: MediaSource, val uri: String?, val revision: Long = 0)

    /** The conversation's media with the store's answer about what this device already saved. */
    private class MediaAndSaved(val media: ConversationMedia?, val savedPaths: Set<String>)

    private data class ConversationNames(
        val conversationName: String = "",
        val senderNames: Map<String, String> = emptyMap(),
    )

    /** Screen-local state that changes independently of the media. */
    @Serializable
    private data class LocalState(
        val deletion: MediaDeletionUi? = null,
        val busyKeys: Set<String> = emptySet(),
        val isOffline: Boolean = false,
        val initialError: MessageError? = null,
        val replySubmitted: Boolean = false,
    )

    private companion object {
        /** Older messages are loaded once the user is this close to the oldest page. */
        const val PREFETCH_DISTANCE = 3

        /** Pages of older messages without any media after which loading pauses (until the next swipe). */
        const val MAX_FRUITLESS_LOADS = 40

        /** Older pages loaded at most while looking for the opened item. */
        const val MAX_START_LOOKUPS = 10

        val OLDER_PAGE_WAIT = 500.milliseconds
    }
}

/** Stable page key: the message's client id survives its confirmation by the server. */
internal val ConversationMediaItem.key: String
    get() = "${clientId.value}:$position"
