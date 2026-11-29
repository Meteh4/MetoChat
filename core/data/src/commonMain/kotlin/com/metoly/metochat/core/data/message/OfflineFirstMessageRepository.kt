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
import com.metoly.metochat.core.data.e2ee.MlsFailureCode
import com.metoly.metochat.core.data.e2ee.MlsOutgoingCommitResult
import com.metoly.metochat.core.data.e2ee.MlsOutgoingMessageSender
import com.metoly.metochat.core.data.e2ee.mlsFailureCode
import com.metoly.metochat.core.data.e2ee.MlsLeafEpochReach
import com.metoly.metochat.core.data.e2ee.MlsLeafProcessingStore
import com.metoly.metochat.core.data.e2ee.UnavailableMlsLeafProcessingStore
import com.metoly.metochat.core.data.e2ee.MlsReceiveAdmission
import com.metoly.metochat.core.data.e2ee.MlsReceiveAdmissionUnavailable
import com.metoly.metochat.core.data.e2ee.MessageMetadataProtector
import com.metoly.metochat.core.data.e2ee.GroupSendMode
import com.metoly.metochat.core.data.e2ee.GroupMessageSeal
import com.metoly.metochat.core.data.e2ee.GroupPollBallot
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
import com.metoly.metochat.core.domain.message.AuthenticatedPollVote
import com.metoly.metochat.core.domain.message.EncryptedPollBallotCodec
import com.metoly.metochat.core.domain.message.PollBallotContext
import com.metoly.metochat.core.domain.message.tallyEncryptedPoll
import com.metoly.metochat.core.domain.message.MessageActionPolicy
import com.metoly.metochat.core.domain.message.MessageLinks
import com.metoly.metochat.core.domain.message.repository.DirectMessageParticipants
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.domain.message.withVotes
import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.LinkPreview
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.GroupEpochAccess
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
import com.metoly.metochat.core.model.message.isSealableEndToEnd
import com.metoly.metochat.core.model.message.withEditedText
import com.metoly.metochat.core.model.message.withOpenedContent
import com.metoly.metochat.core.model.media.FileKey
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.model.paging.SearchPage
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.EncryptedMessage
import com.metoly.metochat.core.data.e2ee.E2eeKeyManager
import com.metoly.metochat.core.data.media.ciphertextSha256
import com.metoly.metochat.core.data.media.EncryptedFiles
import com.metoly.metochat.core.network.media.MediaRemoteDataSource
import com.metoly.metochat.core.network.message.MessageRemoteDataSource
import com.metoly.metochat.core.network.message.dto.SendEncryptedMessageRequestDto
import com.metoly.metochat.core.network.message.dto.SendGroupEncryptedMessageRequestDto
import com.metoly.metochat.core.network.message.dto.MessageChangesDto
import com.metoly.metochat.core.network.message.dto.MessageDto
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
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.io.buffered

