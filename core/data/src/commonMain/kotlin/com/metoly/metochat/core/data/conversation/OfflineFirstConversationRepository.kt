@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.conversation

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.common.keepListening
import com.metoly.metochat.core.data.common.retryDelay
import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.data.e2ee.E2eeKeyManager
import com.metoly.metochat.core.data.e2ee.MlsApplicationMessages
import com.metoly.metochat.core.data.e2ee.MlsConversationProvisioner
import com.metoly.metochat.core.data.e2ee.MlsCreationOutcome
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.local.PerUser
import com.metoly.metochat.core.data.local.toEpochMicros
import com.metoly.metochat.core.data.message.OfflineFirstMessageRepository
import com.metoly.metochat.core.data.paging.ConversationKey
import com.metoly.metochat.core.data.paging.KeysetPager
import com.metoly.metochat.core.data.paging.PagedLocalSource
import com.metoly.metochat.core.data.paging.PagerConfig
import com.metoly.metochat.core.data.paging.PagerEvent
import com.metoly.metochat.core.data.paging.PinnedFirstNewest
import com.metoly.metochat.core.data.paging.StoredKey
import com.metoly.metochat.core.data.paging.toStoredKey
import com.metoly.metochat.core.database.LocalTransactions
import com.metoly.metochat.core.database.dao.ComposerDraftDao
import com.metoly.metochat.core.database.dao.ConversationDao
import com.metoly.metochat.core.database.dao.MessageDao
import com.metoly.metochat.core.database.dao.OutboxDao
import com.metoly.metochat.core.database.dao.PagingStateDao
import com.metoly.metochat.core.database.dao.PendingReadDao
import com.metoly.metochat.core.database.entity.ConversationEntity
import com.metoly.metochat.core.database.entity.PendingReadEntity
import com.metoly.metochat.core.domain.conversation.repository.ConversationRepository
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.domain.message.repository.MlsReadBoundary
import com.metoly.metochat.core.domain.notification.MlsReadCommitListener
import com.metoly.metochat.core.model.conversation.ConversationCursor
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationKind
import com.metoly.metochat.core.model.conversation.ConversationList
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.conversation.foldConversationSearch
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.model.paging.SearchPage
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.conversation.ConversationRemoteDataSource
import com.metoly.metochat.core.network.group.GroupRemoteDataSource
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch

