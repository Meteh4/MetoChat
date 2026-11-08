@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.group

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.data.conversation.SealedPreviewOpener
import com.metoly.metochat.core.data.conversation.timeKey
import com.metoly.metochat.core.data.conversation.toConversationCursor
import com.metoly.metochat.core.data.conversation.toCursorDto
import com.metoly.metochat.core.data.conversation.toDomain
import com.metoly.metochat.core.data.conversation.toEntity
import com.metoly.metochat.core.data.e2ee.E2eeKeyManager
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.local.PerUser
import com.metoly.metochat.core.data.media.ImageCompressor
import com.metoly.metochat.core.data.media.LocalFileStore
import com.metoly.metochat.core.data.message.OfflineFirstMessageRepository
import com.metoly.metochat.core.data.paging.KeysetPager
import com.metoly.metochat.core.data.paging.NewestFirst
import com.metoly.metochat.core.data.paging.PagedLocalSource
import com.metoly.metochat.core.data.paging.PagerConfig
import com.metoly.metochat.core.data.paging.PagerEvent
import com.metoly.metochat.core.data.paging.StoredKey
import com.metoly.metochat.core.data.paging.TimeKey
import com.metoly.metochat.core.data.paging.toStoredKey
import com.metoly.metochat.core.database.LocalTransactions
import com.metoly.metochat.core.database.dao.ComposerDraftDao
import com.metoly.metochat.core.database.dao.ConversationDao
import com.metoly.metochat.core.database.dao.MessageDao
import com.metoly.metochat.core.database.dao.OutboxDao
import com.metoly.metochat.core.database.dao.PagingStateDao
import com.metoly.metochat.core.database.dao.PendingReadDao
import com.metoly.metochat.core.database.entity.ConversationEntity
import com.metoly.metochat.core.domain.group.MAX_GROUP_PHOTO_SOURCE_BYTES
import com.metoly.metochat.core.domain.group.repository.GroupRepository
import com.metoly.metochat.core.model.conversation.ConversationCursor
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationKind
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.conversation.ConversationRole
import com.metoly.metochat.core.model.group.GroupError
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.model.paging.SearchPage
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.conversation.ConversationRemoteDataSource
import com.metoly.metochat.core.network.group.GroupRemoteDataSource
import com.metoly.metochat.core.network.media.MediaRemoteDataSource
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.io.buffered

