package com.metoly.metochat.core.data.group

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.data.conversation.toConversationCursor
import com.metoly.metochat.core.data.conversation.toDomain
import com.metoly.metochat.core.data.conversation.toEntity
import com.metoly.metochat.core.data.conversation.timeKey
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.local.PerUser
import com.metoly.metochat.core.data.message.OfflineFirstMessageRepository
import com.metoly.metochat.core.data.paging.KeysetPager
import com.metoly.metochat.core.data.paging.NewestFirst
import com.metoly.metochat.core.data.paging.PagedLocalSource
import com.metoly.metochat.core.data.paging.PagerConfig
import com.metoly.metochat.core.data.paging.StoredKey
import com.metoly.metochat.core.data.paging.TimeKey
import com.metoly.metochat.core.data.paging.toResult
import com.metoly.metochat.core.data.paging.toStoredKey
import com.metoly.metochat.core.database.LocalTransactions
import com.metoly.metochat.core.database.dao.ConversationDao
import com.metoly.metochat.core.database.dao.MessageDao
import com.metoly.metochat.core.database.dao.OutboxDao
import com.metoly.metochat.core.database.dao.PagingStateDao
import com.metoly.metochat.core.database.dao.PendingReadDao
import com.metoly.metochat.core.database.entity.ConversationEntity
import com.metoly.metochat.core.domain.group.repository.GroupRepository
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationKind
import com.metoly.metochat.core.model.conversation.ConversationRole
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.group.GroupError
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.conversation.ConversationRemoteDataSource
import com.metoly.metochat.core.network.group.GroupRemoteDataSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map

