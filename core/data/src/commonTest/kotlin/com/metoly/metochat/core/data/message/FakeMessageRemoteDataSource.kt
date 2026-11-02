@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.model.auth.AuthError
import com.metoly.metochat.core.model.auth.AuthState
import com.metoly.metochat.core.model.auth.AuthUser
import com.metoly.metochat.core.network.message.MessageRemoteDataSource
import com.metoly.metochat.core.network.message.dto.AttachmentDto
import com.metoly.metochat.core.network.message.dto.EncryptedPollBallotDto
import com.metoly.metochat.core.network.message.dto.CreatePollRequestDto
import com.metoly.metochat.core.network.message.dto.LinkPreviewDto
import com.metoly.metochat.core.network.message.dto.MessageChangesDto
import com.metoly.metochat.core.network.message.dto.MessageCursorDto
import com.metoly.metochat.core.network.message.dto.MessageDto
import com.metoly.metochat.core.network.message.dto.MessageKindDto
import com.metoly.metochat.core.network.message.dto.PollDto
import com.metoly.metochat.core.network.message.dto.PollOptionDto
import com.metoly.metochat.core.network.message.dto.ReactionDto
import com.metoly.metochat.core.network.message.dto.SendEncryptedMessageRequestDto
import com.metoly.metochat.core.network.message.dto.SendGroupEncryptedMessageRequestDto
import com.metoly.metochat.core.network.message.dto.SendMessageRequestDto
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

internal class FakeSessionRepository(userId: String?) : SessionRepository {

    override val authState: MutableStateFlow<AuthState> =
        MutableStateFlow(if (userId == null) AuthState.SignedOut else AuthState.SignedIn(AuthUser(id = userId)))

    override suspend fun signOut(): EmptyResult<AuthError> = AppResult.Success(Unit)

    override suspend fun sendReauthenticationCode(): EmptyResult<AuthError> = AppResult.Success(Unit)
}

/** An in-memory `messages` table that answers like the RPCs. */
internal class FakeMessageRemoteDataSource : MessageRemoteDataSource {

    val stored = mutableListOf<MessageDto>()
    val changes = MutableSharedFlow<Unit>()
    val sentClientIds = mutableListOf<String>()
    val sentRequests = mutableListOf<SendMessageRequestDto>()
    var fetchCount = 0
    /** Simulate a server route/owner change while a legacy page is still in flight. */
    var duringFetch: (suspend () -> Unit)? = null
    var fetchError: Throwable? = null
    var sendError: Throwable? = null

    /** What `get_message_changes` answers (each call returns them again). */
    var pendingChanges: List<MessageDto> = emptyList()
    var pendingRemovedIds: List<String> = emptyList()
    var pendingClearedAt: Instant? = null
    val changesRequests = mutableListOf<Instant>()
    /** Simulate an MLS cutover between reading and applying legacy change rows. */
    var duringFetchChanges: (suspend () -> Unit)? = null

    /** Thrown by edit, delete and react. */
    var actionError: Throwable? = null

    /** The ciphertexts `edit_encrypted_message` was called with, in order. */
    val editedCiphertexts = mutableListOf<String>()
    val hiddenIds = mutableListOf<String>()

    /** When set, sends wait for it, to observe the in-flight state. */
    var sendGate: CompletableDeferred<Unit>? = null
    private var clock = 1_000L

    fun storeFromPeer(body: String): MessageDto = MessageDto(
        id = uuid(stored.size + 1),
        conversationId = CONVERSATION,
        senderId = PEER,
        clientId = "peer-client-${stored.size + 1}",
        body = body,
        createdAt = Instant.fromEpochSeconds(clock++),
    ).also { stored += it }

    /** A poll from the peer with [options] nobody voted on yet. */
    fun storePollFromPeer(question: String, vararg options: String): MessageDto = MessageDto(
        id = uuid(stored.size + 1),
        conversationId = CONVERSATION,
        senderId = PEER,
        clientId = "peer-client-${stored.size + 1}",
        kind = MessageKindDto.POLL,
        body = question,
        createdAt = Instant.fromEpochSeconds(clock++),
        poll = PollDto(
            options = options.mapIndexed { index, text ->
                PollOptionDto(id = "option-$index", text = text, position = index)
            },
        ),
    ).also { stored += it }

