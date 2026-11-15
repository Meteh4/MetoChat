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
import com.metoly.metochat.core.network.message.dto.ConfirmMlsMessageRequestDto
import com.metoly.metochat.core.network.message.dto.EncryptedPollBallotDto
import com.metoly.metochat.core.network.message.dto.CreatePollRequestDto
import com.metoly.metochat.core.network.message.dto.LinkPreviewDto
import com.metoly.metochat.core.network.message.dto.MessageChangesDto
import com.metoly.metochat.core.network.message.dto.MessageCursorDto
import com.metoly.metochat.core.network.message.dto.MessageDto
import com.metoly.metochat.core.network.message.dto.MessageKindDto
import com.metoly.metochat.core.network.message.dto.MlsMessageConfirmationDto
import com.metoly.metochat.core.network.message.dto.PollDto
import com.metoly.metochat.core.network.message.dto.PollOptionDto
import com.metoly.metochat.core.network.message.dto.ReactionDto
import com.metoly.metochat.core.network.message.dto.ReplyPreviewDto
import com.metoly.metochat.core.network.message.dto.SendEncryptedMessageRequestDto
import com.metoly.metochat.core.network.message.dto.SendGroupEncryptedMessageRequestDto
import com.metoly.metochat.core.network.message.dto.SendMessageRequestDto
import com.metoly.metochat.core.network.message.dto.SendMlsMessageRequestDto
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
    val sentDirectRequests = mutableListOf<SendEncryptedMessageRequestDto>()
    val sentMlsRequests = mutableListOf<SendMlsMessageRequestDto>()
    val committedMlsConfirmations = mutableListOf<MlsMessageConfirmationDto>()
    val confirmedMlsRequests = mutableListOf<ConfirmMlsMessageRequestDto>()
    var fetchCount = 0
    var fetchError: Throwable? = null
    var sendError: Throwable? = null
    /** Authenticated principal represented by the MLS ledger fake. */
    var mlsSenderId: String = ME
    var mlsCommitError: Throwable? = null
    var mlsConfirmationError: Throwable? = null

    /** What `get_message_changes` answers (each call returns them again). */
    var pendingChanges: List<MessageDto> = emptyList()
    var pendingRemovedIds: List<String> = emptyList()
    var pendingClearedAt: Instant? = null
    val changesRequests = mutableListOf<Instant>()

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
        sentDirectRequests += request
        stored.firstOrNull { it.clientId == clientId }?.let { return it }
        checkReply(conversationId, request.replyToId)
        return MessageDto(
            id = uuid(stored.size + 1),
            conversationId = conversationId,
            senderId = ME,
            clientId = clientId,
            kind = request.kind,
            replyToId = request.replyToId,
            ciphertext = request.ciphertext,
            nonce = request.nonce,
            senderKeyId = request.senderKeyId,
            isEncrypted = true,
            createdAt = Instant.fromEpochSeconds(clock++),
        ).also { stored += it }
    }

    /** Group sends the fake accepted, in order, so a test can inspect epoch/signature transport. */
    val sentGroupRequests = mutableListOf<SendGroupEncryptedMessageRequestDto>()

    override suspend fun sendMlsMessage(
        conversationId: String,
        clientId: String,
        request: SendMlsMessageRequestDto,
    ): MessageDto {
        sendGate?.await()
        sendError?.let { throw it }
        sentClientIds += clientId
        sentMlsRequests += request
        stored.firstOrNull { it.clientId == clientId }?.let { return it }
        checkReply(conversationId, request.replyToId)
        return MessageDto(
            id = uuid(stored.size + 1),
            conversationId = conversationId,
            senderId = ME,
            clientId = clientId,
            kind = request.kind,
            mlsTransport = request.transport,
            mlsGroupId = request.groupId,
            mlsEpoch = request.epoch,
            mlsMessageDigest = request.messageDigest,
            isEncrypted = true,
            replyToId = request.replyToId,
            createdAt = Instant.fromEpochSeconds(clock++),
        ).also { stored += it }
    }

    override suspend fun commitMlsMessage(
        conversationId: String,
        clientId: String,
        request: ConfirmMlsMessageRequestDto,
    ): MlsMessageConfirmationDto {
        mlsCommitError?.let { throw it }
        committedMlsConfirmations.firstOrNull {
            it.conversationId == conversationId &&
                it.clientId == clientId &&
                it.groupId == request.groupId &&
                it.epoch == request.epoch &&
                it.transport == request.transport &&
                it.messageDigest == request.messageDigest
        }?.let { return it }
        val confirmation = MlsMessageConfirmationDto(
            id = "mls-confirmation-${committedMlsConfirmations.size + 1}",
            conversationId = conversationId,
            senderId = mlsSenderId,
            groupId = request.groupId,
            epoch = request.epoch,
            clientId = clientId,
            transport = request.transport,
            messageDigest = request.messageDigest,
            acceptedAt = Instant.fromEpochSeconds(clock++),
        )
        committedMlsConfirmations += confirmation
        return confirmation
    }

    override suspend fun confirmMlsMessage(
        conversationId: String,
        clientId: String,
        request: ConfirmMlsMessageRequestDto,
    ): MlsMessageConfirmationDto? {
        confirmedMlsRequests += request
        mlsConfirmationError?.let { throw it }
        return committedMlsConfirmations.firstOrNull {
            it.conversationId == conversationId &&
                it.clientId == clientId &&
                it.groupId == request.groupId &&
                it.epoch == request.epoch &&
                it.transport == request.transport &&
                it.messageDigest == request.messageDigest
        }
    }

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
        checkReply(conversationId, request.replyToId)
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
            replyToId = request.replyToId,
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
        fetchError?.let { throw it }
        return stored
            .sortedWith(compareByDescending<MessageDto> { it.createdAt }.thenByDescending { it.id })
            .filter { before == null || it.createdAt < before.createdAt || (it.createdAt == before.createdAt && it.id < before.id) }
            .take(limit)
            .map(::withReplyDetails)
    }

    /** Like `message_details`: a sealed target contributes metadata, not plaintext. */
    private fun withReplyDetails(message: MessageDto): MessageDto = message.copy(
        replyTo = message.replyToId?.let { id -> stored.firstOrNull { it.id == id } }?.let { target ->
            ReplyPreviewDto(
                id = target.id,
                senderId = target.senderId,
                kind = target.kind,
                body = target.body?.take(200),
                deleted = target.deletedAt != null,
            )
        },
    )

    private fun checkReply(conversationId: String, replyToId: String?) {
        if (replyToId != null) require(stored.any { it.id == replyToId && it.conversationId == conversationId &&
            it.deletedAt == null && it.kind != MessageKindDto.SYSTEM
        }) { "invalid_message" }
    }

    override suspend fun sendMessage(conversationId: String, clientId: String, request: SendMessageRequestDto): MessageDto {
        sendGate?.await()
        sendError?.let { throw it }
        sentClientIds += clientId
        sentRequests += request
        stored.firstOrNull { it.clientId == clientId }?.let { return it }
        checkReply(conversationId, request.replyToId)
        return MessageDto(
            id = uuid(stored.size + 1),
            conversationId = conversationId,
            senderId = ME,
            clientId = clientId,
            kind = request.kind,
            body = request.body,
            replyToId = request.replyToId,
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
        fetchError?.let { throw it }
        return MessageChangesDto(
            messages = pendingChanges,
            removedIds = pendingRemovedIds,
            clearedAt = pendingClearedAt,
            hasMore = false,
            nextSince = Instant.fromEpochSeconds(clock),
        )
    }

    override suspend fun editMessage(messageId: String, body: String?): MessageDto {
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
        return withReplyDetails(update(messageId) {
            it.copy(
                ciphertext = ciphertext,
                nonce = nonce,
                senderKeyId = senderKeyId,
                editedAt = Instant.fromEpochSeconds(clock++),
            )
        })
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
        return withReplyDetails(update(messageId) {
            it.copy(
                ciphertext = ciphertext,
                nonce = nonce,
                senderKeyId = senderKeyId,
                signature = signature,
                groupEpoch = epoch,
                isEncrypted = true,
                editedAt = Instant.fromEpochSeconds(clock++),
            )
        })
    }

    override suspend fun deleteMessageForEveryone(messageId: String): List<String> {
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

    override suspend fun setStar(messageId: String, starred: Boolean) {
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

    override suspend fun fetchStarredMessages(beforeCreatedAt: String?, limit: Int): List<MessageDto> = emptyList()

    override suspend fun searchMessages(
        conversationId: String,
        query: String,
        before: MessageCursorDto?,
        limit: Int,
    ): List<MessageDto> {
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

    override suspend fun setReaction(messageId: String, emoji: String?): MessageDto {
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
