@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.friend

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.local.PerUser
import com.metoly.metochat.core.data.paging.ByName
import com.metoly.metochat.core.data.paging.KeysetPager
import com.metoly.metochat.core.data.paging.NameKey
import com.metoly.metochat.core.data.paging.NewestFirst
import com.metoly.metochat.core.data.paging.PagedLocalSource
import com.metoly.metochat.core.data.paging.PagerConfig
import com.metoly.metochat.core.data.paging.StoredKey
import com.metoly.metochat.core.data.paging.TimeKey
import com.metoly.metochat.core.data.paging.toResult
import com.metoly.metochat.core.data.paging.toStoredKey
import com.metoly.metochat.core.database.LocalTransactions
import com.metoly.metochat.core.database.dao.FriendDao
import com.metoly.metochat.core.database.dao.FriendRequestDao
import com.metoly.metochat.core.database.dao.PagingStateDao
import com.metoly.metochat.core.database.entity.FriendEntity
import com.metoly.metochat.core.database.entity.FriendRequestEntity
import com.metoly.metochat.core.domain.friend.repository.FriendRepository
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.friend.FriendCursor
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.friend.FriendRequest
import com.metoly.metochat.core.model.friend.FriendRequestId
import com.metoly.metochat.core.model.friend.FriendRequestOutcome
import com.metoly.metochat.core.model.friend.ReportReason
import com.metoly.metochat.core.model.friend.UserRelationship
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.model.paging.SearchPage
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.core.network.friend.FriendRemoteDataSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map

