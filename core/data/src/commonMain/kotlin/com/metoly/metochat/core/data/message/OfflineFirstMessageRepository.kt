@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.common.LruCache
import com.metoly.metochat.core.data.common.retryDelay
import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.data.connectivity.awaitOnline
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.local.RestartableWork
import com.metoly.metochat.core.data.local.toEpochMicros
import com.metoly.metochat.core.data.media.LocalFileStore
import com.metoly.metochat.core.data.media.ScratchDisposition
import com.metoly.metochat.core.data.media.ScratchFiles
import com.metoly.metochat.core.data.media.ScratchOutcome
import com.metoly.metochat.core.data.paging.KeysetPager
import com.metoly.metochat.core.data.paging.NewestFirst
import com.metoly.metochat.core.data.paging.PagedLocalSource
import com.metoly.metochat.core.data.paging.PagerConfig
import com.metoly.metochat.core.data.paging.PagerEvent
import com.metoly.metochat.core.data.paging.StoredKey
import com.metoly.metochat.core.data.paging.TimeKey
import com.metoly.metochat.core.data.paging.toStoredKey
import com.metoly.metochat.core.database.LocalTransactions
import com.metoly.metochat.core.database.dao.MessageDao
import com.metoly.metochat.core.database.dao.MetadataDao
import com.metoly.metochat.core.database.dao.PagingStateDao
import com.metoly.metochat.core.database.entity.MessageEntity
import com.metoly.metochat.core.database.entity.MetadataEntity
import com.metoly.metochat.core.domain.message.MessageActionPolicy
import com.metoly.metochat.core.domain.message.MessageLinks
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.domain.message.withVotes
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.LinkPreview
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageCursor
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageReaction
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.message.OutgoingMessage
import com.metoly.metochat.core.model.message.OutgoingMessageStatus
import com.metoly.metochat.core.model.message.ReplyPreview
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.model.paging.SearchPage
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.media.MediaRemoteDataSource
import com.metoly.metochat.core.network.message.MessageRemoteDataSource
import com.metoly.metochat.core.network.message.dto.MessageChangesDto
import com.metoly.metochat.core.network.message.dto.MessageDto
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.io.buffered

