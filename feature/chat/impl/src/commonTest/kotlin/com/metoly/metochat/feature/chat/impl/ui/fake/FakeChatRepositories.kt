package com.metoly.metochat.feature.chat.impl.ui.fake

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.connectivity.repository.ConnectivityRepository
import com.metoly.metochat.core.domain.conversation.repository.ConversationRepository
import com.metoly.metochat.core.domain.media.library.DeviceMediaLibrary
import com.metoly.metochat.core.domain.media.library.DeviceMediaSaver
import com.metoly.metochat.core.domain.media.recording.VoiceRecorder
import com.metoly.metochat.core.domain.media.repository.MediaRepository
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.domain.message.repository.TypingRepository
import com.metoly.metochat.core.domain.presence.repository.PresenceRepository
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.media.AuthorizedUrl
import com.metoly.metochat.core.model.media.DeviceMedia
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.media.MediaLibraryAccess
import com.metoly.metochat.core.model.media.MediaLibraryError
import com.metoly.metochat.core.model.media.MediaSaveError
import com.metoly.metochat.core.model.media.RecordedAudio
import com.metoly.metochat.core.model.media.RecordingError
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.MessageCursor
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.message.ReplyPreview
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.model.paging.SearchPage
import com.metoly.metochat.core.model.user.UserId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import com.metoly.metochat.core.model.message.Message
import kotlin.time.Instant

class FakeConversationRepository : ConversationRepository {
    val conversation = MutableStateFlow<AppResult<ConversationPreview?, ConversationError>?>(null)
    val markedAsRead = mutableListOf<MessageId>()

    override fun observeConversations(): Flow<AppResult<PagedList<ConversationPreview>, ConversationError>> = error("Not used")

    override suspend fun loadMoreConversations(): EmptyResult<ConversationError> = error("Not used")

    override fun observeConversation(id: ConversationId): Flow<AppResult<ConversationPreview?, ConversationError>> =
        conversation.filterNotNull()

    override suspend fun createDirectConversation(friendId: UserId): AppResult<ConversationId, ConversationError> = error("Not used")

    override suspend fun markAsRead(conversationId: ConversationId, lastMessageId: MessageId): EmptyResult<ConversationError> {
        markedAsRead += lastMessageId
        return AppResult.Success(Unit)
    }

    val deleted = mutableListOf<ConversationId>()
    var deleteResult: EmptyResult<ConversationError> = AppResult.Success(Unit)

    override suspend fun deleteConversation(conversationId: ConversationId): EmptyResult<ConversationError> {
        deleted += conversationId
        return deleteResult
    }
}

class FakeMessageRepository : MessageRepository {
    val timeline = MutableSharedFlow<AppResult<MessageTimeline, MessageError>>(replay = 1)
    val sent = mutableListOf<MessageDraft>()
    val retried = mutableListOf<ClientMessageId>()
    val discarded = mutableListOf<ClientMessageId>()
    var olderResult: EmptyResult<MessageError> = AppResult.Success(Unit)
    var olderLoads = 0

    override fun observeMessages(conversationId: ConversationId): Flow<AppResult<MessageTimeline, MessageError>> = timeline

    override suspend fun loadOlderMessages(conversationId: ConversationId): EmptyResult<MessageError> {
        olderLoads++
        return olderResult
    }

    val replies = mutableListOf<ReplyPreview?>()
    val edits = mutableListOf<Pair<MessageId, String?>>()
    val deletedForEveryone = mutableListOf<MessageId>()
    val deletedForMe = mutableListOf<List<MessageId>>()
    val reactions = mutableListOf<Pair<MessageId, String?>>()
    val starChanges = mutableListOf<Pair<MessageId, Boolean>>()
    var actionResult: EmptyResult<MessageError> = AppResult.Success(Unit)

    override fun sendMessage(conversationId: ConversationId, draft: MessageDraft, replyTo: ReplyPreview?) {
        sent += draft
        replies += replyTo
    }

    override suspend fun editMessage(conversationId: ConversationId, messageId: MessageId, text: String?): EmptyResult<MessageError> {
        edits += messageId to text
        return actionResult
    }

    override suspend fun deleteMessageForEveryone(conversationId: ConversationId, messageId: MessageId): EmptyResult<MessageError> {
        deletedForEveryone += messageId
        return actionResult
    }

    override suspend fun deleteMessagesForMe(conversationId: ConversationId, messageIds: List<MessageId>): EmptyResult<MessageError> {
        deletedForMe += messageIds
        return actionResult
    }

    override suspend fun setStarred(conversationId: ConversationId, messageId: MessageId, starred: Boolean): EmptyResult<MessageError> {
        starChanges += messageId to starred
        return actionResult
    }

    override suspend fun voteOnPoll(
        conversationId: ConversationId,
        messageId: MessageId,
        optionIds: List<String>,
    ): EmptyResult<MessageError> = actionResult

    override suspend fun loadStarredMessages(before: Instant?): AppResult<List<Message>, MessageError> =
        AppResult.Success(emptyList())

    /** What every search asked for, in order. */
    val searches = mutableListOf<Pair<String, MessageCursor?>>()

    /** Answers owed to those requests, in order; the last one answers any further request. */
    var searchPages: MutableList<AppResult<SearchPage<Message, MessageCursor>, MessageError>> = mutableListOf()

