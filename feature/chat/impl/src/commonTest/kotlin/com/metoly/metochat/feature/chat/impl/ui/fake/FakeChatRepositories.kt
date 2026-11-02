@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.fake

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.connectivity.repository.ConnectivityRepository
import com.metoly.metochat.core.domain.conversation.repository.ConversationRepository
import com.metoly.metochat.core.domain.media.library.DeviceMediaSaver
import com.metoly.metochat.core.domain.media.recording.VoiceRecorder
import com.metoly.metochat.core.domain.media.repository.MediaRepository
import com.metoly.metochat.core.domain.message.MessageActionPolicy
import com.metoly.metochat.core.domain.message.repository.ComposerDraftRepository
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.domain.message.repository.MlsDeviceIdentity
import com.metoly.metochat.core.domain.message.repository.MlsDeviceSyncResult
import com.metoly.metochat.core.domain.message.repository.MlsEpochUpdateResult
import com.metoly.metochat.core.domain.message.repository.TypingRepository
import com.metoly.metochat.core.domain.presence.repository.PresenceRepository
import com.metoly.metochat.core.model.conversation.ConversationCursor
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationList
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.media.AuthorizedUrl
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.media.MediaSaveError
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.media.RecordedAudio
import com.metoly.metochat.core.model.media.RecordingError
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.ComposerDraft
import com.metoly.metochat.core.model.message.LinkPreview
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageCursor
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.message.ReplyPreview
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.model.paging.SearchPage
import com.metoly.metochat.core.model.presence.PresenceError
import com.metoly.metochat.core.model.presence.PresenceVisibility
import com.metoly.metochat.core.model.presence.UserPresence
import com.metoly.metochat.core.model.user.UserId
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull

@Suppress("unused")
class FakeConversationRepository : ConversationRepository {
    val conversations = MutableStateFlow<AppResult<PagedList<ConversationPreview>, ConversationError>>(
        AppResult.Success(PagedList(isLoaded = true)),
    )
    val conversation = MutableStateFlow<AppResult<ConversationPreview?, ConversationError>?>(null)
    val markedAsRead = mutableListOf<MessageId>()
    var markReadResult: EmptyResult<ConversationError> = AppResult.Success(Unit)

    override fun observeConversations(
        list: ConversationList,
    ): Flow<AppResult<PagedList<ConversationPreview>, ConversationError>> = conversations

    override fun observeArchivedUnreadCount(): Flow<Int> = MutableStateFlow(0)

    val loadedLists = mutableListOf<ConversationList>()
    var loadMoreResult: EmptyResult<ConversationError> = AppResult.Success(Unit)

    override suspend fun loadMoreConversations(list: ConversationList): EmptyResult<ConversationError> {
        loadedLists += list
        return loadMoreResult
    }

    val searches = mutableListOf<String>()
    val searchedLists = mutableListOf<ConversationList>()
    var searchResult: AppResult<SearchPage<ConversationPreview, ConversationCursor>, ConversationError> =
        AppResult.Success(SearchPage(items = emptyList()))

    /** What the Archive answers: it is a list of its own, so it has its own page (ADR 0033). */
    var archivedSearchResult: AppResult<SearchPage<ConversationPreview, ConversationCursor>, ConversationError> =
        AppResult.Success(SearchPage(items = emptyList()))

    override suspend fun searchConversations(
        query: String,
        after: ConversationCursor?,
        list: ConversationList,
    ): AppResult<SearchPage<ConversationPreview, ConversationCursor>, ConversationError> {
        searches += query
        searchedLists += list
        return if (list == ConversationList.Archive) archivedSearchResult else searchResult
    }

    override fun observeConversation(id: ConversationId): Flow<AppResult<ConversationPreview?, ConversationError>> =
        conversation.filterNotNull()

    override suspend fun createDirectConversation(friendId: UserId): AppResult<ConversationId, ConversationError> = error("Not used")

    override suspend fun markAsRead(conversationId: ConversationId, lastMessageId: MessageId): EmptyResult<ConversationError> {
        markedAsRead += lastMessageId
        return markReadResult
    }

    val pinned = mutableListOf<Pair<ConversationId, Boolean>>()
    var pinResult: EmptyResult<ConversationError> = AppResult.Success(Unit)