    override suspend fun sendEncryptedMessage(
        conversationId: String,
        clientId: String,
        request: SendEncryptedMessageRequestDto,
    ): MessageDto {
        sendGate?.await()
        sendError?.let { throw it }
        sentClientIds += clientId
        stored.firstOrNull { it.clientId == clientId }?.let { return it }
        return MessageDto(
            id = uuid(stored.size + 1),
            conversationId = conversationId,
            senderId = ME,
            clientId = clientId,
            kind = request.kind,
            ciphertext = request.ciphertext,
            nonce = request.nonce,
            senderKeyId = request.senderKeyId,
            isEncrypted = true,
            createdAt = Instant.fromEpochSeconds(clock++),
        ).also { stored += it }
    }

    /** Group sends the fake accepted, in order, so a test can inspect epoch/signature transport. */
    val sentGroupRequests = mutableListOf<SendGroupEncryptedMessageRequestDto>()

    override suspend fun sendGroupEncryptedMessage(
        conversationId: String,
        clientId: String,
        request: SendGroupEncryptedMessageRequestDto,
    ): MessageDto {
        sendGate?.await()
        sendError?.let { throw it }
        sentClientIds += clientId
        sentGroupRequests += request
        stored.firstOrNull { it.clientId == clientId }?.let { return it }
        return MessageDto(
            id = uuid(stored.size + 1),
            conversationId = conversationId,
            senderId = ME,
            clientId = clientId,
            kind = request.kind,
            ciphertext = request.ciphertext,
            nonce = request.nonce,
            senderKeyId = request.senderKeyId,
            isEncrypted = true,
            signature = request.signature,
            groupEpoch = request.epoch.toInt(),
            createdAt = Instant.fromEpochSeconds(clock++),
        ).also { stored += it }
    }

    override suspend fun fetchEncryptedMessages(
        conversationId: String,
        before: MessageCursorDto?,
        limit: Int,
    ): List<MessageDto> = fetchMessages(conversationId, before, limit).filter { it.isEncrypted }

    override suspend fun fetchMessages(conversationId: String, before: MessageCursorDto?, limit: Int): List<MessageDto> {
        fetchCount++
        duringFetch?.invoke()
        fetchError?.let { throw it }
        return stored
            .sortedWith(compareByDescending<MessageDto> { it.createdAt }.thenByDescending { it.id })
            .filter { before == null || it.createdAt < before.createdAt || (it.createdAt == before.createdAt && it.id < before.id) }
            .take(limit)
    }

    override suspend fun sendMessage(conversationId: String, clientId: String, request: SendMessageRequestDto): MessageDto {
        sendGate?.await()
        sendError?.let { throw it }
        sentClientIds += clientId
        sentRequests += request
        stored.firstOrNull { it.clientId == clientId }?.let { return it }
        return MessageDto(
            id = uuid(stored.size + 1),
            conversationId = conversationId,
            senderId = ME,
            clientId = clientId,
            kind = request.kind,
            body = request.body,
            latitude = request.location?.latitude,
            longitude = request.location?.longitude,
            locationLabel = request.location?.label,
            createdAt = Instant.fromEpochSeconds(clock++),
            attachments = request.attachments.mapIndexed { index, attachment ->
                AttachmentDto(
                    position = index,
                    storagePath = attachment.path,
                    fileName = attachment.fileName,
                    width = attachment.width,
                    height = attachment.height,
                    durationMs = attachment.durationMs,
                    thumbnailPath = attachment.thumbnailPath,
                    waveform = attachment.waveform,
                )
            },
        ).also { stored += it }
    }

    override suspend fun fetchChanges(conversationId: String, since: Instant, limit: Int): MessageChangesDto {
        changesRequests += since
        duringFetchChanges?.invoke()
        fetchError?.let { throw it }
        return MessageChangesDto(
            messages = pendingChanges,
            removedIds = pendingRemovedIds,
            clearedAt = pendingClearedAt,
            hasMore = false,
            nextSince = Instant.fromEpochSeconds(clock),
        )
    }