/**
 * Conversations, offline first (PROJECT_RULES §8.8): the chat list is a [KeysetPager] over the
 * `conversations` table, refreshed on every inbox signal; single conversations are refetched on
 * their own signals. Read receipts are stored first (`pending_reads`, the badge clears at once)
 * and sent in the background whenever the device is online.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class OfflineFirstConversationRepository(
    private val remote: ConversationRemoteDataSource,
    private val messageRepository: MessageRepository,
    private val e2ee: E2eeKeyManager,
    private val sealedPreviews: SealedPreviewOpener,
    private val groupRemote: GroupRemoteDataSource,
    private val conversations: ConversationDao,
    private val messages: MessageDao,
    private val outbox: OutboxDao,
    private val drafts: ComposerDraftDao,
    private val pendingReads: PendingReadDao,
    private val pagingStates: PagingStateDao,
    private val transactions: LocalTransactions,
    private val owner: LocalDataOwner,
    private val network: NetworkMonitor,
    private val clock: Clock,
    private val applicationScope: CoroutineScope,
    private val mlsProvisioner: MlsConversationProvisioner? = null,
    private val nativePreviews: MlsNativePreviewOpener? = null,
    private val mlsReadCommitListener: MlsReadCommitListener? = null,
    private val mlsMessages: MlsApplicationMessages? = null,
) : ConversationRepository {

    private val log = Logger.withTag("ConversationRepository")

    /**
     * The stored rows of one list — the chat list, or the Archive — in the list's own order: the
     * pinned chats lead, then the newest activity (ADR 0032). The two lists share the
     * `conversations` table and are told apart by `archived_at_micros` (ADR 0033); each pager only
     * ever sees, reconciles and trims its own rows.
     */
    private fun localList(list: ConversationList): PagedLocalSource<ConversationEntity, ConversationKey> {
        val archived = list == ConversationList.Archive
        return object : PagedLocalSource<ConversationEntity, ConversationKey> {
            override fun observeFirst(limit: Int): Flow<List<ConversationEntity>> =
                if (archived) {
                    conversations.observeFirstArchived(ConversationKind.Direct.value, limit)
                } else {
                    conversations.observeFirstPinned(ConversationKind.Direct.value, limit)
                }

            override suspend fun storedKeys(): List<StoredKey<ConversationKey>> =
                if (archived) {
                    conversations.archivedKeys(ConversationKind.Direct.value).map { it.toStoredKey() }
                } else {
                    conversations.pinnedKeys(ConversationKind.Direct.value).map { it.toStoredKey() }
                }

            override suspend fun upsert(items: List<ConversationEntity>) = conversations.upsert(items)

            override suspend fun delete(ids: List<String>) = conversations.delete(ids)
        }
    }

    private fun pager(list: ConversationList, expectedOwnerId: String): KeysetPager<ConversationEntity, ConversationKey> =
        KeysetPager(
            listKey = list.pagingKey,
            config = PagerConfig(
                pageSize = PAGE_SIZE,
                maxStoredItems = MAX_STORED,
                resetOnGap = true,
                // Peer names and avatars change in place.
                revalidateStoredPages = true,
            ),
            local = localList(list),
            pagingStates = pagingStates,
            transactions = transactions,
            keyOf = ConversationEntity::conversationKey,
            idOf = ConversationEntity::id,
            order = PinnedFirstNewest,
            keySerializer = ConversationKey.serializer(),
            applicationScope = applicationScope,
        ) { after, limit ->
            val rows = remote.fetchMyConversations(after?.toConversationCursorDto(), limit,
                list == ConversationList.Archive)
            if (owner.userId.value != expectedOwnerId) throw CancellationException("Inbox owner changed")
            rows.map { toSafeCachedConversation(it.toDomain(), expectedOwnerId) }
        }

    /** The two lists of the Chats tab, each with its own paging state. */
    private class Pagers(
        val chatList: KeysetPager<ConversationEntity, ConversationKey>,
        val archive: KeysetPager<ConversationEntity, ConversationKey>,
    ) {
        fun of(list: ConversationList): KeysetPager<ConversationEntity, ConversationKey> =
            if (list == ConversationList.Archive) archive else chatList

        companion object {
            /** A flag that only reorders the chat list. */
            fun chatListOnly(pagers: Pagers): List<KeysetPager<ConversationEntity, ConversationKey>> =
                listOf(pagers.chatList)

            /** A flag that moves the chat from one list to the other (the archive, ADR 0033). */
            fun bothLists(pagers: Pagers): List<KeysetPager<ConversationEntity, ConversationKey>> =
                listOf(pagers.chatList, pagers.archive)
        }
    }

    private val pagers = PerUser { userId ->
        Pagers(chatList = pager(ConversationList.Chats, userId),
            archive = pager(ConversationList.Archive, userId))
    }

    init {
        applicationScope.launch {
            // Only a database failure ends it; start over after a pause.
            while (true) {
                suspendRunCatching { sendPendingReads() }.onFailure { log.e(it) { "Sending read receipts stopped" } }
                delay(retryDelay(attempt = MAX_RETRY_ATTEMPT))
            }
        }
    }

    /** Realtime is a hint, not durable delivery. A bounded read while a list is collected
     * also discovers a new chat on a peer's already-open Desktop after a missed broadcast. */
    private fun inboxSignals(userId: String): Flow<Unit> = merge(
        remote.conversationChanges(userId),
        flow {
            while (true) {
                delay(INBOX_FALLBACK_REFRESH_MILLIS)
                emit(Unit)
            }
        },
    )

    override fun observeConversations(
        list: ConversationList,
    ): Flow<AppResult<PagedList<ConversationPreview>, ConversationError>> =
        owner.userId.flatMapLatest { userId ->
            if (userId == null) {
                emptyFlow()
            } else {
                // An accepted native Welcome changes local preview eligibility without
                // changing the server's cached metadata or broadcasting a conversation row.
                val joinSignals = mlsMessages?.nativeJoinChanges(userId) ?: emptyFlow()
                val joined = joinSignals.onStart { emit("") }
                pagers[userId]
                    .of(list)
                    .observe(changes = merge(inboxSignals(userId), joinSignals.map { Unit }),
                        isOnline = network.isOnline, isFatal = ::isFatal)
                    .combine(joined) { event, _ -> event }
                    .map { event ->
                        // Opening legacy sealed or protected native MLS history suspends. The
                        // pager writes only server-safe rows; plaintext is added to this result
                        // in memory, never persisted into the Room conversation cache.
                        when (event) {
                            is PagerEvent.Loaded -> AppResult.Success(
                                PagedList(
                                    items = event.list.items.map { entity ->
                                        openPreview(entity.toDomain())
                                    },
                                    hasMore = event.list.hasMore,
                                    isLoaded = event.list.isLoaded,
                                ),
                            )
                            // Explicit: `toConversationError` has a pure `RemoteFailure` overload too.
                            is PagerEvent.RefreshFailed -> AppResult.Failure(
                                event.error.toConversationError(),
                            )
                        }
                    }
            }
        }

    /**
     * The unread messages waiting in the Archive, for the count its filter pill wears (ADR 0033).
     * Summed here rather than in SQL (see `ConversationDao.observeArchivedUnreadCounts`): only the
     * archived rows are read, one small column each.
     */
    override fun observeArchivedUnreadCount(): Flow<Int> =
        conversations.observeArchivedUnreadCounts(ConversationKind.Direct.value)
            .map { rows -> rows.sumOf { it.unreadCount } }

    override suspend fun loadMoreConversations(list: ConversationList): EmptyResult<ConversationError> {
        val userId = owner.userId.value ?: return AppResult.Failure(ConversationError.SessionExpired)
        return suspendRunCatching { pagers[userId].of(list).loadMore(network.isOnline.value) }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { error ->
                log.w(error) { "Loading more conversations failed" }
                AppResult.Failure(error.toConversationError())
            },
        )
    }

    override suspend fun searchConversations(
        query: String,
        after: ConversationCursor?,
        list: ConversationList,
    ): AppResult<SearchPage<ConversationPreview, ConversationCursor>, ConversationError> {
        val term = query.trim().removePrefix("@").trim().take(SEARCH_TERM_LIMIT).foldConversationSearch()
        if (term.isEmpty()) return AppResult.Success(SearchPage(items = emptyList()))
        val userId = owner.userId.value ?: return AppResult.Failure(ConversationError.SessionExpired)
        // Only the bounded, previously synced membership cache is searchable offline. Never
        // match a Room body directly: old rows can predate the MLS cache scrub. Open every
        // candidate through the same native/legacy preview gate as the online chat list.
        if (!network.isOnline.value) return suspendRunCatching {
            val stored = conversations.cachedSearchSnapshot(ConversationKind.Direct.value)
            if (owner.userId.value != userId) throw CancellationException("Conversation search owner changed")
            val matches = mutableListOf<ConversationPreview>()
            for (row in stored) {
                if (owner.userId.value != userId) throw CancellationException("Conversation search owner changed")
                if ((row.archivedAtMicros != null) != (list == ConversationList.Archive)) continue
                val untrusted = row.toDomain()
                val key = untrusted.searchCursor()
                if (after != null && !key.follows(after)) continue
                val opened = openPreview(untrusted, localOnly = true)
                if (owner.userId.value != userId) throw CancellationException("Conversation search owner changed")
                if (opened.kind == ConversationKind.Direct && opened.matchesSearch(term)) {
                    matches += opened
                    if (matches.size > SEARCH_PAGE_SIZE) break
                }
            }
            val page = matches.take(SEARCH_PAGE_SIZE)
            SearchPage(items = page,
                nextCursor = if (matches.size > SEARCH_PAGE_SIZE) page.last().searchCursor() else null,
                hasMore = matches.size > SEARCH_PAGE_SIZE)
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { error ->
                log.w(error) { "Searching cached conversations failed" }
                AppResult.Failure(error.toConversationError())
            },
        )

        return suspendRunCatching {
            val matches = mutableListOf<ConversationPreview>()
            var cursor = after
            // A global search term can be an MLS message's plaintext. Never send it to the old
            // search_my_conversations RPC, even when the peer's public name would also match.
            // Walk unfiltered, membership-scoped list pages (including Archive) and match only
            // after opening native/legacy previews in memory. Keep scanning an empty match page
            // so the UI cannot report "no results" while older chats remain unexamined.
            do {
                if (owner.userId.value != userId) throw CancellationException("Conversation search owner changed")
                val rows = remote.fetchMyConversations(cursor?.toCursorDto(), PAGE_SIZE,
                    list == ConversationList.Archive)
                if (owner.userId.value != userId) throw CancellationException("Conversation search owner changed")
                check(rows.size <= PAGE_SIZE) { "Oversized conversation list page" }
                var previous = cursor
                for (row in rows) {
                    val untrusted = row.toDomain()
                    val key = untrusted.searchCursor()
                    val last = previous
                    check(last == null || key.follows(last)) { "Conversation list cursor did not advance" }
                    previous = key
                    val opened = openPreview(untrusted)
                    if (owner.userId.value != userId) throw CancellationException("Conversation search owner changed")
                    if (opened.kind == ConversationKind.Direct && opened.matchesSearch(term)) {
                        matches += opened
                        if (matches.size > SEARCH_PAGE_SIZE) break
                    }
                }
                if (matches.size > SEARCH_PAGE_SIZE || rows.size < PAGE_SIZE) break
                cursor = previous
            } while (true)
            val page = matches.take(SEARCH_PAGE_SIZE)
            SearchPage(
                items = page,
                nextCursor = if (matches.size > SEARCH_PAGE_SIZE) page.last().searchCursor() else null,
                hasMore = matches.size > SEARCH_PAGE_SIZE,
            )
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { error ->
                log.w(error) { "Searching conversations failed" }
                AppResult.Failure(error.toConversationError())
            },
        )
    }

    private fun ConversationPreview.matchesSearch(term: String): Boolean =
        peer?.username?.foldConversationSearch()?.contains(term) == true ||
            peer?.displayName?.foldConversationSearch()?.contains(term) == true ||
            lastMessage?.text?.foldConversationSearch()?.contains(term) == true

    private fun ConversationPreview.searchCursor(): ConversationCursor =
        ConversationCursor(lastActivityAt, id, isPinned)

    /** The server sorts pinned first, then (activity, UUID) descending. Check every row to
     * prevent a broken/hostile relay from looping forever during a local-only search. */
    private fun ConversationCursor.follows(earlier: ConversationCursor): Boolean = when {
        earlier.isPinned && !isPinned -> true
        !earlier.isPinned && isPinned -> false
        else -> lastActivityAt < earlier.lastActivityAt ||
            lastActivityAt == earlier.lastActivityAt && id.value < earlier.id.value
    }

    override fun observeConversation(id: ConversationId): Flow<AppResult<ConversationPreview?, ConversationError>> =
        owner.userId.flatMapLatest { userId ->
            if (userId == null) emptyFlow() else watchConversation(userId, id)
        }

    private fun watchConversation(
        userId: String,
        id: ConversationId,
    ): Flow<AppResult<ConversationPreview?, ConversationError>> = channelFlow {
        // The server said it does not exist (or the user left it).
        val missing = MutableStateFlow(false)
        val joinSignals = mlsMessages?.nativeJoinChanges(userId)?.filter { it == id.value }
            ?: emptyFlow()
        launch {
            network.isOnline.collectLatest { online ->
                if (!online) return@collectLatest
                merge(remote.conversationChanges(userId, conversationId = id.value),
                    joinSignals.map { Unit })
                    .keepListening(log, description = "conversation ${id.value}")
                    .onStart { emit(Unit) }
                    .collectLatest {
                        var attempt = 0
                        while (true) {
                            val error = suspendRunCatching {
                                val fresh = remote.fetchConversation(id.value) ?: groupRemote.fetchGroup(id.value)
                                if (owner.userId.value != userId) throw CancellationException("Inbox owner changed")
                                if (fresh == null) clearCachedConversation(id.value)
                                else {
                                    val safe = toSafeCachedConversation(fresh.toDomain(), userId)
                                    if (owner.userId.value != userId) throw CancellationException("Inbox owner changed")
                                    conversations.upsert(listOf(safe))
                                }
                                missing.value = fresh == null
                            }.exceptionOrNull() ?: break
                            log.w(error) { "Refreshing a conversation failed" }
                            if (attempt == 0 && network.isOnline.value) send(AppResult.Failure(error.toConversationError()))
                            if (isFatal(error)) break
                            delay(retryDelay(attempt++))
                        }
                    }
            }
        }
        val joined = joinSignals.onStart { emit(id.value) }
        combine(conversations.observe(id.value), missing, joined) { row, isMissing, _ -> row to isMissing }
            .collect { (row, isMissing) ->
                when {
                    row != null -> send(AppResult.Success(openPreview(row.toDomain())))
                    isMissing -> send(AppResult.Success(null))
                    // Unknown yet: nothing stored and not fetched.
                    else -> Unit
                }
            }
    }.distinctUntilChanged()

    /** A server DTO is not native-authenticated message content. Unknown routing is not
     * permission to keep its body, filename or ciphertext in the Room preview cache. */
    private suspend fun toSafeCachedConversation(
        preview: ConversationPreview, expectedOwnerId: String,
    ): ConversationEntity {
        if (owner.userId.value != expectedOwnerId) throw CancellationException("Inbox owner changed")
        val mode = messageRepository.isNativeMlsConversation(preview.id)
        if (owner.userId.value != expectedOwnerId) throw CancellationException("Inbox owner changed")
        return (if (mode == false) preview else preview.withoutServerContent()).toEntity()
    }

    private fun ConversationPreview.withoutServerContent(): ConversationPreview = copy(
        lastMessage = null,
        title = if (kind == ConversationKind.Group) null else title,
        groupPhotoPath = if (kind == ConversationKind.Group) null else groupPhotoPath,
        groupPhotoInline = null,
    )

    /** Open only in memory. A missing native opener cannot fall back to a legacy body for an
     * MLS/unknown route; the protected history stays unavailable rather than leaking a DTO. */
    private suspend fun openPreview(
        preview: ConversationPreview, localOnly: Boolean = false,
    ): ConversationPreview {
        nativePreviews?.let { return it.open(preview, localOnly = localOnly) }
        // Without an opener no native row can be authenticated. An offline search also has no
        // fresh explicit legacy route, so neither Room nor a remote classification is trusted.
        if (localOnly) return preview.withoutServerContent()
        val userId = owner.userId.value ?: throw CancellationException("Inbox owner unavailable")
        val mode = messageRepository.isNativeMlsConversation(preview.id)
        if (owner.userId.value != userId) throw CancellationException("Inbox owner changed")
        return if (mode == false) sealedPreviews.open(preview) else preview.withoutServerContent()
    }

    override suspend fun createDirectConversation(friendId: UserId): AppResult<ConversationId, ConversationError> {
        val userId = owner.userId.value ?: return AppResult.Failure(ConversationError.SessionExpired)
        // Network-interface polling is a hint, not proof that the Supabase request will fail.
        // Let the idempotent MLS path try the real RPC, even if a desktop VPN or virtual adapter
        // was classified as offline. Actual transport failures remain typed as Network.
        // The old create_direct_conversation RPC creates a legacy chat even if the client later
        // writes an E2EE designation. Never use it for a new conversation. A missing native MLS
        // installation cannot be fixed by requiring a QR or silently falling back to that RPC.
        val provisioner = mlsProvisioner ?: return AppResult.Failure(ConversationError.EncryptionUnavailable)
        return when (val result = provisioner.createDirect(friendId.value)) {
            is MlsCreationOutcome.Ready -> {
                // The idempotent birth may reuse a chat this participant deleted. Its explicit-ID
                // lookup still opens the screen, but the Chats list filters hidden_at forever
                // without a new message (which verification currently prevents). Only a user tap,
                // AFTER the native group and live roster match, may reopen this user's own row.
                // Never do this inside the provisioner: it also runs unattended birth retries.
                if (owner.userId.value != userId) return AppResult.Failure(ConversationError.SessionExpired)
                try {
                    remote.reopenMlsDirectConversation(result.conversationId)
                    if (owner.userId.value != userId) return AppResult.Failure(ConversationError.SessionExpired)
                    // Do not announce a failed list refresh as a failed reopen: the RPC already
                    // committed. The pager will retry on Realtime/reconnect, but refresh now so
                    // a previously deleted local row is back without waiting for a send.
                    suspendRunCatching { pagers[userId].chatList.refresh() }
                        .onFailure { error -> log.w(error) { "Refreshing a reopened MLS direct chat failed" } }
                    if (owner.userId.value != userId) AppResult.Failure(ConversationError.SessionExpired)
                    else AppResult.Success(ConversationId(result.conversationId))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    log.w(error) { "Reopening this participant's MLS direct chat failed" }
                    AppResult.Failure(error.toConversationError())
                }
            }
            is MlsCreationOutcome.WaitingForOtherDevices ->
                AppResult.Failure(ConversationError.EncryptionSetupPending)
            MlsCreationOutcome.Unavailable, MlsCreationOutcome.UntrustedDirectory,
            MlsCreationOutcome.RemoteUnavailable ->
                AppResult.Failure(ConversationError.EncryptionUnavailable)
            MlsCreationOutcome.NetworkUnavailable -> AppResult.Failure(ConversationError.Network)
            // ML006 intentionally merges blocked and non-friend peers. Never reveal a block.
            MlsCreationOutcome.PeerUnavailable -> AppResult.Failure(ConversationError.Unknown)
            MlsCreationOutcome.SessionChanged -> AppResult.Failure(ConversationError.SessionExpired)
        }
    }

    override suspend fun markAsRead(conversationId: ConversationId, lastMessageId: MessageId): EmptyResult<ConversationError> {
        val userId = owner.userId.value ?: return AppResult.Failure(ConversationError.SessionExpired)
        // SQL accepts an MLS message ID as a read boundary. It cannot tell whether THIS device
        // opened the wire, so only a native-authenticated local message may clear a badge or queue
        // that ID. An unavailable route/vault is not a legacy read receipt.
        val boundaryId = when (suspendRunCatching { messageRepository.isNativeMlsConversation(conversationId) }.getOrNull()) {
            true -> when (val checked = suspendRunCatching {
                messageRepository.mlsReadBoundary(conversationId, lastMessageId)
            }.getOrNull()) {
                is MlsReadBoundary.Ready -> checked.messageId
                else -> return AppResult.Failure(ConversationError.EncryptionUnavailable)
            }
            false -> {
                // If the server temporarily claims a protected chat is legacy and this device
                // lost its native group, an MLS ID must not become an unverified legacy receipt.
                val legacy = suspendRunCatching { messages.get(lastMessageId.value) }.getOrNull()
                if (legacy?.conversationId != conversationId.value) {
                    return AppResult.Failure(ConversationError.EncryptionUnavailable)
                }
                lastMessageId
            }
            null -> return AppResult.Failure(ConversationError.EncryptionUnavailable)
        }
        return suspendRunCatching {
            transactions.write {
                if (owner.userId.value != userId) return@write false
                conversations.clearUnread(conversationId.value)
                pendingReads.upsert(PendingReadEntity(conversationId.value, boundaryId.value))
                true
            }
        }.fold(
            onSuccess = { written ->
                if (written) AppResult.Success(Unit) else AppResult.Failure(ConversationError.SessionExpired)
            },
            onFailure = { error ->
                log.w(error) { "Storing a read receipt failed" }
                AppResult.Failure(ConversationError.Unknown)
            },
        )
    }

    override suspend fun setConversationPinned(
        conversationId: ConversationId,
        pinned: Boolean,
    ): EmptyResult<ConversationError> = setParticipantFlag(
        // A pin is a server fact, like a mute: online only, never queued (R-OFF-10).
        conversationId = conversationId,
        flag = if (pinned) clock.now().toEpochMicros() else null,
        previous = { conversations.pinnedAt(conversationId.value) },
        write = { conversations.setPinnedAt(conversationId.value, it) },
        // The server owns the order: the first page carries the chat in its new place, which a pin
        // made from a search result (a chat that may not be stored yet) needs as well.
        remote = { remote.setConversationPinned(conversationId.value, pinned) },
        refresh = Pagers.Companion::chatListOnly,
        describedAs = "pin",
    )

    override suspend fun setConversationArchived(
        conversationId: ConversationId,
        archived: Boolean,
    ): EmptyResult<ConversationError> = setParticipantFlag(
        conversationId = conversationId,
        flag = if (archived) clock.now().toEpochMicros() else null,
        previous = { conversations.archivedAt(conversationId.value) },
        write = { conversations.setArchivedAt(conversationId.value, it) },
        // The chat changes list, so both first pages are refetched: the server's own archive
        // instant and order replace the optimistic ones, and a chat archived from a search result —
        // which may not be stored yet — arrives in the Archive with them.
        remote = { remote.setConversationArchived(conversationId.value, archived) },
        refresh = Pagers.Companion::bothLists,
        describedAs = "archive",
    )

    /**
     * Writes a per-participant flag of the signed-in user (the pin, the archive): the stored row is
     * written **first**, so the list answers at once, and the server is told in the same call. A
     * refusal puts the previous value back, because nothing was stored on the server.
     *
     * These flags are server facts the other devices must agree with, so they are online only
     * (R-OFF-10); a failed refresh afterwards is not a failed write.
     */
    private suspend fun setParticipantFlag(
        conversationId: ConversationId,
        flag: Long?,
        previous: suspend () -> Long?,
        write: suspend (Long?) -> Unit,
        remote: suspend () -> Unit,
        refresh: (Pagers) -> List<KeysetPager<ConversationEntity, ConversationKey>>,
        describedAs: String,
    ): EmptyResult<ConversationError> {
        val userId = owner.userId.value ?: return AppResult.Failure(ConversationError.SessionExpired)
        if (!network.isOnline.value) return AppResult.Failure(ConversationError.Network)

        val was = previous()
        return suspendRunCatching {
            write(flag)
            remote()
        }.fold(
            onSuccess = {
                for (pager in refresh(pagers[userId])) {
                    suspendRunCatching { pager.refresh() }
                        .onFailure { error -> log.w(error) { "Refreshing a list after a $describedAs failed" } }
                }
                AppResult.Success(Unit)
            },
            onFailure = { error ->
                log.w(error) { "Writing a conversation $describedAs failed" }
                suspendRunCatching { write(was) }
                AppResult.Failure(error.toConversationError())
            },
        )
    }

    override suspend fun deleteConversation(conversationId: ConversationId): EmptyResult<ConversationError> {
        val userId = owner.userId.value ?: return AppResult.Failure(ConversationError.SessionExpired)
        // Online only: the server decides what disappears (ADR 0005).
        if (!network.isOnline.value) return AppResult.Failure(ConversationError.Network)
        return suspendRunCatching {
            remote.deleteConversation(conversationId.value)
            if (owner.userId.value != userId) throw CancellationException("Inbox owner changed")
            clearCachedConversation(conversationId.value)
            // A first-page request that started BEFORE the server deletion may still apply its
            // old snapshot after the local delete. Serialize a final refresh behind that fetch,
            // so no stale row survives until the next Realtime event or app restart.
            if (owner.userId.value != userId) throw CancellationException("Inbox owner changed")
            if (network.isOnline.value) for (pager in Pagers.bothLists(pagers[userId])) {
                suspendRunCatching { pager.refresh() }
                    .onFailure { error -> log.w(error) { "Refreshing the list after deletion failed" } }
            }
        }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { error ->
                log.w(error) { "Deleting a conversation failed" }
                AppResult.Failure(error.toConversationError())
            },
        )
    }

    /**
     * Clears local history and pending sends when a conversation is hidden or membership is
     * revoked. The composer draft goes with them: a chat that comes back comes back empty, not
     * with text written before it was deleted (ADR 0034).
     */
    private suspend fun clearCachedConversation(conversationId: String) {
        transactions.write {
            conversations.delete(listOf(conversationId))
            messages.deleteConversation(conversationId)
            outbox.deleteConversation(conversationId)
            drafts.delete(conversationId)
            pendingReads.deleteConversation(conversationId)
            pagingStates.delete(OfflineFirstMessageRepository.LIST_KEY_PREFIX + conversationId)
        }
    }

    /**
     * Sends stored read receipts while the device is online, one at a time: a receipt is removed
     * once sent or rejected for good (which emits the next one); network failures are retried with
     * backoff. A newer receipt for the same conversation replaces an unsent one.
     */
    private suspend fun sendPendingReads() {
        owner.userId
            .flatMapLatest { userId ->
                if (userId == null) emptyFlow() else combine(network.isOnline, pendingReads.observeAll()) { online, reads -> online to reads }
            }
            .collectLatest { (online, reads) ->
                val read = reads.firstOrNull()
                if (!online || read == null) return@collectLatest
                val userId = owner.userId.value ?: return@collectLatest
                val conversationId = ConversationId(read.conversationId)
                val messageId = MessageId(read.lastMessageId)
                var attempt = 0
                while (true) {
                    // A Room receipt survives a process restart, but its native window does not.
                    // Recheck the protected owner-bound history before every RPC, including on a
                    // retry after a vault lock or routing outage. Never send an unauthenticated MLS
                    // boundary just because an ID was queued while the chat was open.
                    val mode = suspendRunCatching { messageRepository.isNativeMlsConversation(conversationId) }.getOrNull()
                    val boundary = if (mode == true) suspendRunCatching {
                        messageRepository.mlsReadBoundary(conversationId, messageId)
                    }.getOrNull() else null
                    val legacy = if (mode == false) suspendRunCatching { messages.get(read.lastMessageId) } else null
                    when {
                        mode == false && legacy?.isFailure == true -> {
                            delay(retryDelay(attempt++))
                            continue
                        }
                        mode == false && legacy?.getOrNull()?.conversationId != read.conversationId -> {
                            pendingReads.delete(read.conversationId, read.lastMessageId)
                            return@collectLatest
                        }
                        mode == true && boundary == MlsReadBoundary.Invalid -> {
                            pendingReads.delete(read.conversationId, read.lastMessageId)
                            return@collectLatest
                        }
                        mode == null || mode == true && boundary !is MlsReadBoundary.Ready -> {
                            delay(retryDelay(attempt++))
                            continue
                        }
                    }
                    if (owner.userId.value != userId) return@collectLatest
                    val serverBoundary = (boundary as? MlsReadBoundary.Ready)?.messageId?.value ?: read.lastMessageId
                    val attempted = suspendRunCatching {
                        if (mode == true) remote.markMlsAsRead(read.conversationId, serverBoundary)
                        else {
                            remote.markAsRead(read.conversationId, serverBoundary)
                            0L
                        }
                    }
                    val error = attempted.exceptionOrNull()
                    when (error?.toConversationError()) {
                        ConversationError.Network -> {
                            log.w(error) { "Sending a read receipt failed; retrying" }
                            delay(retryDelay(attempt++))
                        }
                        ConversationError.Unknown -> if (mode == true) {
                            // A not-yet-deployed MLS confirmation RPC must not make an offline
                            // native read disappear or fall back to the old void legacy RPC.
                            log.w(error) { "MLS read confirmation unavailable; retrying" }
                            delay(retryDelay(attempt++))
                        } else {
                            pendingReads.delete(read.conversationId, read.lastMessageId)
                            return@collectLatest
                        }
                        // Retried when the session changes.
                        ConversationError.SessionExpired -> return@collectLatest
                        else -> {
                            if (error != null) {
                                log.w(error) { "A read receipt was rejected" }
                            } else if (mode == true && boundary is MlsReadBoundary.Ready) {
                                // The old void RPC can succeed without moving a revoked/pre-join
                                // participant's read cursor. Only this exact native position,
                                // confirmed by the new MLS RPC, may suppress an OS alert.
                                if (attempted.getOrNull() == boundary.deliveryOrder &&
                                    owner.userId.value == userId
                                ) {
                                    runCatching {
                                        mlsReadCommitListener?.onReadCommitted(
                                            userId, read.conversationId, boundary.deliveryOrder)
                                    }.onFailure { log.w(it) { "Could not update MLS notification read state" } }
                                }
                            }
                            pendingReads.delete(read.conversationId, read.lastMessageId)
                            return@collectLatest
                        }
                    }
                }
            }
    }

    private fun isFatal(error: Throwable): Boolean = error.toConversationError() == ConversationError.SessionExpired

    internal companion object {
        const val LIST_KEY: String = "conversations"

        /** The Archive's paging state: its own list of the same table (ADR 0033). */
        const val ARCHIVE_LIST_KEY: String = "conversations_archive"

        /** The `paging_state` key of one list: each list remembers its own end (ADR 0033). */
        val ConversationList.pagingKey: String
            get() = if (this == ConversationList.Archive) ARCHIVE_LIST_KEY else LIST_KEY

        /** PROJECT_RULES §8.4: 30–50 per page. */
        const val PAGE_SIZE: Int = 50

        /** Kept on the device while the list is not shown. */
        const val MAX_STORED: Int = 500

        /** Online-only fallback when the peer's inbox broadcast was missed; no background polling. */
        const val INBOX_FALLBACK_REFRESH_MILLIS: Long = 30_000L

        /** A search page asks one row more than it shows, to know whether a next page exists. */
        const val SEARCH_PAGE_SIZE: Int = 30

        /** The server clamps the term to the same length; a longer name is not a thing. */
        const val SEARCH_TERM_LIMIT: Int = 64

        private const val MAX_RETRY_ATTEMPT = Int.MAX_VALUE
    }
}