    override suspend fun setConversationPinned(conversationId: ConversationId, pinned: Boolean): EmptyResult<ConversationError> {
        this.pinned += conversationId to pinned
        return pinResult
    }

    override suspend fun setConversationArchived(conversationId: ConversationId, archived: Boolean): EmptyResult<ConversationError> =
        AppResult.Success(Unit)

    val deleted = mutableListOf<ConversationId>()
    var deleteResult: EmptyResult<ConversationError> = AppResult.Success(Unit)

    override suspend fun deleteConversation(conversationId: ConversationId): EmptyResult<ConversationError> {
        deleted += conversationId
        return deleteResult
    }
}

@Suppress("unused")
class FakeMessageRepository : MessageRepository {
    val timeline = MutableSharedFlow<AppResult<MessageTimeline, MessageError>>(replay = 1)
    val sent = mutableListOf<MessageDraft>()
    val retried = mutableListOf<ClientMessageId>()
    val discarded = mutableListOf<ClientMessageId>()
    var olderResult: EmptyResult<MessageError> = AppResult.Success(Unit)
    var olderLoads = 0
    var requiresSealedSend: Boolean = false
    var fullLocalSearch: Boolean = false
    var activeGroupEncryption: Boolean = false
    val mlsConversations = mutableSetOf<String>()
    val unavailableMlsConversations = mutableSetOf<String>()

    override suspend fun isNativeMlsConversation(conversationId: ConversationId): Boolean? =
        if (conversationId.value in unavailableMlsConversations) null else conversationId.value in mlsConversations

    var nativeIdentityCodes: List<MlsDeviceIdentity>? = null
    val comparedMlsDevices = mutableListOf<Pair<UserId, String>>()
    val revokedMlsDevices = mutableListOf<Pair<UserId, String>>()
    override suspend fun mlsDeviceIdentities(conversationId: ConversationId): List<MlsDeviceIdentity>? =
        if (isNativeMlsConversation(conversationId) == true) nativeIdentityCodes else null

    override suspend fun compareMlsDeviceIdentity(
        conversationId: ConversationId, userId: UserId, deviceId: String, code: String,
    ): Boolean {
        if (isNativeMlsConversation(conversationId) != true) return false
        val current = nativeIdentityCodes?.firstOrNull { it.userId == userId && it.deviceId == deviceId }
            ?.takeUnless(MlsDeviceIdentity::isCurrentInstallation) ?: return false
        comparedMlsDevices += userId to deviceId
        val matched = current.comparisonCode.filter(Char::isDigit) == code.filter(Char::isDigit)
        nativeIdentityCodes = nativeIdentityCodes?.map {
            if (it.userId == userId && it.deviceId == deviceId) it.copy(independentlyChecked = matched) else it
        }
        return matched
    }

    override suspend fun revokeMlsDeviceIdentity(
        conversationId: ConversationId, userId: UserId, deviceId: String,
    ): Boolean {
        if (isNativeMlsConversation(conversationId) != true) return false
        revokedMlsDevices += userId to deviceId
        nativeIdentityCodes = nativeIdentityCodes?.map {
            if (it.userId == userId && it.deviceId == deviceId) it.copy(independentlyChecked = false) else it
        }
        return true
    }

    var deviceSyncResult = MlsDeviceSyncResult.UpToDate
    var deviceSyncGate: CompletableDeferred<Unit>? = null
    val deviceSyncCalls = mutableListOf<ConversationId>()
    override suspend fun syncMlsDevices(conversationId: ConversationId): MlsDeviceSyncResult {
        deviceSyncCalls += conversationId
        deviceSyncGate?.await()
        return if (isNativeMlsConversation(conversationId) == true) deviceSyncResult
            else MlsDeviceSyncResult.Unavailable
    }

    var epochUpdateResult = MlsEpochUpdateResult.Unavailable
    var epochUpdateGate: CompletableDeferred<Unit>? = null
    var pendingEpoch = false
    val epochUpdateCalls = mutableListOf<ConversationId>()
    val epochRetryOnlyCalls = mutableListOf<Boolean>()
    override suspend fun hasPendingMlsEpoch(conversationId: ConversationId): Boolean =
        pendingEpoch && isNativeMlsConversation(conversationId) == true
    override suspend fun rotateMlsEpoch(conversationId: ConversationId,
        retryOnly: Boolean): MlsEpochUpdateResult {
        epochUpdateCalls += conversationId
        epochRetryOnlyCalls += retryOnly
        epochUpdateGate?.await()
        return if (isNativeMlsConversation(conversationId) == true && (!retryOnly || pendingEpoch))
            epochUpdateResult else MlsEpochUpdateResult.Unavailable
    }