/**
 * Messages, offline first (PROJECT_RULES §8.5, §8.8):
 *
 * - **Reading** is a [KeysetPager] per conversation over the `messages` table: stored messages
 *   show at once (also offline); the newest page is refetched on every `messages_changed` signal,
 *   on every (re)join and when the connection returns; older pages are read from the device first
 *   and fetched once the stored ones run out.
 * - **Sending** is optimistic: the message is shown at once and delivered in [applicationScope]
 *   (it survives leaving the chat) in three steps:
 *   1. *prepare* the files ([MessagePreparer]: compress photos, transcode videos — with progress,
 *      [OutgoingMessageStatus.Preparing] — copy documents into the persistent outbox directory)
 *      — works offline;
 *   2. *upload* them to Storage with progress ([OutgoingMessageStatus.Uploading]), at most
 *      [MAX_PARALLEL_UPLOADS] messages at a time, outside the send lock;
 *   3. *store* the message with `send_message`, one at a time per conversation (FIFO lock), so
 *      messages keep the order in which they became ready. Text messages skip steps 1–2 without
 *      suspending, so they keep the exact order the user sent them.
 *
 *   Steps 2–3 wait for a connection and retry network failures with backoff instead of failing:
 *   a message written offline stays "sending" and goes out when the device is back online. The
 *   unconfirmed messages are mirrored into the outbox table ([OutboxWriter]) and resumed after an
 *   app restart.
 *
 *   The server deduplicates by client id and objects are immutable, so a retry never stores a
 *   message twice and never re-uploads a file it already has. When the server reports a file as
 *   missing (MC009), the files are uploaded again once. An outgoing message is hidden as soon as
 *   its stored copy is known.
 * - **Changes** of stored messages (edits, deletions, reactions) arrive with the refreshed newest
 *   page and, for older stored pages, through `get_message_changes` after every refresh: a cursor
 *   per conversation in the `metadata` table, stepped back by [CHANGES_OVERLAP] so that slow
 *   transactions are not missed (applying a change twice is harmless).
 * - **Actions** on stored messages (edit, delete, react) need the server's answer, so they only
 *   work online; the result is written to the device at once (ADR 0005).
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
internal class OfflineFirstMessageRepository(
    private val remote: MessageRemoteDataSource,
    private val media: MediaRemoteDataSource,
    private val preparer: MessagePreparer,
    private val files: LocalFileStore,
    private val messages: MessageDao,
    private val pagingStates: PagingStateDao,
    private val metadata: MetadataDao,
    private val transactions: LocalTransactions,
    private val outbox: OutboxWriter,
    private val owner: LocalDataOwner,
    private val network: NetworkMonitor,
    private val applicationScope: CoroutineScope,
    private val clock: Clock,
    private val newClientId: () -> String = { Uuid.random().toString() },
) : MessageRepository {

    private inner class ConversationStore(val userId: String, val conversationId: ConversationId) {

        /** Unconfirmed messages, newest first. */
        val outgoing = MutableStateFlow<List<OutgoingMessage>>(emptyList())

        /** Last decoded device window, replayed immediately when this chat is opened again. */
        val stored = MutableStateFlow<PagedList<Message>?>(null)

        /** Fair (FIFO) lock: one `send_message` at a time keeps the user's order on the server. */
        val sendMutex = Mutex()

        /** The durable delivery state of each unconfirmed message, including across restarts. */
        val deliveries = MutableStateFlow<Map<ClientMessageId, Delivery>>(emptyMap())
        val jobs = MutableStateFlow<Map<ClientMessageId, Job>>(emptyMap())

        val pager: KeysetPager<MessageEntity, TimeKey> = KeysetPager(
            listKey = LIST_KEY_PREFIX + conversationId.value,
            config = PagerConfig(
                pageSize = PAGE_SIZE,
                maxStoredItems = MAX_STORED,
                resetOnGap = true,
                // Stored messages are kept current by syncChanges() instead.
                revalidateStoredPages = false,
                // The user's own messages are stored when confirmed, possibly during a refresh.
                keepItemsAheadOfFirstPage = true,
            ),
            local = StoredMessages(conversationId.value),
            pagingStates = pagingStates,
            transactions = transactions,
            keyOf = MessageEntity::timeKey,
            idOf = MessageEntity::id,
            order = NewestFirst,
            keySerializer = TimeKey.serializer(),
            applicationScope = applicationScope,
            onRefreshed = { syncChanges(conversationId.value) },
        ) { before, limit ->
            val fetched = processIncomingMessages(
                store = this@ConversationStore,
                rows = remote.fetchMessages(conversationId.value, before?.toMessageCursor(), limit),
            )
            val entities = mutableListOf<MessageEntity>()
            for (message in fetched) entities += message.toEntity()
            entities
        }
    }

    private inner class StoredMessages(private val conversationId: String) : PagedLocalSource<MessageEntity, TimeKey> {
        override fun observeFirst(limit: Int): Flow<List<MessageEntity>> = messages.observeNewest(conversationId, limit)

        override suspend fun storedKeys(): List<StoredKey<TimeKey>> = messages.sortKeys(conversationId).map { it.toStoredKey() }

        override suspend fun storedKeysForFirstPage(
            first: TimeKey,
            last: TimeKey,
            includeBefore: Boolean,
            includeAfter: Boolean,
        ): List<StoredKey<TimeKey>> = messages.keysForFirstPageReconcile(
            conversationId = conversationId,
            firstMicros = first.micros,
            firstId = first.id,
            lastMicros = last.micros,
            lastId = last.id,
            includeBefore = includeBefore,
            includeAfter = includeAfter,
        ).map { it.toStoredKey() }

        override suspend fun trimTo(keepCount: Int): Boolean = messages.trimTo(conversationId, keepCount) > 0

        override suspend fun upsert(items: List<MessageEntity>) = messages.upsert(items)

        override suspend fun delete(ids: List<String>) = messages.delete(ids)
    }

    private val log = Logger.withTag("MessageRepository")
    private val stores = MutableStateFlow<Map<String, ConversationStore>>(emptyMap())

    /** Shared by all conversations: a few uploads at a time use the connection best. */
    private val uploadPermits = Semaphore(MAX_PARALLEL_UPLOADS)

    /** Session cache for composer link unfurling (ADR 0045); cleared whenever the signed-in owner changes. */
    private val unfurlCache = LruCache<String, LinkPreview?>(maxSize = MAX_CACHED_LINK_PREVIEWS)

    /** Message IDs already checked with `unfurl-link` in this session so previewless URLs never loop. */
    private val attemptedUnfurlMessageIds = MutableStateFlow<Set<String>>(emptySet())
    private val backgroundUnfurlPermits = Semaphore(MAX_BACKGROUND_UNFURLS)

    /** Serializes updates to the account's device-local recent reaction list. */
    private val recentReactionsMutex = Mutex()
    private val recentReactionsVersion = MutableStateFlow(0)

    init {
        // P01-028: registered rather than launched and forgotten — an erase cancels the watcher so no outbox resume runs against a store being deleted, and
        // `restartAll()` starts it again for the next owner, where its first collection re-reads the owner and resumes that account's queue.
        owner.work.trackRestartable(RestartableWork { watchOwner(applicationScope) })
    }

    /** Collects the owner and keeps the per-user stores and the resumed outbox in step with it (P01-028). */
    private fun watchOwner(applicationScope: CoroutineScope) = applicationScope.launch {
            var resumedFor: String? = null
            owner.userId.collect { userId ->
                // Nothing of a previous user survives a sign-out or an account switch.
                val dropped = stores.getAndUpdate { current -> current.filterValues { it.userId == userId } }
                    .values.filter { it.userId != userId }
                for (store in dropped) {
                    val jobs = store.jobs.value
                    jobs.values.forEach { it.cancel() }
                    if (jobs.isNotEmpty()) applicationScope.launch { discardScratch(store.userId, jobs.keys) }
                }
                // The retry window is bounded even when nobody comes back for the message (P01-022).
                applicationScope.launch { sweepOrphanedScratch() }
                if (userId != resumedFor) {
                    unfurlCache.clear()
                    attemptedUnfurlMessageIds.value = emptySet()
                }

                if (userId == null) {
                    resumedFor = null
                } else if (resumedFor != userId) {
                    resumedFor = userId
                    suspendRunCatching { resumeOutbox(userId) }.onFailure { log.e(it) { "Resuming the outbox failed" } }
                }
            }
        }

    override fun observeMessages(conversationId: ConversationId): Flow<AppResult<MessageTimeline, MessageError>> =
        owner.userId.flatMapLatest { userId ->
            if (userId == null) emptyFlow() else watch(store(userId, conversationId))
        }

    override suspend fun loadOlderMessages(conversationId: ConversationId): EmptyResult<MessageError> {
        val userId = owner.userId.value ?: return AppResult.Failure(MessageError.SessionExpired)
        return suspendRunCatching { store(userId, conversationId).pager.loadMore(network.isOnline.value) }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { error ->
                log.w(error) { "Loading older messages failed" }
                AppResult.Failure(error.toMessageError())
            },
        )
    }

    override fun sendMessage(conversationId: ConversationId, draft: MessageDraft, replyTo: ReplyPreview?) {
        val userId = owner.userId.value
        if (userId == null) {
            log.w { "Message dropped: nobody is signed in" }
            return
        }
        val store = store(userId, conversationId)
        val clientId = ClientMessageId(newClientId())
        val plan = preparer.planWithoutFiles(draft)
        val textDraft = draft as? MessageDraft.Text
        val optimisticPreview = textDraft
            ?.takeUnless { it.suppressLinkPreview }
            ?.linkPreview
            ?.let(MessageLinks::sanitizePreview)

        // Shown optimistically exactly as composed.
        val outgoingContent: MessageContent = plan?.content ?: preparer.previewContent(draft)
        val message = OutgoingMessage(
            clientId = clientId,
            conversationId = conversationId,
            content = outgoingContent,
            createdAt = clock.now(),
            status = OutgoingMessageStatus.Sending,
            replyTo = replyTo,
            mentions = textDraft?.mentions.orEmpty(),
            linkPreview = optimisticPreview,
        )
        store.deliveries.update { it + (clientId to Delivery(draft = draft, plan = plan, replyTo = replyTo)) }
        store.outgoing.update { listOf(message) + it }
        persist(store, clientId)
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
        if (!retried) return
        persist(store, clientId)
        deliver(store, clientId)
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
        outbox.remove(store.userId, store.conversationId, clientId)
        applicationScope.launch { cleanUp(store.userId, clientId, delivery) }
    }

    override suspend fun editMessage(messageId: MessageId, text: String?): EmptyResult<MessageError> =
        runAction("Editing a message") {
            val updated = remote.editMessage(messageId.value, text).toDomain()
            storeIfPresent(updated)
            scheduleMessageUnfurlIfNeeded(updated, suppressLinkPreview = false)
        }

    override suspend fun deleteMessageForEveryone(messageId: MessageId): EmptyResult<MessageError> =
        runAction("Deleting a message for everyone") {
            val paths = remote.deleteMessageForEveryone(messageId.value)
            messages.get(messageId.value)?.let { row ->
                val deleted = row.toDomain().copy(
                    content = MessageContent.Deleted,
                    replyTo = null,
                    editedAt = null,
                    reactions = emptyList(),
                    mentions = emptyList(),
                    linkPreview = null,
                )
                messages.upsert(listOf(deleted.toEntity()))
            }
            if (paths.isNotEmpty()) {
                // Best effort: an orphaned file is invisible (no message references it anymore).
                applicationScope.launch {
                    suspendRunCatching { media.delete(paths) }.onFailure { log.w(it) { "Deleting the files of a deleted message failed" } }
                }
            }
        }

    override suspend fun deleteMessagesForMe(messageIds: List<MessageId>): EmptyResult<MessageError> =
        runAction("Deleting messages for me") {
            val ids = messageIds.map { it.value }
            for (chunk in ids.chunked(MAX_IDS_PER_DELETE)) remote.deleteMessagesForMe(chunk)
            transactions.write { for (chunk in ids.chunked(MAX_IDS_PER_STATEMENT)) messages.delete(chunk) }
        }

    override suspend fun setReaction(messageId: MessageId, emoji: String?): EmptyResult<MessageError> {
        val viewerId = owner.userId.value ?: return AppResult.Failure(MessageError.SessionExpired)
        if (!network.isOnline.value) return AppResult.Failure(MessageError.Network)
        val before = messages.get(messageId.value)
        val previewed = before?.let { row ->
            row.toDomain().withReaction(UserId(viewerId), emoji).toEntity()
        }
        if (previewed != null) messages.upsert(listOf(previewed))
        suspendRunCatching { remote.setReaction(messageId.value, emoji).toDomain() }
            .onSuccess { updated ->
                storeIfPresent(updated)
                if (emoji != null && owner.userId.value == viewerId) {
                    recordRecentReaction(viewerId, emoji)
                }
            }
            .onFailure { error ->
                log.w(error) { "Reacting to a message failed" }
                if (before != null && previewed != null) restoreUnlessChanged(previewed, before)
                return AppResult.Failure(error.toMessageError())
            }
        return AppResult.Success(Unit)
    }

    private fun Message.withReaction(viewerId: UserId, emoji: String?): Message {
        val others = reactions.filterNot { it.userId == viewerId }
        val updated = if (emoji == null) others else others + MessageReaction(userId = viewerId, emoji = emoji)
        return copy(reactions = updated)
    }

    override fun observeRecentReactions(): Flow<List<String>> =
        combine(owner.userId, recentReactionsVersion) { userId, _ ->
            if (userId == null) emptyList() else loadRecentReactions(userId)
        }.distinctUntilChanged()

    private suspend fun recordRecentReaction(userId: String, emoji: String) {
        recentReactionsMutex.withLock {
            val current = loadRecentReactions(userId)
            val updated = MessageActionPolicy.recordRecentReaction(current, emoji)
            if (updated != current) {
                metadata.put(MetadataEntity(RECENT_REACTIONS_PREFIX + userId, updated.joinToString("\n")))
                recentReactionsVersion.update { it + 1 }
            }
        }
    }

    private suspend fun loadRecentReactions(userId: String): List<String> =
        metadata.get(RECENT_REACTIONS_PREFIX + userId)
            ?.lineSequence()
            ?.filter(MessageActionPolicy::isValidReactionEmoji)
            ?.distinct()
            ?.take(MessageActionPolicy.MAX_RECENT_REACTIONS)
            ?.toList()
            .orEmpty()

    override suspend fun setStarred(messageId: MessageId, starred: Boolean): EmptyResult<MessageError> =
        runAction("Starring a message") {
            remote.setStar(messageId.value, starred)
            transactions.write { messages.setStarred(messageId.value, starred) }
        }

    /**
     * Shows an optimistic vote and restores it on failure. The server is authoritative for the
     * counts, which are refreshed right after a successful vote.
     */
    override suspend fun voteOnPoll(
        conversationId: ConversationId,
        messageId: MessageId,
        optionIds: List<String>,
    ): EmptyResult<MessageError> {
        if (owner.userId.value == null) return AppResult.Failure(MessageError.SessionExpired)
        if (!network.isOnline.value) return AppResult.Failure(MessageError.Network)
        val before = messages.get(messageId.value)
        val previewed = before?.let { row ->
            row.toDomain().withVotes(optionIds)?.toEntity()
        }
        if (previewed != null) messages.upsert(listOf(previewed))
        suspendRunCatching { remote.votePoll(messageId.value, optionIds) }.onFailure { error ->
            log.w(error) { "Voting on a poll failed" }
            if (before != null && previewed != null) restoreUnlessChanged(previewed, before)
            return AppResult.Failure(error.toMessageError())
        }
        // The counts changed on the server: pull them now rather than at the next sync.
        suspendRunCatching { syncChanges(conversationId.value) }
            .onFailure { log.w(it) { "Refreshing a voted poll failed; the next sync catches up" } }
        return AppResult.Success(Unit)
    }

    /** This message with the user's poll choices set to [optionIds]; `null` for anything but a poll. */
    private fun Message.withVotes(optionIds: List<String>): Message? {
        val poll = (content as? MessageContent.Poll)?.poll ?: return null
        return copy(content = MessageContent.Poll(poll.withVotes(optionIds)))
    }

    /** Puts [original] back unless something newer than [preview] was stored meanwhile. */
    private suspend fun restoreUnlessChanged(preview: MessageEntity, original: MessageEntity) {
        transactions.write { if (messages.get(original.id) == preview) messages.upsert(listOf(original)) }
    }

    override suspend fun storedMessage(messageId: MessageId): Message? =
        messages.get(messageId.value)?.toDomain()

    override suspend fun forwardMessage(sourceMessageId: MessageId, targetConversationId: ConversationId): EmptyResult<MessageError> =
        runAction("Forwarding a message") {
            val updated = remote.forwardMessage(
                sourceMessageId = sourceMessageId.value,
                targetConversationId = targetConversationId.value,
                clientId = newClientId(),
            ).toDomain()
            storeIfPresent(updated)
        }

    override suspend fun loadStarredMessages(before: Instant?): AppResult<List<Message>, MessageError> {
        if (owner.userId.value == null) return AppResult.Failure(MessageError.SessionExpired)
        if (!network.isOnline.value) return AppResult.Failure(MessageError.Network)
        return suspendRunCatching {
            processIncomingMessages(remote.fetchStarredMessages(before?.toString(), STARRED_PAGE_SIZE))
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { error ->
                log.w(error) { "Loading starred messages failed" }
                AppResult.Failure(error.toMessageError())
            },
        )
    }

    override suspend fun searchMessages(
        conversationId: ConversationId,
        query: String,
        after: MessageCursor?,
    ): AppResult<SearchPage<Message, MessageCursor>, MessageError> {
        val term = query.trim()
        if (term.isEmpty()) return AppResult.Success(SearchPage(items = emptyList()))

        if (owner.userId.value == null) return AppResult.Failure(MessageError.SessionExpired)
        if (!network.isOnline.value) return AppResult.Failure(MessageError.Network)

        // One row more than a page: getting it means there is another page (R-PAGE-1). Nothing is
        // stored — a search is a question about the whole conversation, not a list of its own.
        return suspendRunCatching {
            val rows = remote.searchMessages(conversationId.value, term, after?.toCursorDto(), SEARCH_PAGE_SIZE + 1)
            val page = rows.take(SEARCH_PAGE_SIZE)
            SearchPage(
                items = processIncomingMessages(page),
                nextCursor = page.lastOrNull()?.let { MessageCursor(sentAt = it.createdAt, messageId = MessageId(it.id)) },
                hasMore = rows.size > page.size,
            )
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { error ->
                log.w(error) { "Searching messages failed" }
                AppResult.Failure(error.toMessageError())
            },
        )
    }

    override suspend fun unfurlLink(
        url: String,
        conversationId: ConversationId?,
    ): AppResult<LinkPreview?, MessageError> {
        val candidate = url.trim().takeIf { MessageLinks.isPreviewablePublicWebUrl(it) }
            ?: return AppResult.Success(null)
        unfurlCache.getOrMiss(candidate)?.let { hit -> return AppResult.Success(hit.value) }
        if (owner.userId.value == null) return AppResult.Failure(MessageError.SessionExpired)
        if (!network.isOnline.value) return AppResult.Failure(MessageError.Network)

        return suspendRunCatching {
            remote.unfurlLink(candidate, conversationId?.value)?.toDomain()
        }.fold(
            onSuccess = { preview ->
                unfurlCache.put(candidate, preview)
                AppResult.Success(preview)
            },
            onFailure = { error ->
                log.w(error) { "Unfurling a link on the server failed" }
                AppResult.Failure(error.toMessageError())
            },
        )
    }

    /** Runs an online-only action for the signed-in user and maps its failure. */
    private suspend fun runAction(description: String, action: suspend () -> Unit): EmptyResult<MessageError> {
        if (owner.userId.value == null) return AppResult.Failure(MessageError.SessionExpired)
        if (!network.isOnline.value) return AppResult.Failure(MessageError.Network)
        return suspendRunCatching { action() }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { error ->
                log.w(error) { "$description failed" }
                AppResult.Failure(error.toMessageError())
            },
        )
    }

    /** Maps every server-delivered row to its domain message. */
    private fun processIncomingMessages(rows: List<MessageDto>): List<Message> = rows.map { it.toDomain() }

    /**
     * Replaces the stored copy of [message]. A message that is not on the device is left alone:
     * storing it could create a gap in the stored timeline; it arrives with its page.
     */
    private suspend fun storeIfPresent(message: Message) {
        val entity = message.toEntity()
        transactions.write {
            if (messages.storedIds(listOf(entity.id)).isNotEmpty()) messages.upsert(listOf(entity))
        }
    }

    /**
     * Applies what changed in a conversation since the last sync to the stored messages (runs
     * after every refresh of its newest page). Large backlogs continue with the next refresh.
     */
    private suspend fun syncChanges(conversationId: String) {
        val currentStore = owner.userId.value?.let { userId ->
            store(userId, ConversationId(conversationId))
        } ?: return
        val cursorKey = CHANGES_CURSOR_PREFIX + conversationId
        val cursor = metadata.get(cursorKey)?.let { runCatching { Instant.parse(it) }.getOrNull() }
        // Without a cursor everything stored was just fetched: only changes from now on matter.
        var since = (cursor ?: clock.now()) - CHANGES_OVERLAP
        repeat(MAX_CHANGE_PAGES_PER_SYNC) {
            val changes = remote.fetchChanges(conversationId, since, CHANGES_PAGE_SIZE)
            val incomingRows = changes.messages.map { it.toDomain().toEntity() }
            transactions.write {
                applyChanges(currentStore, changes, incomingRows)
                metadata.put(MetadataEntity(name = cursorKey, value = changes.nextSince.toString()))
            }
            if (!changes.hasMore) return
            // Pages continue exactly where the previous one ended (no overlap needed).
            since = changes.nextSince
        }
    }

    private suspend fun applyChanges(
        store: ConversationStore,
        changes: MessageChangesDto,
        rows: List<MessageEntity>,
    ) {
        changes.clearedAt?.let { clearedAt ->
            messages.deleteSentUpTo(store.conversationId.value, clearedAt.toEpochMicros())
        }
        for (chunk in changes.removedIds.chunked(MAX_IDS_PER_STATEMENT)) messages.delete(chunk)
        if (rows.isEmpty()) return
        val stored = HashSet<String>()
        for (chunk in rows.chunked(MAX_IDS_PER_STATEMENT)) stored += messages.storedIds(chunk.map { it.id })
        // Messages not on the device are fetched whole when their page is loaded.
        val updates = rows.filter { it.id in stored }
        if (updates.isNotEmpty()) messages.upsert(updates)
    }

    private fun watch(store: ConversationStore): Flow<AppResult<MessageTimeline, MessageError>> =
        channelFlow {
            val timelineAssembler = MessageTimelineAssembler(store.userId)
            // A return to an already-open chat starts with what this repository decoded last time.
            // Room and the newest-page refresh keep running and replace it if anything changed.
            store.stored.value?.let { cached ->
                send(AppResult.Success(timelineAssembler.of(cached, store.outgoing.value)))
            }
            launch {
                combine(store.stored.filterNotNull(), store.outgoing) { list, outgoing ->
                    timelineAssembler.of(list, outgoing)
                }
                    .distinctUntilChanged()
                    .collect { timeline -> send(AppResult.Success(timeline)) }
            }
            store.pager
                .observe(changes = remote.messageChanges(store.conversationId.value), isOnline = network.isOnline, isFatal = ::isFatal)
                .decoded()
                .collect { event ->
                    when (event) {
                        is PagerEvent.Loaded -> {
                            store.stored.value = event.list
                            event.list.items.take(RECENT_UNFURL_HEAL_WINDOW).forEach { message ->
                                scheduleMessageUnfurlIfNeeded(message, suppressLinkPreview = false)
                            }
                        }
                        is PagerEvent.RefreshFailed -> send(AppResult.Failure(event.error.toMessageError()))
                    }
                }
        }.distinctUntilChanged()

    /**
     * Decodes the stored rows. Rows that did not change since the previous emission reuse their
     * decoded message (same instance: the UI can skip them).
     */
    private fun Flow<PagerEvent<MessageEntity>>.decoded(): Flow<PagerEvent<Message>> = flow {
        var known: Map<String, Pair<MessageEntity, Message>> = emptyMap()
        collect { event ->
            when (event) {
                is PagerEvent.RefreshFailed -> emit(event)
                is PagerEvent.Loaded -> {
                    val next = HashMap<String, Pair<MessageEntity, Message>>(event.list.items.size)
                    val items = event.list.items.map { row ->
                        val cached = known[row.id]?.takeIf { (entity, _) -> entity == row }?.second
                        (cached ?: row.toDomain()).also { next[row.id] = row to it }
                    }
                    known = next
                    emit(PagerEvent.Loaded(PagedList(items, event.list.hasMore, event.list.isLoaded)))
                }
            }
        }
    }

    /** Shows and resumes the messages a previous app run left unconfirmed, oldest first. */
    private suspend fun resumeOutbox(userId: String) {
        for (record in outbox.readAll()) {
            val message = record.message.copy(replyTo = record.delivery.replyTo)
            val store = store(userId, message.conversationId)
            val clientId = message.clientId
            if (clientId in store.deliveries.value) continue
            store.deliveries.update { it + (clientId to record.delivery) }
            store.outgoing.update { current -> (current + message).sortedByDescending { it.createdAt } }
            if (message.status !is OutgoingMessageStatus.Failed) deliver(store, clientId)
        }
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
                // The upload may have rewritten the plan; commit with the current one.
                commit(store, clientId, store.deliveries.value[clientId]?.plan ?: plan)
                return
            } catch (error: Exception) {
                if (error is CancellationException || attempt == MAX_COMMIT_ATTEMPTS - 1 || !error.isAttachmentMissing()) throw error
                // Storage lost a file (or an upload never finished): upload everything again.
                log.w(error) { "The server is missing an uploaded file; uploading again" }
                store.updateDelivery(clientId) { it.copy(uploadedPaths = emptySet(), committing = false) }
                persist(store, clientId)
            }
        }
    }

    /**
     * Prepares the files of [draft], showing the progress of long work (a video transcoded) as
     * [OutgoingMessageStatus.Preparing]; `null` when the message was discarded meanwhile.
     */
    private suspend fun prepare(store: ConversationStore, clientId: ClientMessageId, draft: MessageDraft): DeliveryPlan? {
        val folder = "${store.conversationId.value}/${store.userId}/${clientId.value}"
        var reported = -SEND_PROGRESS_STEP_PERCENT
        val plan = preparer.prepare(draft, remoteFolder = folder, workDirectory = scratchDirectory(store.userId, clientId)) { progress ->
            val percent = (progress * PERCENT).toInt().coerceIn(0, PERCENT)
            if (percent != reported && (percent == PERCENT || percent - reported >= SEND_PROGRESS_STEP_PERCENT)) {
                reported = percent
                store.updateOutgoing(clientId) { it.copy(status = OutgoingMessageStatus.Preparing(percent / PERCENT.toFloat())) }
            }
        }
        if (!store.updateDelivery(clientId) { it.copy(plan = plan) }) return null
        store.updateOutgoing(clientId) { it.copy(content = plan.content) }
        persist(store, clientId)
        return plan
    }

    /**
     * Uploads the files of [plan] to Storage, in order, reporting progress over all of them.
     * Files already uploaded by an earlier attempt are not uploaded again.
     */
    private suspend fun upload(
        store: ConversationStore,
        clientId: ClientMessageId,
        plan: DeliveryPlan,
    ) {
        val delivery = store.deliveries.value[clientId] ?: return
        val uploaded = delivery.uploadedPaths
        val pending = plan.uploads.filterNot { it.remotePath in uploaded }
        if (pending.isEmpty()) return

        val total = plan.uploads.sumOf { it.sizeBytes }.coerceAtLeast(1L)
        var done = plan.uploads.filter { it.remotePath in uploaded }.sumOf { it.sizeBytes }
        var reported = -SEND_PROGRESS_STEP_PERCENT
        fun report(bytes: Long) {
            val percent = (bytes * PERCENT / total).toInt().coerceIn(0, PERCENT)
            if (percent != reported && (percent == PERCENT || percent - reported >= SEND_PROGRESS_STEP_PERCENT)) {
                reported = percent
                store.updateOutgoing(clientId) { it.copy(status = OutgoingMessageStatus.Uploading(percent / PERCENT.toFloat())) }
            }
        }

        report(done)
        network.awaitOnline()
        uploadPermits.withPermit {
            for (file in pending) {
                if (!files.exists(file.localUri)) throw MessagePreparationException(MessageError.FileUnreadable)
                val before = done
                withNetworkRetry {
                    // Reopened on every attempt: an interrupted upload starts the file again.
                    files.open(file.localUri).buffered().use { opened ->
                        media.upload(file.remotePath, opened, file.sizeBytes, file.contentType) { sent -> report(before + sent) }
                    }
                }
                done += file.sizeBytes
                store.updateDelivery(clientId) { delivery ->
                    delivery.copy(uploadedPaths = delivery.uploadedPaths + file.remotePath)
                }
                persist(store, clientId)
            }
        }
        store.updateOutgoing(clientId) { it.copy(status = OutgoingMessageStatus.Sending) }
    }

    private suspend fun commit(store: ConversationStore, clientId: ClientMessageId, plan: DeliveryPlan) {
        store.sendMutex.withLock {
            // Retried inside the lock: later messages wait, so the order survives connection losses.
            val stored = withNetworkRetry {
                val recorded = store.deliveries.value[clientId] ?: return
                if (!store.updateDelivery(clientId) { it.copy(committing = true) }) return
                if (!persistDurably(store, clientId)) {
                    fail(store, clientId, MessageError.Unknown)
                    return
                }
                // A poll is stored by `create_poll`; every other message by `send_message`.
                if (plan.poll != null) {
                    remote.createPoll(store.conversationId.value, clientId.value, plan.poll)
                } else {
                    remote.sendMessage(store.conversationId.value, clientId.value, plan.request)
                }
            }
            val confirmation = store.deliveries.value[clientId]
            if (confirmation == null || !stored.confirmsDelivery(
                    conversationId = store.conversationId.value,
                    senderId = store.userId,
                    clientMessageId = clientId.value,
                    kind = plan.request.kind,
                    delivery = confirmation,
                )
            ) {
                // An idempotent RPC may return an earlier row for this client id. Do not discard
                // the outbox or show that row as this attempt's confirmed message.
                fail(store, clientId, MessageError.Unknown)
                return
            }
            // Stored first: the timeline never shows the message twice or not at all.
            val storedDomain = stored.toDomain()
            // A send RPC returns `messages`, not `message_details.reply_to`. Keep the quote while
            // the first page/changes fetch has not yet produced its server-side preview. The reply
            // id was checked in confirmsDelivery before this local fallback can be used.
            val withReply = if (storedDomain.replyTo == null) {
                storedDomain.copy(replyTo = confirmation.replyTo)
            } else storedDomain
            val outgoingPreview = store.outgoing.value.firstOrNull { it.clientId == clientId }?.linkPreview
            if (plan.request.suppressLinkPreview) {
                attemptedUnfurlMessageIds.update { it + storedDomain.id.value }
            }
            val mergedLocal = if (
                withReply.linkPreview == null &&
                !plan.request.suppressLinkPreview &&
                outgoingPreview != null
            ) {
                withReply.copy(linkPreview = outgoingPreview)
            } else {
                withReply
            }
            store.pager.insert(listOf(mergedLocal.toEntity()))
            store.outgoing.update { current -> current.filterNot { it.clientId == clientId } }
            store.deliveries.update { it - clientId }
            outbox.remove(store.userId, store.conversationId, clientId)
            scheduleMessageUnfurlIfNeeded(
                message = storedDomain,
                suppressLinkPreview = plan.request.suppressLinkPreview,
                optimisticFallback = outgoingPreview,
            )
        }
        withContext(NonCancellable) { deleteScratchFiles(store.userId, clientId, plan) }
    }

    /**
     * When a newly committed or edited text message carries a previewable URL whose server unfurl
     * has not yet populated `link_preview` (for example before `pg_net` finishes or in environments
     * without webhook secrets), nudges `unfurl-link` in the background and stores the result.
     *
     */
    private fun scheduleMessageUnfurlIfNeeded(
        message: Message,
        suppressLinkPreview: Boolean,
        optimisticFallback: LinkPreview? = null,
    ) {
        if (suppressLinkPreview || message.linkPreview != null) return
        val textContent = message.content as? MessageContent.Text ?: return
        if (MessageLinks.firstPreviewableUrl(textContent.body) == null) return
        var claimed = false
        attemptedUnfurlMessageIds.update { current ->
            if (message.id.value in current) {
                current
            } else {
                claimed = true
                current + message.id.value
            }
        }
        if (!claimed) return

        applicationScope.launch {
            delay(CLIENT_UNFURL_FALLBACK_DELAY)
            if (!network.isOnline.value) return@launch
            val preCheck = messages.get(message.id.value)?.toDomain()?.linkPreview
            if (preCheck != null && preCheck != optimisticFallback) return@launch
            backgroundUnfurlPermits.withPermit {
                val underPermit = messages.get(message.id.value)?.toDomain()?.linkPreview
                if (underPermit != null && underPermit != optimisticFallback) return@withPermit
                suspendRunCatching {
                    remote.unfurlMessageLink(message.id.value)?.toDomain()
                }.onSuccess { resolved ->
                    if (resolved != null) {
                        transactions.write {
                            val fresh = messages.get(message.id.value)?.toDomain() ?: return@write
                            val canReplace = fresh.linkPreview == null || fresh.linkPreview == optimisticFallback
                            if (fresh.content == message.content && canReplace) {
                                messages.upsert(listOf(fresh.copy(linkPreview = resolved).toEntity()))
                            }
                        }
                    }
                }.onFailure { error ->
                    log.w(error) { "Background link unfurl trigger failed" }
                }
            }
        }
    }

    /**
     * Runs [block] once the device is online, again after every network failure (with backoff,
     * waiting for the connection each time). Other failures are thrown.
     */
    private suspend inline fun <T> withNetworkRetry(block: suspend () -> T): T {
        var attempt = 0
        while (true) {
            network.awaitOnline()
            try {
                return block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (error.toMessageError() != MessageError.Network) throw error
                log.w(error) { "No connection to the server; retrying" }
                delay(retryDelay(attempt++))
            }
        }
    }

    private fun fail(store: ConversationStore, clientId: ClientMessageId, error: MessageError) {
        store.updateDelivery(clientId) { it.copy(committing = false) }
        store.updateOutgoing(clientId) { it.copy(status = OutgoingMessageStatus.Failed(error)) }
        persist(store, clientId)
        if (ScratchFiles.decide(ScratchOutcome.Failed(retryable = isRetryableAfterFailure(error))) == ScratchDisposition.Delete) {
            applicationScope.launch { discardScratch(store.userId, listOf(clientId)) }
        }
    }

    /** Waits until the current delivery state is durable in the outbox. */
    private suspend fun persistDurably(store: ConversationStore, clientId: ClientMessageId): Boolean {
        val delivery = store.deliveries.value[clientId] ?: return false
        val message = store.outgoing.value.firstOrNull { it.clientId == clientId } ?: return false
        return outbox.saveDurably(store.userId, OutboxRecord(message, delivery))
    }

    /** Mirrors the current state of [clientId] into the outbox. */
    private fun persist(store: ConversationStore, clientId: ClientMessageId) {
        val delivery = store.deliveries.value[clientId] ?: return
        val message = store.outgoing.value.firstOrNull { it.clientId == clientId } ?: return
        outbox.save(store.userId, OutboxRecord(message, delivery))
    }

    /** Removes what a discarded message left behind. Best effort: failures are only logged. */
    private suspend fun cleanUp(ownerId: String, clientId: ClientMessageId, delivery: Delivery) {
        delivery.plan?.let { deleteScratchFiles(ownerId, clientId, it) } ?: run {
            files.delete(scratchDirectory(ownerId, clientId))
            (delivery.draft as? MessageDraft.VoiceNote)?.let { files.delete(it.recording.file.uri) }
        }
        if (delivery.uploadedPaths.isNotEmpty()) {
            suspendRunCatching { media.delete(delivery.uploadedPaths.toList()) }
                .onFailure { log.w(it) { "Deleting the files of a discarded message failed" } }
        }
    }

    private suspend fun deleteScratchFiles(ownerId: String, clientId: ClientMessageId, plan: DeliveryPlan) {
        for (path in plan.scratchFiles + scratchDirectory(ownerId, clientId)) {
            suspendRunCatching { files.delete(path) }.onFailure { log.w(it) { "Deleting a temporary file failed" } }
        }
    }

    /** The work directory of [clientId], bound to the owner that created it (P01-020). */
    private fun scratchDirectory(ownerId: String, clientId: ClientMessageId): String =
        ScratchFiles.directoryFor(files.outboxRoot(), ownerId, clientId.value)

    /** Deletes the work directories of [clientIds] for [ownerId]; used when a job is cancelled rather than discarded (P01-021). */
    private suspend fun discardScratch(ownerId: String, clientIds: Collection<ClientMessageId>) {
        for (clientId in clientIds) {
            suspendRunCatching { files.delete(scratchDirectory(ownerId, clientId)) }
                .onFailure { log.w(it) { "Deleting the work directory of a cancelled send failed" } }
        }
    }

    /**
     * Deletes work directories that no live delivery claims and that are older than the retry window (P01-022).
     *
     * A failed send keeps its scratch on purpose: the prepared object in it is what makes the retry cheap instead of a second transcode. This is the other
     * half of that decision — a directory nobody retried and nobody discarded does not get to hold plaintext for ever.
     */
    private suspend fun sweepOrphanedScratch() {
        val ownerId = owner.userId.value ?: return
        val claimed = stores.value.values.flatMapTo(mutableSetOf<String>()) { store -> store.deliveries.value.keys.map { it.value } }
        val ownerDirectory = ScratchFiles.ownerDirectory(files.outboxRoot(), ownerId)
        val entries = suspendRunCatching { files.entries(ownerDirectory, recursive = true) }.getOrNull() ?: return
        val stale = ScratchFiles.staleDirectories(ownerDirectory, entries, claimed, clock.now().toEpochMilliseconds())
        for (path in stale) {
            suspendRunCatching { files.delete(path) }.onFailure { log.w(it) { "Deleting an orphaned work directory failed" } }
        }
        if (stale.isNotEmpty()) log.i { "Deleted ${stale.size} orphaned work ${if (stale.size == 1) "directory" else "directories"}" }
    }

    /**
     * Errors a retry can change without the user doing anything: the network, the session, or something we could not classify. Everything else is a
     * decision — too large, unreadable, the key changed mid-send — and keeping its plaintext would only hold on to a message that cannot go.
     */
    private fun isRetryableAfterFailure(error: MessageError): Boolean = when (error) {
        MessageError.Network,
        MessageError.SessionExpired,
        MessageError.Unknown,
        -> true
        else -> false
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
        val userId = owner.userId.value ?: return null
        return stores.value[storeKey(userId, conversationId)]
    }

    private fun storeKey(userId: String, conversationId: ConversationId): String = "$userId/${conversationId.value}"

    private fun isFatal(error: Throwable): Boolean {
        val reason = error.toMessageError()
        return reason == MessageError.ConversationNotFound || reason == MessageError.SessionExpired
    }

    internal companion object {
        /** Page size of `get_messages` (PROJECT_RULES §8.4: 30–50). */
        const val PAGE_SIZE: Int = 50

        /** Messages kept on the device per conversation while it is not open. */
        const val MAX_STORED: Int = 1_000

        const val LIST_KEY_PREFIX: String = "messages:"

        /** Metadata key prefix of the change-sync cursor of a conversation. */
        const val CHANGES_CURSOR_PREFIX: String = "message_changes:"

        /** Metadata key prefix of the signed-in user's recent reactions. */
        const val RECENT_REACTIONS_PREFIX: String = "recent_reactions:"

        /** Changes read per `get_message_changes` call. */
        const val CHANGES_PAGE_SIZE: Int = 200

        /** Each sync is stepped back this far, so changes committed late by slow transactions are seen. */
        val CHANGES_OVERLAP: Duration = 10.seconds

        private const val MAX_CHANGE_PAGES_PER_SYNC = 5

        /** `delete_messages_for_me` takes at most this many ids per call. */
        private const val MAX_IDS_PER_DELETE = 100
        private const val STARRED_PAGE_SIZE = 30

        /** A search shows the first matches quickly; more of them come page by page. */
        private const val SEARCH_PAGE_SIZE = 30

        /** SQLite limits the number of bound parameters per statement. */
        private const val MAX_IDS_PER_STATEMENT = 500

        /** Messages uploading files at the same time (all conversations). */
        const val MAX_PARALLEL_UPLOADS: Int = 2

        /** Session LRU capacity for composer URL unfurls. */
        private const val MAX_CACHED_LINK_PREVIEWS = 128

        /** Concurrent client-side `unfurl-link` message nudges. */
        private const val MAX_BACKGROUND_UNFURLS = 2
        private const val RECENT_UNFURL_HEAL_WINDOW = 5
        private val CLIENT_UNFURL_FALLBACK_DELAY: Duration = 2.seconds

        /** One normal attempt plus one after re-uploading files the server reported missing. */
        private const val MAX_COMMIT_ATTEMPTS = 2
        private const val PERCENT = 100

        /**
         * Persisted send progress is not a bubble-local ring: every update travels through the
         * whole timeline pipeline (reopen, row mapping, UI state). A 1% step rebuilds
         * every loaded row about 100 times per file (F10). Coalesce to coarse steps instead;
         * the first and the last frame always land, so the ring never stalls below 100%.
         */
        private const val SEND_PROGRESS_STEP_PERCENT = 5
    }
}