    val editedBodies = mutableListOf<String?>()

    override suspend fun editMessage(messageId: String, body: String?): MessageDto {
        editedBodies += body
        actionError?.let { throw it }
        return update(messageId) { it.copy(body = body, editedAt = Instant.fromEpochSeconds(clock++)) }
    }

    override suspend fun editEncryptedMessage(
        messageId: String,
        ciphertext: String,
        nonce: String,
        senderKeyId: String,
    ): MessageDto {
        actionError?.let { throw it }
        editedCiphertexts += ciphertext
        return update(messageId) {
            it.copy(
                ciphertext = ciphertext,
                nonce = nonce,
                senderKeyId = senderKeyId,
                editedAt = Instant.fromEpochSeconds(clock++),
            )
        }
    }

    override suspend fun editGroupEncryptedMessage(
        messageId: String,
        ciphertext: String,
        nonce: String,
        senderKeyId: String,
        signature: String,
        epoch: Int,
    ): MessageDto {
        actionError?.let { throw it }
        editedCiphertexts += ciphertext
        return update(messageId) {
            it.copy(
                ciphertext = ciphertext,
                nonce = nonce,
                senderKeyId = senderKeyId,
                signature = signature,
                groupEpoch = epoch,
                isEncrypted = true,
                editedAt = Instant.fromEpochSeconds(clock++),
            )
        }
    }

    val deletionCalls = mutableListOf<String>()

    override suspend fun deleteMessageForEveryone(messageId: String): List<String> {
        deletionCalls += messageId
        actionError?.let { throw it }
        val paths = stored.first { it.id == messageId }.attachments.flatMap { listOfNotNull(it.storagePath, it.thumbnailPath) }
        update(messageId) {
            it.copy(
                body = null,
                attachments = emptyList(),
                reactions = emptyList(),
                linkPreview = null,
                deletedAt = Instant.fromEpochSeconds(clock++),
            )
        }
        return paths
    }

    override suspend fun deleteMessagesForMe(messageIds: List<String>) {
        actionError?.let { throw it }
        hiddenIds += messageIds
        stored.removeAll { it.id in messageIds }
    }

    val starredIds = mutableSetOf<String>()
    val starCalls = mutableListOf<Pair<String, Boolean>>()

    override suspend fun setStar(messageId: String, starred: Boolean) {
        starCalls += messageId to starred
        actionError?.let { throw it }
        if (starred) starredIds += messageId else starredIds -= messageId
    }

    override suspend fun createPoll(conversationId: String, clientId: String, request: CreatePollRequestDto): MessageDto =
        error("Polls are not faked: test them through the repository with their own fake")

    /** Every vote asked of the server: the poll's message id with the chosen option ids. */
    val votes = mutableListOf<Pair<String, List<String>>>()

    override suspend fun votePoll(messageId: String, optionIds: List<String>) {
        actionError?.let { throw it }
        votes += messageId to optionIds
    }

    val encryptedBallots = mutableListOf<EncryptedPollBallotDto>()
    var ballotFetchError: Throwable? = null

    override suspend fun fetchEncryptedPollBallots(conversationId: String, messageIds: List<String>): List<EncryptedPollBallotDto> {
        ballotFetchError?.let { throw it }
        return encryptedBallots.filter { it.messageId in messageIds }
    }

    override suspend fun setEncryptedPollBallot(
        messageId: String,
        ciphertext: String,
        nonce: String,
        senderKeyId: String,
        signature: String?,
        epoch: Int?,
    ) {
        actionError?.let { throw it }
        encryptedBallots.removeAll { it.messageId == messageId && it.voterId == ME }
        encryptedBallots += EncryptedPollBallotDto(messageId, ME, ciphertext, nonce, senderKeyId, signature, epoch)
    }

    override suspend fun fetchStarredMessages(before: MessageCursorDto?, limit: Int): List<MessageDto> =
        stored.asSequence().filter { it.id in starredIds && it.deletedAt == null }
            .filter { before == null || it.createdAt < before.createdAt ||
                it.createdAt == before.createdAt && it.id < before.id }
            .sortedWith(compareByDescending<MessageDto> { it.createdAt }.thenByDescending { it.id })
            .take(limit).toList()