    override suspend fun requiresSealedSend(conversationId: ConversationId): Boolean = requiresSealedSend
    override suspend fun supportsFullLocalSearch(conversationId: ConversationId): Boolean = fullLocalSearch
    override suspend fun hasActiveGroupEncryption(conversationId: ConversationId): Boolean = activeGroupEncryption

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
    val forwarded = mutableListOf<Pair<MessageId, ConversationId>>()
    var actionResult: EmptyResult<MessageError> = AppResult.Success(Unit)

    /** The messages this device holds, which is where a forward reads what it copies. */
    val stored = mutableMapOf<MessageId, Message>()

    /** Held while set, so a test can tap twice before the first forward answers. */
    var forwardGate: CompletableDeferred<Unit>? = null

    override suspend fun storedMessage(messageId: MessageId): Message? = stored[messageId]

    override suspend fun forwardMessage(sourceMessageId: MessageId, targetConversationId: ConversationId): EmptyResult<MessageError> {
        forwardGate?.await()
        forwarded += sourceMessageId to targetConversationId
        return actionResult
    }

    override suspend fun forwardNativeMlsMedia(
        sourceMessageId: MessageId,
        targetConversationId: ConversationId,
        copyToDraft: suspend (MessageContent) -> AppResult<MessageDraft, MessageError>,
    ): EmptyResult<MessageError> {
        forwardGate?.await()
        forwarded += sourceMessageId to targetConversationId
        if (actionResult is AppResult.Failure) return actionResult
        val source = stored[sourceMessageId] ?: return AppResult.Failure(MessageError.MessageNotFound)
        return when (val copy = copyToDraft(source.content)) {
            is AppResult.Failure -> AppResult.Failure(copy.error)
            is AppResult.Success -> if (sendMessage(targetConversationId, copy.data)) {
                AppResult.Success(Unit)
            } else {
                AppResult.Failure(MessageError.SessionExpired)
            }
        }
    }

    var acceptsQueue = true
    var rejectQueueAfter: Int? = null

    override fun sendMessage(conversationId: ConversationId, draft: MessageDraft, replyTo: ReplyPreview?): Boolean {
        if (!acceptsQueue || sent.size >= (rejectQueueAfter ?: Int.MAX_VALUE)) return false
        sent += draft
        replies += replyTo
        return true
    }

    override suspend fun editMessage(messageId: MessageId, text: String?): EmptyResult<MessageError> {
        edits += messageId to text
        return actionResult
    }

    override suspend fun deleteMessageForEveryone(messageId: MessageId): EmptyResult<MessageError> {
        deletedForEveryone += messageId
        return actionResult
    }

    override suspend fun deleteMessagesForMe(messageIds: List<MessageId>): EmptyResult<MessageError> {
        deletedForMe += messageIds
        return actionResult
    }

    override suspend fun setStarred(messageId: MessageId, starred: Boolean): EmptyResult<MessageError> {
        starChanges += messageId to starred
        return actionResult
    }

    /** Every vote in order; a vote waits for [voteGate] first while one is set. */
    val votes = mutableListOf<Pair<MessageId, List<String>>>()
    var voteGate: CompletableDeferred<Unit>? = null

    override suspend fun voteOnPoll(
        conversationId: ConversationId,
        messageId: MessageId,
        optionIds: List<String>,
    ): EmptyResult<MessageError> {
        voteGate?.await()
        votes += messageId to optionIds
        return actionResult
    }

    var starredMessages: List<Message> = emptyList()
    var starredResult: AppResult<List<Message>, MessageError>? = null
    val starredRequests = mutableListOf<MessageCursor?>()

    override suspend fun loadStarredMessages(before: MessageCursor?): AppResult<List<Message>, MessageError> {
        starredRequests += before
        return starredResult ?: AppResult.Success(starredMessages)
    }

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

    val unfurledUrls = mutableListOf<String>()
    val linkPreviews = mutableMapOf<String, AppResult<LinkPreview?, MessageError>>()
    var unfurlGate: CompletableDeferred<Unit>? = null