    override suspend fun searchMessages(
        conversationId: ConversationId,
        query: String,
        after: MessageCursor?,
    ): AppResult<SearchPage<Message, MessageCursor>, MessageError> {
        searches += query to after
        return when {
            searchPages.size > 1 -> searchPages.removeAt(0)
            searchPages.isNotEmpty() -> searchPages.first()
            else -> AppResult.Success(SearchPage(items = emptyList()))
        }
    }

    override suspend fun setReaction(conversationId: ConversationId, messageId: MessageId, emoji: String?): EmptyResult<MessageError> {
        reactions += messageId to emoji
        return actionResult
    }

    override fun retryMessage(conversationId: ConversationId, clientId: ClientMessageId) {
        retried += clientId
    }

    override fun discardMessage(conversationId: ConversationId, clientId: ClientMessageId) {
        discarded += clientId
    }
}

class FakeTypingRepository : TypingRepository {
    val typingUserIds = MutableStateFlow<Set<UserId>>(emptySet())
    val signals = mutableListOf<Boolean>()

    override fun observeTypingUserIds(conversationId: ConversationId): Flow<Set<UserId>> = typingUserIds

    override suspend fun setTyping(conversationId: ConversationId, isTyping: Boolean) {
        signals += isTyping
    }
}

class FakeConnectivityRepository : ConnectivityRepository {
    val isOnline = MutableStateFlow(true)
    override fun observeIsOnline(): Flow<Boolean> = isOnline
}

class FakePresenceRepository : PresenceRepository {
    val online = MutableStateFlow<Set<UserId>>(emptySet())

    override fun observeOnlineUserIds(): Flow<Set<UserId>> = online
}

class FakeMediaRepository : MediaRepository {
    var playbackResult: AppResult<String, MediaError> = AppResult.Success("https://storage.test/signed")
    var downloadResult: AppResult<String, MediaError> = AppResult.Success("/cache/downloads/file.pdf")
    var imageBytesResult: AppResult<ByteArray, MediaError> = AppResult.Success(byteArrayOf(1, 2, 3))
    val loadedImages = mutableListOf<MediaSource>()
    val downloads = mutableListOf<String>()
    val downloadNames = mutableListOf<String>()

    override fun authorizedUrl(path: String): AuthorizedUrl = error("Not used")

    override suspend fun playbackUrl(path: String): AppResult<String, MediaError> = playbackResult

    override suspend fun loadImageBytes(source: MediaSource): AppResult<ByteArray, MediaError> {
        loadedImages += source
        return imageBytesResult
    }

    override suspend fun downloadToCache(path: String, fileName: String): AppResult<String, MediaError> {
        downloads += path
        downloadNames += fileName
        return downloadResult
    }
}

class FakeVoiceRecorder : VoiceRecorder {
    override var isSupported: Boolean = true
    override val levels = MutableSharedFlow<Float>()
    var startResult: EmptyResult<RecordingError> = AppResult.Success(Unit)
    var recording = RecordedAudio(
        file = LocalFile(uri = "/cache/recordings/voice.m4a", name = "voice.m4a", sizeBytes = 2_000, mimeType = "audio/mp4"),
        durationMillis = 3_000,
        waveform = listOf(1, 5, 3),
    )
    var isRecording = false
    val discarded = mutableListOf<RecordedAudio>()

    override suspend fun start(): EmptyResult<RecordingError> {
        isRecording = startResult is AppResult.Success
        return startResult
    }

    override suspend fun stop(): AppResult<RecordedAudio, RecordingError> {
        isRecording = false
        return AppResult.Success(recording)
    }

    override suspend fun cancel() {
        isRecording = false
    }

    override suspend fun discard(recording: RecordedAudio) {
        discarded += recording
    }
}

class FakeDeviceMediaLibrary : DeviceMediaLibrary {
    override var isSupported: Boolean = true
    var access: MediaLibraryAccess = MediaLibraryAccess.Full
    var items: List<DeviceMedia> = emptyList()
    var importResult: (DeviceMedia) -> AppResult<LocalFile, MediaLibraryError> = { media ->
        AppResult.Success(LocalFile(uri = media.id, name = "${media.id}.jpg", sizeBytes = 1_000, mimeType = "image/jpeg"))
    }
    val imported = mutableListOf<DeviceMedia>()

    override fun access(): MediaLibraryAccess = access

    override suspend fun recent(limit: Int): AppResult<List<DeviceMedia>, MediaLibraryError> = AppResult.Success(items.take(limit))

    override suspend fun thumbnail(mediaId: String, sizePx: Int): ByteArray? = null

    override suspend fun toLocalFile(media: DeviceMedia): AppResult<LocalFile, MediaLibraryError> {
        imported += media
        return importResult(media)
    }
}

class FakeDeviceMediaSaver : DeviceMediaSaver {
    var result: EmptyResult<MediaSaveError> = AppResult.Success(Unit)

    /** Saved files: uri, file name and whether it is a video. */
    val saved = mutableListOf<Triple<String, String, Boolean>>()

    override suspend fun save(uri: String, fileName: String, isVideo: Boolean): EmptyResult<MediaSaveError> {
        saved += Triple(uri, fileName, isVideo)
        return result
    }
}