    val searchedQueries = mutableListOf<String>()

    override suspend fun searchMessages(
        conversationId: String,
        query: String,
        before: MessageCursorDto?,
        limit: Int,
    ): List<MessageDto> {
        searchedQueries += query
        actionError?.let { throw it }
        return stored
            .filter {
                it.conversationId == conversationId &&
                    it.deletedAt == null &&
                    it.body?.contains(query, ignoreCase = true) == true
            }
            .sortedWith(compareByDescending<MessageDto> { it.createdAt }.thenByDescending { it.id })
            .take(limit)
    }

    val unfurledUrls = mutableListOf<String>()
    val unfurledMessageIds = mutableListOf<String>()
    val unfurlResponses = mutableMapOf<String, LinkPreviewDto?>()
    val messageUnfurlResponses = mutableMapOf<String, LinkPreviewDto?>()

    override suspend fun unfurlLink(url: String, conversationId: String?): LinkPreviewDto? {
        actionError?.let { throw it }
        unfurlUrlsRecord(url)
        return unfurlResponses[url]
    }

    override suspend fun unfurlMessageLink(messageId: String): LinkPreviewDto? {
        unfurledMessageIds += messageId
        val preview = messageUnfurlResponses[messageId]
        if (preview != null && stored.any { it.id == messageId }) {
            update(messageId) { it.copy(linkPreview = preview) }
        }
        return preview
    }

    private fun unfurlUrlsRecord(url: String) {
        unfurledUrls += url
    }

    /** Every forward the RPC was asked for, as (source, target, client id). */
    val forwarded = mutableListOf<Triple<String, String, String>>()

    /**
     * Answers like `forward_message`: a repeated client id gets the copy the first attempt stored,
     * and a source that is gone, deleted for everyone or carries a file is refused — a file goes
     * through [sendMessage], which uploads a copy of its own into the target's folder.
     */
    override suspend fun forwardMessage(sourceMessageId: String, targetConversationId: String, clientId: String): MessageDto {
        forwarded += Triple(sourceMessageId, targetConversationId, clientId)
        actionError?.let { throw it }
        stored.firstOrNull { it.senderId == ME && it.clientId == clientId }?.let { return it }
        val source = stored.firstOrNull { it.id == sourceMessageId }
            ?: throw IllegalStateException("No message $sourceMessageId")
        if (source.deletedAt != null || source.attachments.isNotEmpty()) {
            throw IllegalStateException("Message $sourceMessageId cannot be forwarded")
        }
        return MessageDto(
            id = uuid(stored.size + 1),
            conversationId = targetConversationId,
            senderId = ME,
            clientId = clientId,
            kind = source.kind,
            body = source.body,
            latitude = source.latitude,
            longitude = source.longitude,
            locationLabel = source.locationLabel,
            createdAt = Instant.fromEpochSeconds(clock++),
            poll = source.poll,
        ).also { stored += it }
    }

    var reactionGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null
    val reactionAttempts = mutableListOf<Pair<String, String?>>()

    override suspend fun setReaction(messageId: String, emoji: String?): MessageDto {
        reactionAttempts += messageId to emoji
        reactionGate?.await()
        actionError?.let { throw it }
        return update(messageId) { message ->
            val others = message.reactions.filterNot { it.userId == ME }
            message.copy(reactions = if (emoji == null) others else others + ReactionDto(userId = ME, emoji = emoji))
        }
    }

    private fun update(messageId: String, transform: (MessageDto) -> MessageDto): MessageDto {
        val index = stored.indexOfFirst { it.id == messageId }
        check(index >= 0) { "No message $messageId" }
        return transform(stored[index]).also { stored[index] = it }
    }

    override fun messageChanges(conversationId: String): Flow<Unit> = changes

    companion object {
        const val CONVERSATION = "11111111-1111-1111-1111-111111111111"

        /** A second conversation of the same user, which a forward copies a message into. */
        const val TARGET = "22222222-2222-2222-2222-222222222222"
        const val ME = "me"
        const val PEER = "peer"

        fun uuid(n: Int): String = "00000000-0000-0000-0000-${n.toString().padStart(12, '0')}"
    }
}
