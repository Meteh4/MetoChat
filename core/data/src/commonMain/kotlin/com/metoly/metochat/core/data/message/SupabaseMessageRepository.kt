package com.metoly.metochat.core.data.message

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.common.signedInUserId
import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.model.auth.AuthState
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.message.OutgoingMessage
import com.metoly.metochat.core.model.message.OutgoingMessageStatus
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.message.MessageRemoteDataSource
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Messages are kept in memory per (user, conversation) for the whole session:
 *
 * - **Reading** is a live query over a cache: the newest page is refetched on every
 *   `messages_changed` signal and after every (re)join, then merged into the cache, so older pages
 *   loaded by scrolling survive refreshes. See [MessageCache].
 * - **Sending** is optimistic: the message is shown as [OutgoingMessageStatus.Sending] at once and
 *   delivered in [applicationScope], one at a time per conversation in the order the user sent
 *   them. The server deduplicates by client id, so a retry never stores a message twice; an
 *   outgoing message is hidden as soon as its stored copy is known (PROJECT_RULES §8.5).
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class SupabaseMessageRepository(
    private val remote: MessageRemoteDataSource,
    private val sessionRepository: SessionRepository,
    private val applicationScope: CoroutineScope,
    private val clock: Clock,
    private val newClientId: () -> String = { Uuid.random().toString() },
) : MessageRepository {

    private class ConversationStore(val userId: String, val conversationId: ConversationId) {
        val cache = MutableStateFlow(MessageCache())

        /** Unconfirmed messages, newest first. */
        val outgoing = MutableStateFlow<List<OutgoingMessage>>(emptyList())
        val watchers = MutableStateFlow(0)
        val olderMutex = Mutex()

        /** Fair (FIFO) lock: one delivery at a time keeps the user's order on the server. */
        val sendMutex = Mutex()
    }

    private val log = Logger.withTag("MessageRepository")
    private val stores = MutableStateFlow<Map<String, ConversationStore>>(emptyMap())

    init {
        // Nothing of a previous user survives a sign-out or an account switch.
        applicationScope.launch {
            sessionRepository.signedInUserId().collect { userId ->
                stores.update { current -> current.filterValues { it.userId == userId } }
            }
        }
    }

    override fun observeMessages(conversationId: ConversationId): Flow<AppResult<MessageTimeline, MessageError>> =
        sessionRepository.signedInUserId().flatMapLatest { userId ->
            if (userId == null) emptyFlow() else watch(store(userId, conversationId))
        }

    override suspend fun loadOlderMessages(conversationId: ConversationId): EmptyResult<MessageError> {
        val userId = currentUserId() ?: return AppResult.Failure(MessageError.SessionExpired)
        val store = store(userId, conversationId)
        // A load is already running; its result covers this request.
        if (!store.olderMutex.tryLock()) return AppResult.Success(Unit)
        try {
            val cache = store.cache.value
            val oldest = cache.messages.lastOrNull()
            if (!cache.isLoaded || !cache.hasOlder || oldest == null) return AppResult.Success(Unit)

            val page = suspendRunCatching {
                remote.fetchMessages(conversationId.value, before = oldest.toCursor(), limit = PAGE_SIZE)
            }.getOrElse { error ->
                log.w(error) { "Loading older messages failed" }
                return AppResult.Failure(error.toMessageError())
            }
            store.cache.update { it.appendOlder(oldest.id, page.map { dto -> dto.toDomain() }, PAGE_SIZE) }
            return AppResult.Success(Unit)
        } finally {
            store.olderMutex.unlock()
        }
    }

    override fun sendMessage(conversationId: ConversationId, content: MessageContent) {
        val userId = currentUserId()
        if (userId == null) {
            log.w { "Message dropped: nobody is signed in" }
            return
        }
        val store = store(userId, conversationId)
        val message = OutgoingMessage(
            clientId = ClientMessageId(newClientId()),
            conversationId = conversationId,
            content = content,
            createdAt = clock.now(),
            status = OutgoingMessageStatus.Sending,
        )
        store.outgoing.update { listOf(message) + it }
        deliver(store, message.clientId)
    }

    override fun retryMessage(conversationId: ConversationId, clientId: ClientMessageId) {
        val store = existingStore(conversationId) ?: return
        var retried = false
        store.outgoing.update { current ->
            val failed = current.firstOrNull { it.clientId == clientId && it.status is OutgoingMessageStatus.Failed }
            retried = failed != null
            if (failed == null) {
                current
            } else {
                // Shown (and stored by the server) as the newest message again.
                listOf(failed.copy(status = OutgoingMessageStatus.Sending, createdAt = clock.now())) +
                    current.filterNot { it.clientId == clientId }
            }
        }
        if (retried) deliver(store, clientId)
    }

    override fun discardMessage(conversationId: ConversationId, clientId: ClientMessageId) {
        val store = existingStore(conversationId) ?: return
        store.outgoing.update { current ->
            current.filterNot { it.clientId == clientId && it.status is OutgoingMessageStatus.Failed }
        }
    }

    private fun watch(store: ConversationStore): Flow<AppResult<MessageTimeline, MessageError>> = channelFlow {
        store.watchers.update { it + 1 }
        try {
            launch {
                remote.messageChanges(store.conversationId.value)
                    .catch { error -> log.w(error) { "Live message updates unavailable" } }
                    .onStart { emit(Unit) }
                    // A newer signal restarts the refresh (and its retries).
                    .collectLatest { refreshWithRetry(store) { error -> send(AppResult.Failure(error)) } }
            }
            combine(store.cache, store.outgoing) { cache, outgoing -> timelineOf(store.userId, cache, outgoing) }
                .distinctUntilChanged()
                .collect { timeline -> send(AppResult.Success(timeline)) }
        } finally {
            if (store.watchers.updateAndGet { it - 1 } == 0) {
                store.cache.update { it.detached(PAGE_SIZE) }
            }
        }
    }

    /**
     * Refreshes until it succeeds, with exponential backoff, so the chat recovers even when
     * Realtime cannot deliver signals. Only the first failure of a streak is reported.
     */
    private suspend fun refreshWithRetry(store: ConversationStore, onFirstFailure: suspend (MessageError) -> Unit) {
        var attempt = 0
        while (true) {
            val error = refreshNewest(store) ?: return
            if (attempt == 0) onFirstFailure(error)
            if (error == MessageError.ConversationNotFound || error == MessageError.SessionExpired) return
            delay(retryDelay(attempt++))
        }
    }

    /** Returns `null` on success. */
    private suspend fun refreshNewest(store: ConversationStore): MessageError? {
        val page = suspendRunCatching {
            remote.fetchMessages(store.conversationId.value, before = null, limit = PAGE_SIZE)
        }.getOrElse { error ->
            log.w(error) { "Refreshing messages failed" }
            return error.toMessageError()
        }
        store.cache.update { it.mergeNewest(page.map { dto -> dto.toDomain() }, PAGE_SIZE) }
        return null
    }

    private fun deliver(store: ConversationStore, clientId: ClientMessageId) {
        // UNDISPATCHED takes the queue position synchronously, so deliveries keep the send order.
        applicationScope.launch(start = CoroutineStart.UNDISPATCHED) {
            store.sendMutex.withLock {
                val message = store.outgoing.value.firstOrNull {
                    it.clientId == clientId && it.status == OutgoingMessageStatus.Sending
                } ?: return@withLock // Discarded meanwhile.
                val body = when (val content = message.content) {
                    is MessageContent.Text -> content.body
                }
                suspendRunCatching { remote.sendMessage(store.conversationId.value, clientId.value, body) }.fold(
                    onSuccess = { stored ->
                        // Cache first: the timeline never shows the message twice or not at all.
                        store.cache.update { it.insert(stored.toDomain()) }
                        store.outgoing.update { current -> current.filterNot { it.clientId == clientId } }
                    },
                    onFailure = { error ->
                        log.w(error) { "Sending a message failed" }
                        val status = OutgoingMessageStatus.Failed(error.toMessageError())
                        store.outgoing.update { current ->
                            current.map { if (it.clientId == clientId) it.copy(status = status) else it }
                        }
                    },
                )
            }
        }
    }

    private fun store(userId: String, conversationId: ConversationId): ConversationStore {
        val key = storeKey(userId, conversationId)
        stores.value[key]?.let { return it }
        return stores.updateAndGet { current ->
            if (key in current) current else current + (key to ConversationStore(userId, conversationId))
        }.getValue(key)
    }

    private fun existingStore(conversationId: ConversationId): ConversationStore? {
        val userId = currentUserId() ?: return null
        return stores.value[storeKey(userId, conversationId)]
    }

    private fun currentUserId(): String? = (sessionRepository.authState.value as? AuthState.SignedIn)?.user?.id

    private fun storeKey(userId: String, conversationId: ConversationId): String = "$userId/${conversationId.value}"

    internal companion object {
        /** Page size of `get_messages` (PROJECT_RULES §8.4: 30–50). */
        const val PAGE_SIZE: Int = 50

        private val MAX_RETRY_DELAY: Duration = 30.seconds

        fun retryDelay(attempt: Int): Duration = (2.seconds * (1 shl attempt.coerceAtMost(4))).coerceAtMost(MAX_RETRY_DELAY)
    }
}

/** Joins the cache and the unconfirmed messages into what the user sees. */
internal fun timelineOf(viewerId: String, cache: MessageCache, outgoing: List<OutgoingMessage>): MessageTimeline {
    val visibleOutgoing = if (outgoing.isEmpty()) {
        outgoing
    } else {
        val confirmed = HashSet<ClientMessageId>()
        for (message in cache.messages) if (message.senderId.value == viewerId) confirmed += message.clientId
        outgoing.filterNot { it.clientId in confirmed }
    }
    return MessageTimeline(
        viewerId = UserId(viewerId),
        messages = cache.messages,
        outgoing = visibleOutgoing,
        hasOlderMessages = cache.isLoaded && cache.hasOlder,
        isLoaded = cache.isLoaded,
    )
}