    override suspend fun unfurlLink(
        url: String,
        conversationId: ConversationId?,
    ): AppResult<LinkPreview?, MessageError> {
        unfurlGate?.await()
        unfurledUrls += url
        return linkPreviews[url] ?: AppResult.Success(null)
    }

    val recentReactions = MutableStateFlow<List<String>>(emptyList())

    override fun observeRecentReactions(): Flow<List<String>> = recentReactions

    var reactionGate: CompletableDeferred<Unit>? = null

    override suspend fun setReaction(messageId: MessageId, emoji: String?): EmptyResult<MessageError> {
        reactionGate?.await()
        reactions += messageId to emoji
        if (emoji != null && actionResult is AppResult.Success) {
            recentReactions.value = MessageActionPolicy.recordRecentReaction(recentReactions.value, emoji)
        }
        return actionResult
    }

    override fun retryMessage(conversationId: ConversationId, clientId: ClientMessageId) {
        retried += clientId
    }

    override fun discardMessage(conversationId: ConversationId, clientId: ClientMessageId) {
        discarded += clientId
    }
}

@Suppress("unused")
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
    val lastSeen = MutableStateFlow<Map<UserId, Instant>>(emptyMap())
    val ownVisibility = MutableStateFlow(PresenceVisibility.Default)

    override fun observeOnlineUserIds(): Flow<Set<UserId>> = online

    override fun observeOwnVisibility(): StateFlow<PresenceVisibility> = ownVisibility

    override suspend fun setOwnVisibility(
        visibility: PresenceVisibility,
    ): EmptyResult<PresenceError> {
        ownVisibility.value = visibility
        return AppResult.Success(Unit)
    }

    override fun observeUserPresence(userId: UserId): Flow<UserPresence> =
        combine(online, lastSeen) { onlineIds, seenMap ->
            UserPresence(
                userId = userId,
                isOnline = userId in onlineIds,
                lastSeenAt = seenMap[userId],
            )
        }
}

class FakeMediaRepository : MediaRepository {
    var playbackResult: AppResult<String, MediaError> = AppResult.Success("https://storage.test/signed")
    var imageBytesResult: AppResult<ByteArray, MediaError> = AppResult.Success(byteArrayOf(1, 2, 3))
    val loadedImages = mutableListOf<MediaSource>()

    override fun authorizedUrl(path: String): AuthorizedUrl = error("Not used")

    override suspend fun playbackUrl(path: String): AppResult<String, MediaError> = playbackResult

    override suspend fun loadImageBytes(source: MediaSource): AppResult<ByteArray, MediaError> {
        loadedImages += source
        return imageBytesResult
    }

    override suspend fun decryptedCopy(source: MediaSource.Remote): AppResult<String?, MediaError> =
        AppResult.Success(if (source.isSealed) "/cache/decrypted" else null)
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

class FakeDeviceMediaSaver : DeviceMediaSaver {
    var result: EmptyResult<MediaSaveError> = AppResult.Success(Unit)

    /** Saved files: uri, file name and whether it is a video. */
    val saved = mutableListOf<Triple<String, String, Boolean>>()

    override suspend fun save(uri: String, fileName: String, isVideo: Boolean): EmptyResult<MediaSaveError> {
        saved += Triple(uri, fileName, isVideo)
        return result
    }
}

/**
 * The composer drafts of every conversation in memory, as the device stores them (ADR 0034).
 * [writes] keeps the order of the saves and clears, which is what the screen's debounce decides.
 */
class FakeComposerDraftRepository : ComposerDraftRepository {

    val drafts = mutableMapOf<ConversationId, ComposerDraft>()

    /** Every write, in order: the draft saved, or `null` for a cleared one. */
    val writes = mutableListOf<Pair<ConversationId, ComposerDraft?>>()

    override suspend fun readDraft(conversationId: ConversationId): ComposerDraft? = drafts[conversationId]

    override suspend fun saveDraft(conversationId: ConversationId, draft: ComposerDraft) {
        drafts[conversationId] = draft
        writes += conversationId to draft
    }

    override suspend fun clearDraft(conversationId: ConversationId) {
        drafts.remove(conversationId)
        writes += conversationId to null
    }
}
