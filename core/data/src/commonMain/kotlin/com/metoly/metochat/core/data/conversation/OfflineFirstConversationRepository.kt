@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.conversation

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.common.keepListening
import com.metoly.metochat.core.data.common.retryDelay
import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.local.PerUser
import com.metoly.metochat.core.data.local.toEpochMicros
import com.metoly.metochat.core.data.message.OfflineFirstMessageRepository
import com.metoly.metochat.core.data.paging.ConversationKey
import com.metoly.metochat.core.data.paging.KeysetPager
import com.metoly.metochat.core.data.paging.PagedLocalSource
import com.metoly.metochat.core.data.paging.PagerConfig
import com.metoly.metochat.core.data.paging.PinnedFirstNewest
import com.metoly.metochat.core.data.paging.StoredKey
import com.metoly.metochat.core.data.paging.toResult
import com.metoly.metochat.core.data.paging.toStoredKey
import com.metoly.metochat.core.database.LocalTransactions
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
    private val groupRemote: GroupRemoteDataSource,
    private val conversations: ConversationDao,
    private val messages: MessageDao,
    private val outbox: OutboxDao,
    private val pendingReads: PendingReadDao,
    private val pagingStates: PagingStateDao,
    private val transactions: LocalTransactions,
    private val owner: LocalDataOwner,
    private val network: NetworkMonitor,
    private val clock: Clock,
    private val applicationScope: CoroutineScope,
) : ConversationRepository {

    private val log = Logger.withTag("ConversationRepository")

    /**
     * The stored rows of one list — the chat list, or the Archive — in the list's own order: the
     * pinned chats lead, then the newest activity (ADR 0032). The two lists share the
     * `conversations` table and are told apart by `archived_at_micros` (ADR 0033); each pager only
     * ever sees, reconciles and trims its own rows.
     */
    private fun localList(archived: Boolean): PagedLocalSource<ConversationEntity, ConversationKey> =
        object : PagedLocalSource<ConversationEntity, ConversationKey> {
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

    private fun pager(archived: Boolean): KeysetPager<ConversationEntity, ConversationKey> =
        KeysetPager(
            listKey = if (archived) ARCHIVE_LIST_KEY else LIST_KEY,
            config = PagerConfig(
                pageSize = PAGE_SIZE,
                maxStoredItems = MAX_STORED,
                resetOnGap = true,
                // Peer names and avatars change in place.
                revalidateStoredPages = true,
            ),
            local = localList(archived),
            pagingStates = pagingStates,
            transactions = transactions,
            keyOf = ConversationEntity::conversationKey,
            idOf = ConversationEntity::id,
            order = PinnedFirstNewest,
            keySerializer = ConversationKey.serializer(),
            applicationScope = applicationScope,
        ) { after, limit ->
            remote.fetchMyConversations(after?.toConversationCursorDto(), limit, archived)
                .map { it.toDomain().toEntity() }
        }

    /** The two lists of the Chats tab, each with its own paging state. */
    private class Pagers(
        val chatList: KeysetPager<ConversationEntity, ConversationKey>,
        val archive: KeysetPager<ConversationEntity, ConversationKey>,
    ) {
        fun of(archived: Boolean): KeysetPager<ConversationEntity, ConversationKey> = if (archived) archive else chatList
    }

    private val pagers = PerUser { _ -> Pagers(chatList = pager(archived = false), archive = pager(archived = true)) }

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
        archived: Boolean,
    ): Flow<AppResult<PagedList<ConversationPreview>, ConversationError>> =
        owner.userId.flatMapLatest { userId ->
            if (userId == null) {
                emptyFlow()
            } else {
                pagers[userId]
                    .of(archived)
                    .observe(changes = remote.conversationChanges(userId), isOnline = network.isOnline, isFatal = ::isFatal)
                    .map { event -> event.toResult(Throwable::toConversationError, ConversationEntity::toDomain) }
            }
        }

    /** The unread messages waiting in the Archive, for the count its filter pill wears (ADR 0033). */
    override fun observeArchivedUnreadCount(): Flow<Int> =
        conversations.observeArchivedUnread(ConversationKind.Direct.value)

    override suspend fun loadMoreConversations(archived: Boolean): EmptyResult<ConversationError> {
        val userId = owner.userId.value ?: return AppResult.Failure(ConversationError.SessionExpired)
        return suspendRunCatching { pagers[userId].of(archived).loadMore(network.isOnline.value) }.fold(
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
        archived: Boolean,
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
            val rows = remote.searchMyConversations(term, after?.toCursorDto(), SEARCH_PAGE_SIZE + 1, archived)
            val page = rows.take(SEARCH_PAGE_SIZE)
            SearchPage(
                items = page.map { it.toDomain() },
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
                                if (fresh == null) clearCachedConversation(id.value)
                                else conversations.upsert(listOf(fresh.toDomain().toEntity()))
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
        combine(conversations.observe(id.value), missing) { row, isMissing -> row to isMissing }
            .collect { (row, isMissing) ->
                when {
                    row != null -> send(AppResult.Success(row.toDomain()))
                    isMissing -> send(AppResult.Success(null))
                    // Unknown yet: nothing stored and not fetched.
                    else -> Unit
                }
            }
    }.distinctUntilChanged()

    override suspend fun createDirectConversation(friendId: UserId): AppResult<ConversationId, ConversationError> =
        suspendRunCatching { remote.createDirectConversation(friendId.value) }.fold(
            onSuccess = { AppResult.Success(ConversationId(it)) },
            onFailure = { error ->
                log.w(error) { "Creating a direct conversation failed" }
                AppResult.Failure(error.toConversationError())
            },
        )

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
    ): EmptyResult<ConversationError> {
        val userId = owner.userId.value ?: return AppResult.Failure(ConversationError.SessionExpired)
        // A pin is a server fact, like a mute: online only, never queued (R-OFF-10).
        if (!network.isOnline.value) return AppResult.Failure(ConversationError.Network)

        val previous = conversations.pinnedAt(conversationId.value)
        return suspendRunCatching {
            // The list moves the chat while the request is on its way; the server's answer settles it.
            conversations.setPinnedAt(conversationId.value, if (pinned) clock.now().toEpochMicros() else null)
            remote.setConversationPinned(conversationId.value, pinned)
        }.fold(
            onSuccess = {
                // The server owns the order: the first page carries the chat in its new place, which
                // a pin made from a search result (a chat that may not be stored yet) needs as well.
                // A failed refresh is not a failed pin.
                suspendRunCatching { pagers[userId].refresh() }
                    .onFailure { error -> log.w(error) { "Refreshing the chat list after a pin failed" } }
                AppResult.Success(Unit)
            },
            onFailure = { error ->
                log.w(error) { "Pinning the conversation failed" }
                // Nothing was stored on the server: put the stored row back where it was.
                suspendRunCatching { conversations.setPinnedAt(conversationId.value, previous) }
                AppResult.Failure(error.toConversationError())
            },
        )
    }

    override suspend fun setConversationArchived(
        conversationId: ConversationId,
        archived: Boolean,
    ): EmptyResult<ConversationError> {
        val userId = owner.userId.value ?: return AppResult.Failure(ConversationError.SessionExpired)
        // Like a pin: the archive is a server fact, so it is online only and never queued (R-OFF-10).
        if (!network.isOnline.value) return AppResult.Failure(ConversationError.Network)

        val previous = conversations.archivedAt(conversationId.value)
        return suspendRunCatching {
            // The chat leaves the list (or comes back to it) while the request is on its way.
            conversations.setArchivedAt(conversationId.value, if (archived) clock.now().toEpochMicros() else null)
            remote.setConversationArchived(conversationId.value, archived)
        }.fold(
            onSuccess = {
                // The chat changes list, so both first pages are refetched: the server's own archive
                // instant and order replace the optimistic ones, and a chat archived from a search
                // result — which may not be stored yet — arrives in the Archive with them.
                suspendRunCatching { pagers[userId].chatList.refresh() }
                    .onFailure { error -> log.w(error) { "Refreshing the chat list after an archive failed" } }
                suspendRunCatching { pagers[userId].archive.refresh() }
                    .onFailure { error -> log.w(error) { "Refreshing the archive failed" } }
                AppResult.Success(Unit)
            },
            onFailure = { error ->
                log.w(error) { "Archiving the conversation failed" }
                // Nothing was stored on the server: put the stored row back in the list it was in.
                suspendRunCatching { conversations.setArchivedAt(conversationId.value, previous) }
                AppResult.Failure(error.toConversationError())
            },
        )
    }

    override suspend fun deleteConversation(conversationId: ConversationId): EmptyResult<ConversationError> {
        if (owner.userId.value == null) return AppResult.Failure(ConversationError.SessionExpired)
        // Online only: the server decides what disappears (ADR 0005).
        if (!network.isOnline.value) return AppResult.Failure(ConversationError.Network)
        return suspendRunCatching {
            remote.deleteConversation(conversationId.value)
            clearCachedConversation(conversationId.value)
        }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { error ->
                log.w(error) { "Deleting a conversation failed" }
                AppResult.Failure(error.toConversationError())
            },
        )
    }

    /** Clears local history and pending sends when a conversation is hidden or membership is revoked. */
    private suspend fun clearCachedConversation(conversationId: String) {
        transactions.write {
            conversations.delete(listOf(conversationId))
            messages.deleteConversation(conversationId)
            outbox.deleteConversation(conversationId)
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
