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
import com.metoly.metochat.core.data.e2ee.MlsGroupStateDeletionCoordinator
import com.metoly.metochat.core.data.e2ee.mlsFailureCode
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
import com.metoly.metochat.core.model.conversation.ConversationCursor
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationKind
import com.metoly.metochat.core.model.conversation.ConversationList
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.model.paging.SearchPage
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.conversation.ConversationRemoteDataSource
import com.metoly.metochat.core.network.group.GroupRemoteDataSource
import kotlin.time.Clock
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
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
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
    private val groupStateDeletion: MlsGroupStateDeletionCoordinator? = null,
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

            override suspend fun storedKeysForFirstPage(
                first: ConversationKey,
                last: ConversationKey,
                includeBefore: Boolean,
                includeAfter: Boolean,
            ): List<StoredKey<ConversationKey>> = if (archived) {
                conversations.archivedKeysForPageReconcile(
                    kind = ConversationKind.Direct.value,
                    firstPinned = first.pinned,
                    firstMicros = first.micros,
                    firstId = first.id,
                    lastPinned = last.pinned,
                    lastMicros = last.micros,
                    lastId = last.id,
                    includeBefore = includeBefore,
                    includeAfter = includeAfter,
                ).map { it.toStoredKey() }
            } else {
                conversations.pinnedKeysForPageReconcile(
                    kind = ConversationKind.Direct.value,
                    firstPinned = first.pinned,
                    firstMicros = first.micros,
                    firstId = first.id,
                    lastPinned = last.pinned,
                    lastMicros = last.micros,
                    lastId = last.id,
                    includeBefore = includeBefore,
                    includeAfter = includeAfter,
                ).map { it.toStoredKey() }
            }

            override suspend fun trimTo(keepCount: Int): Boolean =
                if (archived) {
                    conversations.trimArchivedTo(ConversationKind.Direct.value, keepCount) > 0
                } else {
                    conversations.trimPinnedTo(ConversationKind.Direct.value, keepCount) > 0
                }

            override suspend fun upsert(items: List<ConversationEntity>) = conversations.upsert(items)

            override suspend fun delete(ids: List<String>) = conversations.delete(ids)
        }
    }

    private fun pager(list: ConversationList): KeysetPager<ConversationEntity, ConversationKey> =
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
            remote.fetchMyConversations(after?.toConversationCursorDto(), limit, list == ConversationList.Archive)
                .map { it.toDomain().toEntity() }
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

    private val pagers = PerUser { _ ->
        Pagers(chatList = pager(ConversationList.Chats), archive = pager(ConversationList.Archive))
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

    override fun observeConversations(
        list: ConversationList,
    ): Flow<AppResult<PagedList<ConversationPreview>, ConversationError>> =
        owner.userId.flatMapLatest { userId ->
            if (userId == null) {
                emptyFlow()
            } else {
                pagers[userId]
                    .of(list)
                    .observe(changes = remote.conversationChanges(userId), isOnline = network.isOnline, isFatal = ::isFatal)
                    .combine(e2ee.observePinnedKeyChanges()) { event, _ -> event }
                    .map { event ->
                        // Written out instead of `toResult`: opening a sealed preview suspends, and
                        // this mapping is the one place that needs it (ADR 0048 §2.10). A sealed
                        // newest message is cached as ciphertext and opened here, on the device,
                        // so the list can say what it says.
                        when (event) {
                            is PagerEvent.Loaded -> AppResult.Success(
                                PagedList(
                                    items = event.list.items.map { entity ->
                                        sealedPreviews.open(entity.toDomain())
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
        // What the search field sends: trimmed, without the handle's `@`, never longer than the
        // server reads.
        val term = query.trim().removePrefix("@").trim().take(SEARCH_TERM_LIMIT)
        // A blank search box is the list itself, not a query.
        if (term.isEmpty()) return AppResult.Success(SearchPage(items = emptyList()))

        // Nothing is stored for a search, so offline there is nothing to ask: the screens match the
        // stored pages instead (R-PAGE-8, §8.8), and reporting Network is what tells them so.
        if (!network.isOnline.value) return AppResult.Failure(ConversationError.Network)

        // One row more than a page: getting it means there is another page (R-PAGE-1).
        return suspendRunCatching {
            val rows = remote.searchMyConversations(
                term,
                after?.toCursorDto(),
                SEARCH_PAGE_SIZE + 1,
                list == ConversationList.Archive,
            )
            val page = rows.take(SEARCH_PAGE_SIZE)
            SearchPage(
                // A search result is not stored, so its sealed preview is opened right here.
                items = page.map { row -> sealedPreviews.open(row.toDomain()) },
                nextCursor = page.lastOrNull()?.let { row ->
                    ConversationCursor(
                        lastActivityAt = row.lastMessageAt ?: row.createdAt,
                        id = ConversationId(row.conversationId),
                        isPinned = row.pinnedAt != null,
                    )
                },
                hasMore = rows.size > page.size,
            )
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { error ->
                log.w(error) { "Searching conversations failed" }
                AppResult.Failure(error.toConversationError())
            },
        )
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
        launch {
            network.isOnline.collectLatest { online ->
                if (!online) return@collectLatest
                remote.conversationChanges(userId, conversationId = id.value)
                    .keepListening(log, description = "conversation ${id.value}")
                    .onStart { emit(Unit) }
                    .collectLatest {
                        var attempt = 0
                        while (true) {
                            val error = suspendRunCatching {
                                val fresh = remote.fetchConversation(id.value) ?: groupRemote.fetchGroup(id.value)
                                val groupRetired = fresh?.conversationKind == "group" &&
                                    groupStateDeletion?.registerConversation(fresh.conversationId) == false
                                if (fresh == null || groupRetired) {
                                    val cachedGroup = conversations.get(id.value)?.kind == ConversationKind.Group.value
                                    if (cachedGroup || groupRetired) {
                                        // The server/detail response is not allowed to rehydrate a
                                        // retired group. Retry the native erase as well: a prior
                                        // provider refusal leaves the tombstone in place and must
                                        // never become an invitation to reopen the GroupId.
                                        groupStateDeletion?.deleteConversationGroup(id.value)
                                    }
                                    clearCachedConversation(id.value)
                                } else {
                                    conversations.upsert(listOf(fresh.toDomain().toEntity()))
                                }
                                missing.value = fresh == null || groupRetired
                            }.exceptionOrNull() ?: break
                            log.w(error) { "Refreshing a conversation failed" }
                            if (attempt == 0 && network.isOnline.value) send(AppResult.Failure(error.toConversationError()))
                            if (isFatal(error)) break
                            delay(retryDelay(attempt++))
                        }
                    }
            }
        }
        combine(conversations.observe(id.value), missing, e2ee.observeReadiness(id)) { row, isMissing, _ ->
            val retired = row != null && groupStateDeletion?.isConversationDeleted(id.value) == true
            (if (retired) null else row) to (isMissing || retired)
        }.collect { (row, isMissing) ->
            when {
                row != null -> send(AppResult.Success(sealedPreviews.open(row.toDomain())))
                isMissing -> send(AppResult.Success(null))
                // Unknown yet: nothing stored and not fetched.
                else -> Unit
            }
        }
    }.distinctUntilChanged()

    override suspend fun createDirectConversation(friendId: UserId): AppResult<ConversationId, ConversationError> =
        suspendRunCatching { remote.createDirectConversation(friendId.value) }.fold(
            onSuccess = { id ->
                val conversationId = ConversationId(id)
                // A new chat is end-to-end encrypted (ADR 0048). The designation is awaited and
                // must persist before we let the composer open: a failed write is not a plaintext
                // fallback. The peer key is pinned in the background when available; its first
                // use can seal messages without a QR scan, but stays visibly unverified. Existing
                // history is not converted, which keeps legacy chats exactly as they were.
                val designation = suspendRunCatching { e2ee.designate(conversationId, friendId.value) }
                    .onFailure { error ->
                        log.w { "Marking the conversation as E2EE failed code=${error.mlsFailureCode().value}" }
                    }
                if (designation.isFailure) {
                    // Do not hand a newly created chat to the composer as a plaintext fallback.
                    AppResult.Failure(ConversationError.Unknown)
                } else {
                    pinPeerKey(conversationId)
                    AppResult.Success(conversationId)
                }
            },
            onFailure = { error ->
                log.w(error) { "Creating a direct conversation failed" }
                AppResult.Failure(error.toConversationError())
            },
        )

    /**
     * Pins the peer key of a freshly created chat when the network allows it.
     *
     * Runs in the application scope so the chat opens immediately; the pin is retried on the next
     * send and whenever a ciphertext arrives in the conversation.
     */
    private fun pinPeerKey(conversationId: ConversationId) {
        applicationScope.launch {
            suspendRunCatching { e2ee.activate(conversationId, allowWithHistory = false) }
                .onFailure { error ->
                    log.w { "Pinning the peer key failed code=${error.mlsFailureCode().value}" }
                }
        }
    }

    override suspend fun markAsRead(conversationId: ConversationId, lastMessageId: MessageId): EmptyResult<ConversationError> {
        if (owner.userId.value == null) return AppResult.Failure(ConversationError.SessionExpired)
        return suspendRunCatching {
            transactions.write {
                conversations.clearUnread(conversationId.value)
                pendingReads.upsert(PendingReadEntity(conversationId.value, lastMessageId.value))
            }
        }.fold(
            onSuccess = { AppResult.Success(Unit) },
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
        if (owner.userId.value == null) return AppResult.Failure(ConversationError.SessionExpired)
        // Online only: the server decides what disappears (ADR 0005).
        if (!network.isOnline.value) return AppResult.Failure(ConversationError.Network)
        val wasGroup = conversations.get(conversationId.value)?.kind == ConversationKind.Group.value
        return suspendRunCatching {
            remote.deleteConversation(conversationId.value)
            if (wasGroup) groupStateDeletion?.deleteConversationGroup(conversationId.value)
            clearCachedConversation(conversationId.value)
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
                var attempt = 0
                while (true) {
                    val error = suspendRunCatching { remote.markAsRead(read.conversationId, read.lastMessageId) }.exceptionOrNull()
                    when (error?.toConversationError()) {
                        ConversationError.Network -> {
                            log.w(error) { "Sending a read receipt failed; retrying" }
                            delay(retryDelay(attempt++))
                        }
                        // Retried when the session changes.
                        ConversationError.SessionExpired -> return@collectLatest
                        else -> {
                            if (error != null) log.w(error) { "A read receipt was rejected" }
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

        /** A search page asks one row more than it shows, to know whether a next page exists. */
        const val SEARCH_PAGE_SIZE: Int = 30

        /** The server clamps the term to the same length; a longer name is not a thing. */
        const val SEARCH_TERM_LIMIT: Int = 64

        private const val MAX_RETRY_ATTEMPT = Int.MAX_VALUE
    }
}