/** Reuses the confirmed-id index while the stored message window keeps the same identity. */
internal class MessageTimelineAssembler(private val viewerId: String) {
    private var indexedMessages: List<Message>? = null
    private var hasConfirmedIds = false
    private var confirmedIds: Set<ClientMessageId> = emptySet()

    /** Builds one renderable frame, scanning stored rows only when their list changes. */
    fun of(
        stored: PagedList<Message>,
        outgoing: List<OutgoingMessage>,
    ): MessageTimeline {
        if (stored.items !== indexedMessages) {
            indexedMessages = stored.items
            hasConfirmedIds = false
            confirmedIds = emptySet()
        }
        if (outgoing.isNotEmpty() && !hasConfirmedIds) {
            confirmedIds = confirmedStoredClientIds(viewerId, stored.items)
            hasConfirmedIds = true
        }
        return timelineOf(viewerId, stored, outgoing, confirmedIds)
    }
}

/** Joins the stored messages and the unconfirmed ones into what the user sees. */
internal fun timelineOf(
    viewerId: String,
    stored: PagedList<Message>,
    outgoing: List<OutgoingMessage>,
): MessageTimeline =
    timelineOf(
        viewerId = viewerId,
        stored = stored,
        outgoing = outgoing,
        confirmedIds = if (outgoing.isEmpty()) emptySet() else confirmedStoredClientIds(viewerId, stored.items),
    )

private fun timelineOf(
    viewerId: String,
    stored: PagedList<Message>,
    outgoing: List<OutgoingMessage>,
    confirmedIds: Set<ClientMessageId>,
): MessageTimeline {
    // A stored row with the same client id supersedes the unconfirmed copy.
    val visibleOutgoing = outgoing.filter { it.clientId !in confirmedIds }
    return MessageTimeline(
        viewerId = UserId(viewerId),
        messages = stored.items,
        outgoing = visibleOutgoing,
        hasOlderMessages = stored.hasMore,
        isLoaded = stored.isLoaded,
    )
}

private fun confirmedStoredClientIds(viewerId: String, messages: List<Message>): Set<ClientMessageId> =
    HashSet<ClientMessageId>().also { confirmed ->
        for (message in messages) if (message.senderId.value == viewerId) confirmed += message.clientId
    }