/**
 * Friends and incoming friend requests, offline first (PROJECT_RULES §8.8): two [KeysetPager]s
 * over the `friends` and `friend_requests` tables, refreshed on every friendship signal.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class OfflineFirstFriendRepository(
    private val remote: FriendRemoteDataSource,
    private val friends: FriendDao,
    private val requests: FriendRequestDao,
    private val pagingStates: PagingStateDao,
    private val transactions: LocalTransactions,
    private val owner: LocalDataOwner,
    private val network: NetworkMonitor,
    private val applicationScope: CoroutineScope,
    private val relationships: FriendRelationships = FriendRelationships(remote, owner, network),
) : FriendRepository {

    private val log = Logger.withTag("FriendRepository")

    private val localFriends = object : PagedLocalSource<FriendEntity, NameKey> {
        override fun observeFirst(limit: Int): Flow<List<FriendEntity>> = friends.observeFirst(limit)

        override suspend fun storedKeys(): List<StoredKey<NameKey>> = friends.sortKeys().map { it.toStoredKey() }

        override suspend fun storedKeysForFirstPage(
            first: NameKey,
            last: NameKey,
            includeBefore: Boolean,
            includeAfter: Boolean,
        ): List<StoredKey<NameKey>> = friends.keysForPageReconcile(
            firstSortKey = first.sortKey,
            firstId = first.id,
            lastSortKey = last.sortKey,
            lastId = last.id,
            includeBefore = includeBefore,
            includeAfter = includeAfter,
        ).map { it.toStoredKey() }

        override suspend fun trimTo(keepCount: Int): Boolean = friends.trimTo(keepCount) > 0

        override suspend fun upsert(items: List<FriendEntity>) = friends.upsert(items)

        override suspend fun delete(ids: List<String>) = friends.delete(ids)
    }

    private val localRequests = object : PagedLocalSource<FriendRequestEntity, TimeKey> {
        override fun observeFirst(limit: Int): Flow<List<FriendRequestEntity>> = requests.observeFirst(limit)

        override suspend fun storedKeys(): List<StoredKey<TimeKey>> = requests.sortKeys().map { it.toStoredKey() }

        override suspend fun storedKeysForFirstPage(
            first: TimeKey,
            last: TimeKey,
            includeBefore: Boolean,
            includeAfter: Boolean,
        ): List<StoredKey<TimeKey>> = requests.keysForPageReconcile(
            firstMicros = first.micros,
            firstId = first.id,
            lastMicros = last.micros,
            lastId = last.id,
            includeBefore = includeBefore,
            includeAfter = includeAfter,
        ).map { it.toStoredKey() }

        override suspend fun trimTo(keepCount: Int): Boolean = requests.trimTo(keepCount) > 0

        override suspend fun upsert(items: List<FriendRequestEntity>) = requests.upsert(items)

        override suspend fun delete(ids: List<String>) = requests.delete(ids)
    }

    private val friendPagers = PerUser { _ ->
        KeysetPager(
            listKey = FRIENDS_KEY,
            config = PagerConfig(
                pageSize = PAGE_SIZE,
                maxStoredItems = MAX_STORED_FRIENDS,
                // Ordered by name: friends join and leave anywhere in the list.
                resetOnGap = false,
                revalidateStoredPages = true,
            ),
            local = localFriends,
            pagingStates = pagingStates,
            transactions = transactions,
            keyOf = FriendEntity::nameKey,
            idOf = FriendEntity::userId,
            order = ByName,
            keySerializer = NameKey.serializer(),
            applicationScope = applicationScope,
        ) { after, limit ->
            remote.fetchFriends(after?.toFriendCursor(), limit).map { it.toEntity() }
        }
    }

    private val requestPagers = PerUser { _ ->
        KeysetPager(
            listKey = REQUESTS_KEY,
            config = PagerConfig(
                pageSize = PAGE_SIZE,
                maxStoredItems = MAX_STORED_REQUESTS,
                resetOnGap = true,
                // Requests are answered or withdrawn anywhere in the list.
                revalidateStoredPages = true,
            ),
            local = localRequests,
            pagingStates = pagingStates,
            transactions = transactions,
            keyOf = FriendRequestEntity::timeKey,
            idOf = FriendRequestEntity::id,
            order = NewestFirst,
            keySerializer = TimeKey.serializer(),
            applicationScope = applicationScope,
        ) { before, limit ->
            remote.fetchIncomingRequests(before?.toFriendRequestCursor(), limit).map { it.toEntity() }
        }
    }

    override fun observeIncomingRequests(): Flow<AppResult<PagedList<FriendRequest>, FriendError>> =
        owner.userId.flatMapLatest { userId ->
            if (userId == null) {
                emptyFlow()
            } else {
                requestPagers[userId]
                    .observe(changes = remote.friendshipChanges(userId), isOnline = network.isOnline, isFatal = ::isFatal)
                    .map { event ->
                        // Explicit lambda: `toFriendError` has a pure `RemoteFailure` overload too.
                        event.toResult(
                            { error: Throwable -> error.toFriendError() },
                            FriendRequestEntity::toDomain,
                        )
                    }
            }
        }

    override suspend fun loadMoreIncomingRequests(): EmptyResult<FriendError> =
        loadMore("friend requests") { userId -> requestPagers[userId].loadMore(network.isOnline.value) }

    override fun observeFriends(): Flow<AppResult<PagedList<UserProfile>, FriendError>> =
        owner.userId.flatMapLatest { userId ->
            if (userId == null) {
                emptyFlow()
            } else {
                friendPagers[userId]
                    .observe(changes = remote.friendshipChanges(userId), isOnline = network.isOnline, isFatal = ::isFatal)
                    .map { event ->
                        // Explicit lambda: `toFriendError` has a pure `RemoteFailure` overload too.
                        event.toResult(
                            { error: Throwable -> error.toFriendError() },
                            FriendEntity::toDomain,
                        )
                    }
            }
        }

    override suspend fun loadMoreFriends(): EmptyResult<FriendError> =
        loadMore("friends") { userId -> friendPagers[userId].loadMore(network.isOnline.value) }

    override suspend fun searchFriends(
        query: String,
        after: FriendCursor?,
    ): AppResult<SearchPage<UserProfile, FriendCursor>, FriendError> {
        val term = query.trim().removePrefix("@").trim()
        if (term.isEmpty()) return AppResult.Success(SearchPage(items = emptyList()))

        // One row more than a page: getting it means there is another page (R-PAGE-1). Nothing is
        // stored — a search is a question about the whole friend list, not a list of its own.
        return suspendRunCatching {
            val rows = remote.fetchFriends(after?.toCursorDto(), SEARCH_PAGE_SIZE + 1, term)
            val page = rows.take(SEARCH_PAGE_SIZE)
            SearchPage(
                items = page.map { it.toDomain() },
                nextCursor = page.lastOrNull()?.let { FriendCursor(sortKey = it.sortKey, userId = UserId(it.userId)) },
                hasMore = rows.size > page.size,
            )
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { error ->
                log.w(error) { "Searching friends failed" }
                AppResult.Failure(error.toFriendError())
            },
        )
    }

    override suspend fun sendFriendRequest(userId: UserId): AppResult<FriendRequestOutcome, FriendError> =
        suspendRunCatching { remote.sendFriendRequest(userId.value) }.fold(
            onSuccess = { AppResult.Success(it.toRequestOutcome()) },
            onFailure = { error ->
                log.w(error) { "Sending a friend request failed" }
                AppResult.Failure(error.toFriendError())
            },
        )

    override suspend fun respondToFriendRequest(
        requestId: FriendRequestId,
        accept: Boolean,
    ): EmptyResult<FriendError> =
        suspendRunCatching { remote.respondToFriendRequest(requestId.value, accept) }.fold(
            onSuccess = {
                // Answered: it leaves the list at once (the next refresh agrees).
                suspendRunCatching { requests.delete(listOf(requestId.value)) }
                    .onFailure { log.w(it) { "Removing an answered request failed" } }
                AppResult.Success(Unit)
            },
            onFailure = { error ->
                log.w(error) { "Responding to a friend request failed" }
                AppResult.Failure(error.toFriendError())
            },
        )

    override fun observeRelationship(userId: UserId): Flow<AppResult<UserRelationship, FriendError>> =
        relationships.observe(userId)

    override suspend fun removeFriend(userId: UserId): EmptyResult<FriendError> = relationships.removeFriend(userId)

    override suspend fun blockUser(userId: UserId): EmptyResult<FriendError> = relationships.block(userId)

    override suspend fun unblockUser(userId: UserId): EmptyResult<FriendError> = relationships.unblock(userId)

    override suspend fun reportUser(
        userId: UserId,
        reason: ReportReason,
        details: String?,
        conversationId: ConversationId?,
    ): EmptyResult<FriendError> = relationships.report(userId, reason, details, conversationId)

    private suspend fun loadMore(what: String, block: suspend (userId: String) -> Unit): EmptyResult<FriendError> {
        val userId = owner.userId.value ?: return AppResult.Failure(FriendError.SessionExpired)
        return suspendRunCatching { block(userId) }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { error ->
                log.w(error) { "Loading more $what failed" }
                AppResult.Failure(error.toFriendError())
            },
        )
    }

    private fun isFatal(error: Throwable): Boolean = error.toFriendError() == FriendError.SessionExpired

    internal companion object {
        const val FRIENDS_KEY: String = "friends"
        const val REQUESTS_KEY: String = "friend_requests"

        /** PROJECT_RULES §8.4: 30–50 per page. */
        const val PAGE_SIZE: Int = 50

        /** A search shows the first matches quickly; more of them come page by page. */
        const val SEARCH_PAGE_SIZE: Int = 30
        const val MAX_STORED_FRIENDS: Int = 5_000
        const val MAX_STORED_REQUESTS: Int = 500
    }
}
