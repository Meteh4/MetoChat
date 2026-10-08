package com.metoly.metochat.core.data.message

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.common.signedInUserId
import com.metoly.metochat.core.data.media.LocalFileStore
import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.model.auth.AuthState
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.message.OutgoingMessage
import com.metoly.metochat.core.model.message.OutgoingMessageStatus
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.media.MediaRemoteDataSource
import com.metoly.metochat.core.network.message.MessageRemoteDataSource
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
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
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.io.buffered
import kotlinx.serialization.Serializable

/**
 * Messages are kept in memory per (user, conversation) for the whole session:
 *
 * - **Reading** is a live query over a cache: the newest page is refetched on every
 *   `messages_changed` signal and after every (re)join, then merged into the cache, so older pages
 *   loaded by scrolling survive refreshes. See [MessageCache].
 * - **Sending** is optimistic: the message is shown at once and delivered in [applicationScope]
 *   (it survives leaving the chat) in three steps:
 *   1. *prepare* the files ([MessagePreparer]: compress photos, read video details);
 *   2. *upload* them to Storage with progress ([OutgoingMessageStatus.Uploading]), at most
 *      [MAX_PARALLEL_UPLOADS] messages at a time, outside the send lock;
 *   3. *store* the message with `send_message`, one at a time per conversation (FIFO lock), so
 *      messages keep the order in which they became ready. Text messages skip steps 1–2 without
 *      suspending, so they keep the exact order the user sent them.
 *
 *   The server deduplicates by client id and objects are immutable, so a retry never stores a
 *   message twice and never re-uploads a file it already has. When the server reports a file as
 *   missing (MC009), the files are uploaded again once. An outgoing message is hidden as soon as
 *   its stored copy is known (PROJECT_RULES §8.5).
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class SupabaseMessageRepository(
    private val remote: MessageRemoteDataSource,
    private val media: MediaRemoteDataSource,
    private val preparer: MessagePreparer,
    private val files: LocalFileStore,
    private val sessionRepository: SessionRepository,
    private val applicationScope: CoroutineScope,
    private val clock: Clock,
    private val newClientId: () -> String = { Uuid.random().toString() },
) : MessageRepository {

    /**
     * How far the delivery of one unconfirmed message got.
     *
     * @property plan `null` until the files are prepared.
     * @property uploadedPaths files already in Storage.
     * @property committing `send_message` is running; the message can no longer be discarded.
     */
    @Serializable
    private data class Delivery(
        val draft: MessageDraft,
        val plan: DeliveryPlan? = null,
        val uploadedPaths: Set<String> = emptySet(),
        val committing: Boolean = false,
    )

    private class ConversationStore(val userId: String, val conversationId: ConversationId) {
        val cache = MutableStateFlow(MessageCache())

        /** Unconfirmed messages, newest first. */
        val outgoing = MutableStateFlow<List<OutgoingMessage>>(emptyList())
        val watchers = MutableStateFlow(0)
        val olderMutex = Mutex()

        /** Fair (FIFO) lock: one `send_message` at a time keeps the user's order on the server. */
        val sendMutex = Mutex()

        val deliveries = MutableStateFlow<Map<ClientMessageId, Delivery>>(emptyMap())
        val jobs = MutableStateFlow<Map<ClientMessageId, Job>>(emptyMap())
    }

    private val log = Logger.withTag("MessageRepository")
    private val stores = MutableStateFlow<Map<String, ConversationStore>>(emptyMap())

    /** Shared by all conversations: a few uploads at a time use the connection best. */
    private val uploadPermits = Semaphore(MAX_PARALLEL_UPLOADS)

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

    override fun sendMessage(conversationId: ConversationId, draft: MessageDraft) {
        val userId = currentUserId()
        if (userId == null) {
            log.w { "Message dropped: nobody is signed in" }
            return
        }
        val store = store(userId, conversationId)
        val clientId = ClientMessageId(newClientId())
        val plan = preparer.planWithoutFiles(draft)
        val message = OutgoingMessage(
            clientId = clientId,
            conversationId = conversationId,
            content = plan?.content ?: preparer.previewContent(draft),
            createdAt = clock.now(),
            status = OutgoingMessageStatus.Sending,
        )
        store.deliveries.update { it + (clientId to Delivery(draft = draft, plan = plan)) }
        store.outgoing.update { listOf(message) + it }
        deliver(store, clientId)
    }

    override fun retryMessage(conversationId: ConversationId, clientId: ClientMessageId) {
        val store = existingStore(conversationId) ?: return
        var retried = false
        store.outgoing.update { current ->
            val failed = current.firstOrNull { it.clientId == clientId && it.status is OutgoingMessageStatus.Failed }
            retried = failed != null && clientId in store.deliveries.value
            if (!retried || failed == null) {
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
        var discarded: Delivery? = null
        store.deliveries.update { current ->
            val delivery = current[clientId]
            if (delivery == null || delivery.committing) {
                current
            } else {
                discarded = delivery
                current - clientId
            }
        }
        val delivery = discarded ?: return
        store.jobs.value[clientId]?.cancel()
        store.outgoing.update { current -> current.filterNot { it.clientId == clientId } }
        applicationScope.launch { cleanUp(clientId, delivery, deleteUploads = true) }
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
        // UNDISPATCHED: a text message takes its place in the send queue synchronously.
        val job = applicationScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                runDelivery(store, clientId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                log.w(error) { "Sending a message failed" }
                fail(store, clientId, error.toMessageError())
            } finally {
                val self = coroutineContext[Job]
                store.jobs.update { jobs -> if (jobs[clientId] === self) jobs - clientId else jobs }
            }
        }
        if (job.isActive) store.jobs.update { it + (clientId to job) }
    }

    private suspend fun runDelivery(store: ConversationStore, clientId: ClientMessageId) {
        val initial = store.deliveries.value[clientId] ?: return
        val plan = initial.plan ?: prepare(store, clientId, initial.draft) ?: return
        repeat(MAX_COMMIT_ATTEMPTS) { attempt ->
            upload(store, clientId, plan)
            try {
                commit(store, clientId, plan)
                return
            } catch (error: Exception) {
                if (error is CancellationException || attempt == MAX_COMMIT_ATTEMPTS - 1 || !error.isAttachmentMissing()) throw error
                // Storage lost a file (or an upload never finished): upload everything again.
                log.w(error) { "The server is missing an uploaded file; uploading again" }
                store.updateDelivery(clientId) { it.copy(uploadedPaths = emptySet(), committing = false) }
            }
        }
    }

    /** Prepares the files of [draft]; `null` when the message was discarded meanwhile. */
    private suspend fun prepare(store: ConversationStore, clientId: ClientMessageId, draft: MessageDraft): DeliveryPlan? {
        val folder = "${store.conversationId.value}/${store.userId}/${clientId.value}"
        val plan = preparer.prepare(draft, remoteFolder = folder, workDirectory = files.outboxDirectory(clientId.value))
        if (!store.updateDelivery(clientId) { it.copy(plan = plan) }) return null
        store.updateOutgoing(clientId) { it.copy(content = plan.content) }
        return plan
    }

    private suspend fun upload(store: ConversationStore, clientId: ClientMessageId, plan: DeliveryPlan) {
        val uploaded = store.deliveries.value[clientId]?.uploadedPaths ?: return
        val pending = plan.uploads.filterNot { it.remotePath in uploaded }
        if (pending.isEmpty()) return

        val total = plan.totalUploadBytes.coerceAtLeast(1L)
        var done = plan.uploads.filter { it.remotePath in uploaded }.sumOf { it.sizeBytes }
        var reported = -1
        fun report(bytes: Long) {
            val percent = (bytes * PERCENT / total).toInt().coerceIn(0, PERCENT)
            if (percent == reported) return
            reported = percent
            store.updateOutgoing(clientId) { it.copy(status = OutgoingMessageStatus.Uploading(percent / PERCENT.toFloat())) }
        }

        report(done)
        uploadPermits.withPermit {
            for (file in pending) {
                if (!files.exists(file.localUri)) throw MessagePreparationException(MessageError.FileUnreadable)
                val before = done
                files.open(file.localUri).buffered().use { source ->
                    media.upload(file.remotePath, source, file.sizeBytes, file.contentType) { sent -> report(before + sent) }
                }
                done += file.sizeBytes
                store.updateDelivery(clientId) { it.copy(uploadedPaths = it.uploadedPaths + file.remotePath) }
            }
        }
        store.updateOutgoing(clientId) { it.copy(status = OutgoingMessageStatus.Sending) }
    }

    private suspend fun commit(store: ConversationStore, clientId: ClientMessageId, plan: DeliveryPlan) {
        store.sendMutex.withLock {
            // From here on the message cannot be discarded: the server may store it any moment.
            if (!store.updateDelivery(clientId) { it.copy(committing = true) }) return
            val stored = remote.sendMessage(store.conversationId.value, clientId.value, plan.request)
            // Cache first: the timeline never shows the message twice or not at all.
            store.cache.update { it.insert(stored.toDomain()) }
            store.outgoing.update { current -> current.filterNot { it.clientId == clientId } }
            store.deliveries.update { it - clientId }
        }
        withContext(NonCancellable) { deleteScratchFiles(clientId, plan) }
    }

    private fun fail(store: ConversationStore, clientId: ClientMessageId, error: MessageError) {
        store.updateDelivery(clientId) { it.copy(committing = false) }
        store.updateOutgoing(clientId) { it.copy(status = OutgoingMessageStatus.Failed(error)) }
    }

    /** Removes what a discarded message left behind. Best effort: failures are only logged. */
    private suspend fun cleanUp(clientId: ClientMessageId, delivery: Delivery, deleteUploads: Boolean) {
        delivery.plan?.let { deleteScratchFiles(clientId, it) } ?: run {
            files.delete(files.outboxDirectory(clientId.value))
            (delivery.draft as? MessageDraft.VoiceNote)?.let { files.delete(it.recording.file.uri) }
        }
        if (deleteUploads && delivery.uploadedPaths.isNotEmpty()) {
            suspendRunCatching { media.delete(delivery.uploadedPaths.toList()) }
                .onFailure { log.w(it) { "Deleting the files of a discarded message failed" } }
        }
    }

    private suspend fun deleteScratchFiles(clientId: ClientMessageId, plan: DeliveryPlan) {
        for (path in plan.scratchFiles + files.outboxDirectory(clientId.value)) {
            suspendRunCatching { files.delete(path) }.onFailure { log.w(it) { "Deleting a temporary file failed" } }
        }
    }

    /** Updates the delivery of [clientId]; `false` when there is none (discarded or delivered). */
    private fun ConversationStore.updateDelivery(clientId: ClientMessageId, transform: (Delivery) -> Delivery): Boolean {
        var found = false
        deliveries.update { current ->
            val delivery = current[clientId]
            found = delivery != null
            if (delivery == null) current else current + (clientId to transform(delivery))
        }
        return found
    }

    private fun ConversationStore.updateOutgoing(clientId: ClientMessageId, transform: (OutgoingMessage) -> OutgoingMessage) {
        outgoing.update { current -> current.map { if (it.clientId == clientId) transform(it) else it } }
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

        /** Messages uploading files at the same time (all conversations). */
        const val MAX_PARALLEL_UPLOADS: Int = 2

        /** One normal attempt plus one after re-uploading files the server reported missing. */
        private const val MAX_COMMIT_ATTEMPTS = 2
        private const val PERCENT = 100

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