/** Group membership and metadata, cached on-device and refreshed from Supabase while online. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class OfflineFirstGroupRepository(
    private val remote: GroupRemoteDataSource,
    private val conversationsRemote: ConversationRemoteDataSource,
    private val conversations: ConversationDao,
    private val messages: MessageDao,
    private val outbox: OutboxDao,
    private val pendingReads: PendingReadDao,
    private val pagingStates: PagingStateDao,
    private val transactions: LocalTransactions,
    private val owner: LocalDataOwner,
    private val network: NetworkMonitor,
    private val applicationScope: CoroutineScope,
) : GroupRepository {

    private val log = Logger.withTag("GroupRepository")

    private val pagers = PerUser { _ ->
        val localList = object : PagedLocalSource<ConversationEntity, TimeKey> {
            override fun observeFirst(limit: Int): Flow<List<ConversationEntity>> =
                conversations.observeFirst(ConversationKind.Group.value, limit)

            override suspend fun storedKeys(): List<StoredKey<TimeKey>> =
                conversations.sortKeys(ConversationKind.Group.value).map { it.toStoredKey() }

            override suspend fun upsert(items: List<ConversationEntity>) = conversations.upsert(items)

            override suspend fun delete(ids: List<String>) = conversations.delete(ids)
        }
        KeysetPager(
            listKey = LIST_KEY,
            config = PagerConfig(
                pageSize = PAGE_SIZE,
                maxStoredItems = MAX_STORED,
                resetOnGap = true,
                revalidateStoredPages = true,
            ),
            local = localList,
            pagingStates = pagingStates,
            transactions = transactions,
            keyOf = ConversationEntity::timeKey,
            idOf = ConversationEntity::id,
            order = NewestFirst,
            keySerializer = TimeKey.serializer(),
            applicationScope = applicationScope,
        ) { after, limit ->
            remote.fetchMyGroups(after?.toConversationCursor(), limit).map { it.toDomain().toEntity() }
        }
    }

    override fun observeGroups(): Flow<AppResult<PagedList<ConversationPreview>, GroupError>> =
        owner.userId.flatMapLatest { userId ->
            if (userId == null) {
                emptyFlow<AppResult<PagedList<ConversationPreview>, GroupError>>()
            } else {
                pagers[userId]
                    .observe(
                        changes = conversationsRemote.conversationChanges(userId),
                        isOnline = network.isOnline,
                        isFatal = ::isFatal,
                    )
                    .map { event ->
                        event.toResult(Throwable::toGroupError, ConversationEntity::toDomain)
                    }
            }
        }

    override suspend fun loadMoreGroups(): EmptyResult<GroupError> {
        val userId = owner.userId.value ?: return AppResult.Failure(GroupError.SessionExpired)
        return suspendRunCatching { pagers[userId].loadMore(network.isOnline.value) }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { error ->
                log.w(error) { "Loading more groups failed" }
                AppResult.Failure(error.toGroupError())
            },
        )
    }

    override suspend fun createGroup(title: String, memberIds: List<UserId>): AppResult<ConversationId, GroupError> {
        if (owner.userId.value == null) return AppResult.Failure(GroupError.SessionExpired)
        if (!network.isOnline.value) return AppResult.Failure(GroupError.Network)
        return suspendRunCatching {
            remote.createGroup(title.trim(), memberIds.distinct().map(UserId::value))
        }.fold(
            onSuccess = { id ->
                refreshCachedGroup(id)
                AppResult.Success(ConversationId(id))
            },
            onFailure = { error ->
                log.w(error) { "Creating a group failed" }
                AppResult.Failure(error.toGroupError())
            },
        )
    }

    override suspend fun renameGroup(conversationId: ConversationId, title: String): EmptyResult<GroupError> =
        mutate(conversationId) { remote.renameGroup(conversationId.value, title.trim()) }

    override suspend fun addMembers(conversationId: ConversationId, memberIds: List<UserId>): EmptyResult<GroupError> =
        mutate(conversationId) {
            remote.addMembers(conversationId.value, memberIds.distinct().map(UserId::value))
        }

    override suspend fun removeMember(conversationId: ConversationId, memberId: UserId): EmptyResult<GroupError> =
        mutate(conversationId) { remote.removeMember(conversationId.value, memberId.value) }

    override suspend fun updateMemberRole(
        conversationId: ConversationId,
        memberId: UserId,
        role: ConversationRole,
    ): EmptyResult<GroupError> = mutate(conversationId) {
        remote.updateMemberRole(conversationId.value, memberId.value, role.value)
    }

    override suspend fun leaveGroup(conversationId: ConversationId): EmptyResult<GroupError> {
        val result = mutate(conversationId, refreshAfterSuccess = false) { remote.leaveGroup(conversationId.value) }
        if (result is AppResult.Failure) return result
        suspendRunCatching {
            transactions.write {
                conversations.delete(listOf(conversationId.value))
                messages.deleteConversation(conversationId.value)
                outbox.deleteConversation(conversationId.value)
                pendingReads.deleteConversation(conversationId.value)
                pagingStates.delete(OfflineFirstMessageRepository.LIST_KEY_PREFIX + conversationId.value)
            }
        }.onFailure { log.w(it) { "Clearing the cached messages after leaving a group failed" } }
        return AppResult.Success(Unit)
    }

    private suspend fun mutate(
        conversationId: ConversationId,
        refreshAfterSuccess: Boolean = true,
        operation: suspend () -> Unit,
    ): EmptyResult<GroupError> {
        if (owner.userId.value == null) return AppResult.Failure(GroupError.SessionExpired)
        if (!network.isOnline.value) return AppResult.Failure(GroupError.Network)
        val error = suspendRunCatching { operation() }.exceptionOrNull()
        if (error != null) {
            log.w(error) { "A group change failed" }
            return AppResult.Failure(error.toGroupError())
        }
        if (refreshAfterSuccess) refreshCachedGroup(conversationId.value)
        return AppResult.Success(Unit)
    }

    private suspend fun refreshCachedGroup(conversationId: String) {
        suspendRunCatching {
            val fresh = remote.fetchGroup(conversationId)
            if (fresh == null) conversations.delete(listOf(conversationId))
            else conversations.upsert(listOf(fresh.toDomain().toEntity()))
        }.onFailure { log.w(it) { "Refreshing group $conversationId after a change failed" } }
    }

    private fun isFatal(error: Throwable): Boolean = error.toGroupError() == GroupError.SessionExpired

    private companion object {
        const val LIST_KEY: String = "groups"
        const val PAGE_SIZE: Int = 50
        const val MAX_STORED: Int = 500
    }
}