/** Group membership and metadata, cached on-device and refreshed from Supabase while online. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class OfflineFirstGroupRepository(
    private val remote: GroupRemoteDataSource,
    private val e2ee: E2eeKeyManager,
    private val sealedPreviews: SealedPreviewOpener,
    private val media: MediaRemoteDataSource,
    private val files: LocalFileStore,
    private val imageCompressor: ImageCompressor,
    private val conversationsRemote: ConversationRemoteDataSource,
    private val conversations: ConversationDao,
    private val messages: MessageDao,
    private val outbox: OutboxDao,
    private val drafts: ComposerDraftDao,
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

            override suspend fun storedKeysForFirstPage(
                first: TimeKey,
                last: TimeKey,
                includeBefore: Boolean,
                includeAfter: Boolean,
            ): List<StoredKey<TimeKey>> = conversations.keysForKindPageReconcile(
                kind = ConversationKind.Group.value,
                firstMicros = first.micros,
                firstId = first.id,
                lastMicros = last.micros,
                lastId = last.id,
                includeBefore = includeBefore,
                includeAfter = includeAfter,
            ).map { it.toStoredKey() }

            override suspend fun trimTo(keepCount: Int): Boolean =
                conversations.trimKindTo(ConversationKind.Group.value, keepCount) > 0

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
                emptyFlow()
            } else {
                pagers[userId]
                    .observe(
                        changes = conversationsRemote.conversationChanges(userId),
                        isOnline = network.isOnline,
                        isFatal = ::isFatal,
                    )
                    // A restored identity or newly pinned key can open a row that was sealed
                    // before the first list emission, without requiring another server message.
                    .combine(e2ee.observePinnedKeyChanges()) { event, _ -> event }
                    .map { event ->
                        when (event) {
                            is PagerEvent.Loaded -> AppResult.Success(
                                PagedList(
                                    // Keep the stored row sealed. Only the emitted list gets a
                                    // locally authenticated, in-memory preview (ADR 0057).
                                    items = event.list.items.map { entity -> sealedPreviews.open(entity.toDomain()) },
                                    hasMore = event.list.hasMore,
                                    isLoaded = event.list.isLoaded,
                                ),
                            )
                            is PagerEvent.RefreshFailed -> AppResult.Failure(event.error.toGroupError())
                        }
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

    override suspend fun searchGroups(query: String, after: ConversationCursor?): AppResult<SearchPage<ConversationPreview, ConversationCursor>, GroupError> {
        val term = query.trim().take(64)
        if (term.isEmpty()) return AppResult.Success(SearchPage(items = emptyList()))
        if (owner.userId.value == null) return AppResult.Failure(GroupError.SessionExpired)
        if (!network.isOnline.value) return AppResult.Failure(GroupError.Network)
        return suspendRunCatching {
            val rows = remote.searchMyGroups(term, after?.toCursorDto(), PAGE_SIZE + 1)
            val page = rows.take(PAGE_SIZE).map { row -> sealedPreviews.open(row.toDomain()) }
            SearchPage(
                items = page,
                nextCursor = page.lastOrNull()?.let { ConversationCursor(it.lastActivityAt, it.id) },
                hasMore = rows.size > PAGE_SIZE,
            )
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { error ->
                log.w(error) { "Searching groups failed" }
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

    override suspend fun updateGroupPhoto(conversationId: ConversationId, photo: LocalFile): EmptyResult<GroupError> {
        try {
            return uploadGroupPhoto(conversationId, photo)
        } finally {
            withContext(NonCancellable) {
                suspendRunCatching { files.delete(photo.uri) }
                    .onFailure { log.w(it) { "Deleting the picked group photo failed" } }
            }
        }
    }

    @OptIn(ExperimentalUuidApi::class)
    private suspend fun uploadGroupPhoto(conversationId: ConversationId, photo: LocalFile): EmptyResult<GroupError> {
        val userId = owner.userId.value ?: return AppResult.Failure(GroupError.SessionExpired)
        if (!network.isOnline.value) return AppResult.Failure(GroupError.Network)

        val error = suspendRunCatching {
            val current = remote.fetchGroup(conversationId.value)
                ?: throw GroupOperationException(GroupError.NotFound)
            if (current.currentUserRole != ConversationRole.Admin.value) {
                throw GroupOperationException(GroupError.PermissionDenied)
            }

            val sourceSize = suspendRunCatching { files.size(photo.uri) }.getOrDefault(photo.sizeBytes)
            if (sourceSize > MAX_GROUP_PHOTO_SOURCE_BYTES) {
                throw GroupOperationException(GroupError.PhotoTooLarge)
            }
            val source = suspendRunCatching { files.readBytes(photo.uri) }
                .getOrElse { throw GroupOperationException(GroupError.InvalidPhoto, it) }
            if (source.isEmpty()) throw GroupOperationException(GroupError.InvalidPhoto)
            if (source.size.toLong() > MAX_GROUP_PHOTO_SOURCE_BYTES) {
                throw GroupOperationException(GroupError.PhotoTooLarge)
            }

            val jpeg = suspendRunCatching {
                imageCompressor.compress(
                    bytes = source,
                    keepTransparency = false,
                    maxDimension = GROUP_PHOTO_MAX_DIMENSION,
                    quality = GROUP_PHOTO_QUALITY,
                )
            }.getOrElse { throw GroupOperationException(GroupError.InvalidPhoto, it) }
            if (jpeg.isEmpty()) throw GroupOperationException(GroupError.InvalidPhoto)
            if (jpeg.size.toLong() > MAX_GROUP_PHOTO_SOURCE_BYTES) {
                throw GroupOperationException(GroupError.PhotoTooLarge)
            }

            val photoId = Uuid.random().toString()
            val photoPath = "${conversationId.value}/$userId/$photoId/group-photo.jpg"
            val temporaryPath = files.write(files.downloadsDirectory(), "group-photo-$photoId.jpg", jpeg)
            try {
                try {
                    files.open(temporaryPath).buffered().use { content ->
                        media.upload(
                            path = photoPath,
                            content = content,
                            size = jpeg.size.toLong(),
                            contentType = JPEG_CONTENT_TYPE,
                            onProgress = {},
                        )
                    }
                } finally {
                    withContext(NonCancellable) {
                        suspendRunCatching { files.delete(temporaryPath) }
                            .onFailure { log.w(it) { "Deleting the compressed group photo failed" } }
                    }
                }

                remote.setGroupPhoto(conversationId.value, photoPath)
            } catch (error: Throwable) {
                withContext(NonCancellable) {
                    suspendRunCatching { media.delete(listOf(photoPath)) }
                        .onFailure { log.w(it) { "Deleting an uncommitted group photo failed" } }
                }
                throw error
            }
            current.groupPhotoPath?.let { oldPath ->
                suspendRunCatching { media.delete(listOf(oldPath)) }
                    .onFailure { log.w(it) { "Deleting the previous group photo failed" } }
            }
        }.exceptionOrNull()

        if (error != null) {
            log.w(error) { "Updating a group photo failed" }
            return AppResult.Failure(error.toGroupError())
        }
        refreshCachedGroup(conversationId.value)
        return AppResult.Success(Unit)
    }

    override suspend fun removeGroupPhoto(conversationId: ConversationId): EmptyResult<GroupError> {
        if (owner.userId.value == null) return AppResult.Failure(GroupError.SessionExpired)
        if (!network.isOnline.value) return AppResult.Failure(GroupError.Network)
        val error = suspendRunCatching {
            val current = remote.fetchGroup(conversationId.value)
                ?: throw GroupOperationException(GroupError.NotFound)
            if (current.currentUserRole != ConversationRole.Admin.value) {
                throw GroupOperationException(GroupError.PermissionDenied)
            }
            remote.removeGroupPhoto(conversationId.value)
            // The row no longer points at the object: deleting it is housekeeping, as when a photo
            // is replaced, and a refusal (another admin uploaded it) must not undo the removal.
            current.groupPhotoPath?.let { oldPath ->
                suspendRunCatching { media.delete(listOf(oldPath)) }
                    .onFailure { log.w(it) { "Deleting the removed group photo failed" } }
            }
        }.exceptionOrNull()
        if (error != null) {
            log.w(error) { "Removing a group photo failed" }
            return AppResult.Failure(error.toGroupError())
        }
        refreshCachedGroup(conversationId.value)
        return AppResult.Success(Unit)
    }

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
                // The chat is gone for this user: its unsent text goes with it (ADR 0034).
                drafts.delete(conversationId.value)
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
        const val GROUP_PHOTO_MAX_DIMENSION: Int = 640
        const val GROUP_PHOTO_QUALITY: Int = 84
        const val JPEG_CONTENT_TYPE: String = "image/jpeg"
    }
}

internal class GroupOperationException(
    val groupError: GroupError,
    cause: Throwable? = null,
) : Exception(groupError.toString(), cause)