private fun GroupMessageSeal.failureDiagnosticCode(): String = when (this) {
    is GroupMessageSeal.Refused -> reason.mlsFailureCode().value
    is GroupMessageSeal.Sealed -> MlsFailureCode.SealFailed.value
}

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
    private val crypto: CryptoPlatform,
    private val e2ee: E2eeKeyManager,
    private val preparer: MessagePreparer,
    private val files: LocalFileStore,
    private val messages: MessageDao,
    private val pagingStates: PagingStateDao,
    private val metadata: MetadataDao,
    private val transactions: LocalTransactions,
    private val outbox: OutboxWriter,
    private val metadataProtector: MessageMetadataProtector,
    private val owner: LocalDataOwner,
    private val network: NetworkMonitor,
    private val applicationScope: CoroutineScope,
    private val clock: Clock,
    /** Group sealing (ADR 0057); `null` keeps every group on its legacy path. */
    private val groupSession: GroupMessageCipherSession? = null,
    /** Server rollout switch for groups (ADR 0057); `null` keeps every group on its legacy path. */
    private val groupGate: GroupEncryptionGate? = null,
    /** Explicit Ready admission consumed before any incoming group plaintext is released. */
    private val mlsReceiveAdmission: MlsReceiveAdmission = MlsReceiveAdmissionUnavailable,
    /** Real message-page/change-sync caller for serialized OpenMLS application rows. */
    private val mlsIncomingProcessor: MlsIncomingMessageProcessor = UnavailableMlsIncomingMessageProcessor,
    /** Android's owner-bound MLS producer; unavailable targets keep their explicit legacy boundary. */
    private val mlsOutgoing: MlsOutgoingMessageSender? = null,
    private val newClientId: () -> String = { Uuid.random().toString() },
    private val cryptoDispatcher: CoroutineDispatcher = Dispatchers.Default,
    /**
     * The local per-leaf ledger behind [groupEpochAccess] (P03-046, P03-047). Read to decide whether an
     * open attempt is this device's to make; never written from the timeline path.
     */
    private val mlsLeafProcessing: MlsLeafProcessingStore = UnavailableMlsLeafProcessingStore,
) : MessageRepository {

    private inner class ConversationStore(val userId: String, val conversationId: ConversationId) {

        /** Unconfirmed messages, newest first. */
        val outgoing = MutableStateFlow<List<OutgoingMessage>>(emptyList())
        val ballotRefresh = MutableStateFlow(0)

        /** Last decoded device window, replayed immediately when this chat is opened again. */
        val stored = MutableStateFlow<PagedList<Message>?>(null)

        /** Fair (FIFO) lock: one `send_message` at a time keeps the user's order on the server. */
        val sendMutex = Mutex()

        /** The exact sealed RPC payload lives in each [Delivery], including across restarts. */
        val deliveries = MutableStateFlow<Map<ClientMessageId, Delivery>>(emptyMap())
        /**
         * Direct poll ballots are sealed to the peer, so this device cannot open its own server
         * echo to rebuild the optimistic tally. Keep the authenticated local choice only for this
         * process; the server row remains ciphertext and the value is discarded with the owner
         * store.
         */
        val localPollVotes = MutableStateFlow<Map<MessageId, List<String>>>(emptyMap())
        /**
         * A confirmed own MLS echo cannot be decrypted by the standard OpenMLS client that just
         * consumed its sender generation. Keep the already-authenticated local content in memory
         * only, keyed by the exact server transport; the Room row remains ciphertext. This cache is
         * installation/session scoped and bounded, so a refresh can render the own echo without
         * turning the encrypted row into plaintext at rest.
         */
        val confirmedMlsContent = MutableStateFlow<Map<MessageId, ConfirmedMlsEcho>>(emptyMap())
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
            for (message in fetched) entities += sealRow(message.toEntity())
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
                    // Sign-out/account switch must release the in-memory own-echo plaintext along
                    // with the rest of the old conversation store, not wait for garbage collection.
                    store.confirmedMlsContent.value = emptyMap()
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
            if (userId == null) emptyFlow() else {
                val currentStore = store(userId, conversationId)
                // The pager inside watch() already refreshes the stored rows on every realtime
                // signal. This second subscriber exists only because ballots (poll votes) are not
                // message rows: an unchanged timeline still has to be re-opened so the counts
                // follow the vote. A burst of signals needs ONE re-open pass, not one full
                // decrypt/row-mapping pass per signal (F04/F05). onStart sits below the debounce
                // so the first composition is not held back by the coalescing window.
                val reopenSignals = remote.messageChanges(conversationId.value)
                    .debounce(REALTIME_REOPEN_DEBOUNCE_MILLIS)
                    .onStart { emit(Unit) }
                // A locally pinned peer key or freshly loaded private identity can make an
                // unchanged ciphertext readable. These triggers stay immediate, not coalesced.
                combine(
                    watch(currentStore),
                    reopenSignals,
                    currentStore.ballotRefresh,
                    network.isOnline,
                    e2ee.observeReadiness(conversationId),
                ) { result, _, _, _, _ -> result }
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

    /**
     * Opens the poll content of a timeline in memory; all stored message rows stay ciphertext.
     *
     * A group poll is sealed with its group key, so it is opened, voted and counted in its own pass;
     * a direct poll keeps the pinned-peer-key path. Neither pass ever looks at the other's rows.
     */
    private suspend fun openEncryptedPolls(conversationId: ConversationId, viewerId: String, timeline: MessageTimeline): MessageTimeline {
        // A direct ballot is encrypted for the peer, not for the sender's own device. The local
        // choice is therefore an authenticated session overlay until the peer (or a later server
        // projection) supplies a ballot this device can open.
        val localVotes = existingStore(conversationId)?.localPollVotes?.value.orEmpty()
        return openGroupPolls(
            conversationId,
            viewerId,
            openDirectEncryptedPolls(conversationId, viewerId, timeline, localVotes),
        )
    }

    /** The direct-chat pass: a poll sealed for the conversation's pinned peer key. */
    private suspend fun openDirectEncryptedPolls(
        conversationId: ConversationId,
        viewerId: String,
        timeline: MessageTimeline,
        localVotes: Map<MessageId, List<String>>,
    ): MessageTimeline {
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
            val opened = openEncryptedPollWithReply(message, authorKey, expectedSelfCopy = message.senderId.value == viewerId)
                ?: return@mapNotNull null
            val poll = (opened.content as MessageContent.Poll).poll
            message.withOpenedContent(opened) to poll.copy(
                votesAvailable = false,
                options = poll.options.map { it.copy(votes = 0, selected = false) },
            )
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
            val localVote = localVotes[message.id]
            var usedLocalVote = false
            rows?.forEach { row ->
                // The sender's direct ballot is encrypted to the peer, so the local device cannot
                // decrypt its own server echo. Use the choice recorded immediately after the
                // authenticated write, but still refuse an own row whose sender key no longer
                // belongs to this device.
                if (row.voterId == viewerId && localVote != null) {
                    if (row.senderKeyId == crypto.fingerprintOf(ownKey)) {
                        ballots += AuthenticatedPollVote(viewerId, localVote)
                        usedLocalVote = true
                    } else {
                        valid = false
                    }
                    return@forEach
                }
                val key = when (row.voterId) { viewerId -> ownKey; peerId -> peerKey; else -> null }
                val ballot = key?.let {
                    codec.open(EncryptedMessage(row.ciphertext, row.nonce, row.senderKeyId),
                        PollBallotContext(conversationId.value, message.id.value, row.voterId), it)
                }
                if (ballot == null) valid = false else ballots += ballot
            }
            // A successful local vote can be visible before the backend projection arrives. Do
            // not fabricate it when a row is present: a malformed/replayed row must keep the
            // whole tally unavailable instead of being hidden by the optimistic overlay.
            if (valid && rows != null && rows.none { it.voterId == viewerId } && localVote != null && !usedLocalVote) {
                ballots += AuthenticatedPollVote(viewerId, localVote)
            }
            val result = if (valid && ballots.map { it.voterId }.distinct().size == ballots.size) {
                tallyEncryptedPoll(poll, ballots, participants, viewerId)?.copy(votesAvailable = true)
            } else null
            message.id.value to message.copy(content = MessageContent.Poll(result ?: poll))
        }
        return timeline.copy(messages = timeline.messages.map { message ->
            opened[message.id.value] ?: message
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
            val opened = openGroupMessage(message) ?: return@mapNotNull null
            val poll = (opened.content as? MessageContent.Poll)?.poll ?: return@mapNotNull null
            message.withOpenedContent(opened) to poll.copy(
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
            message.id.value to message.copy(content = MessageContent.Poll(result ?: poll))
        }
        return timeline.copy(messages = timeline.messages.map { message ->
            opened[message.id.value] ?: message
        })
    }

    /** Opens a poll only if the row's author matches the authenticated ciphertext key. */
    private fun openEncryptedPoll(
        message: Message,
        expectedAuthorKey: String,
        expectedSelfCopy: Boolean,
    ): com.metoly.metochat.core.model.message.MessagePoll? =
        (openEncryptedPollWithReply(message, expectedAuthorKey, expectedSelfCopy)?.content as? MessageContent.Poll)?.poll

    /** Only authenticated poll envelopes can supply a reply snapshot to the opened timeline. */
    private fun openEncryptedPollWithReply(
        message: Message,
        expectedAuthorKey: String,
        expectedSelfCopy: Boolean,
    ): SealedContent.Opened.Content? {
        val content = message.content as? MessageContent.Encrypted ?: return null
        return runCatching {
            if (content.senderKeyId.isBlank() || crypto.fingerprintOf(expectedAuthorKey) != content.senderKeyId) return null
            val plain = crypto.decryptSession(
                EncryptedMessage(content.ciphertext, content.nonce, content.senderKeyId),
                expectedSenderKeys = listOf(expectedAuthorKey),
                expectedSelfCopy = expectedSelfCopy,
            )
            val opened = SealedContent.open(plain, SealedContent.Context(message.conversationId.value, message.clientId.value))
            (opened as? SealedContent.Opened.Content)?.takeIf { it.content is MessageContent.Poll }
        }.getOrNull()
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
        store.deliveries.update { it + (clientId to Delivery(draft = draft, plan = plan, replyTo = replyTo)) }
        store.outgoing.update { listOf(message) + it }
        persist(store, clientId)
        deliver(store, clientId)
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
        replyTo: ReplyPreview?,
    ): MessageContent.Encrypted? {
        if (!content.isSealableEndToEnd) return null
        val remotePublicKey = peerKey ?: return null
        val context = SealedContent.Context(
            conversationId = conversationId.value,
            clientId = clientId.value,
        )
        return runCatching {
            val encrypted = crypto.encryptSession(remotePublicKey, SealedContent.encode(content, context, replyTo))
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
     */
    private suspend fun sealGroup(
        content: MessageContent,
        conversationId: ConversationId,
        clientId: ClientMessageId,
        replyTo: ReplyPreview?,
    ): MessageContent.Encrypted? {
        if (!content.isSealableEndToEnd) return null
        // A poll is sealable here too: its question and options travel inside the envelope, and its
        // ballots are sealed separately with the voter's own epoch key (ADR 0057).
        val session = groupSession ?: return null
        val context = SealedContent.Context(
            conversationId = conversationId.value,
            clientId = clientId.value,
        )
        val plaintext = runCatching { SealedContent.encode(content, context, replyTo) }.getOrNull() ?: return null
        val sealed = session.seal(conversationId.value, clientId.value, plaintext)
        if (sealed !is GroupMessageSeal.Sealed) {
            log.w {
                "Group E2EE: sealing was refused; the message is not sent " +
                    "code=${sealed.failureDiagnosticCode()}"
            }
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
    override suspend fun openGroupContent(message: Message): MessageContent? = openGroupMessage(message)?.content

    /**
     * Whether this installation's leaf could open one group epoch at all (P03-047), answered from its own
     * durable ledger and nothing else. `Unknown` when there is no ledger to ask: the row then stays
     * sealed exactly as it does today, because a missing report is never evidence that history is
     * readable — and it is never evidence that a message should be re-encrypted for a device either.
     */
    override suspend fun groupEpochAccess(conversationId: ConversationId, epoch: Long): GroupEpochAccess =
        when (mlsLeafProcessing.reachFor(conversationId.value, epoch)) {
            MlsLeafEpochReach.Reachable -> GroupEpochAccess.Openable
            MlsLeafEpochReach.BeforeThisLeafJoined -> GroupEpochAccess.BeforeThisDevice
            MlsLeafEpochReach.OutsideRetainedEpochs -> GroupEpochAccess.OutsideRetainedEpochs
            MlsLeafEpochReach.Unknown -> GroupEpochAccess.Unknown
        }

    override suspend fun openGroupMessage(message: Message): SealedContent.Opened.Content? {
        // This is the deployed incoming ciphertext release path. A native provider reader may be
        // unavailable or recovery may still be running; in either case the ciphertext stays sealed
        // and the UI receives no plaintext. Manual construction without an admission is also
        // fail-closed through MlsReceiveAdmissionUnavailable.
        return mlsReceiveAdmission.withReadyReceive { openGroupMessageWithoutRecoveryGate(message) }
    }

    private suspend fun openGroupMessageWithoutRecoveryGate(message: Message): SealedContent.Opened.Content? {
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
            is SealedContent.Opened.Content -> opened
            is SealedContent.Opened.RawText -> SealedContent.Opened.Content(MessageContent.Text(opened.text))
            is SealedContent.Opened.Refused -> null
        }
    }

    /** Never route QR-era chat content through a server-side plaintext forward or search. */
    override suspend fun requiresSealedSend(conversationId: ConversationId): Boolean = true

    /**
     * The peer keys [conversationId] is pinned to (ADR 0048). Empty for a plaintext conversation.
     *
     * A ciphertext in the conversation is proof that it is encrypted, so this also pins the peer
     * key when the conversation was created by the other side.
     */
    override suspend fun e2eePeerKeys(conversationId: ConversationId): List<String> =
        e2ee.peerKeys(conversationId)

    override suspend fun pinnedPeerKeyForOpening(conversationId: ConversationId): String? =
        e2ee.pinnedPeerKey(conversationId)

    override suspend fun isPeerKeyUntrusted(conversationId: ConversationId): Boolean =
        e2ee.isPinnedPeerKeyUntrusted(conversationId)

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
            // DeliveryUnknown is different: the protected MLS envelope is retained and the next
            // delivery path must perform P03-044 confirmation before reusing it.
            val failure = (failed?.status as? OutgoingMessageStatus.Failed)?.error
            val delivery = store.deliveries.value[clientId]
            val hasExactRecoveryEnvelope = failure != MessageError.DeliveryUnknown ||
                delivery?.mlsEnvelope != null
            retried = failed != null && failure != MessageError.ConfirmationUnknown &&
                hasExactRecoveryEnvelope && clientId in store.deliveries.value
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
        outbox.remove(store.userId, store.conversationId, clientId, delivery)
        applicationScope.launch { cleanUp(store.userId, clientId, delivery) }
    }

    override suspend fun editMessage(messageId: MessageId, text: String?): EmptyResult<MessageError> =
        runAction("Editing a message") {
            val stored = storedMessage(messageId)
            val content = stored?.content
            if (stored != null && content is MessageContent.Encrypted) {
                // ADR 0084 option A: a message whose exact ciphertext is still in the durable outbox
                // may not be edited. Re-sealing would produce a second envelope at the current epoch
                // while the original is still being retried, and the retry path is the one P04-024
                // protects — it must keep retrying the bytes it already sealed. Refusing here keeps
                // one row, one envelope, one epoch, and states the reason to the caller.
                if (isAwaitingDurableDelivery(stored)) {
                    throw MessagePreparationException(MessageError.ActionNotAllowed)
                }
                // A sealed row has no body the server could write into (ADR 0048 §2.3): the edit is
                // applied inside the ciphertext, here, and only the new ciphertext is sent.
                editEncrypted(stored, content, text)
                return@runAction
            }
            // An old plaintext row in a conversation that now seals its messages: editing it would
            // write new text in the clear, so the edit is refused instead (ADR 0048, ADR 0057).
            if (stored != null && requiresSealedSend(stored.conversationId)) {
                throw MessagePreparationException(MessageError.ActionNotAllowed)
            }
            val updated = remote.editMessage(messageId.value, text).toDomain()
            storeIfPresent(updated)
            scheduleMessageUnfurlIfNeeded(updated, suppressLinkPreview = false)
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
        if (!e2ee.matchesPinnedDirectoryKey(message.conversationId, peerKey)) {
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
            is SealedContent.Opened.Content -> result
            is SealedContent.Opened.RawText -> SealedContent.Opened.Content(MessageContent.Text(result.text))
            is SealedContent.Opened.Refused ->
                throw MessagePreparationException(MessageError.DecryptionFailed)
        }
        val sealed = suspendRunCatching {
            crypto.encryptSession(peerKey, SealedContent.encode(opened.content.withEditedText(text), context, opened.replyTo))
        }.getOrElse { error -> throw MessagePreparationException(MessageError.EncryptionFailed, error) }
        if (!e2ee.canSendToPinnedKey(message.conversationId, peerKey)) {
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
            is SealedContent.Opened.Content -> result
            is SealedContent.Opened.RawText -> SealedContent.Opened.Content(MessageContent.Text(result.text))
            is SealedContent.Opened.Refused ->
                throw MessagePreparationException(MessageError.DecryptionFailed)
        }
        val sealed = session.seal(groupId, clientId, SealedContent.encode(opened.content.withEditedText(text), context, opened.replyTo))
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
                messages.upsert(listOf(sealRow(deleted.toEntity())))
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
            row.toDomain().withReaction(UserId(viewerId), emoji).toEntity().keepingMetadataOf(row)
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
     * Plaintext polls show an optimistic vote and restore it on failure. Encrypted polls send a
     * sealed ballot and refresh the locally derived result only after the server confirms it.
     */
    override suspend fun voteOnPoll(
        conversationId: ConversationId,
        messageId: MessageId,
        optionIds: List<String>,
    ): EmptyResult<MessageError> {
        if (owner.userId.value == null) return AppResult.Failure(MessageError.SessionExpired)
        if (!network.isOnline.value) return AppResult.Failure(MessageError.Network)
        val before = messages.get(messageId.value)
        val stored = before?.toDomain()
        if (stored?.content is MessageContent.Encrypted) {
            return voteEncryptedPoll(conversationId, stored, optionIds)
        }
        val previewed = before?.let { row ->
            row.toDomain().withVotes(optionIds)?.toEntity()?.keepingMetadataOf(row)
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

    private suspend fun voteEncryptedPoll(conversationId: ConversationId, message: Message, optionIds: List<String>): EmptyResult<MessageError> {
        val viewer = owner.userId.value ?: return AppResult.Failure(MessageError.SessionExpired)
        if (message.conversationId != conversationId) return AppResult.Failure(MessageError.MessageNotFound)
        val content = message.content as? MessageContent.Encrypted
        if (content?.groupEpoch != null) return voteGroupPoll(conversationId, message, optionIds)
        val peer = e2ee.peerIdOf(conversationId) ?: return AppResult.Failure(MessageError.EncryptionFailed)
        val key = e2ee.peerKeys(conversationId).singleOrNull()
            ?: return AppResult.Failure(MessageError.VerificationRequired)
        if (!e2ee.matchesPinnedDirectoryKey(conversationId, key)) return AppResult.Failure(MessageError.VerificationRequired)
        val ownKey = crypto.identityOrNull()?.publicKey ?: return AppResult.Failure(MessageError.EncryptionFailed)
        val authorKey = when (message.senderId.value) { viewer -> ownKey; peer -> key; else -> return AppResult.Failure(MessageError.EncryptionFailed) }
        val poll = openEncryptedPoll(message, authorKey, expectedSelfCopy = message.senderId.value == viewer)
            ?: return AppResult.Failure(MessageError.EncryptionFailed)
        if (optionIds.size != optionIds.distinct().size || optionIds.any { id -> poll.options.none { it.id == id } } ||
            (!poll.multiple && optionIds.size > 1)
        ) return AppResult.Failure(MessageError.InvalidPoll)
        val ballot = EncryptedPollBallotCodec(crypto).seal(PollBallotContext(conversationId.value, message.id.value, viewer), optionIds, key)
            ?: return AppResult.Failure(MessageError.EncryptionFailed)
        if (!e2ee.canSendToPinnedKey(conversationId, key)) return AppResult.Failure(MessageError.VerificationRequired)
        return suspendRunCatching {
            remote.setEncryptedPollBallot(message.id.value, ballot.ciphertext, ballot.nonce, ballot.senderKeyId)
            existingStore(conversationId)?.let { store ->
                // The ballot is encrypted for the peer. Keep the just-authenticated choice only
                // as a render overlay until a decryptable participant projection is available.
                store.localPollVotes.update { current -> current + (message.id to optionIds.toList()) }
                store.ballotRefresh.update { it + 1 }
            }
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
            log.w {
                "Group E2EE: the ballot could not be sealed " +
                    "code=${ballot.failureDiagnosticCode()}"
            }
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

    override suspend fun storedMessage(messageId: MessageId): Message? =
        messages.get(messageId.value)?.let { row -> openRow(row).toDomain() }

    /** A server-side copy cannot encrypt for the target; callers must re-send from this device. */
    override suspend fun forwardMessage(sourceMessageId: MessageId, targetConversationId: ConversationId): EmptyResult<MessageError> =
        AppResult.Failure(MessageError.ActionNotAllowed)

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

    /**
     * The columns beside a sealed row's ciphertext are sealed too (P01-018): the quote's text and the resolved link title are content, and they used to sit in the
     * clear in the same row. Only `is_encrypted` rows are touched — a plaintext conversation is stored as the user typed it, which the cache policy states as a
     * product choice.
     */
    private suspend fun sealRow(entity: MessageEntity): MessageEntity {
        val userId = owner.userId.value ?: return entity
        return metadataProtector.sealEntity(userId, entity)
    }

    private suspend fun openRow(entity: MessageEntity): MessageEntity {
        val userId = owner.userId.value ?: return entity
        return metadataProtector.openEntity(userId, entity)
    }

    /**
     * Keeps the sealed metadata columns of [before] on a row that only changes its reactions, votes or deleted state.
     *
     * Those paths decode the row, change one field and write it back; without this the quote and the preview would be dropped on a reaction, because the decoded
     * row has no plaintext quote to re-encode.
     */
    private fun MessageEntity.keepingMetadataOf(before: MessageEntity): MessageEntity = copy(
        replyJson = before.replyJson,
        linkPreviewJson = before.linkPreviewJson,
    )

    /**
     * Routes every server-delivered row through the serialized-MLS caller before it is persisted.
     * Realtime is a change signal rather than a message payload, so this is the common boundary for
     * page refreshes and `get_message_changes` catch-up alike.
     */
    private suspend fun processIncomingMessages(
        rows: List<MessageDto>,
        store: ConversationStore? = null,
    ): List<Message> {
        val processed = ArrayList<Message>(rows.size)
        for (row in rows) {
            store?.let { reconcileConfirmedMlsEcho(it, row) }
            // A page refresh can replay a row whose native receive was already committed. Supply
            // the locally released copy so the replay/refusal path cannot overwrite it with the
            // server's intentionally opaque MLS placeholder.
            val existing = if (row.mlsTransport.isNullOrBlank()) {
                null
            } else {
                messages.get(row.id)?.let { openRow(it).toDomain() }
            }
            processed += mlsIncomingProcessor.process(row, existing)
        }
        return processed
    }

    /**
     * Replaces the stored copy of [message]. A message that is not on the device is left alone:
     * storing it could create a gap in the stored timeline; it arrives with its page.
     */
    private suspend fun storeIfPresent(message: Message) {
        val entity = sealRow(message.toEntity())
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
            // Native receive owns its own durable journal transaction. Process rows before opening
            // the ordinary message-cache transaction below; nested Room transactions would obscure
            // the required journal/provider/application ordering.
            val incomingRows = processChangedMessages(currentStore, changes.messages)
            transactions.write {
                applyChanges(currentStore, changes, incomingRows)
                metadata.put(MetadataEntity(name = cursorKey, value = changes.nextSince.toString()))
            }
            if (!changes.hasMore) return
            // Pages continue exactly where the previous one ended (no overlap needed).
            since = changes.nextSince
        }
    }

    private suspend fun processChangedMessages(
        store: ConversationStore,
        changes: List<MessageDto>,
    ): List<MessageEntity> {
        val rows = mutableListOf<MessageEntity>()
        for (change in changes) {
            reconcileConfirmedMlsEcho(store, change)
            val existing = if (change.mlsTransport.isNullOrBlank()) {
                null
            } else {
                messages.get(change.id)?.let { openRow(it).toDomain() }
            }
            val processed = mlsIncomingProcessor.process(change, existing)
            rows += sealRow(processed.toEntity())
        }
        return rows
    }

    private fun reconcileConfirmedMlsEcho(store: ConversationStore, row: MessageDto) {
        val remembered = store.confirmedMlsContent.value[MessageId(row.id)] ?: return
        if (row.senderId != store.userId || row.deletedAt != null || !row.isEncrypted || row.mlsTransport != remembered.transport) {
            store.confirmedMlsContent.update { it - MessageId(row.id) }
        }
    }

    private fun rememberConfirmedMlsEcho(
        store: ConversationStore,
        messageId: MessageId,
        transport: String,
        content: MessageContent,
    ) {
        store.confirmedMlsContent.update { current ->
            val next = current.toMutableMap()
            next[messageId] = ConfirmedMlsEcho(transport = transport, content = content)
            while (next.size > MAX_CACHED_MLS_ECHOES) next.remove(next.keys.first())
            next
        }
    }

    private suspend fun applyChanges(
        store: ConversationStore,
        changes: MessageChangesDto,
        rows: List<MessageEntity>,
    ) {
        changes.clearedAt?.let { clearedAt ->
            // The clear operation may remove an arbitrary prefix of this conversation. Drop the
            // whole ephemeral echo cache rather than retaining plaintext for a row no longer shown.
            store.confirmedMlsContent.value = emptyMap()
            messages.deleteSentUpTo(store.conversationId.value, clearedAt.toEpochMicros())
        }
        if (changes.removedIds.isNotEmpty()) {
            val removed = changes.removedIds.mapTo(HashSet<MessageId>()) { MessageId(it) }
            store.confirmedMlsContent.update { current -> current.filterKeys { it !in removed } }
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
                send(
                    AppResult.Success(
                        timelineAssembler.of(cached, store.outgoing.value, store.confirmedMlsContent.value),
                    ),
                )
            }
            launch {
                combine(
                    store.stored.filterNotNull(),
                    store.outgoing,
                    store.confirmedMlsContent,
                ) { list, outgoing, confirmedMlsContent ->
                    timelineAssembler.of(list, outgoing, confirmedMlsContent)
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
                        (cached ?: openRow(row).toDomain()).also { next[row.id] = row to it }
                    }
                    known = next
                    emit(PagerEvent.Loaded(PagedList(items, event.list.hasMore, event.list.isLoaded)))
                }
            }
        }
    }

    /**
     * True when this message's ciphertext has entered the durable outbox and has not been confirmed.
     *
     * The outbox keeps the exact sealed envelope so a resend sends the same bytes (P04-024). Editing
     * such a message would seal a different envelope at the current epoch while the original stays
     * queued, so the recipient could receive both. ADR 0084 option A refuses the edit instead.
     */
    private suspend fun isAwaitingDurableDelivery(message: Message): Boolean =
        outbox.contains(message.clientId)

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
        // Avoid a new delivery's own preparation/persistence after this sender observed an
        // uncertain local commit. This point-in-time check is not a cross-writer transaction.
        if (mlsOutgoing?.isLocalCommitUncertain() == true) return
        val initial = store.deliveries.value[clientId] ?: return
        // An MLS envelope is resumed by the dedicated MLS transport branch in commit(). It is never
        // reinterpreted as a direct or sender-key ciphertext, and its exact Base64url bytes remain
        // inside the protected outbox while provider/network confirmation is pending.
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
        // The authoritative gate covers restarts, retries, forwards, polls and every file kind.
        // A new direct chat may fetch its first key here (TOFU). If the key is absent, changed or
        // explicitly rejected, stop before even preparing a file. A new key never silently replaces
        // an old pin; retries stay bound to their original peer and sender identity.
        if (e2ee.isEndToEnd(store.conversationId)) {
            if (e2ee.pinnedPeerKey(store.conversationId) == null) {
                // Try once now; no key must fail visibly, not park a draft to leave later.
                e2ee.stateFor(store.conversationId)
            }
            if (!e2ee.canSendToPinnedKey(store.conversationId, e2ee.pinnedPeerKey(store.conversationId))) {
                fail(store, clientId, MessageError.VerificationRequired)
                return
            }
        }
        val plan = initial.plan ?: prepare(store, clientId, initial.draft) ?: return
        // A direct pin or designation is local and works offline. A fresh group attempt needs a
        // definite rollout answer *before* Storage sees any bytes; an unknown answer is not a
        // plaintext fallback. Offline drafts wait for connectivity instead of failing immediately.
        val directSealed = e2ee.isEndToEnd(store.conversationId)
        val groupMode = when {
            initial.mlsEnvelope != null || initial.sealedGroupIntent || initial.sealedContent?.groupEpoch != null -> GroupSendMode.SealedGroup
            directSealed || groupGate == null -> GroupSendMode.Direct
            else -> {
                network.awaitOnline()
                groupGate.sendMode(store.conversationId.value)
            }
        }
        val groupSealed = groupMode == GroupSendMode.SealedGroup
        val mlsEnabled = mlsOutgoing?.enabled == true
        // P03-048: a row that already carries a durable MLS envelope is MLS-bound. Without the MLS
        // route it is blocked with its own reason — never handed to the legacy group cipher, which
        // would put different bytes under a canonical client id the MLS ledger already used, and never
        // sent as plaintext. The exact protected envelope stays in the outbox until the group resolves.
        if (outgoingMlsRoute(
                mlsBound = initial.mlsEnvelope != null,
                mlsAvailable = mlsEnabled,
                groupSealed = groupSealed,
            ) == OutgoingMlsRoute.Blocked
        ) {
            fail(store, clientId, MessageError.GroupUnresolved)
            return
        }
        if ((!directSealed && !groupSealed) ||
            (groupSealed && groupSession == null && !mlsEnabled)
        ) {
            // Without a pinned direct key or an enabled group session, fail before Storage sees
            // even one plaintext byte. First-use pins need not be identity-verified.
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
                if (!e2ee.matchesPinnedDirectoryKey(store.conversationId, e2ee.pinnedPeerKey(store.conversationId))) {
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
        val keys = store.deliveries.value[clientId]?.mediaKeys.orEmpty().toMutableMap()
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
                var fileKey = keys[file.remotePath].takeIf { sealed }
                // Sealing adds a tag per chunk: a file that fits the limit can still be too large
                // for the bucket once sealed. Refused here, before the file is sealed and uploaded,
                // rather than by Storage after the whole object has crossed the network.
                if (fileKey != null && crypto.sealedFileSize(file.sizeBytes, fileKey) > MessageLimits.MAX_SEALED_FILE_BYTES) {
                    throw MessagePreparationException(MessageError.FileTooLarge(MessageLimits.MAX_FILE_BYTES))
                }
                // **A file key seals exactly one pass.** The chunk nonce is the key's prefix plus the chunk index, and the
                // provider refuses to encrypt twice under a nonce it has already used — measured, not assumed: sealing the same
                // file twice with one key throws `EncryptionFailed` (`aFileKeySealsOnePassAndASecondEncryptionIsRefused`).
                //
                // The old comment here said sealing on every attempt was "free of surprises because the nonces are derived from
                // the key". That is exactly backwards: it is *because* they are derived that the second pass is refused. So a
                // retry reuses the scratch a completed pass left behind — sealing writes a `.sealing` file and moves it into
                // place only when the last chunk is out, so a scratch that exists is a complete object — and when the previous
                // pass was interrupted, the key it used is spent and a fresh one is written to the delivery before it seals.
                val scratch = sealedScratchPath(store.userId, clientId, file)
                val existingScratch = if (fileKey == null) null else scratch.takeIf { files.exists(it) }
                if (fileKey != null && existingScratch == null && files.exists("$scratch$SEALING_SUFFIX")) {
                    val fresh = crypto.newFileKey()
                    fileKey = fresh
                    keys[file.remotePath] = fresh
                    store.updateDelivery(clientId) { it.copy(mediaKeys = it.mediaKeys + (file.remotePath to fresh)) }
                    if (!persistDurably(store, clientId)) throw MessagePreparationException(MessageError.Unknown)
                }
                val effectiveKey = fileKey
                // Sealing also yields the digest of the ciphertext it wrote, which is the manifest's `cipher_sha256` (P06-012).
                val sealedFile = when {
                    effectiveKey == null -> null
                    existingScratch != null -> SealedScratch(existingScratch, ciphertextSha256(crypto, files, existingScratch))
                    else -> sealFile(store.userId, clientId, file, effectiveKey)
                }
                val source = sealedFile?.path
                val localPath = source ?: file.localUri
                val sizeBytes = if (effectiveKey == null) file.sizeBytes else crypto.sealedFileSize(file.sizeBytes, effectiveKey)
                val contentType = if (effectiveKey == null) file.contentType else SEALED_CONTENT_TYPE
                val before = done
                withNetworkRetry {
                    // Reopened on every attempt: an interrupted upload starts the file again.
                    files.open(localPath).buffered().use { opened ->
                        media.upload(file.remotePath, opened, sizeBytes, contentType) { sent -> report(before + sent) }
                    }
                }
                done += sizeBytes
                // The manifest is computed from the key and the plaintext size, both known before the upload, plus the digest taken
                // while sealing. It is persisted in the same write as the uploaded path: a manifest that lags its object would let a
                // retry commit a message whose recipient cannot verify it.
                val manifest = if (sealedFile == null || effectiveKey == null) {
                    null
                } else {
                    crypto.buildAttachmentManifest(
                        fileKey = effectiveKey,
                        objectPath = file.remotePath,
                        plainSizeBytes = file.sizeBytes,
                        cipherSha256 = sealedFile.cipherSha256,
                        // P06-014: the object is authenticated against the conversation it was sealed for, so the same bytes offered
                        // to another conversation are refused on the manifest's own word rather than on a coincidence of keys.
                        context = store.conversationId.value,
                    )
                }
                store.updateDelivery(clientId) { delivery ->
                    delivery.copy(
                        uploadedPaths = delivery.uploadedPaths + file.remotePath,
                        mediaManifests = if (manifest == null) {
                            delivery.mediaManifests
                        } else {
                            delivery.mediaManifests + (file.remotePath to manifest)
                        },
                    )
                }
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

    /** A sealed scratch file and the SHA-256 of its bytes: what the upload sends and what the manifest commits to. */
    private class SealedScratch(val path: String, val cipherSha256: String)

    /** Where the sealed copy of [file] lives inside the message's work directory. */
    private fun sealedScratchPath(ownerId: String, clientId: ClientMessageId, file: PendingUpload): String = files.child(
        scratchDirectory(ownerId, clientId),
        "${file.remotePath.substringAfterLast('/')}$SEALED_SUFFIX",
    )

    /**
     * Seals [file] into the message's work directory and returns the scratch path and the ciphertext digest.
     *
     * The bytes are sealed under a temporary name and moved into place only once the last chunk is written, so a scratch file that
     * exists is a **complete** object. That is what lets a retry upload the previous pass's bytes instead of sealing again — which it
     * must, because a key seals one pass and the second encryption is refused.
     */
    private suspend fun sealFile(
        ownerId: String,
        clientId: ClientMessageId,
        file: PendingUpload,
        fileKey: FileKey,
    ): SealedScratch {
        val scratch = sealedScratchPath(ownerId, clientId, file)
        val sealing = "$scratch$SEALING_SUFFIX"
        val result = files.open(file.localUri).buffered().use { source ->
            files.create(sealing).use { sink -> EncryptedFiles.seal(crypto, fileKey, source, sink) }
        }
        files.move(sealing, scratch)
        return SealedScratch(path = scratch, cipherSha256 = result.cipherSha256)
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
        val manifests = store.deliveries.value[clientId]?.mediaManifests.orEmpty()
        val content = plan.content.withSealedFiles(
            remotePathOf = remotePathOf::get,
            keyOf = keys::get,
            manifestOf = manifests::get,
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
                // The recipient pin and current directory key are re-read on each retry. A TOFU
                // first pin is allowed; a changed or rejected key never reaches the RPC.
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
                    recorded.mlsEnvelope != null || recorded.sealedGroupIntent || attemptedSeal?.groupEpoch != null -> GroupSendMode.SealedGroup
                    e2eeState.isE2ee || groupGate == null -> GroupSendMode.Direct
                    else -> groupGate.sendMode(store.conversationId.value)
                }
                val groupSealed = groupMode == GroupSendMode.SealedGroup
                // One route decision for both gates (P03-048): `runDelivery` refused an MLS-bound row
                // whose route is unavailable, and `commit` consults the same rule after uploads, a
                // rollout change, or a process restart may have moved the ground under it.
                val mlsRoute = outgoingMlsRoute(
                    mlsBound = recorded.mlsEnvelope != null,
                    mlsAvailable = mlsOutgoing?.enabled == true,
                    groupSealed = groupSealed,
                )
                if (mlsRoute == OutgoingMlsRoute.Blocked) {
                    fail(store, clientId, MessageError.GroupUnresolved)
                    return
                }
                val useMls = mlsRoute == OutgoingMlsRoute.Mls
                log.i {
                    "[MLS-DIAG] outgoing route conversation=${store.conversationId.value.take(12)} " +
                        "client=${clientId.value.take(12)} groupMode=$groupMode groupSealed=$groupSealed " +
                        "mlsEnabled=${mlsOutgoing?.enabled == true} hasMlsEnvelope=${recorded.mlsEnvelope != null} " +
                        "route=$mlsRoute useMls=$useMls"
                }
                if ((!e2eeState.isE2ee && !groupSealed) ||
                    (groupSealed && groupSession == null && !useMls) ||
                    (groupSealed && plan.uploads.any { it.remotePath !in recorded.mediaKeys })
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
                    // MLS writes its candidate in the atomic outbox boundary below. A queued stale
                    // delivery write here could otherwise overtake an ambiguously committed row.
                    if (!useMls) persist(store, clientId)
                }
                if (useMls) {
                    val sender = mlsOutgoing ?: run {
                        // The route vanished between the gate and here. Blocking is the honest answer;
                        // the legacy cipher below is not (P03-048).
                        fail(store, clientId, MessageError.GroupUnresolved)
                        return
                    }
                    val prior = store.deliveries.value[clientId] ?: return
                    val plaintext = if (prior.mlsEnvelope == null) {
                        val contentToSeal = when (val content = plan.content) {
                            is MessageContent.Poll -> content.copy(poll = content.poll.copy(votesAvailable = false))
                            else -> content
                        }
                        runCatching {
                            SealedContent.encode(
                                contentToSeal,
                                SealedContent.Context(
                                    conversationId = store.conversationId.value,
                                    clientId = clientId.value,
                                ),
                                prior.replyTo,
                            )
                        }.getOrElse {
                            fail(store, clientId, MessageError.EncryptionFailed)
                            return
                        }
                    } else {
                        ByteArray(0)
                    }
                    val outgoing = store.outgoing.value.firstOrNull { it.clientId == clientId } ?: return
                    when (
                        val committed = sender.prepareAndCommit(
                            record = OutboxRecord(
                                message = outgoing.copy(content = plan.content),
                                delivery = prior,
                            ),
                            plaintext = plaintext,
                            kind = plan.request.kind,
                            replyToId = prior.replyTo?.messageId?.value,
                        )
                    ) {
                        is MlsOutgoingCommitResult.Committed -> {
                            if (!store.updateDelivery(clientId) {
                                    it.copy(
                                        committing = true,
                                        sealedGroupIntent = true,
                                        mlsEnvelope = committed.envelope,
                                    )
                                }
                            ) return
                            // commitOutgoing already inserted the sealed envelope in the same
                            // transaction as the candidate state. Do not enqueue a second ordinary
                            // outbox write before the network call; the in-memory copy is only the
                            // retry view and the durable row is already authoritative.
                            sender.submit(
                                conversationId = store.conversationId.value,
                                clientMessageId = clientId.value,
                                envelope = committed.envelope,
                                kind = plan.request.kind,
                                replyToId = prior.replyTo?.messageId?.value,
                                // An existing durable envelope means the public RPC response may have
                                // been lost. P03-044 confirmation is mandatory before this exact
                                // transport is submitted again; the sender never prepares a new
                                // native message for this client ID.
                                confirmBeforeSubmit = prior.mlsEnvelope != null,
                            )
                        }
                        is MlsOutgoingCommitResult.ProviderPending -> {
                            // Keep the exact envelope protected in the outbox, but do not submit it
                            // until the same native candidate flush is confirmed.
                            if (!store.updateDelivery(clientId) {
                                    it.copy(
                                        committing = true,
                                        sealedGroupIntent = true,
                                        mlsEnvelope = committed.envelope,
                                    )
                                }
                            ) return
                            // commitOutgoing already made the exact envelope durable with the
                            // candidate state. Keep it pending without a second queue write while
                            // the provider fence is unresolved.
                            return
                        }
                        MlsOutgoingCommitResult.LocalCommitUnknown -> {
                            // The local transaction may already have sealed this candidate. Do not
                            // persist the stale in-memory delivery or reset its plan over that row.
                            return
                        }
                        MlsOutgoingCommitResult.GroupUnresolved -> {
                            // The group could not be resolved: block visibly and keep the prepared plan
                            // and scratch, so resolving the group is enough for a retry to go (P03-048).
                            fail(store, clientId, MessageError.GroupUnresolved)
                            return
                        }

                        MlsOutgoingCommitResult.Refused -> {
                            fail(store, clientId, MessageError.EncryptionFailed)
                            return
                        }
                        MlsOutgoingCommitResult.CredentialChangeBlocked -> {
                            fail(store, clientId, MessageError.VerificationRequired)
                            return
                        }
                    }
                } else if (e2eeState.isE2ee) {
                    val peerKey = e2eeState.peerKey
                    if (!e2ee.matchesPinnedDirectoryKey(store.conversationId, peerKey)) {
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
                        ?: seal(contentToSeal, peerKey, store.conversationId, clientId, prior.replyTo)
                    if (sealedContent == null) {
                        log.w {
                            "E2EE conversation: content could not be sealed, refusing to send " +
                                "code=${MlsFailureCode.SealFailed.value}"
                        }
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
                            replyToId = prior.replyTo?.messageId?.value,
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
                        ?: sealGroup(plan.content, store.conversationId, clientId, prior.replyTo)
                    val epoch = sealedGroup?.groupEpoch
                    val signature = sealedGroup?.signature
                    if (sealedGroup == null || epoch == null || signature == null) {
                        log.w {
                            "Group E2EE: content could not be sealed, refusing to send " +
                                "code=${MlsFailureCode.SealFailed.value}"
                        }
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
                            replyToId = prior.replyTo?.messageId?.value,
                        ),
                    )
                } else {
                    // A future refactor must not restore the legacy plaintext RPC by accident.
                    fail(store, clientId, MessageError.EncryptionFailed)
                    return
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
            // Stored first: the timeline never shows the message twice or not at all. The durable
            // row remains the authenticated opaque MLS envelope. Standard OpenMLS reports an own-leaf
            // echo as OwnPrivateMessage after the sender generation is consumed, so the exact local
            // plan is retained only in the bounded in-memory render cache below; it is never written
            // into MessageEntity.contentJson as plaintext. Peer/device echoes still go through
            // MlsIncomingMessageProcessor and native OpenMLS receive processing.
            val storedDomain = stored.toDomain()
            val ownMlsContent = if (confirmation.mlsEnvelope != null && stored.senderId == store.userId) {
                confirmation.plan?.content ?: plan.content
            } else {
                null
            }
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
            if (ownMlsContent != null && !confirmation.mlsEnvelope?.transport.isNullOrBlank()) {
                rememberConfirmedMlsEcho(
                    store = store,
                    messageId = storedDomain.id,
                    transport = checkNotNull(confirmation.mlsEnvelope).transport,
                    content = ownMlsContent,
                )
            }
            store.pager.insert(listOf(sealRow(mergedLocal.toEntity())))
            store.outgoing.update { current -> current.filterNot { it.clientId == clientId } }
            store.deliveries.update { it - clientId }
            outbox.remove(store.userId, store.conversationId, clientId, confirmation)
            scheduleMessageUnfurlIfNeeded(
                message = storedDomain,
                // The stored row is intentionally opaque for sealed sends. The plaintext plan is
                // used only to decide whether a URL exists; it is never written to the message row
                // or sent as a preview payload.
                contentForLinkScan = plan.content,
                suppressLinkPreview = plan.request.suppressLinkPreview,
                optimisticFallback = outgoingPreview,
            )
        }
        withContext(NonCancellable) { deleteScratchFiles(store.userId, clientId, plan) }
    }

    /**
     * When a newly committed or edited text message carries a previewable URL whose server unfurl
     * has not yet populated `link_preview` (for example before `pg_net` finishes or in environments
     * without Vault webhook secrets), nudges `unfurl-link` in the background and stores the result.
     *
     * For a sealed message [message.content] is opaque, so [contentForLinkScan] may be the already
     * authenticated in-memory send plan. It is used only for URL detection; the stored entity stays
     * encrypted and the background response is sealed as metadata before it is persisted.
     */
    private fun scheduleMessageUnfurlIfNeeded(
        message: Message,
        suppressLinkPreview: Boolean,
        optimisticFallback: LinkPreview? = null,
        contentForLinkScan: MessageContent = message.content,
    ) {
        if (suppressLinkPreview || message.linkPreview != null) return
        val textContent = contentForLinkScan as? MessageContent.Text ?: return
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
                                messages.upsert(listOf(sealRow(fresh.copy(linkPreview = resolved).toEntity())))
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
        // A non-retryable failure normally releases plaintext scratch immediately. If preparation
        // completed before a later encryption/rollout gate refused the attempt, its plan points at
        // that scratch and would make an explicit retry fail with FileUnreadable after the cleanup.
        // No object has reached Storage in this branch, so the original draft is still the safe retry
        // authority: drop the derived plan and any unused media keys, then prepare it again later.
        val resetPreparedPlan = error == MessageError.EncryptionFailed &&
            store.deliveries.value[clientId]?.uploadedPaths.isNullOrEmpty() &&
            store.deliveries.value[clientId]?.plan?.uploads?.isNotEmpty() == true
        store.updateDelivery(clientId) { delivery ->
            if (resetPreparedPlan) {
                delivery.copy(
                    committing = false,
                    plan = null,
                    mediaKeys = emptyMap(),
                    mediaManifests = emptyMap(),
                )
            } else {
                delivery.copy(committing = false)
            }
        }
        store.updateOutgoing(clientId) { it.copy(status = OutgoingMessageStatus.Failed(error)) }
        persist(store, clientId)
        if (ScratchFiles.decide(ScratchOutcome.Failed(retryable = isRetryableAfterFailure(error))) == ScratchDisposition.Delete) {
            applicationScope.launch { discardScratch(store.userId, listOf(clientId)) }
        }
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
     * A failed send keeps its scratch on purpose: the sealed object in it is what makes the retry cheap instead of a second transcode. This is the other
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
        MessageError.DeliveryUnknown,
        // An unresolved group is somebody else's not-yet-ready state, not a decision about this
        // message: its prepared plan and scratch are what make the retry after the fix cheap.
        MessageError.GroupUnresolved,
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

        /** Content type of a sealed object: nothing about what the file is may reach Storage. */
        const val SEALED_CONTENT_TYPE: String = "application/octet-stream"

        /** Suffix of the ciphertext copy of a file while it is being uploaded. */
        private const val SEALED_SUFFIX: String = ".sealed"

        /** Suffix of the scratch while it is being written; its presence means a sealing pass was interrupted. */
        private const val SEALING_SUFFIX: String = ".sealing"

        /** `delete_messages_for_me` takes at most this many ids per call. */
        private const val MAX_IDS_PER_DELETE = 100
        private const val STARRED_PAGE_SIZE = 30

        /** A search shows the first matches quickly; more of them come page by page. */
        private const val SEARCH_PAGE_SIZE = 30

        /** SQLite limits the number of bound parameters per statement. */
        private const val MAX_IDS_PER_STATEMENT = 500

        /** Messages uploading files at the same time (all conversations). */
        const val MAX_PARALLEL_UPLOADS: Int = 2

        /** Bounded in-memory own-echo content needed because OpenMLS does not decrypt own echoes. */
        private const val MAX_CACHED_MLS_ECHOES = 128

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
         * whole timeline pipeline (reopen, decrypt, row mapping, UI state). A 1% step rebuilds
         * every loaded row about 100 times per file (F10). Coalesce to coarse steps instead;
         * the first and the last frame always land, so the ring never stalls below 100%.
         */
        private const val SEND_PROGRESS_STEP_PERCENT = 5

        /** A burst of realtime signals re-opens the polls once, after the burst settles. */
        private const val REALTIME_REOPEN_DEBOUNCE_MILLIS = 200L
    }
}

/** Content authenticated by an MLS send and retained only for the current app session. */
internal data class ConfirmedMlsEcho(
    val transport: String,
    val content: MessageContent,
)

/** Reuses the confirmed-id index while the stored message window keeps the same identity. */
internal class MessageTimelineAssembler(private val viewerId: String) {
    private var indexedMessages: List<Message>? = null
    private var indexedMlsContent: Map<MessageId, ConfirmedMlsEcho>? = null
    private var displayedMessages: List<Message>? = null
    private var hasConfirmedIds = false
    private var confirmedIds: Set<ClientMessageId> = emptySet()

    /** Builds one renderable frame, scanning stored rows only when their list or echo cache changes. */
    fun of(
        stored: PagedList<Message>,
        outgoing: List<OutgoingMessage>,
        confirmedMlsContent: Map<MessageId, ConfirmedMlsEcho> = emptyMap(),
    ): MessageTimeline {
        if (stored.items !== indexedMessages || confirmedMlsContent != indexedMlsContent) {
            indexedMessages = stored.items
            indexedMlsContent = confirmedMlsContent
            displayedMessages = if (confirmedMlsContent.isEmpty()) {
                stored.items
            } else {
                stored.items.map { message ->
                    val remembered = confirmedMlsContent[message.id]
                    if (message.senderId.value == viewerId && message.content is MessageContent.Encrypted && remembered != null) {
                        message.copy(content = remembered.content)
                    } else {
                        message
                    }
                }
            }
            hasConfirmedIds = false
            confirmedIds = emptySet()
        }
        if (outgoing.isNotEmpty() && !hasConfirmedIds) {
            confirmedIds = confirmedStoredClientIds(viewerId, stored.items)
            hasConfirmedIds = true
        }
        val visible = checkNotNull(displayedMessages)
        val displayed = if (visible === stored.items) stored else stored.copy(items = visible)
        return timelineOf(viewerId, displayed, outgoing, confirmedIds)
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

private fun MessageError?.isDisputedDelivery(): Boolean =
    this == MessageError.ConfirmationUnknown || this == MessageError.DeliveryUnknown

private fun timelineOf(
    viewerId: String,
    stored: PagedList<Message>,
    outgoing: List<OutgoingMessage>,
    confirmedIds: Set<ClientMessageId>,
): MessageTimeline {
    val hasConfirmationCollision = outgoing.any { message ->
        message.clientId in confirmedIds &&
            !((message.status as? OutgoingMessageStatus.Failed)?.error).isDisputedDelivery()
    }
    val visibleOutgoing = if (!hasConfirmationCollision) outgoing else outgoing.filter { message ->
        // A colliding row did not confirm this attempt. Preserve the failed bubble even when
        // that older row is fetched, so the security warning survives a timeline refresh.
        message.clientId !in confirmedIds ||
            ((message.status as? OutgoingMessageStatus.Failed)?.error).isDisputedDelivery()
    }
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
