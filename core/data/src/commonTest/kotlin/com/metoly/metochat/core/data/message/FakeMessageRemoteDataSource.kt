package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.model.auth.AuthError
import com.metoly.metochat.core.model.auth.AuthState
import com.metoly.metochat.core.model.auth.AuthUser
import com.metoly.metochat.core.network.message.MessageRemoteDataSource
import com.metoly.metochat.core.network.message.dto.AttachmentDto
import com.metoly.metochat.core.network.message.dto.MessageCursorDto
import com.metoly.metochat.core.network.message.dto.MessageDto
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
}

/** An in-memory `messages` table that answers like the RPCs. */
internal class FakeMessageRemoteDataSource : MessageRemoteDataSource {

    val stored = mutableListOf<MessageDto>()
    val changes = MutableSharedFlow<Unit>()
    val sentClientIds = mutableListOf<String>()
    val sentRequests = mutableListOf<SendMessageRequestDto>()
    var fetchCount = 0
    var fetchError: Throwable? = null
    var sendError: Throwable? = null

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

    override suspend fun fetchMessages(conversationId: String, before: MessageCursorDto?, limit: Int): List<MessageDto> {
        fetchCount++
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

    override fun messageChanges(conversationId: String): Flow<Unit> = changes

    companion object {
        const val CONVERSATION = "11111111-1111-1111-1111-111111111111"
        const val ME = "me"
        const val PEER = "peer"

        fun uuid(n: Int): String = "00000000-0000-0000-0000-${n.toString().padStart(12, '0')}"
    }
}
