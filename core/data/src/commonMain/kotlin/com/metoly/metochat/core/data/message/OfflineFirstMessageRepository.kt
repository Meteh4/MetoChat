@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.common.LruCache
import com.metoly.metochat.core.data.common.retryDelay
import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.data.e2ee.GroupEncryptionGate
import com.metoly.metochat.core.data.e2ee.GroupMessageCipherSession
import com.metoly.metochat.core.data.e2ee.GroupSendMode
import com.metoly.metochat.core.data.e2ee.GroupMessageSeal
import com.metoly.metochat.core.data.e2ee.GroupPollBallot
import com.metoly.metochat.core.data.e2ee.MlsApplicationMessages
import com.metoly.metochat.core.data.e2ee.MlsEpochRotationOutcome
import com.metoly.metochat.core.data.e2ee.MlsMediaContent
import com.metoly.metochat.core.data.e2ee.MlsPollContent
import com.metoly.metochat.core.data.e2ee.MlsRoutingGate
import com.metoly.metochat.core.data.e2ee.MlsRoutingMode
import com.metoly.metochat.core.data.e2ee.MlsTextSendOutcome
import com.metoly.metochat.core.data.connectivity.awaitOnline
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.local.toEpochMicros
import com.metoly.metochat.core.data.media.LocalFileStore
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
import com.metoly.metochat.core.domain.message.AuthenticatedPollVote
import com.metoly.metochat.core.domain.message.EncryptedPollBallotCodec
import com.metoly.metochat.core.domain.message.PollBallotContext
import com.metoly.metochat.core.domain.message.tallyEncryptedPoll
import com.metoly.metochat.core.domain.message.MessageActionPolicy
import com.metoly.metochat.core.domain.message.MessageLinks
import com.metoly.metochat.core.domain.message.repository.DirectMessageParticipants
import com.metoly.metochat.core.domain.message.repository.LocalChatExportError
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.domain.message.repository.MlsDeviceIdentity
import com.metoly.metochat.core.domain.message.repository.MlsDeviceSyncResult
import com.metoly.metochat.core.domain.message.repository.MlsEpochUpdateResult
import com.metoly.metochat.core.domain.message.repository.MlsReadBoundary
import com.metoly.metochat.core.domain.message.withVotes
import com.metoly.metochat.core.domain.validation.MessageDraftValidator
import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.LinkPreview
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageCursor
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.model.message.kind
import com.metoly.metochat.core.model.message.MessageReaction
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.message.OutgoingMessage
import com.metoly.metochat.core.model.message.OutgoingMessageStatus
import com.metoly.metochat.core.model.message.ReplyPreview
import com.metoly.metochat.core.model.message.SealedContent
import com.metoly.metochat.core.model.message.StickerArt
import com.metoly.metochat.core.model.message.isSealableEndToEnd
import com.metoly.metochat.core.model.message.withEditedText
import com.metoly.metochat.core.model.media.FileKey
import com.metoly.metochat.core.model.media.MlsMediaPath
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.model.paging.SearchPage
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.EncryptedMessage
import com.metoly.metochat.core.data.e2ee.E2eeKeyManager
import com.metoly.metochat.core.data.media.EncryptedFiles
import com.metoly.metochat.core.data.media.MlsMediaCache
import com.metoly.metochat.core.network.LegacyContentDisabledException
import com.metoly.metochat.core.network.media.MediaRemoteDataSource
import com.metoly.metochat.core.network.message.MessageRemoteDataSource
import com.metoly.metochat.core.network.message.dto.SendEncryptedMessageRequestDto
import com.metoly.metochat.core.network.message.dto.SendGroupEncryptedMessageRequestDto
import com.metoly.metochat.core.network.message.dto.MessageChangesDto
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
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
@OptIn(ExperimentalCoroutinesApi::class)
internal class OfflineFirstMessageRepository(
    private val remote: MessageRemoteDataSource,
    private val media: MediaRemoteDataSource,
    private val crypto: CryptoPlatform,
    private val e2ee: E2eeKeyManager,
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
    /** Group sealing (ADR 0057); `null` keeps every group on its legacy path. */
    private val groupSession: GroupMessageCipherSession? = null,
    /** Server rollout switch for groups (ADR 0057); `null` keeps every group on its legacy path. */
    private val groupGate: GroupEncryptionGate? = null,
    /** The MLS-from-birth status is checked before EVERY legacy send or upload. */
    private val mlsRouting: MlsRoutingGate,
    private val mlsMessages: MlsApplicationMessages? = null,
    private val newClientId: () -> String = { Uuid.random().toString() },
    private val cryptoDispatcher: CoroutineDispatcher = Dispatchers.Default,
    /** Pre-cutover fake-remote unit fixtures only. Shipped DI never opts in; the real network and
     * server reject legacy content even if a caller mistakenly constructs this repository so. */
    private val legacyWriteFixturesEnabled: Boolean = false,
) : MessageRepository {

    private inner class ConversationStore(val userId: String, val conversationId: ConversationId) {

        /** Unconfirmed messages, newest first. */
        val outgoing = MutableStateFlow<List<OutgoingMessage>>(emptyList())
        val ballotRefresh = MutableStateFlow(0)

        /** Last decoded device window, replayed immediately when this chat is opened again. */
        val stored = MutableStateFlow<PagedList<Message>?>(null)

        /** Fair (FIFO) lock: one `send_message` at a time keeps the user's order on the server. */
        val sendMutex = Mutex()

        /** The exact legacy sealed RPC payload lives in each [Delivery], including restarts. */
        val deliveries = MutableStateFlow<Map<ClientMessageId, Delivery>>(emptyMap())
        /** New drafts stay ONLY in memory until the routing RPC proves this chat is legacy.
         * Native MLS instead commits its own encrypted outbox; a Room plaintext draft cannot
         * cross the MLS routing boundary even briefly. */
        val localOnly = MutableStateFlow<Set<ClientMessageId>>(emptySet())
        /** A legacy Room ID must never be retargeted as a brand-new native MLS send, even when
         * its plaintext draft has been removed and the user taps Retry. */
        val retiredLegacyIds = MutableStateFlow<Set<ClientMessageId>>(emptySet())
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
            local = StoredMessages(userId, conversationId.value),
            pagingStates = pagingStates,
            transactions = transactions,
            keyOf = MessageEntity::timeKey,
            idOf = MessageEntity::id,
            order = NewestFirst,
            keySerializer = TimeKey.serializer(),
            applicationScope = applicationScope,
            onRefreshed = { syncChanges(conversationId.value) },
        ) { before, limit ->
            requireLegacyRead(userId, conversationId.value)
            val rows = remote.fetchMessages(conversationId.value, before?.toMessageCursor(), limit)
            requireLegacyRead(userId, conversationId.value)
            rows.map { it.toDomain().toEntity() }
        }
    }

    private inner class StoredMessages(
        private val userId: String, private val conversationId: String,
    ) : PagedLocalSource<MessageEntity, TimeKey> {
        override fun observeFirst(limit: Int): Flow<List<MessageEntity>> = messages.observeNewest(conversationId, limit)

        override suspend fun storedKeys(): List<StoredKey<TimeKey>> = messages.sortKeys(conversationId).map { it.toStoredKey() }

        override suspend fun upsert(items: List<MessageEntity>) {
            requireLegacyRead(userId, conversationId)
            if (items.isNotEmpty()) messages.upsert(items)
        }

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

    /** The forward whose attempt failed, so that its retry asks for the same message again. */
    private val pendingForward = MutableStateFlow<PendingForward?>(null)

    /** Serializes updates to the account's device-local recent reaction list. */
    private val recentReactionsMutex = Mutex()
    private val recentReactionsVersion = MutableStateFlow(0)

    init {
        applicationScope.launch {
            var resumedFor: String? = null
            var previousCacheOwner: String? = null
            owner.userId.collect { userId ->
                if (previousCacheOwner != null && previousCacheOwner != userId) {
                    suspendRunCatching { files.delete(MlsMediaCache.root(files)) }
                        .onFailure { log.w(it) { "Clearing MLS media cache on account change failed" } }
                }
                previousCacheOwner = userId
                // Nothing of a previous user survives a sign-out or an account switch.
                val dropped = stores.getAndUpdate { current -> current.filterValues { it.userId == userId } }
                    .values.filter { it.userId != userId }
                for (store in dropped) {
                    store.jobs.value.values.forEach { it.cancel() }
                    // MLS drafts never enter Room. Clear their plaintext cache copies when the
                    // account changes; a committed native wire needs only remote ciphertext.
                    for (clientId in store.localOnly.value) {
                        suspendRunCatching {
                            files.delete(files.child(files.downloadsDirectory(), "mls-${clientId.value}"))
                        }.onFailure { log.w(it) { "Clearing an MLS media scratch directory failed" } }
                    }
                }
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
        val protectedMessages = mlsMessages
        if (protectedMessages != null) applicationScope.launch {
            combine(owner.userId, network.isOnline) { userId, online -> userId?.takeIf { online } }
                .distinctUntilChanged().filterNotNull().collect { userId ->
                    if (owner.userId.value == userId) {
                        suspendRunCatching { protectedMessages.resumePending() }
                            .onFailure { log.e(it) { "Resuming the protected MLS outbox failed" } }
                    }
                }
        }
    }

    override fun observeMessages(conversationId: ConversationId): Flow<AppResult<MessageTimeline, MessageError>> =
        owner.userId.flatMapLatest { userId ->
            if (userId == null) emptyFlow() else {
                val currentStore = store(userId, conversationId)
                // Re-evaluate on reconnect/Realtime so an offline unknown view switches to MLS
                // when the server becomes reachable. An unknown route is never permission to SEND
                // through the legacy transport; only already-stored legacy history can be read.
                combine(network.isOnline, remote.messageChanges(conversationId.value).onStart { emit(Unit) }) { _, _ -> Unit }
                    .mapLatest { mlsMode(conversationId.value) }
                    .distinctUntilChanged()
                    .flatMapLatest { mode ->
                        if (mode == MlsRoutingMode.MlsOnly) {
                            val native = mlsMessages
                            if (native == null) {
                                currentStore.outgoing.map { outgoing ->
                                    AppResult.Success(MessageTimeline(UserId(userId), outgoing = outgoing, isLoaded = true))
                                }
                            } else {
                                combine(
                                    native.observe(conversationId, remote.messageChanges(conversationId.value), network.isOnline),
                                    currentStore.outgoing,
                                ) { result, outgoing ->
                                    when (result) {
                                        is AppResult.Success -> {
                                            val known = result.data.messages.mapTo(mutableSetOf()) { it.clientId }
                                            AppResult.Success(result.data.copy(outgoing = outgoing.filter { item ->
                                                item.clientId !in known ||
                                                    (item.status as? OutgoingMessageStatus.Failed)?.error == MessageError.ConfirmationUnknown
                                            }))
                                        }
                                        is AppResult.Failure -> result
                                    }
                                }
                            }
                        } else if (mode == MlsRoutingMode.Unavailable) {
                            // A failed routing query is NOT evidence that old Room or remote
                            // plaintext belongs to a legacy chat. Keep composer failure status,
                            // but never start the legacy pager or display cached message bodies.
                            currentStore.outgoing.map { outgoing ->
                                AppResult.Success(MessageTimeline(UserId(userId), outgoing = outgoing, isLoaded = true))
                            }
                        } else {
                            // A ballot is not a message row. Only an explicitly legacy-routed
                            // chat may read the older Room/remote transport.
                            combine(watch(currentStore), remote.messageChanges(conversationId.value).onStart { emit(Unit) },
                                currentStore.ballotRefresh, network.isOnline) { result, _, _, _ -> result }
                                .mapLatest { result ->
                                    when (result) {
                                        is AppResult.Success -> if (result.data.messages.none { it.content is MessageContent.Encrypted }) {
                                            result
                                        } else {
                                            AppResult.Success(withContext(cryptoDispatcher) {
                                                openEncryptedPolls(conversationId, userId, result.data)
                                            })
                                        }
                                        is AppResult.Failure -> result
                                    }
                                }
                        }
                    }
            }
        }

    /**
     * Opens the poll content of a timeline in memory; all stored message rows stay ciphertext.
     *
     * A group poll is sealed with its group key, so it is opened, voted and counted in its own pass;
     * a direct poll keeps the pinned-peer-key path. Neither pass ever looks at the other's rows.
     */
    private suspend fun openEncryptedPolls(conversationId: ConversationId, viewerId: String, timeline: MessageTimeline): MessageTimeline =
        openGroupPolls(conversationId, viewerId, openDirectEncryptedPolls(conversationId, viewerId, timeline))

    /** The direct-chat pass: a poll sealed for the conversation's pinned peer key. */
    private suspend fun openDirectEncryptedPolls(conversationId: ConversationId, viewerId: String, timeline: MessageTimeline): MessageTimeline {
        val encrypted = timeline.messages.filter { message ->
            val content = message.content as? MessageContent.Encrypted
            content != null && content.groupEpoch == null && (content.kindHint == null || content.kindHint == MessageKind.Poll)
        }
        if (encrypted.isEmpty()) return timeline
        val peerId = e2ee.peerIdOf(conversationId) ?: return timeline
        val peerKey = e2ee.peerKeys(conversationId).singleOrNull() ?: return timeline
        val ownKey = crypto.identityOrNull()?.publicKey ?: return timeline
        val pollMessages = encrypted.mapNotNull { message ->
            val authorKey = when (message.senderId.value) {
                viewerId -> ownKey
                peerId -> peerKey
                else -> return@mapNotNull null
            }
            val poll = openEncryptedPoll(message, authorKey, expectedSelfCopy = message.senderId.value == viewerId)
                ?: return@mapNotNull null
            message to poll.copy(votesAvailable = false, options = poll.options.map { it.copy(votes = 0, selected = false) })
        }
        if (pollMessages.isEmpty()) return timeline
        val pollIds = pollMessages.map { it.first.id.value }.toSet()
        val ballotRows = if (network.isOnline.value) suspendRunCatching {
            pollIds.toList().chunked(100).flatMap { remote.fetchEncryptedPollBallots(conversationId.value, it) }
        }.getOrNull() else null
        val codec = EncryptedPollBallotCodec(crypto)
        val participants = setOf(viewerId, peerId)
        val opened = pollMessages.associate { (message, poll) ->
            val rows = ballotRows?.filter { it.messageId == message.id.value }
            val ballots = mutableListOf<AuthenticatedPollVote>()
            var valid = rows != null
            rows?.forEach { row ->
                val key = when (row.voterId) { viewerId -> ownKey; peerId -> peerKey; else -> null }
                val ballot = key?.let {
                    codec.open(EncryptedMessage(row.ciphertext, row.nonce, row.senderKeyId),
                        PollBallotContext(conversationId.value, message.id.value, row.voterId), it)
                }
                if (ballot == null) valid = false else ballots += ballot
            }
            val result = if (valid && ballots.map { it.voterId }.distinct().size == ballots.size) {
                tallyEncryptedPoll(poll, ballots, participants, viewerId)?.copy(votesAvailable = true)
            } else null
            message.id.value to MessageContent.Poll(result ?: poll)
        }
        return timeline.copy(messages = timeline.messages.map { message ->
            opened[message.id.value]?.let { message.copy(content = it) } ?: message
        })
    }

    /**
     * The group pass: opens each sealed group poll, then counts its ballots locally.
     *
     * A ballot is sealed with the voter's own epoch key and signed by their device, so opening one
     * needs the sender key this device already holds for messages. Membership comes from the server
     * because a tally is only meaningful over the people who are in the group now: a ballot from
     * somebody who has been removed is not counted, and nothing is shown when the member list cannot
     * be read.
     */
    private suspend fun openGroupPolls(
        conversationId: ConversationId,
        viewerId: String,
        timeline: MessageTimeline,
    ): MessageTimeline {
        val session = groupSession ?: return timeline
        val groupId = conversationId.value
        val candidates = timeline.messages.filter { message ->
            val content = message.content as? MessageContent.Encrypted
            content != null && content.groupEpoch != null &&
                (content.kindHint == null || content.kindHint == MessageKind.Poll)
        }
        if (candidates.isEmpty()) return timeline
        val participants = session.members(groupId) ?: return timeline
        if (viewerId !in participants) return timeline
        val polls = candidates.mapNotNull { message ->
            val poll = (openGroupContent(message) as? MessageContent.Poll)?.poll ?: return@mapNotNull null
            message to poll.copy(
                votesAvailable = false,
                options = poll.options.map { option -> option.copy(votes = 0, selected = false) },
            )
        }
        if (polls.isEmpty()) return timeline
        val pollIds = polls.map { it.first.id.value }.toSet()
        val rows = if (network.isOnline.value) suspendRunCatching {
            pollIds.toList().chunked(100).flatMap { remote.fetchEncryptedPollBallots(groupId, it) }
        }.getOrNull() else null
        val opened = polls.associate { (message, poll) ->
            val ballots = mutableListOf<AuthenticatedPollVote>()
            var valid = rows != null
            rows?.filter { it.messageId == message.id.value }?.forEach { row ->
                val epoch = row.groupEpoch?.toLong()?.takeIf { it > 0 }
                val signature = row.signature
                val options = if (epoch != null && signature != null) {
                    session.open(
                        groupId = groupId,
                        epoch = epoch,
                        senderId = row.voterId,
                        clientId = GroupPollBallot.clientId(message.id.value),
                        ciphertext = row.ciphertext,
                        nonce = row.nonce,
                        signature = signature,
                    )?.let { plaintext -> GroupPollBallot.decode(plaintext, message.id.value, row.voterId) }
                } else {
                    null
                }
                if (options == null) valid = false else ballots += AuthenticatedPollVote(row.voterId, options)
            }
            val result = if (valid && ballots.map { it.voterId }.distinct().size == ballots.size) {
                tallyEncryptedPoll(poll, ballots, participants, viewerId)?.copy(votesAvailable = true)
            } else {
                null
            }
            message.id.value to MessageContent.Poll(result ?: poll)
        }
        return timeline.copy(messages = timeline.messages.map { message ->
            opened[message.id.value]?.let { content -> message.copy(content = content) } ?: message
        })
    }

    /** Opens a poll only if the row's author matches the authenticated ciphertext key. */
    private fun openEncryptedPoll(
        message: Message,
        expectedAuthorKey: String,
        expectedSelfCopy: Boolean,
    ): com.metoly.metochat.core.model.message.MessagePoll? {
        val content = message.content as? MessageContent.Encrypted ?: return null
        return runCatching {
            if (content.senderKeyId.isBlank() || crypto.fingerprintOf(expectedAuthorKey) != content.senderKeyId) return null
            val plain = crypto.decryptSession(
                EncryptedMessage(content.ciphertext, content.nonce, content.senderKeyId),
                expectedSenderKeys = listOf(expectedAuthorKey),
                expectedSelfCopy = expectedSelfCopy,
            )
            val opened = SealedContent.open(plain, SealedContent.Context(message.conversationId.value, message.clientId.value))
            ((opened as? SealedContent.Opened.Content)?.content as? MessageContent.Poll)?.poll
        }.getOrNull()
    }

    override suspend fun loadOlderMessages(conversationId: ConversationId): EmptyResult<MessageError> {
        val userId = owner.userId.value ?: return AppResult.Failure(MessageError.SessionExpired)
        val mode = mlsMode(conversationId.value)
        if (mode == MlsRoutingMode.MlsOnly) return mlsMessages?.loadOlder(conversationId.value)
            ?: AppResult.Failure(MessageError.EncryptionFailed)
        if (mode == MlsRoutingMode.Unavailable) return AppResult.Failure(MessageError.EncryptionFailed)
        return suspendRunCatching { store(userId, conversationId).pager.loadMore(network.isOnline.value) }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { error ->
                log.w(error) { "Loading older messages failed" }
                AppResult.Failure(error.toMessageError())
            },
        )
    }

    override fun sendMessage(conversationId: ConversationId, draft: MessageDraft, replyTo: ReplyPreview?): Boolean {
        val userId = owner.userId.value
        if (userId == null) {
            log.w { "Message not queued: nobody is signed in" }
            return false
        }
        return enqueueForOwner(userId, conversationId, ClientMessageId(newClientId()), draft, replyTo)
    }

    override suspend fun queueMlsNotificationReply(
        conversationId: ConversationId, ownerId: UserId, text: String,
    ): EmptyResult<MessageError> {
        val userId = owner.userId.value ?: return AppResult.Failure(MessageError.SessionExpired)
        if (ownerId.value != userId) return AppResult.Failure(MessageError.SessionExpired)
        val draft = MessageDraftValidator.normalize(MessageDraft.Text(text)) as MessageDraft.Text
        MessageDraftValidator.validate(draft)?.let { return AppResult.Failure(it) }
        val native = mlsMessages ?: return AppResult.Failure(MessageError.EncryptionFailed)
        // A stale PendingIntent, unavailable vault or unknown/legacy route is never permission to
        // queue notification text into Room. On the MLS path it stays in memory until native
        // preparation has atomically sealed it in the protected outbox.
        val allowed = suspendRunCatching {
            mlsMode(conversationId.value) == MlsRoutingMode.MlsOnly &&
                native.localGroupStatus(conversationId.value) == true
        }.getOrDefault(false)
        if (!allowed) return AppResult.Failure(MessageError.EncryptionFailed)
        if (owner.userId.value != userId) return AppResult.Failure(MessageError.SessionExpired)
        return if (enqueueForOwner(userId, conversationId, ClientMessageId(newClientId()),
                draft, replyTo = null, requireMls = true)
        ) AppResult.Success(Unit) else AppResult.Failure(MessageError.SessionExpired)
    }

    /** A media forward has already authenticated its source and captured [userId] before its
     * download. Never re-read the CURRENT owner to queue that plaintext under another account. */
    private fun enqueueForOwner(
        userId: String, conversationId: ConversationId, clientId: ClientMessageId,
        draft: MessageDraft, replyTo: ReplyPreview?, requireMls: Boolean = false,
    ): Boolean {
        if (owner.userId.value != userId) return false
        val store = store(userId, conversationId)
        if (owner.userId.value != userId) return false
        val plan = preparer.planWithoutFiles(draft)
        val textDraft = draft as? MessageDraft.Text
        val optimisticPreview = textDraft
            ?.takeUnless { it.suppressLinkPreview }
            ?.linkPreview
            ?.let(MessageLinks::sanitizePreview)

        // Shown optimistically as composed; an E2EE conversation is sealed at commit time
        // (ADR 0048), where the peer key can be read — and never sent in the clear.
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
        store.localOnly.update { it + clientId }
        store.deliveries.update { it + (clientId to Delivery(
            draft = draft, plan = plan, replyTo = replyTo, requireMls = requireMls,
        )) }
        store.outgoing.update { listOf(message) + it }
        // Routing is a suspend RPC. Do not persist the user's plaintext in the legacy Room
        // JSON outbox until the server has *positively* identified this as a legacy chat.
        // MLS messages instead enter a separately encrypted native transactional outbox.
        deliver(store, clientId)
        return true
    }

    /**
     * Seals [content] — the whole message, not only its text — for the peer key the conversation
     * is pinned to (ADR 0048).
     *
     * `null` when this content cannot be sealed end to end ([isSealableEndToEnd] — for example,
     * a file uploaded in the clear), when there is no peer key,
     * or when sealing fails: the caller then fails the message instead of sending it in the clear.
     */
    private fun seal(
        content: MessageContent,
        peerKey: String?,
        conversationId: ConversationId,
        clientId: ClientMessageId,
    ): MessageContent.Encrypted? {
        if (!content.isSealableEndToEnd) return null
        val remotePublicKey = peerKey ?: return null
        val context = SealedContent.Context(
            conversationId = conversationId.value,
            clientId = clientId.value,
        )
        return runCatching {
            val encrypted = crypto.encryptSession(remotePublicKey, SealedContent.encode(content, context))
            MessageContent.Encrypted(
                ciphertext = encrypted.ciphertext,
                nonce = encrypted.nonce,
                senderKeyId = encrypted.senderKeyId,
            )
        }.getOrNull()
    }

    /**
     * Seals [content] for a group's current membership epoch (ADR 0057).
     *
     * Returns `null` — never a partial seal and never plaintext — when the content cannot be sealed,
     * when the epoch key cannot be published or recovered, or when the signature cannot be made.
     * A group poll is refused here: its ballot has no group-authenticated design yet.
     */
    private suspend fun sealGroup(
        content: MessageContent,
        conversationId: ConversationId,
        clientId: ClientMessageId,
    ): MessageContent.Encrypted? {
        if (!content.isSealableEndToEnd) return null
        // A poll is sealable here too: its question and options travel inside the envelope, and its
        // ballots are sealed separately with the voter's own epoch key (ADR 0057).
        val session = groupSession ?: return null
        val context = SealedContent.Context(
            conversationId = conversationId.value,
            clientId = clientId.value,
        )
        val plaintext = runCatching { SealedContent.encode(content, context) }.getOrNull() ?: return null
        val sealed = session.seal(conversationId.value, clientId.value, plaintext)
        if (sealed !is GroupMessageSeal.Sealed) {
            log.w { "Group E2EE: sealing was refused; the message is not sent" }
            return null
        }
        return MessageContent.Encrypted(
            ciphertext = sealed.message.ciphertext,
            nonce = sealed.message.nonce,
            senderKeyId = sealed.senderKeyId,
            kindHint = content.kind,
            signature = sealed.message.signature,
            groupEpoch = sealed.epoch,
        )
    }

    /**
     * Opens a group ciphertext (ADR 0057): the sender's epoch key must be pinned, its independent
     * signature must verify, and the sealed content must name this conversation and client id.
     */
    override suspend fun openGroupContent(message: Message): MessageContent? {
        val session = groupSession ?: return null
        val content = message.content as? MessageContent.Encrypted ?: return null
        val epoch = content.groupEpoch ?: return null
        val signature = content.signature ?: return null
        val bytes = session.open(
            groupId = message.conversationId.value,
            epoch = epoch,
            senderId = message.senderId.value,
            clientId = message.clientId.value,
            ciphertext = content.ciphertext,
            nonce = content.nonce,
            signature = signature,
        ) ?: return null
        val context = SealedContent.Context(
            conversationId = message.conversationId.value,
            clientId = message.clientId.value,
        )
        return when (val opened = SealedContent.open(bytes, context)) {
            is SealedContent.Opened.Content -> opened.content
            is SealedContent.Opened.RawText -> MessageContent.Text(opened.text)
            is SealedContent.Opened.Refused -> null
        }
    }

    /**
     * An unknown group state must never authorize a server-side forward or search of plaintext.
     * The local send path checks the same mode separately and blocks legacy-group media uploads.
     */
    private suspend fun groupRequiresLocalSend(conversationId: ConversationId): Boolean =
        when (groupGate?.sendMode(conversationId.value)) {
            GroupSendMode.SealedGroup, GroupSendMode.Unavailable -> true
            GroupSendMode.Direct, GroupSendMode.LegacyGroup, null -> false
        }

    /** A local MLS group vetoes a server claiming this conversation is legacy. A native vault
     * error is UNKNOWN, never permission for a plaintext send, draft, upload or search. */
    private suspend fun mlsMode(conversationId: String): MlsRoutingMode {
        val remoteMode = mlsRouting.mode(conversationId)
        if (remoteMode == MlsRoutingMode.MlsOnly) return remoteMode
        val local = mlsMessages ?: return remoteMode
        return when (local.localGroupStatus(conversationId)) {
            true -> MlsRoutingMode.MlsOnly
            false -> remoteMode
            null -> MlsRoutingMode.Unavailable
        }
    }

    /** Recheck before a legacy page, again after the network, and at the Room write boundary.
     * A prior explicit legacy answer does not authorize a later fetch/change after MLS cutover. */
    private suspend fun requireLegacyRead(userId: String, conversationId: String) {
        if (owner.userId.value != userId) throw CancellationException("Message owner changed")
        if (mlsMode(conversationId) != MlsRoutingMode.Legacy) throw LegacyContentDisabledException()
        if (owner.userId.value != userId) throw CancellationException("Message owner changed")
    }

    /**
     * Whether a send must use the local sealed path or be stopped: an E2EE direct chat, an enabled
     * group, or a conversation whose group status cannot be confirmed (ADR 0057). A server-side
     * forward/edit/search must not silently copy or expose plaintext on an unknown answer.
     */
    override suspend fun requiresSealedSend(conversationId: ConversationId): Boolean =
        mlsMode(conversationId.value) != MlsRoutingMode.Legacy ||
            e2ee.stateFor(conversationId).isE2ee || groupRequiresLocalSend(conversationId)

    override suspend fun supportsFullLocalSearch(conversationId: ConversationId): Boolean =
        mlsMessages != null && mlsMode(conversationId.value) == MlsRoutingMode.MlsOnly

    override suspend fun exportLocalMlsTranscript(
        conversationId: ConversationId,
    ): AppResult<String, LocalChatExportError> {
        // An untrusted/missing MLS route must not fall back to Room, legacy E2EE or the server
        // DSAR worker. A local signed group also permits this read when the relay is offline.
        if (mlsMode(conversationId.value) != MlsRoutingMode.MlsOnly) {
            return AppResult.Failure(LocalChatExportError.Unavailable)
        }
        return mlsMessages?.exportLocalTranscript(conversationId.value)
            ?: AppResult.Failure(LocalChatExportError.Unavailable)
    }

    override suspend fun isNativeMlsConversation(conversationId: ConversationId): Boolean? =
        when (mlsMode(conversationId.value)) {
            MlsRoutingMode.MlsOnly -> true
            MlsRoutingMode.Legacy -> false
            MlsRoutingMode.Unavailable -> null
        }

    override suspend fun mlsDeviceIdentities(conversationId: ConversationId): List<MlsDeviceIdentity>? {
        if (mlsMode(conversationId.value) != MlsRoutingMode.MlsOnly) return null
        return mlsMessages?.deviceCodes(conversationId.value)?.map { native ->
            MlsDeviceIdentity(UserId(native.userId), native.deviceId, native.comparisonCode,
                native.independentlyChecked, native.isCurrentInstallation)
        }
    }

    override suspend fun compareMlsDeviceIdentity(
        conversationId: ConversationId, userId: UserId, deviceId: String, code: String,
    ): Boolean = mlsMode(conversationId.value) == MlsRoutingMode.MlsOnly &&
        mlsMessages?.compareDeviceCode(conversationId.value, userId.value, deviceId, code) == true

    override suspend fun revokeMlsDeviceIdentity(
        conversationId: ConversationId, userId: UserId, deviceId: String,
    ): Boolean = mlsMode(conversationId.value) == MlsRoutingMode.MlsOnly &&
        mlsMessages?.revokeDeviceCode(conversationId.value, userId.value, deviceId) == true

    override suspend fun syncMlsDevices(conversationId: ConversationId): MlsDeviceSyncResult {
        val userId = owner.userId.value ?: return MlsDeviceSyncResult.SessionChanged
        if (!network.isOnline.value) return MlsDeviceSyncResult.Offline
        val coordinator = mlsMessages ?: return MlsDeviceSyncResult.Unavailable
        return try {
            if (mlsMode(conversationId.value) != MlsRoutingMode.MlsOnly) {
                return MlsDeviceSyncResult.Unavailable
            }
            if (owner.userId.value != userId) return MlsDeviceSyncResult.SessionChanged
            val outcome = coordinator.reconcileDevices(conversationId.value)
            if (owner.userId.value != userId) MlsDeviceSyncResult.SessionChanged
            else when (outcome) {
                is MlsEpochRotationOutcome.Activated -> MlsDeviceSyncResult.Updated
                MlsEpochRotationOutcome.AlreadyCurrent -> MlsDeviceSyncResult.UpToDate
                MlsEpochRotationOutcome.AwaitingReceipts -> MlsDeviceSyncResult.AwaitingReceipts
                MlsEpochRotationOutcome.RetryExactCommit -> MlsDeviceSyncResult.RetryExactCommit
                MlsEpochRotationOutcome.Conflict -> MlsDeviceSyncResult.Conflict
                MlsEpochRotationOutcome.RecipientPackagesUnavailable,
                MlsEpochRotationOutcome.Unavailable -> MlsDeviceSyncResult.Unavailable
                MlsEpochRotationOutcome.SessionChanged -> MlsDeviceSyncResult.SessionChanged
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            MlsDeviceSyncResult.Unavailable
        }
    }

    override suspend fun hasPendingMlsEpoch(conversationId: ConversationId): Boolean {
        val userId = owner.userId.value ?: return false
        val coordinator = mlsMessages ?: return false
        return try {
            val pending = coordinator.hasPendingRotation(conversationId.value)
            owner.userId.value == userId && pending
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
    }

    override suspend fun rotateMlsEpoch(
        conversationId: ConversationId, retryOnly: Boolean,
    ): MlsEpochUpdateResult {
        val userId = owner.userId.value ?: return MlsEpochUpdateResult.SessionChanged
        if (!network.isOnline.value) return MlsEpochUpdateResult.Offline
        val coordinator = mlsMessages ?: return MlsEpochUpdateResult.Unavailable
        return try {
            if (mlsMode(conversationId.value) != MlsRoutingMode.MlsOnly) {
                return MlsEpochUpdateResult.Unavailable
            }
            if (owner.userId.value != userId) return MlsEpochUpdateResult.SessionChanged
            val outcome = if (retryOnly) coordinator.retryPendingRotation(conversationId.value)
                else coordinator.rotateEpoch(conversationId.value)
            if (owner.userId.value != userId) MlsEpochUpdateResult.SessionChanged
            else when (outcome) {
                is MlsEpochRotationOutcome.Activated -> MlsEpochUpdateResult.Activated
                MlsEpochRotationOutcome.AwaitingReceipts -> MlsEpochUpdateResult.AwaitingReceipts
                MlsEpochRotationOutcome.RetryExactCommit -> MlsEpochUpdateResult.RetryExactCommit
                MlsEpochRotationOutcome.Conflict -> MlsEpochUpdateResult.Conflict
                MlsEpochRotationOutcome.Unavailable,
                MlsEpochRotationOutcome.RecipientPackagesUnavailable,
                MlsEpochRotationOutcome.AlreadyCurrent -> MlsEpochUpdateResult.Unavailable
                MlsEpochRotationOutcome.SessionChanged -> MlsEpochUpdateResult.SessionChanged
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            MlsEpochUpdateResult.Unavailable
        }
    }

    override suspend fun mlsReadBoundary(conversationId: ConversationId, messageId: MessageId): MlsReadBoundary =
        mlsMessages?.readBoundary(conversationId.value, messageId.value) ?: MlsReadBoundary.Unavailable

    override suspend fun hasActiveGroupEncryption(conversationId: ConversationId): Boolean =
        when (mlsMode(conversationId.value)) {
            MlsRoutingMode.MlsOnly -> mlsMessages?.hasActiveGroupEncryption(conversationId.value) == true
            MlsRoutingMode.Legacy -> groupSession != null &&
                groupGate?.sendMode(conversationId.value) == GroupSendMode.SealedGroup
            MlsRoutingMode.Unavailable -> false
        }

    /**
     * The peer keys [conversationId] is pinned to (ADR 0048). Empty for a plaintext conversation.
     *
     * A ciphertext in the conversation is proof that it is encrypted, so this also pins the peer
     * key when the conversation was created by the other side.
     */
    override suspend fun e2eePeerKeys(conversationId: ConversationId): List<String> =
        e2ee.peerKeys(conversationId)

    override suspend fun directMessageParticipants(conversationId: ConversationId): DirectMessageParticipants? {
        val self = owner.userId.value?.takeIf { it.isNotBlank() } ?: return null
        val peer = e2ee.peerIdOf(conversationId)?.takeIf { it.isNotBlank() && it != self } ?: return null
        return DirectMessageParticipants(self = UserId(self), peer = UserId(peer))
    }

    override fun retryMessage(conversationId: ConversationId, clientId: ClientMessageId) {
        val store = existingStore(conversationId) ?: return
        var retried = false
        store.outgoing.update { current ->
            val failed = current.firstOrNull { it.clientId == clientId && it.status is OutgoingMessageStatus.Failed }
            // A pre-upgrade send may already exist on the server, but its exact ciphertext is
            // gone. Another attempt under this id could misreport success or duplicate content.
            val failure = (failed?.status as? OutgoingMessageStatus.Failed)?.error
            retried = failed != null && clientId !in store.retiredLegacyIds.value &&
                (failure != MessageError.ConfirmationUnknown ||
                    clientId in store.localOnly.value && mlsMessages != null) &&
                clientId in store.deliveries.value
            if (!retried || failed == null) {
                current
            } else {
                // Shown (and stored by the server) as the newest message again.
                listOf(failed.copy(status = OutgoingMessageStatus.Sending, createdAt = clock.now())) +
                    current.filterNot { it.clientId == clientId }
            }
        }
        if (!retried) return
        if (clientId !in store.localOnly.value) persist(store, clientId)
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
        store.localOnly.update { it - clientId }
        store.retiredLegacyIds.update { it - clientId }
        outbox.remove(store.userId, clientId)
        applicationScope.launch { cleanUp(clientId, delivery) }
    }

    override suspend fun editMessage(messageId: MessageId, text: String?): EmptyResult<MessageError> {
        val userId = owner.userId.value ?: return AppResult.Failure(MessageError.SessionExpired)
        val native = mlsMessages
        val opened = native?.loadedMessage(messageId.value)
        if (opened != null) {
            if (!network.isOnline.value) return AppResult.Failure(MessageError.Network)
            // A stale Room ID can never authorize the old plaintext edit RPC. The native sender
            // reopens the exact target and applies the signed-tree/live-relay send gate itself.
            val mode = try {
                mlsMode(opened.conversationId.value)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return AppResult.Failure(MessageError.EncryptionFailed)
            }
            if (mode != MlsRoutingMode.MlsOnly) return AppResult.Failure(MessageError.EncryptionFailed)
            return when (val outcome = native.sendEdit(messageId.value, text, userId, clock.now())) {
                is MlsTextSendOutcome.Confirmed -> AppResult.Success(Unit)
                is MlsTextSendOutcome.Failed -> AppResult.Failure(outcome.reason)
            }
        }
        return runAction("Editing a message") {
            if (!legacyWriteFixturesEnabled) throw MessagePreparationException(MessageError.EncryptionFailed)
            // The legacy edit RPC takes only an ID and the new plaintext. An MLS message is not
            // stored in Room; with no known local row we cannot classify its conversation before
            // sending the edit text. Stop here rather than leak it to the old RPC.
            val stored = storedMessage(messageId)
                ?: throw MessagePreparationException(MessageError.MessageNotFound)
            if (mlsMode(stored.conversationId.value) != MlsRoutingMode.Legacy) {
                throw MessagePreparationException(MessageError.EncryptionFailed)
            }
            val content = stored.content
            if (content is MessageContent.Encrypted) {
                // A sealed row has no body the server could write into (ADR 0048 §2.3): the edit is
                // applied inside the ciphertext, here, and only the new ciphertext is sent.
                editEncrypted(stored, content, text)
                return@runAction
            }
            // An old plaintext row in a conversation that now seals its messages: editing it would
            // write new text in the clear, so the edit is refused instead (ADR 0048, ADR 0057).
            if (requiresSealedSend(stored.conversationId)) {
                throw MessagePreparationException(MessageError.ActionNotAllowed)
            }
            val updated = remote.editMessage(messageId.value, text).toDomain()
            storeIfPresent(updated)
            scheduleMessageUnfurlIfNeeded(updated, suppressLinkPreview = false)
        }
    }

    /**
     * Opens a sealed message, puts [text] in place of the text or caption it has, and seals the
     * whole content again for the same peer key — so the edit is readable by the same two people
     * and by nobody else, and the row keeps the shape it was sent with.
     *
     * A failure is the message's failure, not a silent no-op: an edit that cannot be sealed is not
     * sent at all, and one that cannot be opened is reported as a decryption failure.
     */
    private suspend fun editEncrypted(
        message: Message,
        content: MessageContent.Encrypted,
        text: String?,
    ) {
        // A group row is opened, edited and sealed again for the group's current epoch (ADR 0057);
        // it can never be re-sealed with a direct-chat key, and vice versa.
        if (content.groupEpoch != null) {
            editGroupEncrypted(message, content, text)
            return
        }
        if (message.senderId.value != owner.userId.value) {
            throw MessagePreparationException(MessageError.ActionNotAllowed)
        }
        val peerKey = e2ee.pinnedPeerKey(message.conversationId)
            ?: throw MessagePreparationException(MessageError.VerificationRequired)
        if (!e2ee.matchesVerifiedDirectoryKey(message.conversationId, peerKey)) {
            throw MessagePreparationException(MessageError.VerificationRequired)
        }
        val peerKeys = e2ee.peerKeys(message.conversationId)
        val plaintext = suspendRunCatching {
            crypto.decryptSession(
                EncryptedMessage(
                    ciphertext = content.ciphertext,
                    nonce = content.nonce,
                    senderKeyId = content.senderKeyId,
                ),
                expectedSenderKeys = peerKeys,
                expectedSelfCopy = true,
            )
        }.getOrElse { error -> throw MessagePreparationException(MessageError.DecryptionFailed, error) }
        // The payload names the message it was sealed for; an edit may only reuse it there.
        val context = SealedContent.Context(
            conversationId = message.conversationId.value,
            clientId = message.clientId.value,
        )
        val opened = when (val result = SealedContent.open(plaintext, context)) {
            is SealedContent.Opened.Content -> result.content
            is SealedContent.Opened.RawText -> MessageContent.Text(result.text)
            is SealedContent.Opened.Refused ->
                throw MessagePreparationException(MessageError.DecryptionFailed)
        }
        val sealed = suspendRunCatching {
            crypto.encryptSession(peerKey, SealedContent.encode(opened.withEditedText(text), context))
        }.getOrElse { error -> throw MessagePreparationException(MessageError.EncryptionFailed, error) }
        if (!e2ee.isVerifiedForSend(message.conversationId, peerKey)) {
            throw MessagePreparationException(MessageError.VerificationRequired)
        }
        val updated = remote.editEncryptedMessage(
            messageId = message.id.value,
            ciphertext = sealed.ciphertext,
            nonce = sealed.nonce,
            senderKeyId = sealed.senderKeyId,
        ).toDomain()
        storeIfPresent(updated)
    }

    /**
     * The edit of a group-sealed row: open it with the sender's epoch key, replace the body inside
     * the envelope, seal and sign it again for the current epoch.
     *
     * Every failure is the edit's failure — an expired epoch, a missing key, a signature that does
     * not verify or a refused publish — so an edit is never written as something the group cannot
     * read.
     */
    private suspend fun editGroupEncrypted(
        message: Message,
        content: MessageContent.Encrypted,
        text: String?,
    ) {
        val session = groupSession ?: throw MessagePreparationException(MessageError.EncryptionFailed)
        val epoch = content.groupEpoch ?: throw MessagePreparationException(MessageError.EncryptionFailed)
        val signature = content.signature ?: throw MessagePreparationException(MessageError.EncryptionFailed)
        val groupId = message.conversationId.value
        val clientId = message.clientId.value
        val plaintext = session.open(
            groupId = groupId,
            epoch = epoch,
            senderId = message.senderId.value,
            clientId = clientId,
            ciphertext = content.ciphertext,
            nonce = content.nonce,
            signature = signature,
        ) ?: throw MessagePreparationException(MessageError.DecryptionFailed)
        val context = SealedContent.Context(conversationId = groupId, clientId = clientId)
        val opened = when (val result = SealedContent.open(plaintext, context)) {
            is SealedContent.Opened.Content -> result.content
            is SealedContent.Opened.RawText -> MessageContent.Text(result.text)
            is SealedContent.Opened.Refused ->
                throw MessagePreparationException(MessageError.DecryptionFailed)
        }
        val sealed = session.seal(groupId, clientId, SealedContent.encode(opened.withEditedText(text), context))
        if (sealed !is GroupMessageSeal.Sealed || sealed.epoch > Int.MAX_VALUE) {
            throw MessagePreparationException(MessageError.EncryptionFailed)
        }
        val updated = remote.editGroupEncryptedMessage(
            messageId = message.id.value,
            ciphertext = sealed.message.ciphertext,
            nonce = sealed.message.nonce,
            senderKeyId = sealed.senderKeyId,
            signature = sealed.message.signature,
            epoch = sealed.epoch.toInt(),
        ).toDomain()
        storeIfPresent(updated)
    }

    override suspend fun deleteMessageForEveryone(messageId: MessageId): EmptyResult<MessageError> {
        val userId = owner.userId.value ?: return AppResult.Failure(MessageError.SessionExpired)
        val native = mlsMessages
        val opened = native?.loadedMessage(messageId.value)
        if (opened != null) {
            if (!network.isOnline.value) return AppResult.Failure(MessageError.Network)
            val mode = try {
                mlsMode(opened.conversationId.value)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return AppResult.Failure(MessageError.EncryptionFailed)
            }
            if (mode != MlsRoutingMode.MlsOnly) return AppResult.Failure(MessageError.EncryptionFailed)
            return when (val outcome = native.sendRetraction(messageId.value, userId, clock.now())) {
                is MlsTextSendOutcome.Confirmed -> AppResult.Success(Unit)
                is MlsTextSendOutcome.Failed -> AppResult.Failure(outcome.reason)
            }
        }
        return runAction("Deleting a message for everyone") {
            requireLegacyMessageRows(listOf(messageId.value))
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
    }

    override suspend fun deleteMessagesForMe(messageIds: List<MessageId>): EmptyResult<MessageError> {
        val userId = owner.userId.value ?: return AppResult.Failure(MessageError.SessionExpired)
        val ids = messageIds.map { it.value }.distinct()
        if (ids.isEmpty()) return AppResult.Success(Unit)
        val rows = suspendRunCatching { ids.map { messages.get(it) } }
            .getOrElse { return AppResult.Failure(it.toMessageError()) }
        if (rows.any { it == null }) {
            // A mixed Room/native selection is refused as a whole. Only opened messages from a
            // SINGLE protected chat may enter the native atomic hide; no MLS ID reaches the old
            // delete RPC and no encrypted history or receive cursor is physically erased.
            if (rows.any { it != null } || ids.size > 100) return AppResult.Failure(MessageError.ActionNotAllowed)
            val native = mlsMessages ?: return AppResult.Failure(MessageError.ActionNotAllowed)
            val conversationId = ids.map { native.loadedMessage(it)?.conversationId?.value }
                .distinct().singleOrNull() ?: return AppResult.Failure(MessageError.ActionNotAllowed)
            if (owner.userId.value != userId) return AppResult.Failure(MessageError.SessionExpired)
            if (mlsMode(conversationId) != MlsRoutingMode.MlsOnly) {
                return AppResult.Failure(MessageError.ActionNotAllowed)
            }
            return native.hideForMe(ids)
        }
        return runAction("Deleting messages for me") {
            // Preflight the entire legacy batch before the first network chunk. A stale Room row
            // can never overrule a native group or an explicitly MLS-routed conversation.
            requireLegacyMessageRows(ids)
            for (chunk in ids.chunked(MAX_IDS_PER_DELETE)) remote.deleteMessagesForMe(chunk)
            transactions.write { for (chunk in ids.chunked(MAX_IDS_PER_STATEMENT)) messages.delete(chunk) }
        }
    }

    override suspend fun setReaction(messageId: MessageId, emoji: String?): EmptyResult<MessageError> {
        val viewerId = owner.userId.value ?: return AppResult.Failure(MessageError.SessionExpired)
        val native = mlsMessages
        val opened = native?.loadedMessage(messageId.value)
        if (opened != null) {
            if (!network.isOnline.value) return AppResult.Failure(MessageError.Network)
            // A native message is never a legacy reaction RPC, even if a stale Room row or a
            // false relay route refers to the same chat. Sender reopens the exact protected ID.
            if (mlsMode(opened.conversationId.value) != MlsRoutingMode.MlsOnly) {
                return AppResult.Failure(MessageError.EncryptionFailed)
            }
            return when (val outcome = native.sendReaction(messageId.value, emoji, viewerId)) {
                is MlsTextSendOutcome.Confirmed -> {
                    if (emoji != null && owner.userId.value == viewerId) {
                        suspendRunCatching { recordRecentReaction(viewerId, emoji) }
                            .onFailure { log.w(it) { "Remembering an MLS reaction failed" } }
                    }
                    AppResult.Success(Unit)
                }
                is MlsTextSendOutcome.Failed -> AppResult.Failure(outcome.reason)
            }
        }
        if (!legacyWriteFixturesEnabled) return AppResult.Failure(MessageError.EncryptionFailed)
        if (!network.isOnline.value) return AppResult.Failure(MessageError.Network)
        // The old RPC sends the emoji in plaintext and takes only a message ID. An MLS message
        // is not in Room, so without a known legacy row there is no conversation to verify before
        // the network request. Refuse instead of handing an unclassified reaction to the server.
        val before = messages.get(messageId.value) ?: return AppResult.Failure(MessageError.MessageNotFound)
        if (mlsMode(before.conversationId) != MlsRoutingMode.Legacy) {
            return AppResult.Failure(MessageError.EncryptionFailed)
        }
        val previewed = before.toDomain().withReaction(UserId(viewerId), emoji).toEntity()
        messages.upsert(listOf(previewed))
        suspendRunCatching { remote.setReaction(messageId.value, emoji).toDomain() }
            .onSuccess { updated ->
                storeIfPresent(updated)
                if (emoji != null && owner.userId.value == viewerId) {
                    recordRecentReaction(viewerId, emoji)
                }
            }
            .onFailure { error ->
                log.w(error) { "Reacting to a message failed" }
                restoreUnlessChanged(previewed, before)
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

    override suspend fun setStarred(messageId: MessageId, starred: Boolean): EmptyResult<MessageError> {
        // MLS history is absent from Room: a previously authenticated native message may be
        // starred offline without exposing its ID/preference to the legacy set_message_star RPC.
        if (messages.get(messageId.value) == null) {
            return mlsMessages?.setStarred(messageId.value, starred)
                ?: AppResult.Failure(MessageError.ActionNotAllowed)
        }
        return runAction("Starring a message") {
            requireLegacyMessageRows(listOf(messageId.value))
            remote.setStar(messageId.value, starred)
            transactions.write { messages.setStarred(messageId.value, starred) }
        }
    }

    /** No MLS message is in Room. A bare server ID does not authorize any old delete/star RPC;
     * the correct protected message might exist only in the native vault. Even on legacy chats,
     * do not let a stale Room row override known MLS routing. */
    private suspend fun requireLegacyMessageRows(ids: List<String>) {
        if (ids.isEmpty()) {
            throw MessagePreparationException(MessageError.ActionNotAllowed)
        }
        val rows = ids.map { id ->
            messages.get(id) ?: throw MessagePreparationException(MessageError.ActionNotAllowed)
        }
        for (conversationId in rows.map { it.conversationId }.distinct()) {
            if (mlsMode(conversationId) != MlsRoutingMode.Legacy) {
                throw MessagePreparationException(MessageError.ActionNotAllowed)
            }
        }
    }

    /**
     * Plaintext polls show an optimistic vote and restore it on failure. Encrypted polls send a
     * sealed ballot and refresh the locally derived result only after the server confirms it.
     */
    override suspend fun voteOnPoll(
        conversationId: ConversationId,
        messageId: MessageId,
        optionIds: List<String>,
    ): EmptyResult<MessageError> {
        val userId = owner.userId.value ?: return AppResult.Failure(MessageError.SessionExpired)
        val native = mlsMessages
        val opened = native?.loadedMessage(messageId.value)
        if (opened != null) {
            if (opened.conversationId != conversationId) return AppResult.Failure(MessageError.MessageNotFound)
            if (!network.isOnline.value) return AppResult.Failure(MessageError.Network)
            val mode = try {
                mlsMode(conversationId.value)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return AppResult.Failure(MessageError.EncryptionFailed)
            }
            if (mode != MlsRoutingMode.MlsOnly) return AppResult.Failure(MessageError.EncryptionFailed)
            return when (val result = native.sendPollVote(messageId.value, optionIds, userId)) {
                is MlsTextSendOutcome.Confirmed -> AppResult.Success(Unit)
                is MlsTextSendOutcome.Failed -> AppResult.Failure(result.reason)
            }
        }
        // No MLS target may fall through to a plaintext/legacy poll RPC, even in a test build.
        if (!legacyWriteFixturesEnabled) return AppResult.Failure(MessageError.EncryptionFailed)
        if (!network.isOnline.value) return AppResult.Failure(MessageError.Network)
        if (mlsMode(conversationId.value) != MlsRoutingMode.Legacy) {
            return AppResult.Failure(MessageError.EncryptionFailed)
        }
        val before = messages.get(messageId.value) ?: return AppResult.Failure(MessageError.MessageNotFound)
        val stored = before.toDomain()
        if (stored.conversationId != conversationId) return AppResult.Failure(MessageError.MessageNotFound)
        if (stored.content is MessageContent.Encrypted) {
            return voteEncryptedPoll(conversationId, stored, optionIds)
        }
        val previewed = stored.withVotes(optionIds)?.toEntity()
        if (previewed != null) messages.upsert(listOf(previewed))
        suspendRunCatching { remote.votePoll(messageId.value, optionIds) }.onFailure { error ->
            log.w(error) { "Voting on a poll failed" }
            if (previewed != null) restoreUnlessChanged(previewed, before)
            return AppResult.Failure(error.toMessageError())
        }
        // The counts changed on the server: pull them now rather than at the next sync.
        suspendRunCatching { syncChanges(conversationId.value) }
            .onFailure { log.w(it) { "Refreshing a voted poll failed; the next sync catches up" } }
        return AppResult.Success(Unit)
    }

    private suspend fun voteEncryptedPoll(conversationId: ConversationId, message: Message, optionIds: List<String>): EmptyResult<MessageError> {
        val viewer = owner.userId.value ?: return AppResult.Failure(MessageError.SessionExpired)
        if (message.conversationId != conversationId) return AppResult.Failure(MessageError.MessageNotFound)
        val content = message.content as? MessageContent.Encrypted
        if (content?.groupEpoch != null) return voteGroupPoll(conversationId, message, optionIds)
        val peer = e2ee.peerIdOf(conversationId) ?: return AppResult.Failure(MessageError.EncryptionFailed)
        val key = e2ee.peerKeys(conversationId).singleOrNull()
            ?: return AppResult.Failure(MessageError.VerificationRequired)
        if (!e2ee.matchesVerifiedDirectoryKey(conversationId, key)) return AppResult.Failure(MessageError.VerificationRequired)
        val ownKey = crypto.identityOrNull()?.publicKey ?: return AppResult.Failure(MessageError.EncryptionFailed)
        val authorKey = when (message.senderId.value) { viewer -> ownKey; peer -> key; else -> return AppResult.Failure(MessageError.EncryptionFailed) }
        val poll = openEncryptedPoll(message, authorKey, expectedSelfCopy = message.senderId.value == viewer)
            ?: return AppResult.Failure(MessageError.EncryptionFailed)
        if (optionIds.size != optionIds.distinct().size || optionIds.any { id -> poll.options.none { it.id == id } } ||
            (!poll.multiple && optionIds.size > 1)
        ) return AppResult.Failure(MessageError.InvalidPoll)
        val ballot = EncryptedPollBallotCodec(crypto).seal(PollBallotContext(conversationId.value, message.id.value, viewer), optionIds, key)
            ?: return AppResult.Failure(MessageError.EncryptionFailed)
        if (!e2ee.isVerifiedForSend(conversationId, key)) return AppResult.Failure(MessageError.VerificationRequired)
        return suspendRunCatching {
            remote.setEncryptedPollBallot(message.id.value, ballot.ciphertext, ballot.nonce, ballot.senderKeyId)
            existingStore(conversationId)?.ballotRefresh?.update { it + 1 }
            AppResult.Success(Unit)
        }.getOrElse { error -> AppResult.Failure(error.toMessageError()) }
    }

    /**
     * Votes in a group poll: the options are sealed with this device's epoch sender key under the
     * poll's own id, so every member can count the ballot and nobody outside the group can read it.
     *
     * The poll content is opened first, so an option id that the question does not have is refused
     * here instead of being written into a ballot nobody could count.
     */
    private suspend fun voteGroupPoll(
        conversationId: ConversationId,
        message: Message,
        optionIds: List<String>,
    ): EmptyResult<MessageError> {
        val session = groupSession ?: return AppResult.Failure(MessageError.EncryptionFailed)
        val viewer = owner.userId.value ?: return AppResult.Failure(MessageError.SessionExpired)
        val poll = (openGroupContent(message) as? MessageContent.Poll)?.poll
            ?: return AppResult.Failure(MessageError.DecryptionFailed)
        if (optionIds.size != optionIds.distinct().size ||
            optionIds.any { id -> poll.options.none { option -> option.id == id } } ||
            (!poll.multiple && optionIds.size > 1)
        ) {
            return AppResult.Failure(MessageError.InvalidPoll)
        }
        val payload = GroupPollBallot.encode(message.id.value, viewer, optionIds)
            ?: return AppResult.Failure(MessageError.EncryptionFailed)
        val ballot = session.seal(conversationId.value, GroupPollBallot.clientId(message.id.value), payload)
        if (ballot !is GroupMessageSeal.Sealed || ballot.epoch > Int.MAX_VALUE) {
            log.w { "Group E2EE: the ballot could not be sealed" }
            return AppResult.Failure(MessageError.EncryptionFailed)
        }
        return suspendRunCatching {
            remote.setEncryptedPollBallot(
                messageId = message.id.value,
                ciphertext = ballot.message.ciphertext,
                nonce = ballot.message.nonce,
                senderKeyId = ballot.senderKeyId,
                signature = ballot.message.signature,
                epoch = ballot.epoch.toInt(),
            )
            existingStore(conversationId)?.ballotRefresh?.update { it + 1 }
            AppResult.Success(Unit)
        }.getOrElse { error -> AppResult.Failure(error.toMessageError()) }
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

    override suspend fun storedMessage(messageId: MessageId): Message? {
        val userId = owner.userId.value ?: return null
        // Native opened history can be read offline. A stale Room row is not an MLS message:
        // notifications, decrypt/share and forwarding must not recover its old plaintext on an
        // MLS or unavailable route after the timeline has already gone blank.
        mlsMessages?.loadedMessage(messageId.value)?.let { native ->
            return native.takeIf { owner.userId.value == userId }
        }
        val row = messages.get(messageId.value) ?: return null
        if (owner.userId.value != userId || mlsMode(row.conversationId) != MlsRoutingMode.Legacy) return null
        return row.toDomain().takeIf { owner.userId.value == userId }
    }

    override suspend fun forwardMessage(sourceMessageId: MessageId, targetConversationId: ConversationId): EmptyResult<MessageError> =
        runAction("Forwarding a message") {
            // A relay-side forward would copy the old message, not create a native MLS wire.
            // Re-encrypt ONLY file-free content already authenticated in this owner's native
            // history. Reusing a media key/path across conversations would be a cross-chat leak.
            when (mlsMode(targetConversationId.value)) {
                MlsRoutingMode.MlsOnly -> {
                    val native = mlsMessages ?: throw MessagePreparationException(MessageError.ActionNotAllowed)
                    val attempt = clientIdForForward(sourceMessageId, targetConversationId)
                    when (val outcome = native.forwardInline(
                        sourceMessageId.value, targetConversationId.value, attempt.clientId, attempt.ownerId,
                    )) {
                        is MlsTextSendOutcome.Confirmed -> pendingForward.value = null
                        is MlsTextSendOutcome.Failed -> throw MessagePreparationException(outcome.reason)
                    }
                    return@runAction
                }
                MlsRoutingMode.Unavailable -> throw MessagePreparationException(MessageError.ActionNotAllowed)
                MlsRoutingMode.Legacy -> {
                    if (!legacyWriteFixturesEnabled) throw MessagePreparationException(MessageError.EncryptionFailed)
                }
            }
            // A protected source is not a legacy message even when the destination is legacy.
            // Never ask the relay to copy a native message (or guess at its plaintext).
            if (mlsMessages?.loadedMessage(sourceMessageId.value) != null) {
                throw MessagePreparationException(MessageError.ActionNotAllowed)
            }
            // A native ID outside the current window is still not a legacy row. Require a
            // locally stored source in an EXPLICIT legacy-routed chat before the old copy RPC.
            // This also refuses stale Room rows whose chat has since become MLS-only.
            requireLegacyMessageRows(listOf(sourceMessageId.value))
            if (requiresSealedSend(targetConversationId)) {
                throw MessagePreparationException(MessageError.ActionNotAllowed)
            }
            val attempt = clientIdForForward(sourceMessageId, targetConversationId)
            if (owner.userId.value != attempt.ownerId) throw MessagePreparationException(MessageError.SessionExpired)
            val forwarded = remote.forwardMessage(sourceMessageId.value, targetConversationId.value, attempt.clientId).toDomain()
            pendingForward.value = null
            // The copy belongs to the target conversation: it is written when this device watches
            // that conversation, and otherwise arrives with the page that opens it. Storing a lone
            // row of a timeline the device has never paged would leave a gap in it (§8.8).
            val target = owner.userId.value?.let { userId -> stores.value[storeKey(userId, targetConversationId)] }
            if (target != null) transactions.write { target.pager.insert(listOf(forwarded.toEntity())) }
        }

    /** MLS media cannot use the relay's copy RPC or reuse a source key/path. Opening its source
     * object is delegated to the domain downloader ONLY after native provenance and the target's
     * verification gate have been checked. The normal MLS send pipeline then makes a fresh client
     * ID, encrypted file(s) and protected application wire in the target conversation. */
    override suspend fun forwardNativeMlsMedia(
        sourceMessageId: MessageId,
        targetConversationId: ConversationId,
        copyToDraft: suspend (MessageContent) -> AppResult<MessageDraft, MessageError>,
    ): EmptyResult<MessageError> = runAction("Forwarding protected media") {
        val userId = owner.userId.value ?: throw MessagePreparationException(MessageError.SessionExpired)
        val native = mlsMessages ?: throw MessagePreparationException(MessageError.ActionNotAllowed)
        if (mlsMode(targetConversationId.value) != MlsRoutingMode.MlsOnly) {
            throw MessagePreparationException(MessageError.ActionNotAllowed)
        }
        val source = native.authenticatedForwardSource(sourceMessageId.value, userId)
            ?: throw MessagePreparationException(MessageError.ActionNotAllowed)
        if (mlsMode(source.conversationId.value) != MlsRoutingMode.MlsOnly ||
            !source.content.isForwardableMlsMedia()
        ) throw MessagePreparationException(MessageError.ActionNotAllowed)
        val clientId = ClientMessageId(newClientId())
        native.preflightMediaUpload(targetConversationId.value, clientId.value)?.let { reason ->
            throw MessagePreparationException(reason)
        }
        if (owner.userId.value != userId) throw MessagePreparationException(MessageError.SessionExpired)

        val copied = when (val result = copyToDraft(source.content)) {
            is AppResult.Success -> result.data
            is AppResult.Failure -> throw MessagePreparationException(result.error)
        }
        val draft = MessageDraftValidator.normalize(copied)
        if (!source.content.matchesForwardDraft(draft)) {
            throw MessagePreparationException(MessageError.ActionNotAllowed)
        }
        MessageDraftValidator.validate(draft)?.let { reason -> throw MessagePreparationException(reason) }

        // The download suspended: a sign-out, local hide, route change or revoked trust must not
        // retarget the plaintext to a different account or an old upload/forward route. Neither
        // the source key nor its Storage path is included in the new draft's encrypted wire.
        if (owner.userId.value != userId) throw MessagePreparationException(MessageError.SessionExpired)
        if (native.authenticatedForwardSource(sourceMessageId.value, userId) != source ||
            mlsMode(source.conversationId.value) != MlsRoutingMode.MlsOnly ||
            mlsMode(targetConversationId.value) != MlsRoutingMode.MlsOnly
        ) throw MessagePreparationException(MessageError.ActionNotAllowed)
        native.preflightMediaUpload(targetConversationId.value, clientId.value)?.let { reason ->
            throw MessagePreparationException(reason)
        }
        if (!enqueueForOwner(userId, targetConversationId, clientId, draft, null)) {
            throw MessagePreparationException(MessageError.SessionExpired)
        }
        // A queued media send reports upload/commit errors on its outgoing bubble, like any
        // other file send. No plaintext draft or source reference is persisted in Room.
    }

    private fun MessageContent.isForwardableMlsMedia(): Boolean = when (this) {
        is MessageContent.Image, is MessageContent.MultiImage, is MessageContent.Video,
        is MessageContent.Audio, is MessageContent.AudioFile, is MessageContent.Document -> true
        is MessageContent.Sticker -> art is StickerArt.Uploaded
        else -> false
    }

    /** Refuse a callback which silently changes the kind, drops an album item or substitutes
     * a different public document/audio name before queueing the target's encrypted copy. */
    private fun MessageContent.matchesForwardDraft(draft: MessageDraft): Boolean = when (this) {
        is MessageContent.Image -> draft is MessageDraft.Images && draft.files.size == 1
        is MessageContent.MultiImage -> draft is MessageDraft.Images && draft.files.size == images.size
        is MessageContent.Video -> draft is MessageDraft.Video
        is MessageContent.Audio -> draft is MessageDraft.VoiceNote &&
            draft.recording.durationMillis == audio.durationMillis && draft.recording.waveform == audio.waveform
        is MessageContent.AudioFile -> draft is MessageDraft.AudioFile && draft.file.name == audio.fileName
        is MessageContent.Document -> draft is MessageDraft.Document && draft.file.name == document.fileName
        is MessageContent.Sticker -> art is StickerArt.Uploaded && draft is MessageDraft.UploadedSticker
        else -> false
    }

    /**
     * Owner-bound attempt for this forward. A retry of the forward that failed last reuses its id,
     * so the server answers with the message the first attempt stored instead of storing a second copy;
     * any other forward — another message, another target, or one after a success — gets a new id.
     */
    private fun clientIdForForward(sourceMessageId: MessageId, targetConversationId: ConversationId): PendingForward {
        val userId = owner.userId.value ?: throw MessagePreparationException(MessageError.SessionExpired)
        val pending = pendingForward.value
        if (pending != null && pending.matches(userId, sourceMessageId, targetConversationId)) return pending
        val attempt = PendingForward(userId, sourceMessageId.value, targetConversationId.value, newClientId())
        pendingForward.value = attempt
        return attempt
    }

    override suspend fun loadStarredMessages(before: MessageCursor?): AppResult<List<Message>, MessageError> {
        val userId = owner.userId.value ?: return AppResult.Failure(MessageError.SessionExpired)
        val protected = when (val result = mlsMessages?.starred(before, STARRED_PAGE_SIZE)) {
            null -> emptyList()
            is AppResult.Success -> result.data
            is AppResult.Failure -> return result
        }
        // A signed-in offline device can still browse its native protected stars. The legacy
        // starred RPC has no local page, so offline results contain only MLS rows, not a purported
        // complete legacy list; a device without the native provider retains the old Network error.
        if (!network.isOnline.value) {
            if (owner.userId.value != userId) return AppResult.Failure(MessageError.SessionExpired)
            return if (mlsMessages != null) AppResult.Success(protected)
                else AppResult.Failure(MessageError.Network)
        }
        return suspendRunCatching {
            val legacy = remote.fetchStarredMessages(before?.toCursorDto(), STARRED_PAGE_SIZE)
                .map { it.toDomain() }
            for (conversationId in legacy.map { it.conversationId.value }.distinct()) {
                if (mlsMode(conversationId) != MlsRoutingMode.Legacy) {
                    throw MessagePreparationException(MessageError.ActionNotAllowed)
                }
            }
            if (protected.any { native -> legacy.any { it.id == native.id } }) {
                throw MessagePreparationException(MessageError.ActionNotAllowed)
            }
            if (owner.userId.value != userId) throw MessagePreparationException(MessageError.SessionExpired)
            (protected + legacy)
                .sortedWith(compareByDescending<Message> { it.sentAt }.thenByDescending { it.id.value })
                .take(STARRED_PAGE_SIZE)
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
        // Native MLS search is always local, even for a caller outside the chat ViewModel.
        // Do not ask the legacy search RPC for private message text or a quote. An offline
        // native group remains MLS even if the routing service cannot answer right now.
        val route = mlsMode(conversationId.value)
        if (route == MlsRoutingMode.MlsOnly) {
            return mlsMessages?.search(conversationId.value, term, after)
                ?: AppResult.Failure(MessageError.ActionNotAllowed)
        }
        if (route == MlsRoutingMode.Unavailable || !legacyWriteFixturesEnabled) {
            return AppResult.Failure(MessageError.ActionNotAllowed)
        }
        // A search query can contain private message text; never pass it to the legacy server
        // search when direct E2EE or group sealing is required. This is a repository boundary,
        // not just a disabled ViewModel action.
        val localOnly = try {
            requiresSealedSend(conversationId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            log.w(error) { "Cannot confirm server search policy" }
            true
        }
        if (localOnly) return AppResult.Failure(MessageError.ActionNotAllowed)
        if (!network.isOnline.value) return AppResult.Failure(MessageError.Network)

        // One row more than a page: getting it means there is another page (R-PAGE-1). Nothing is
        // stored — a search is a question about the whole conversation, not a list of its own.
        return suspendRunCatching {
            val rows = remote.searchMessages(conversationId.value, term, after?.toCursorDto(), SEARCH_PAGE_SIZE + 1)
            val page = rows.take(SEARCH_PAGE_SIZE)
            SearchPage(
                items = page.map { it.toDomain() },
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
        if (!legacyWriteFixturesEnabled) return AppResult.Success(null)
        val candidate = url.trim().takeIf { MessageLinks.isPreviewablePublicWebUrl(it) }
            ?: return AppResult.Success(null)
        val userId = owner.userId.value ?: return AppResult.Failure(MessageError.SessionExpired)
        // The ViewModel suppresses previews in encrypted chats, but it is not a privacy boundary:
        // other callers, restored drafts and a cached result could still leak a private URL to the
        // server. Even a group still marked "legacy" can become encrypted during this request, so
        // only a known plaintext direct chat may ask the server for a card. Check BEFORE the cache.
        if (conversationId == null) return AppResult.Success(null)
        val mayUnfurl = try {
            mlsMode(conversationId.value) == MlsRoutingMode.Legacy &&
                !e2ee.isEndToEnd(conversationId) &&
                (groupGate == null || groupGate.sendMode(conversationId.value) == GroupSendMode.Direct)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            log.w(error) { "Cannot confirm plaintext link preview policy" }
            false
        }
        if (!mayUnfurl) return AppResult.Success(null)
        if (owner.userId.value != userId) return AppResult.Failure(MessageError.SessionExpired)
        unfurlCache.getOrMiss(candidate)?.let { hit -> return AppResult.Success(hit.value) }
        if (!network.isOnline.value) return AppResult.Failure(MessageError.Network)

        return suspendRunCatching {
            remote.unfurlLink(candidate, conversationId.value)?.toDomain()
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
        val userId = owner.userId.value ?: throw CancellationException("Message owner unavailable")
        requireLegacyRead(userId, conversationId)
        val cursorKey = CHANGES_CURSOR_PREFIX + conversationId
        val cursor = metadata.get(cursorKey)?.let { runCatching { Instant.parse(it) }.getOrNull() }
        // Without a cursor everything stored was just fetched: only changes from now on matter.
        var since = (cursor ?: clock.now()) - CHANGES_OVERLAP
        repeat(MAX_CHANGE_PAGES_PER_SYNC) {
            val changes = remote.fetchChanges(conversationId, since, CHANGES_PAGE_SIZE)
            requireLegacyRead(userId, conversationId)
            transactions.write {
                if (owner.userId.value != userId) throw CancellationException("Message owner changed")
                applyChanges(conversationId, changes)
                metadata.put(MetadataEntity(name = cursorKey, value = changes.nextSince.toString()))
            }
            if (!changes.hasMore) return
            // Pages continue exactly where the previous one ended (no overlap needed).
            since = changes.nextSince
        }
    }

    private suspend fun applyChanges(conversationId: String, changes: MessageChangesDto) {
        changes.clearedAt?.let { clearedAt -> messages.deleteSentUpTo(conversationId, clearedAt.toEpochMicros()) }
        for (chunk in changes.removedIds.chunked(MAX_IDS_PER_STATEMENT)) messages.delete(chunk)
        if (changes.messages.isEmpty()) return
        val rows = changes.messages.map { it.toDomain().toEntity() }
        val stored = HashSet<String>()
        for (chunk in rows.chunked(MAX_IDS_PER_STATEMENT)) stored += messages.storedIds(chunk.map { it.id })
        // Messages not on the device are fetched whole when their page is loaded.
        val updates = rows.filter { it.id in stored }
        if (updates.isNotEmpty()) messages.upsert(updates)
    }

    private fun watch(store: ConversationStore): Flow<AppResult<MessageTimeline, MessageError>> =
        channelFlow {
            launch {
                combine(store.stored.filterNotNull(), store.outgoing) { list, outgoing ->
                    timelineOf(store.userId, list, outgoing)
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
        }.onStart {
            // A return to an already-open chat starts with what this repository decoded last time.
            // Room and the newest-page refresh keep running and replace it if anything changed.
            store.stored.value?.let { cached ->
                emit(AppResult.Success(timelineOf(store.userId, cached, store.outgoing.value)))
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
        // Resolve the *server* route before persisting a new plaintext draft into Room, creating
        // a media scratch copy or checking the old direct-chat QR gate. MLS has its own native
        // group and protected outbox; even a missing native library is not a legacy fallback.
        var routing = mlsMode(store.conversationId.value)
        if (routing == MlsRoutingMode.Unavailable) {
            // Keep an unclassified draft in memory while offline. A definite legacy answer
            // still cannot authorize a new Room outbox write in the MLS-only release.
            network.awaitOnline()
            routing = mlsMode(store.conversationId.value)
        }
        if (initial.requireMls && routing != MlsRoutingMode.MlsOnly) {
            // Even pre-cutover fake-remote fixtures cannot reinterpret a panel reply as legacy.
            fail(store, clientId, MessageError.EncryptionFailed)
            return
        }
        when (routing) {
            MlsRoutingMode.MlsOnly -> {
                if (clientId in store.retiredLegacyIds.value) {
                    fail(store, clientId, MessageError.ConfirmationUnknown)
                    return
                }
                if (clientId !in store.localOnly.value) {
                    // A pre-upgrade Room record may have been attempted via a different protocol.
                    // Delete its plaintext first, then STOP: reusing that client ID in MLS could
                    // misreport a lost legacy response as a successful native send.
                    store.retiredLegacyIds.update { it + clientId }
                    store.localOnly.update { it + clientId }
                    if (!outbox.removeDurably(store.userId, clientId)) {
                        fail(store, clientId, MessageError.EncryptionFailed)
                        return
                    }
                    fail(store, clientId, MessageError.ConfirmationUnknown)
                    return
                }
                val native = mlsMessages
                if (native == null || initial.plan?.poll != null && initial.draft !is MessageDraft.Poll ||
                    initial.sealedContent != null ||
                    initial.encryptedForPeerKey != null || initial.encryptedSenderKeyId != null
                ) {
                    // A mismatched pre-upgrade poll plan or an earlier ciphertext cannot enter
                    // MLS. Neither one may take the old sender/Storage path either.
                    fail(store, clientId, MessageError.EncryptionFailed)
                    return
                }
                // Keep an offline draft ONLY in memory. MLS file preparation uses the cache, not
                // the backed-up legacy Room outbox or the persistent plaintext outbox directory.
                network.awaitOnline()
                if (owner.userId.value != store.userId ||
                    mlsMode(store.conversationId.value) != MlsRoutingMode.MlsOnly
                ) {
                    fail(store, clientId, MessageError.EncryptionFailed)
                    return
                }
                val needsFiles = initial.plan == null
                if (needsFiles) {
                    native.preflightMediaUpload(store.conversationId.value, clientId.value)?.let { error ->
                        fail(store, clientId, error)
                        return
                    }
                }
                val plan = initial.plan ?: prepareMls(store, clientId, initial.draft) ?: return
                if ((plan.poll != null) != (initial.draft is MessageDraft.Poll) ||
                    (needsFiles && plan.uploads.isEmpty())) {
                    fail(store, clientId, MessageError.EncryptionFailed)
                    return
                }
                val mediaContent = if (plan.uploads.isNotEmpty()) {
                    native.preflightMediaUpload(store.conversationId.value, clientId.value)?.let { error ->
                        fail(store, clientId, error)
                        return
                    }
                    uploadMls(store, clientId, plan) ?: return
                } else null
                if (owner.userId.value != store.userId ||
                    mlsMode(store.conversationId.value) != MlsRoutingMode.MlsOnly
                ) {
                    fail(store, clientId, MessageError.EncryptionFailed)
                    return
                }
                // The preparer's legacy poll option IDs are only an optimistic view. Derive
                // canonical IDs from this SAME client ID inside the sealed MLS body; the legacy
                // create_poll request in the plan is never sent, stored in Room or used to vote.
                val inlineContent = if (initial.draft is MessageDraft.Poll) {
                    MlsPollContent.fromDraft(initial.draft, clientId.value) ?: run {
                        fail(store, clientId, MessageError.InvalidPoll)
                        return
                    }
                } else plan.content
                if (!store.updateDelivery(clientId) { it.copy(committing = true) }) return
                val quote = initial.replyTo?.copy(thumbnail = null) // Never put an old raw thumbnail in MLS.
                val result = if (mediaContent != null) {
                    native.sendMedia(store.conversationId.value, clientId.value, mediaContent, quote)
                } else {
                    native.sendInline(
                        store.conversationId.value, clientId.value, inlineContent,
                        replyTo = quote, mentions = (initial.draft as? MessageDraft.Text)?.mentions.orEmpty(),
                    )
                }
                when (result) {
                    is MlsTextSendOutcome.Confirmed -> {
                        store.outgoing.update { current -> current.filterNot { it.clientId == clientId } }
                        store.deliveries.update { it - clientId }
                        store.localOnly.update { it - clientId }
                        // A confirmed native wire contains only remote sealed objects. Remove
                        // plaintext preparation/recording copies even if the send job is canceled.
                        withContext(NonCancellable) { deleteScratchFiles(clientId, plan) }
                    }
                    is MlsTextSendOutcome.Failed -> fail(store, clientId, result.reason)
                }
                return
            }
            MlsRoutingMode.Unavailable -> {
                fail(store, clientId, MessageError.EncryptionFailed)
                return
            }
            MlsRoutingMode.Legacy -> {
                if (!legacyWriteFixturesEnabled) {
                    // A definite legacy route is no longer permission to prepare, persist or
                    // upload content. Retire a pre-cutover durable attempt before failing it;
                    // never re-key/reuse its client ID as a native MLS send. New attempts stay
                    // memory-only and show a visible failure, including media and poll drafts.
                    if (clientId !in store.localOnly.value) {
                        store.retiredLegacyIds.update { it + clientId }
                        store.localOnly.update { it + clientId }
                        if (!outbox.removeDurably(store.userId, clientId)) {
                            fail(store, clientId, MessageError.EncryptionFailed)
                            return
                        }
                    }
                    fail(store, clientId, MessageError.EncryptionFailed)
                    return
                }
                if (clientId in store.localOnly.value) {
                    if (!persistDurably(store, clientId)) {
                        fail(store, clientId, MessageError.Unknown)
                        return
                    }
                    store.localOnly.update { it - clientId }
                }
            }
        }
        if ((initial.encryptedForPeerKey != null || initial.encryptedSenderKeyId != null) &&
            initial.sealedContent == null
        ) {
            // A pre-upgrade attempt may already be on the server, but its random ciphertext was
            // not persisted. Never retry that client id with new ciphertext or in plaintext.
            fail(store, clientId, MessageError.ConfirmationUnknown)
            return
        }
        if (initial.encryptedForPeerKey != null &&
            initial.encryptedForPeerKey != e2ee.pinnedPeerKey(store.conversationId)
        ) {
            fail(store, clientId, MessageError.KeyChangedDuringSend)
            return
        }
        // This is the authoritative send gate, not a UI-only disabled button. It also covers an
        // outbox resumed after a restart, retries, forwarded drafts, polls, voice and file uploads.
        // Fail visibly *before* preparing or uploading any file, and require an explicit retry
        // after verification rather than sending a queued draft automatically when trust changes.
        if (e2ee.isEndToEnd(store.conversationId) &&
            !e2ee.isVerifiedForSend(store.conversationId, e2ee.pinnedPeerKey(store.conversationId))
        ) {
            fail(store, clientId, MessageError.VerificationRequired)
            return
        }
        val plan = initial.plan ?: prepare(store, clientId, initial.draft) ?: return
        // A pending MLS-from-birth chat has no session row yet. Checking ONLY the MLS session or
        // the legacy group flag would send this draft in plaintext (and possibly upload raw media).
        // Wait when offline; never treat a lookup error or missing authorization as legacy.
        // SQL guards still decide atomically if the status changes after this lookup.
        network.awaitOnline()
        val currentMode = mlsMode(store.conversationId.value)
        if (currentMode != MlsRoutingMode.Legacy) {
            if (currentMode == MlsRoutingMode.MlsOnly) {
                // An old, already durable draft must not linger in the Room plaintext outbox.
                // It cannot be retargeted to the native ratchet under an ambiguous legacy ID.
                store.retiredLegacyIds.update { it + clientId }
                store.localOnly.update { it + clientId }
                if (!outbox.removeDurably(store.userId, clientId)) {
                    fail(store, clientId, MessageError.EncryptionFailed)
                    return
                }
            }
            fail(store, clientId, MessageError.EncryptionFailed)
            return
        }
        if (owner.userId.value != store.userId) {
            fail(store, clientId, MessageError.SessionExpired)
            return
        }
        // A direct pin or designation is local and works offline. A fresh group attempt needs a
        // definite rollout answer *before* Storage sees any bytes; an unknown answer is not a
        // plaintext fallback. Offline drafts wait for connectivity instead of failing immediately.
        val directSealed = e2ee.isEndToEnd(store.conversationId)
        val groupMode = when {
            initial.sealedGroupIntent || initial.sealedContent?.groupEpoch != null -> GroupSendMode.SealedGroup
            directSealed || groupGate == null -> GroupSendMode.Direct
            else -> {
                network.awaitOnline()
                groupGate.sendMode(store.conversationId.value)
            }
        }
        val groupSealed = groupMode == GroupSendMode.SealedGroup
        if (groupMode == GroupSendMode.Unavailable ||
            (groupMode == GroupSendMode.LegacyGroup && plan.uploads.isNotEmpty()) ||
            (groupSealed && groupSession == null) ||
            (initial.mediaKeys.isNotEmpty() && !directSealed && !groupSealed)
        ) {
            // A disabled group cannot safely upload a plaintext object: the server can turn
            // encryption on mid-upload, after Storage already received the unencrypted bytes.
            fail(store, clientId, MessageError.EncryptionFailed)
            return
        }
        if (groupSealed && !initial.sealedGroupIntent) {
            // Persist the group decision even for text-only messages: a process death or a
            // server-side rollback before the RPC cannot turn this client id into plaintext.
            if (!store.updateDelivery(clientId) { it.copy(sealedGroupIntent = true) }) return
            if (!persistDurably(store, clientId)) {
                fail(store, clientId, MessageError.Unknown)
                return
            }
        }
        val sealed = initial.sealedContent != null || directSealed || groupSealed
        if (sealed && initial.uploadedPaths.any { it !in initial.mediaKeys }) {
            // A previously uploaded *plaintext* object cannot be retroactively encrypted by
            // adding a file key to its message. Stop rather than attaching it to ciphertext.
            fail(store, clientId, MessageError.EncryptionFailed)
            return
        }
        repeat(MAX_COMMIT_ATTEMPTS) { attempt ->
            val attemptedKey = store.deliveries.value[clientId]?.encryptedForPeerKey
            if (attemptedKey != null && attemptedKey != e2ee.pinnedPeerKey(store.conversationId)) {
                fail(store, clientId, MessageError.KeyChangedDuringSend)
                return
            }
            if (directSealed && plan.uploads.isNotEmpty()) {
                network.awaitOnline()
                if (!e2ee.matchesVerifiedDirectoryKey(store.conversationId, e2ee.pinnedPeerKey(store.conversationId))) {
                    fail(store, clientId, MessageError.VerificationRequired)
                    return
                }
                val attemptedSender = store.deliveries.value[clientId]?.encryptedSenderKeyId
                if (attemptedSender != null && attemptedSender != crypto.identityOrNull()?.keyId) {
                    fail(store, clientId, MessageError.KeyChangedDuringSend)
                    return
                }
            }
            upload(store, clientId, plan, sealed)
            try {
                // The upload may have rewritten the plan (sealed files and their keys).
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

    /** MLS plaintext scratch is cache-only, never a persistent/backup-able legacy outbox record. */
    private suspend fun prepareMls(store: ConversationStore, clientId: ClientMessageId, draft: MessageDraft): DeliveryPlan? {
        val workDirectory = files.child(files.downloadsDirectory(), "mls-${clientId.value}")
        val folder = MlsMediaPath.folder(store.conversationId.value, store.userId, clientId.value)
        val prepared = preparer.prepare(draft, folder, workDirectory) { progress ->
            store.updateOutgoing(clientId) {
                it.copy(status = OutgoingMessageStatus.Preparing(progress.coerceIn(0f, 1f)))
            }
        }
        // Never let a JPEG/MP4/PDF extension or user-supplied filename reach Storage. These
        // paths are only for the MLS upload; the preparer's legacy request is NEVER sent.
        val plan = prepared.copy(uploads = prepared.uploads.mapIndexed { index, file ->
            file.copy(remotePath = "$folder/$index.bin")
        })
        if (!store.updateDelivery(clientId) { it.copy(plan = plan) }) {
            withContext(NonCancellable) { deleteScratchFiles(clientId, plan) }
            return null
        }
        store.updateOutgoing(clientId) { it.copy(content = plan.content) }
        return plan // Do not call persist(): the legacy Room outbox is plaintext JSON.
    }

    /**
     * MLS media upload. Each object has its own random AES-GCM key/nonce prefix, and Storage
     * receives ONLY the ciphertext scratch copy. The path is routed to the separate MLS bucket;
     * the key and plaintext length are encrypted inside the exact native application wire.
     *
     * Before native commit, keys and the draft live only in memory and cache. After commit the
     * SQLCipher outbox contains the exact protected payload; a crash before that point may leave
     * an undecryptable ciphertext orphan, but can never retarget a key or send plaintext via Room.
     */
    private suspend fun uploadMls(store: ConversationStore, clientId: ClientMessageId, plan: DeliveryPlan): MessageContent? {
        val attempt = store.deliveries.value[clientId] ?: return null
        val paths = plan.uploads.map { it.remotePath }
        if (paths.isEmpty() || paths.distinct().size != paths.size ||
            plan.uploads.map { it.localUri }.distinct().size != paths.size ||
            attempt.uploadedPaths.any { it !in attempt.mediaKeys || it !in paths } ||
            paths.any { !MlsMediaPath.isForMessage(it, store.conversationId.value, store.userId, clientId.value) }
        ) {
            fail(store, clientId, MessageError.EncryptionFailed)
            return null
        }
        val keys = attempt.mediaKeys + paths.filterNot { it in attempt.mediaKeys }
            .associateWith { crypto.newFileKey() }
        if (!store.updateDelivery(clientId) { it.copy(mediaKeys = keys) }) return null
        if (plan.uploads.any { file -> file.sizeBytes !in 1..MessageLimits.MAX_FILE_BYTES ||
                crypto.sealedFileSize(file.sizeBytes, keys.getValue(file.remotePath)) > MessageLimits.MAX_SEALED_FILE_BYTES
            }
        ) throw MessagePreparationException(MessageError.FileTooLarge(MessageLimits.MAX_FILE_BYTES))
        val pathByUri = plan.uploads.associate { it.localUri to it.remotePath }
        val sealed = plan.content.withSealedFiles(pathByUri::get, keys::get)
        if (!MlsMediaContent.valid(sealed, store.conversationId.value, store.userId, clientId.value)) {
            fail(store, clientId, MessageError.EncryptionFailed)
            return null
        }
        val total = plan.uploads.sumOf { crypto.sealedFileSize(it.sizeBytes, keys.getValue(it.remotePath)) }.coerceAtLeast(1L)
        var done = plan.uploads.filter { it.remotePath in attempt.uploadedPaths }
            .sumOf { crypto.sealedFileSize(it.sizeBytes, keys.getValue(it.remotePath)) }
        val scratchDirectory = plan.scratchFiles.singleOrNull() ?: run {
            fail(store, clientId, MessageError.EncryptionFailed)
            return null
        }
        if (!scratchDirectory.startsWith(files.downloadsDirectory())) {
            fail(store, clientId, MessageError.EncryptionFailed)
            return null
        }
        var reported = -1
        fun report(bytes: Long) {
            val percent = (bytes * PERCENT / total).toInt().coerceIn(0, PERCENT)
            if (percent == reported) return
            reported = percent
            store.updateOutgoing(clientId) { it.copy(status = OutgoingMessageStatus.Uploading(percent / PERCENT.toFloat())) }
        }
        report(done)
        uploadPermits.withPermit {
            for (file in plan.uploads) {
                if (file.remotePath in attempt.uploadedPaths) continue
                if (store.deliveries.value[clientId] == null || owner.userId.value != store.userId) return null
                val key = keys.getValue(file.remotePath)
                val sealedSize = crypto.sealedFileSize(file.sizeBytes, key)
                if (file.sizeBytes !in 1..MessageLimits.MAX_FILE_BYTES || sealedSize > MessageLimits.MAX_SEALED_FILE_BYTES) {
                    throw MessagePreparationException(MessageError.FileTooLarge(MessageLimits.MAX_FILE_BYTES))
                }
                val scratch = files.child(scratchDirectory, file.remotePath.substringAfterLast('/') + SEALED_SUFFIX)
                if (!files.exists(scratch)) {
                    if (!files.exists(file.localUri) || files.size(file.localUri) != file.sizeBytes) {
                        throw MessagePreparationException(MessageError.FileUnreadable)
                    }
                    val partial = "$scratch.part"
                    try {
                        files.open(file.localUri).buffered().use { source ->
                            files.create(partial).use { sink ->
                                if (EncryptedFiles.seal(crypto, key, source, sink) != sealedSize) {
                                    throw MessagePreparationException(MessageError.EncryptionFailed)
                                }
                            }
                        }
                        files.move(partial, scratch)
                    } finally {
                        files.delete(partial)
                    }
                }
                if (files.size(scratch) != sealedSize) throw MessagePreparationException(MessageError.EncryptionFailed)
                val before = done
                withNetworkRetry {
                    files.open(scratch).buffered().use { source ->
                        media.upload(file.remotePath, source, sealedSize, SEALED_CONTENT_TYPE) { sent -> report(before + sent) }
                    }
                }
                done += sealedSize
                if (!store.updateDelivery(clientId) { it.copy(uploadedPaths = it.uploadedPaths + file.remotePath) }) return null
                // On network failure keep the immutable sealed scratch for the *same* key's retry.
                // Never re-encrypt modified plaintext under an already-used AES-GCM nonce.
                files.delete(scratch)
            }
        }
        store.updateOutgoing(clientId) { it.copy(status = OutgoingMessageStatus.Sending) }
        return sealed
    }

    /**
     * Prepares the files of [draft], showing the progress of long work (a video transcoded) as
     * [OutgoingMessageStatus.Preparing]; `null` when the message was discarded meanwhile.
     */
    private suspend fun prepare(store: ConversationStore, clientId: ClientMessageId, draft: MessageDraft): DeliveryPlan? {
        val folder = "${store.conversationId.value}/${store.userId}/${clientId.value}"
        var reported = -1
        val plan = preparer.prepare(draft, remoteFolder = folder, workDirectory = files.outboxDirectory(clientId.value)) { progress ->
            val percent = (progress * PERCENT).toInt().coerceIn(0, PERCENT)
            if (percent != reported) {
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
     * Uploads the files of [plan], sealing them first when [sealed] (an E2EE conversation).
     *
     * A sealed file is uploaded as ciphertext: the plain bytes never reach Storage, and the key that
     * opens them is stored with the delivery *before* the object is uploaded — a crash in between
     * leaves a file nobody could ever read again, which is the only outcome worth failing on. Once
     * every object is in place, the content that will be sealed is rewritten to point at those
     * objects with their keys ([withSealedFiles]).
     */
    private suspend fun upload(
        store: ConversationStore,
        clientId: ClientMessageId,
        plan: DeliveryPlan,
        sealed: Boolean,
    ) {
        val delivery = store.deliveries.value[clientId] ?: return
        if (sealed) rememberFileKeys(store, clientId, plan)
        val keys = store.deliveries.value[clientId]?.mediaKeys.orEmpty()
        val uploaded = delivery.uploadedPaths
        val pending = plan.uploads.filterNot { it.remotePath in uploaded }

        if (pending.isEmpty()) {
            if (sealed) sealContent(store, clientId, plan, keys)
            return
        }

        val uploadSize = { file: PendingUpload ->
            val fileKey = keys[file.remotePath].takeIf { sealed }
            if (fileKey == null) file.sizeBytes else crypto.sealedFileSize(file.sizeBytes, fileKey)
        }
        val total = plan.uploads.sumOf(uploadSize).coerceAtLeast(1L)
        var done = plan.uploads.filter { it.remotePath in uploaded }.sumOf(uploadSize)
        var reported = -1
        fun report(bytes: Long) {
            val percent = (bytes * PERCENT / total).toInt().coerceIn(0, PERCENT)
            if (percent == reported) return
            reported = percent
            store.updateOutgoing(clientId) { it.copy(status = OutgoingMessageStatus.Uploading(percent / PERCENT.toFloat())) }
        }

        report(done)
        network.awaitOnline()
        uploadPermits.withPermit {
            for (file in pending) {
                if (!files.exists(file.localUri)) throw MessagePreparationException(MessageError.FileUnreadable)
                val fileKey = keys[file.remotePath].takeIf { sealed }
                // Sealing adds a tag per chunk: a file that fits the limit can still be too large
                // for the bucket once sealed. Refused here, before the file is sealed and uploaded,
                // rather than by Storage after the whole object has crossed the network.
                if (fileKey != null && crypto.sealedFileSize(file.sizeBytes, fileKey) > MessageLimits.MAX_SEALED_FILE_BYTES) {
                    throw MessagePreparationException(MessageError.FileTooLarge(MessageLimits.MAX_FILE_BYTES))
                }
                // Sealing on every attempt is free of surprises: the chunk nonces are derived from
                // the key, so the same key always produces the same object.
                val source = if (fileKey == null) null else sealFile(clientId, file, fileKey)
                val localPath = source ?: file.localUri
                val sizeBytes = if (fileKey == null) file.sizeBytes else crypto.sealedFileSize(file.sizeBytes, fileKey)
                val contentType = if (fileKey == null) file.contentType else SEALED_CONTENT_TYPE
                val before = done
                withNetworkRetry {
                    // Reopened on every attempt: an interrupted upload starts the file again.
                    files.open(localPath).buffered().use { opened ->
                        media.upload(file.remotePath, opened, sizeBytes, contentType) { sent -> report(before + sent) }
                    }
                }
                done += sizeBytes
                store.updateDelivery(clientId) { it.copy(uploadedPaths = it.uploadedPaths + file.remotePath) }
                persist(store, clientId)
                // The ciphertext scratch copy has done its job; the plain file stays until the
                // message is stored (the outgoing bubble shows it).
                if (source != null) suspendRunCatching { files.delete(source) }
            }
        }
        if (sealed) sealContent(store, clientId, plan, keys)
        store.updateOutgoing(clientId) { it.copy(status = OutgoingMessageStatus.Sending) }
    }

    /** Gives every file of [plan] a key of its own, once, and keeps it with the delivery. */
    private suspend fun rememberFileKeys(store: ConversationStore, clientId: ClientMessageId, plan: DeliveryPlan) {
        val missing = plan.uploads.map { it.remotePath }.filter { path ->
            store.deliveries.value[clientId]?.mediaKeys?.containsKey(path) != true
        }
        if (missing.isEmpty()) return
        val generated = missing.associateWith { crypto.newFileKey() }
        // The writer must acknowledge the DB write before Storage sees a byte. An asynchronous
        // save could be lost on a restart, leaving an uploaded file paired with the wrong key.
        store.updateDelivery(clientId) { it.copy(mediaKeys = it.mediaKeys + generated) }
        if (!persistDurably(store, clientId)) throw MessagePreparationException(MessageError.Unknown)
    }

    /** Seals [file] into the message's work directory and returns the scratch path. */
    private suspend fun sealFile(
        clientId: ClientMessageId,
        file: PendingUpload,
        fileKey: FileKey,
    ): String {
        val scratch = files.child(
            files.outboxDirectory(clientId.value),
            "${file.remotePath.substringAfterLast('/')}$SEALED_SUFFIX",
        )
        files.open(file.localUri).buffered().use { source ->
            files.create(scratch).use { sink -> EncryptedFiles.seal(crypto, fileKey, source, sink) }
        }
        return scratch
    }

    /**
     * Replaces the plan's content with the one that describes the *stored* message: every local file
     * becomes the sealed object it was uploaded to, carrying its key.
     *
     * That content is what `commit` seals, and it is what the recipient needs to render the message
     * at all — a local path would name a file that only exists on this device.
     */
    private suspend fun sealContent(
        store: ConversationStore,
        clientId: ClientMessageId,
        plan: DeliveryPlan,
        keys: Map<String, FileKey>,
    ) {
        val remotePathOf = plan.uploads.associate { it.localUri to it.remotePath }
        val content = plan.content.withSealedFiles(
            remotePathOf = remotePathOf::get,
            keyOf = keys::get,
        )
        if (content == plan.content) return
        store.updateDelivery(clientId) { delivery ->
            val storedPlan = delivery.plan ?: return@updateDelivery delivery
            delivery.copy(plan = storedPlan.copy(content = content))
        }
        persist(store, clientId)
    }

    private suspend fun commit(store: ConversationStore, clientId: ClientMessageId, plan: DeliveryPlan) {
        store.sendMutex.withLock {
            // Retried inside the lock: later messages wait, so the order survives connection losses.
            val stored = withNetworkRetry {
                // The recipient and verification are re-read on *each* network retry. No ciphertext
                // may reach the RPC on the strength of an earlier optimistic/UI check.
                val replyToId = store.deliveries.value[clientId]?.replyTo?.messageId?.value
                val poll = plan.poll
                // Resolved inside the retry: a conversation created as E2EE pins its peer key
                // here, and a network failure has to wait for the connection instead of sending
                // the text in the clear.
                val e2eeState = e2ee.stateFor(store.conversationId)
                val recorded = store.deliveries.value[clientId] ?: return
                val attemptedSeal = recorded.sealedContent
                if (!e2eeState.isE2ee && attemptedSeal != null && attemptedSeal.groupEpoch == null) {
                    // A direct chat that lost its local designation must not reinterpret a sealed
                    // retry as a group send or a plaintext send after the process restarted.
                    fail(store, clientId, MessageError.ConfirmationUnknown)
                    return
                }
                val groupMode = when {
                    recorded.sealedGroupIntent || attemptedSeal?.groupEpoch != null -> GroupSendMode.SealedGroup
                    e2eeState.isE2ee || groupGate == null -> GroupSendMode.Direct
                    else -> groupGate.sendMode(store.conversationId.value)
                }
                val groupSealed = groupMode == GroupSendMode.SealedGroup
                if (!e2eeState.isE2ee && (groupMode == GroupSendMode.Unavailable ||
                        groupMode == GroupSendMode.LegacyGroup && plan.uploads.isNotEmpty() ||
                        groupSealed && groupSession == null ||
                        !groupSealed && recorded.mediaKeys.isNotEmpty() ||
                        groupSealed && plan.uploads.any { it.remotePath !in recorded.mediaKeys }
                    )
                ) {
                    // The flag may have changed while files uploaded. Never attach plaintext
                    // Storage objects to a newly encrypted message, or downgrade an old attempt.
                    fail(store, clientId, MessageError.EncryptionFailed)
                    return
                }
                if (groupSealed && !recorded.sealedGroupIntent) {
                    if (!store.updateDelivery(clientId) { it.copy(sealedGroupIntent = true) }) return
                    if (!persistDurably(store, clientId)) {
                        fail(store, clientId, MessageError.Unknown)
                        return
                    }
                }
                if (!e2eeState.isE2ee && attemptedSeal == null) {
                    if (!store.updateDelivery(clientId) { it.copy(committing = true) }) return
                    persist(store, clientId)
                }
                if (e2eeState.isE2ee) {
                    val peerKey = e2eeState.peerKey
                    if (!e2ee.matchesVerifiedDirectoryKey(store.conversationId, peerKey)) {
                        fail(store, clientId, MessageError.VerificationRequired)
                        return
                    }
                    val prior = store.deliveries.value[clientId] ?: return
                    // The server may already have stored this client id. Retrying it with a new
                    // recipient or sender identity would return an old row, not the new ciphertext.
                    if ((prior.encryptedForPeerKey != null && prior.encryptedForPeerKey != peerKey) ||
                        (prior.encryptedSenderKeyId != null && prior.encryptedSenderKeyId != crypto.identityOrNull()?.keyId)
                    ) {
                        fail(store, clientId, MessageError.KeyChangedDuringSend)
                        return
                    }
                    // An E2EE conversation never carries plaintext: only sealed content is sent.
                    val contentToSeal = when (val content = plan.content) {
                        is MessageContent.Poll -> content.copy(poll = content.poll.copy(votesAvailable = false))
                        else -> content
                    }
                    // Older outbox records stored only a recipient/key binding. If one reached the
                    // RPC before the app died, re-sealing this id now could commit a different
                    // ciphertext. Keep the uncertainty visible instead of guessing or duplicating.
                    if ((prior.encryptedForPeerKey != null || prior.encryptedSenderKeyId != null) &&
                        prior.sealedContent == null
                    ) {
                        fail(store, clientId, MessageError.ConfirmationUnknown)
                        return
                    }
                    if (prior.sealedContent != null &&
                        (prior.encryptedForPeerKey != peerKey || prior.encryptedSenderKeyId != prior.sealedContent.senderKeyId ||
                            prior.sealedContent.groupEpoch != null || prior.sealedContent.signature != null)
                    ) {
                        fail(store, clientId, MessageError.ConfirmationUnknown)
                        return
                    }
                    val sealedContent = prior.sealedContent
                        ?: seal(contentToSeal, peerKey, store.conversationId, clientId)
                    if (sealedContent == null) {
                        log.w { "E2EE conversation: content could not be sealed, refusing to send" }
                        fail(store, clientId, MessageError.EncryptionFailed)
                        return
                    }
                    // The exact RPC payload and its recipient/identity binding are one durable
                    // outbox write before the network sees anything. Retries reuse those bytes.
                    if (!store.updateDelivery(clientId) { delivery ->
                            delivery.copy(
                                committing = true,
                                encryptedForPeerKey = peerKey,
                                encryptedSenderKeyId = sealedContent.senderKeyId,
                                sealedContent = sealedContent,
                            )
                        }
                    ) return
                    if (!persistDurably(store, clientId)) {
                        fail(store, clientId, MessageError.Unknown)
                        return
                    }
                    remote.sendEncryptedMessage(
                        store.conversationId.value,
                        clientId.value,
                        SendEncryptedMessageRequestDto(
                            ciphertext = sealedContent.ciphertext,
                            nonce = sealedContent.nonce,
                            senderKeyId = sealedContent.senderKeyId,
                            // The row keeps its kind even though nobody can read its content: the
                            // notification and the chat list name a sealed photo as a photo.
                            kind = plan.request.kind,
                        ),
                    )
                } else if (groupSealed) {
                    // A group the server has switched on: seal for the current membership epoch and
                    // the sender's own epoch key, exactly like a direct E2EE message. A refusal is a
                    // visible failure, never a downgrade to plaintext.
                    val prior = store.deliveries.value[clientId] ?: return
                    if (prior.encryptedForPeerKey != null || prior.encryptedSenderKeyId != null) {
                        fail(store, clientId, MessageError.ConfirmationUnknown)
                        return
                    }
                    val sealedGroup = prior.sealedContent
                        ?: sealGroup(plan.content, store.conversationId, clientId)
                    val epoch = sealedGroup?.groupEpoch
                    val signature = sealedGroup?.signature
                    if (sealedGroup == null || epoch == null || signature == null) {
                        log.w { "Group E2EE: content could not be sealed, refusing to send" }
                        fail(store, clientId, MessageError.EncryptionFailed)
                        return
                    }
                    // Persist the signed epoch and exact ciphertext before an RPC. Otherwise an
                    // outbox resumed after process death might sign a new payload for this same id.
                    if (!store.updateDelivery(clientId) { delivery ->
                            delivery.copy(committing = true, sealedContent = sealedGroup)
                        }
                    ) return
                    if (!persistDurably(store, clientId)) {
                        fail(store, clientId, MessageError.Unknown)
                        return
                    }
                    remote.sendGroupEncryptedMessage(
                        store.conversationId.value,
                        clientId.value,
                        SendGroupEncryptedMessageRequestDto(
                            ciphertext = sealedGroup.ciphertext,
                            nonce = sealedGroup.nonce,
                            senderKeyId = sealedGroup.senderKeyId,
                            signature = signature,
                            epoch = epoch,
                            kind = plan.request.kind,
                        ),
                    )
                } else if (poll != null) {
                    remote.createPoll(store.conversationId.value, clientId.value, poll.copy(replyToId = replyToId))
                } else {
                    remote.sendMessage(store.conversationId.value, clientId.value, plan.request.copy(replyToId = replyToId))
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
                // An idempotent RPC may return an earlier plaintext row (or different ciphertext)
                // for this client id. Do not discard the outbox or show that row as our secure send.
                fail(store, clientId, MessageError.ConfirmationUnknown)
                return
            }
            // Stored first: the timeline never shows the message twice or not at all.
            val storedDomain = stored.toDomain()
            val outgoingPreview = store.outgoing.value.firstOrNull { it.clientId == clientId }?.linkPreview
            if (plan.request.suppressLinkPreview) {
                attemptedUnfurlMessageIds.update { it + storedDomain.id.value }
            }
            val mergedLocal = if (
                storedDomain.linkPreview == null &&
                !plan.request.suppressLinkPreview &&
                outgoingPreview != null
            ) {
                storedDomain.copy(linkPreview = outgoingPreview)
            } else {
                storedDomain
            }
            store.pager.insert(listOf(mergedLocal.toEntity()))
            store.outgoing.update { current -> current.filterNot { it.clientId == clientId } }
            store.deliveries.update { it - clientId }
            outbox.remove(store.userId, clientId)
            scheduleMessageUnfurlIfNeeded(
                message = storedDomain,
                suppressLinkPreview = plan.request.suppressLinkPreview,
                optimisticFallback = outgoingPreview,
            )
        }
        withContext(NonCancellable) { deleteScratchFiles(clientId, plan) }
    }

    /**
     * When a newly committed or edited text message carries a previewable URL whose server unfurl
     * has not yet populated `link_preview` (for example before `pg_net` finishes or in environments
     * without Vault webhook secrets), nudges `unfurl-link` in the background and stores the result.
     */
    private fun scheduleMessageUnfurlIfNeeded(
        message: Message,
        suppressLinkPreview: Boolean,
        optimisticFallback: LinkPreview? = null,
    ) {
        if (!legacyWriteFixturesEnabled || suppressLinkPreview || message.linkPreview != null) return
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
    private suspend inline fun <T> withNetworkRetry(block: () -> T): T {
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
        // The server rejected it (or it never got there): it may be discarded again.
        store.updateDelivery(clientId) { it.copy(committing = false) }
        store.updateOutgoing(clientId) { it.copy(status = OutgoingMessageStatus.Failed(error)) }
        if (clientId !in store.localOnly.value) persist(store, clientId)
    }

    /** A synchronous outbox barrier before sending direct ciphertext under a particular key. */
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
    private suspend fun cleanUp(clientId: ClientMessageId, delivery: Delivery) {
        delivery.plan?.let { deleteScratchFiles(clientId, it) } ?: run {
            files.delete(files.outboxDirectory(clientId.value))
            files.delete(files.child(files.downloadsDirectory(), "mls-${clientId.value}"))
            (delivery.draft as? MessageDraft.VoiceNote)?.let { files.delete(it.recording.file.uri) }
        }
        // MLS native outbox attempts may still publish after a lost response. Their encrypted
        // objects are immutable and must NOT be deleted by an optimistic UI discard.
        val legacyPaths = delivery.uploadedPaths.filterNot { it.startsWith(MlsMediaPath.PREFIX) }
        if (legacyPaths.isNotEmpty()) {
            suspendRunCatching { media.delete(legacyPaths) }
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
        val userId = owner.userId.value ?: return null
        return stores.value[storeKey(userId, conversationId)]
    }

    private fun storeKey(userId: String, conversationId: ConversationId): String = "$userId/${conversationId.value}"

    private fun isFatal(error: Throwable): Boolean {
        val reason = error.toMessageError()
        return reason == MessageError.ConversationNotFound || reason == MessageError.SessionExpired
    }

    /** One forward the user asked for: what it copies, where to, and the id it is stored under. */
    private class PendingForward(val ownerId: String, val sourceId: String, val targetId: String, val clientId: String) {
        fun matches(userId: String, sourceMessageId: MessageId, targetConversationId: ConversationId): Boolean =
            ownerId == userId && sourceId == sourceMessageId.value && targetId == targetConversationId.value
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

        /** Content type of a sealed object: nothing about what the file is may reach Storage. */
        const val SEALED_CONTENT_TYPE: String = "application/octet-stream"

        /** Suffix of the ciphertext copy of a file while it is being uploaded. */
        private const val SEALED_SUFFIX: String = ".sealed"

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
    }
}

/** Joins the stored messages and the unconfirmed ones into what the user sees. */
internal fun timelineOf(viewerId: String, stored: PagedList<Message>, outgoing: List<OutgoingMessage>): MessageTimeline {
    val visibleOutgoing = if (outgoing.isEmpty()) {
        outgoing
    } else {
        val confirmed = HashSet<ClientMessageId>()
        for (message in stored.items) if (message.senderId.value == viewerId) confirmed += message.clientId
        outgoing.filter { message ->
            // A colliding row did not confirm this attempt. Preserve the failed bubble even when
            // that older row is fetched, so the security warning survives a timeline refresh.
            message.clientId !in confirmed ||
                (message.status as? OutgoingMessageStatus.Failed)?.error == MessageError.ConfirmationUnknown
        }
    }
    return MessageTimeline(
        viewerId = UserId(viewerId),
        messages = stored.items,
        outgoing = visibleOutgoing,
        hasOlderMessages = stored.hasMore,
        isLoaded = stored.isLoaded,
    )
}
