@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.group

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.data.conversation.MlsNativePreviewOpener
import com.metoly.metochat.core.data.conversation.timeKey
import com.metoly.metochat.core.data.conversation.toConversationCursor
import com.metoly.metochat.core.data.conversation.toCursorDto
import com.metoly.metochat.core.data.conversation.toDomain
import com.metoly.metochat.core.data.conversation.toEntity
import com.metoly.metochat.core.data.e2ee.MlsNativeApplicationStore
import com.metoly.metochat.core.data.e2ee.MlsNamedGroupOutcome
import com.metoly.metochat.core.data.e2ee.MlsApplicationMessages
import com.metoly.metochat.core.data.e2ee.MlsGroupPhotoInline
import com.metoly.metochat.core.data.e2ee.MlsEpochRotationOutcome
import com.metoly.metochat.core.data.e2ee.MlsGroupRoleOutcome
import com.metoly.metochat.core.data.e2ee.MlsRoutingGate
import com.metoly.metochat.core.data.e2ee.MlsRoutingMode
import com.metoly.metochat.core.data.e2ee.MlsTextSendOutcome
import com.metoly.metochat.core.data.e2ee.normalizedMlsGroupTitle
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.local.PerUser
import com.metoly.metochat.core.data.media.LocalFileStore
import com.metoly.metochat.core.data.paging.KeysetPager
import com.metoly.metochat.core.data.paging.NewestFirst
import com.metoly.metochat.core.data.paging.PagedLocalSource
import com.metoly.metochat.core.data.paging.PagerEvent
import com.metoly.metochat.core.data.paging.PagerConfig
import com.metoly.metochat.core.data.paging.StoredKey
import com.metoly.metochat.core.data.paging.TimeKey
import com.metoly.metochat.core.data.paging.toStoredKey
import com.metoly.metochat.core.database.LocalTransactions
import com.metoly.metochat.core.database.dao.ConversationDao
import com.metoly.metochat.core.database.dao.PagingStateDao
import com.metoly.metochat.core.database.entity.ConversationEntity
import com.metoly.metochat.core.domain.group.PICKED_GROUP_PHOTO_CACHE_DIRECTORY
import com.metoly.metochat.core.domain.group.isPickedGroupPhotoCopy
import com.metoly.metochat.core.domain.group.repository.GroupRepository
import com.metoly.metochat.core.model.conversation.ConversationCursor
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationKind
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.conversation.ConversationRole
import com.metoly.metochat.core.model.conversation.foldConversationSearch
import com.metoly.metochat.core.model.group.GroupError
import com.metoly.metochat.core.model.group.GroupLeaveStatus
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.model.paging.SearchPage
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.conversation.ConversationRemoteDataSource
import com.metoly.metochat.core.network.group.GroupRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsGroupSelfLeaveRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsLeaveStatus
import com.metoly.metochat.core.network.media.MediaRemoteDataSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.withContext
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.cacheDir
import io.github.vinceglb.filekit.div
import io.github.vinceglb.filekit.path
import kotlin.uuid.Uuid

/** Group membership and metadata, cached on-device and refreshed from Supabase while online. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class OfflineFirstGroupRepository(
    private val remote: GroupRemoteDataSource,
    private val media: MediaRemoteDataSource,
    private val files: LocalFileStore,
    private val conversationsRemote: ConversationRemoteDataSource,
    private val conversations: ConversationDao,
    private val pagingStates: PagingStateDao,
    private val transactions: LocalTransactions,
    private val owner: LocalDataOwner,
    private val network: NetworkMonitor,
    private val applicationScope: CoroutineScope,
    private val mlsRouting: MlsRoutingGate,
    private val nativeGroups: MlsNativeApplicationStore? = null,
    private val nativePreviews: MlsNativePreviewOpener? = null,
    private val mlsMessages: MlsApplicationMessages? = null,
    private val namedGroupCreation: (suspend (String, List<String>) -> MlsNamedGroupOutcome)? = null,
    private val namedGroupResume: (suspend (String, String, List<String>) -> MlsNamedGroupOutcome)? = null,
    private val mlsLeave: MlsGroupSelfLeaveRemoteDataSource? = null,
    private val installationId: (() -> String)? = null,
) : GroupRepository {

    private val log = Logger.withTag("GroupRepository")

    private val pagers = PerUser { userId ->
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
            val rows = remote.fetchMyGroups(after?.toConversationCursor(), limit)
            if (owner.userId.value != userId) throw CancellationException("Group list owner changed")
            rows.map { toSafeCachedGroup(it.toDomain(), userId) }
        }
    }

    override fun observeGroups(): Flow<AppResult<PagedList<ConversationPreview>, GroupError>> =
        owner.userId.flatMapLatest { userId ->
            if (userId == null) {
                emptyFlow()
            } else {
                // The initial Welcome ACK does not broadcast a server list change. A native
                // join must re-open the cached row's authenticated title even when offline or
                // when the server metadata (correctly) still has no plaintext group name.
                val joinSignals = mlsMessages?.nativeJoinChanges(userId) ?: emptyFlow()
                val joined = joinSignals.onStart { emit("") }
                pagers[userId]
                    .observe(
                        // An absent cached row still needs a membership-scoped server fetch;
                        // a present row can re-open offline via the separate combine below.
                        changes = merge(conversationsRemote.conversationChanges(userId),
                            joinSignals.map { Unit }),
                        isOnline = network.isOnline,
                        isFatal = ::isFatal,
                    )
                    .combine(joined) { event, _ -> event }
                    .map { event ->
                        when (event) {
                            is PagerEvent.Loaded -> AppResult.Success(PagedList(
                                items = event.list.items.map { openPreview(it.toDomain()) },
                                hasMore = event.list.hasMore,
                                isLoaded = event.list.isLoaded,
                            ))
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
        val term = query.trim().take(64).foldConversationSearch()
        if (term.isEmpty()) return AppResult.Success(SearchPage(items = emptyList()))
        val userId = owner.userId.value ?: return AppResult.Failure(GroupError.SessionExpired)
        if (!network.isOnline.value) return suspendRunCatching {
            // Search only previously synced group membership, but never the cached title: it
            // could be an old plaintext/relay value. Native opens the authenticated v12 title
            // index in memory, including an event older than the last 500 messages.
            val stored = conversations.cachedSearchSnapshot(ConversationKind.Group.value)
            if (owner.userId.value != userId) throw CancellationException("Group search owner changed")
            val matches = mutableListOf<ConversationPreview>()
            val ordered = stored.sortedWith(compareByDescending<ConversationEntity> { it.lastActivityMicros }
                .thenByDescending { it.id })
            for (row in ordered) {
                if (owner.userId.value != userId) throw CancellationException("Group search owner changed")
                val untrusted = row.toDomain()
                val key = ConversationCursor(untrusted.lastActivityAt, untrusted.id)
                if (after != null && !(key.lastActivityAt < after.lastActivityAt ||
                        key.lastActivityAt == after.lastActivityAt && key.id.value < after.id.value)) continue
                val group = openPreview(untrusted, localOnly = true)
                if (owner.userId.value != userId) throw CancellationException("Group search owner changed")
                if (group.kind == ConversationKind.Group &&
                    group.title?.foldConversationSearch()?.contains(term) == true) {
                    matches += group
                    if (matches.size > PAGE_SIZE) break
                }
            }
            val page = matches.take(PAGE_SIZE)
            SearchPage(items = page,
                nextCursor = if (matches.size > PAGE_SIZE) page.last().let {
                    ConversationCursor(it.lastActivityAt, it.id)
                } else null,
                hasMore = matches.size > PAGE_SIZE)
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { error ->
                log.w(error) { "Searching cached groups failed" }
                AppResult.Failure(error.toGroupError())
            },
        )
        return suspendRunCatching {
            val matches = mutableListOf<ConversationPreview>()
            var cursor = after
            // A group title may eventually be an opened MLS value. Never send even a fragment of
            // the user's search term to the legacy title-search RPC. Walk the membership-scoped,
            // unfiltered group list and match ONLY titles after the native preview opener has
            // decided which metadata can be displayed. Continue beyond a page with no matches:
            // the UI's load-more footer cannot advance an empty search page on its own.
            do {
                if (owner.userId.value != userId) throw CancellationException("Group search owner changed")
                val rows = remote.fetchMyGroups(cursor?.toCursorDto(), PAGE_SIZE)
                if (owner.userId.value != userId) throw CancellationException("Group search owner changed")
                check(rows.size <= PAGE_SIZE) { "Oversized group list page" }
                var previous = cursor
                for (row in rows) {
                    val untrusted = row.toDomain()
                    val key = ConversationCursor(untrusted.lastActivityAt, untrusted.id)
                    val last = previous
                    check(last == null || key.lastActivityAt < last.lastActivityAt ||
                        key.lastActivityAt == last.lastActivityAt && key.id.value < last.id.value
                    ) { "Group list cursor did not advance" }
                    previous = key
                    val group = openPreview(untrusted)
                    if (owner.userId.value != userId) throw CancellationException("Group search owner changed")
                    if (group.kind == ConversationKind.Group && group.title?.foldConversationSearch()?.contains(term) == true) {
                        matches += group
                        if (matches.size > PAGE_SIZE) break
                    }
                }
                if (matches.size > PAGE_SIZE || rows.size < PAGE_SIZE) break
                cursor = previous
            } while (true)
            val page = matches.take(PAGE_SIZE)
            SearchPage(
                items = page,
                nextCursor = if (matches.size > PAGE_SIZE) page.last().let {
                    ConversationCursor(it.lastActivityAt, it.id)
                } else null,
                hasMore = matches.size > PAGE_SIZE,
            )
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { error ->
                log.w(error) { "Searching groups failed" }
                AppResult.Failure(error.toGroupError())
            },
        )
    }

    /** The Room row is server metadata only. Neither native-opened content nor a relay-supplied
     * MLS title/photo/body is allowed into persistent list, search or group-detail caches. */
    private suspend fun toSafeCachedGroup(preview: ConversationPreview, userId: String): ConversationEntity {
        check(preview.kind == ConversationKind.Group) { "Non-group row in group list" }
        return (if (stripServerGroupMetadata(preview.id.value, userId)) preview.withoutServerContent()
            else preview).toEntity()
    }

    private fun ConversationPreview.withoutServerContent(): ConversationPreview = copy(
        lastMessage = null, title = null, groupPhotoPath = null, groupPhotoInline = null,
    )

    /** Require BOTH an explicit legacy route and no local MLS group before keeping a server
     * group title. A locked local vault or a missing routing answer is not proof of legacy. */
    private suspend fun stripServerGroupMetadata(conversationId: String, userId: String): Boolean {
        if (owner.userId.value != userId) throw CancellationException("Group metadata owner changed")
        val mode = mlsRouting.mode(conversationId)
        if (owner.userId.value != userId) throw CancellationException("Group metadata owner changed")
        if (mode != MlsRoutingMode.Legacy) return true
        val native = nativeGroups ?: return false
        val hasGroup = try {
            native.hasLocalGroup(userId, conversationId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            true // A locked vault cannot authorize legacy metadata.
        }
        if (owner.userId.value != userId) throw CancellationException("Group metadata owner changed")
        return hasGroup
    }

    /** Only the result is opened; group paging/search never persists decrypted MLS bytes.
     * Missing native preview DI is NOT permission to display a server-authored MLS title,
     * photo or body. A local group also outranks a false legacy routing claim. */
    private suspend fun openPreview(
        preview: ConversationPreview, localOnly: Boolean = false,
    ): ConversationPreview {
        nativePreviews?.let { return it.open(preview, localOnly = localOnly) }
        // Without an authenticated opener, an offline routing answer cannot authorize an old
        // Room title. Keep the entire group preview blank instead of trying one HTTP RPC per row.
        if (localOnly) return preview.withoutServerContent()
        val userId = owner.userId.value ?: throw CancellationException("Group preview owner unavailable")
        return if (stripServerGroupMetadata(preview.id.value, userId)) preview.withoutServerContent()
            else preview
    }

    override suspend fun createGroup(title: String, memberIds: List<UserId>): AppResult<ConversationId, GroupError> {
        val userId = owner.userId.value ?: return AppResult.Failure(GroupError.SessionExpired)
        if (!network.isOnline.value) return AppResult.Failure(GroupError.Network)
        val normalized = normalizedMlsGroupTitle(title) ?: return AppResult.Failure(GroupError.InvalidTitle)
        if (memberIds.isEmpty()) return AppResult.Failure(GroupError.MemberRequired)
        if (memberIds.size > 99) return AppResult.Failure(GroupError.TooManyMembers)
        val creator = namedGroupCreation ?: return AppResult.Failure(GroupError.EncryptionUnavailable)
        return finishGroupCreation(creator(normalized, memberIds.map { it.value }), userId)
    }

    override suspend fun resumeGroupCreation(
        conversationId: ConversationId, title: String, memberIds: List<UserId>,
    ): AppResult<ConversationId, GroupError> {
        val userId = owner.userId.value ?: return AppResult.Failure(GroupError.SessionExpired)
        if (!network.isOnline.value) return AppResult.Failure(GroupError.Network)
        if (normalizedMlsGroupTitle(title) != title) return AppResult.Failure(GroupError.InvalidTitle)
        if (memberIds.isEmpty() || memberIds.size > 99) return AppResult.Failure(GroupError.MemberRequired)
        val resume = namedGroupResume ?: return AppResult.Failure(GroupError.EncryptionUnavailable)
        return finishGroupCreation(resume(conversationId.value, title, memberIds.map { it.value }),
            userId, expectedConversationId = conversationId.value)
    }

    private suspend fun finishGroupCreation(
        result: MlsNamedGroupOutcome, userId: String, expectedConversationId: String? = null,
    ): AppResult<ConversationId, GroupError> {
        if (owner.userId.value != userId) return AppResult.Failure(GroupError.SessionExpired)
        val returnedId = when (result) {
            is MlsNamedGroupOutcome.Ready -> result.conversationId
            is MlsNamedGroupOutcome.WaitingForOtherDevices -> result.conversationId
            is MlsNamedGroupOutcome.VerificationRequired -> result.conversationId
            is MlsNamedGroupOutcome.ConfirmationUnknown -> result.conversationId
            else -> null
        }
        if (expectedConversationId != null && returnedId != null && returnedId != expectedConversationId) {
            return AppResult.Failure(GroupError.ConfirmationUnknown)
        }
        return when (result) {
            is MlsNamedGroupOutcome.Ready -> {
                refreshCachedGroup(result.conversationId, userId)
                if (owner.userId.value == userId) AppResult.Success(ConversationId(result.conversationId))
                else AppResult.Failure(GroupError.SessionExpired)
            }
            is MlsNamedGroupOutcome.WaitingForOtherDevices -> AppResult.Failure(GroupError.CreationPending(
                ConversationId(result.conversationId), GroupError.AwaitingEncryption))
            is MlsNamedGroupOutcome.VerificationRequired -> AppResult.Failure(GroupError.CreationPending(
                ConversationId(result.conversationId), GroupError.VerificationRequired))
            is MlsNamedGroupOutcome.ConfirmationUnknown -> AppResult.Failure(GroupError.CreationPending(
                ConversationId(result.conversationId), GroupError.ConfirmationUnknown))
            MlsNamedGroupOutcome.PeerUnavailable -> AppResult.Failure(GroupError.MembersMustBeFriends)
            MlsNamedGroupOutcome.UntrustedDirectory -> AppResult.Failure(GroupError.VerificationRequired)
            MlsNamedGroupOutcome.PermissionDenied -> AppResult.Failure(GroupError.PermissionDenied)
            MlsNamedGroupOutcome.SessionChanged -> AppResult.Failure(GroupError.SessionExpired)
            MlsNamedGroupOutcome.RemoteUnavailable -> AppResult.Failure(GroupError.Network)
            MlsNamedGroupOutcome.Conflict -> AppResult.Failure(GroupError.ConfirmationUnknown)
            MlsNamedGroupOutcome.InvalidRequest -> AppResult.Failure(GroupError.MemberRequired)
            MlsNamedGroupOutcome.Unavailable -> AppResult.Failure(GroupError.EncryptionUnavailable)
        }
    }

    /** Never write the new title to a relay group row, Room or a legacy system-message RPC.
     * An owner-bound native sender publishes it as a bound MLS application event only when the
     * signed tree matches the live relay; unavailable vault, route, role or signer stops safely.
     * First-observed signers are NOT independently authenticated by this check. */
    override suspend fun renameGroup(conversationId: ConversationId, title: String): EmptyResult<GroupError> {
        val normalized = normalizedMlsGroupTitle(title) ?: return AppResult.Failure(GroupError.InvalidTitle)
        val userId = owner.userId.value ?: return AppResult.Failure(GroupError.SessionExpired)
        if (!network.isOnline.value) return AppResult.Failure(GroupError.Network)
        val sender = mlsMessages ?: return AppResult.Failure(GroupError.EncryptionUnavailable)
        val native = nativeGroups ?: return AppResult.Failure(GroupError.EncryptionUnavailable)
        if (mlsRouting.mode(conversationId.value) != MlsRoutingMode.MlsOnly) {
            return AppResult.Failure(GroupError.EncryptionUnavailable)
        }
        val exists = try {
            native.hasLocalGroup(userId, conversationId.value)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return AppResult.Failure(GroupError.EncryptionUnavailable)
        }
        if (owner.userId.value != userId) return AppResult.Failure(GroupError.SessionExpired)
        if (!exists) return AppResult.Failure(GroupError.EncryptionUnavailable)
        val group = try {
            remote.fetchGroup(conversationId.value) ?: return AppResult.Failure(GroupError.NotFound)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return AppResult.Failure(error.toGroupError())
        }
        if (owner.userId.value != userId) return AppResult.Failure(GroupError.SessionExpired)
        if (group.conversationId != conversationId.value || group.conversationKind != ConversationKind.Group.value) {
            return AppResult.Failure(GroupError.EncryptionUnavailable)
        }
        if (group.currentUserRole != ConversationRole.Admin.value) {
            return AppResult.Failure(GroupError.PermissionDenied)
        }
        return when (val result = sender.sendGroupTitle(conversationId.value, normalized, userId)) {
            is MlsTextSendOutcome.Confirmed -> {
                if (owner.userId.value != userId) return AppResult.Failure(GroupError.SessionExpired)
                refreshCachedGroup(conversationId.value, userId)
                if (owner.userId.value == userId) AppResult.Success(Unit)
                else AppResult.Failure(GroupError.SessionExpired)
            }
            is MlsTextSendOutcome.Failed -> AppResult.Failure(when (result.reason) {
                MessageError.SessionExpired -> GroupError.SessionExpired
                MessageError.VerificationRequired -> GroupError.VerificationRequired
                MessageError.Network -> GroupError.Network
                MessageError.ConfirmationUnknown -> GroupError.ConfirmationUnknown
                MessageError.KeyChangedDuringSend -> GroupError.AwaitingEncryption
                else -> GroupError.EncryptionUnavailable
            })
        }
    }

    /** Inline group photos go into the same durable MLS outbox as text, never Storage. Verify the
     * complete roster and administrator role BEFORE opening the picker copy. The actual send
     * repeats both checks after normalization; the relay's frozen role bit decides the ACK. */
    override suspend fun updateGroupPhoto(conversationId: ConversationId, photo: LocalFile): EmptyResult<GroupError> =
        updateGroupPhotoAttempt(conversationId, photo, Uuid.random().toString(), retainOnFailure = false)

    override suspend fun updateGroupCreationPhoto(
        conversationId: ConversationId, photo: LocalFile, clientId: String,
    ): EmptyResult<GroupError> {
        if (!runCatching { Uuid.parse(clientId).toString() == clientId }.getOrDefault(false)) {
            return AppResult.Failure(GroupError.InvalidPhoto)
        }
        return updateGroupPhotoAttempt(conversationId, photo, clientId, retainOnFailure = true)
    }

    private suspend fun updateGroupPhotoAttempt(
        conversationId: ConversationId, photo: LocalFile, clientId: String, retainOnFailure: Boolean,
    ): EmptyResult<GroupError> {
        var confirmed = false
        try {
            val userId = owner.userId.value ?: return AppResult.Failure(GroupError.SessionExpired)
            mlsPhotoPermission(conversationId, userId)?.let { return AppResult.Failure(it) }
            val sender = mlsMessages ?: return AppResult.Failure(GroupError.EncryptionUnavailable)
            sender.preflightMediaUpload(conversationId.value, clientId)?.let {
                return AppResult.Failure(it.toPhotoError())
            }
            if (photo.sizeBytes !in 1..MlsGroupPhotoInline.MAX_PICKED_BYTES) {
                return AppResult.Failure(if (photo.sizeBytes > MlsGroupPhotoInline.MAX_PICKED_BYTES)
                    GroupError.PhotoTooLarge else GroupError.InvalidPhoto)
            }
            val bytes = try {
                val actualSize = files.size(photo.uri)
                if (actualSize != photo.sizeBytes) return AppResult.Failure(GroupError.InvalidPhoto)
                files.readBytes(photo.uri)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return AppResult.Failure(GroupError.InvalidPhoto)
            }
            val png = try {
                withContext(Dispatchers.Default) { MlsGroupPhotoInline.normalize(bytes) }
            } finally {
                bytes.fill(0)
            } ?: return AppResult.Failure(GroupError.InvalidPhoto)
            if (owner.userId.value != userId) return AppResult.Failure(GroupError.SessionExpired)
            val result = sendMlsPhoto(conversationId, png, userId, clientId)
            confirmed = result is AppResult.Success
            return result
        } finally {
            // Creation retries must retain the picker-owned copy until the SAME client ID is
            // confirmed. A pending native wire is never replaced by a different photo/event.
            // Other callers still consume the temporary copy even when their request fails.
            // Never erase an arbitrary original selected file.
            if (!retainOnFailure || confirmed) withContext(NonCancellable) {
                suspendRunCatching {
                    val root = (FileKit.cacheDir / PICKED_GROUP_PHOTO_CACHE_DIRECTORY).path
                    if (isPickedGroupPhotoCopy(photo.uri, root)) files.delete(photo.uri)
                }.onFailure { log.w(it) { "Deleting the picked group photo failed" } }
            }
        }
    }

    private suspend fun mlsPhotoPermission(conversationId: ConversationId, userId: String): GroupError? {
        if (!network.isOnline.value) return GroupError.Network
        val native = nativeGroups ?: return GroupError.EncryptionUnavailable
        if (mlsMessages == null || mlsRouting.mode(conversationId.value) != MlsRoutingMode.MlsOnly) {
            return GroupError.EncryptionUnavailable
        }
        val local = try {
            native.hasLocalGroup(userId, conversationId.value)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return GroupError.EncryptionUnavailable
        }
        if (owner.userId.value != userId) return GroupError.SessionExpired
        if (!local) return GroupError.EncryptionUnavailable
        val group = try {
            remote.fetchGroup(conversationId.value) ?: return GroupError.NotFound
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return error.toGroupError()
        }
        if (owner.userId.value != userId) return GroupError.SessionExpired
        if (group.conversationId != conversationId.value ||
            group.conversationKind != ConversationKind.Group.value
        ) return GroupError.EncryptionUnavailable
        return if (group.currentUserRole == ConversationRole.Admin.value) null else GroupError.PermissionDenied
    }

    private suspend fun sendMlsPhoto(
        conversationId: ConversationId, pngBase64: String?, userId: String, clientId: String = Uuid.random().toString(),
    ): EmptyResult<GroupError> {
        val sender = mlsMessages ?: return AppResult.Failure(GroupError.EncryptionUnavailable)
        return when (val outcome = sender.sendGroupPhoto(conversationId.value, pngBase64, userId, clientId)) {
            is MlsTextSendOutcome.Confirmed -> {
                if (owner.userId.value != userId) return AppResult.Failure(GroupError.SessionExpired)
                refreshCachedGroup(conversationId.value, userId)
                if (owner.userId.value == userId) AppResult.Success(Unit)
                else AppResult.Failure(GroupError.SessionExpired)
            }
            is MlsTextSendOutcome.Failed -> AppResult.Failure(outcome.reason.toPhotoError())
        }
    }

    private fun MessageError.toPhotoError(): GroupError = when (this) {
        MessageError.SessionExpired -> GroupError.SessionExpired
        MessageError.VerificationRequired -> GroupError.VerificationRequired
        MessageError.Network -> GroupError.Network
        MessageError.ConfirmationUnknown -> GroupError.ConfirmationUnknown
        MessageError.ActionNotAllowed -> GroupError.PermissionDenied
        MessageError.KeyChangedDuringSend -> GroupError.AwaitingEncryption
        else -> GroupError.EncryptionUnavailable
    }

    override suspend fun removeGroupPhoto(conversationId: ConversationId): EmptyResult<GroupError> {
        val userId = owner.userId.value ?: return AppResult.Failure(GroupError.SessionExpired)
        if (!network.isOnline.value) return AppResult.Failure(GroupError.Network)
        val mode = mlsRouting.mode(conversationId.value)
        if (mode == MlsRoutingMode.MlsOnly) {
            mlsPhotoPermission(conversationId, userId)?.let { return AppResult.Failure(it) }
            // No Storage DELETE: null is an authenticated MLS event that supersedes older
            // photos for every recipient, including devices which were offline at removal.
            return sendMlsPhoto(conversationId, pngBase64 = null, userId = userId)
        }
        if (mode != MlsRoutingMode.Legacy || !mayUseLegacyGroupRpc(conversationId)) {
            return AppResult.Failure(GroupError.EncryptionUnavailable)
        }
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

    // All selected accounts share ONE durable MLS Commit and one atomic server mutation.
    // A missing or unenrolled target installation blocks the entire proposal; newly joined
    // signers remain only first-observed; sending waits for signed Commit/activation and an exact
    // active relay match. No partial adds or plaintext member-added system events.
    override suspend fun addMembers(conversationId: ConversationId, memberIds: List<UserId>): EmptyResult<GroupError> {
        val userId = owner.userId.value ?: return AppResult.Failure(GroupError.SessionExpired)
        if (!network.isOnline.value) return AppResult.Failure(GroupError.Network)
        val targets = memberIds.map(UserId::value)
        if (targets.size !in 1..99 || targets.distinct().size != targets.size || userId in targets) {
            return AppResult.Failure(GroupError.EncryptionUnavailable)
        }
        val coordinator = mlsMessages ?: return AppResult.Failure(GroupError.EncryptionUnavailable)
        if (mlsRouting.mode(conversationId.value) != MlsRoutingMode.MlsOnly) {
            return AppResult.Failure(GroupError.EncryptionUnavailable)
        }
        val role = try {
            remote.fetchGroup(conversationId.value)?.currentUserRole
                ?: return AppResult.Failure(GroupError.NotFound)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return AppResult.Failure(error.toGroupError())
        }
        if (owner.userId.value != userId) return AppResult.Failure(GroupError.SessionExpired)
        if (role != ConversationRole.Admin.value) return AppResult.Failure(GroupError.PermissionDenied)
        return when (coordinator.addGroupMembers(conversationId.value, targets)) {
            is MlsEpochRotationOutcome.Activated -> {
                refreshCachedGroup(conversationId.value, userId)
                AppResult.Success(Unit)
            }
            MlsEpochRotationOutcome.AwaitingReceipts -> AppResult.Failure(GroupError.AwaitingEncryption)
            MlsEpochRotationOutcome.RecipientPackagesUnavailable ->
                AppResult.Failure(GroupError.RecipientPackagesUnavailable)
            MlsEpochRotationOutcome.RetryExactCommit -> AppResult.Failure(GroupError.Network)
            MlsEpochRotationOutcome.SessionChanged -> AppResult.Failure(GroupError.SessionExpired)
            MlsEpochRotationOutcome.Conflict,
            MlsEpochRotationOutcome.AlreadyCurrent,
            MlsEpochRotationOutcome.Unavailable -> AppResult.Failure(GroupError.EncryptionUnavailable)
        }
    }

    override suspend fun removeMember(conversationId: ConversationId, memberId: UserId): EmptyResult<GroupError> {
        val userId = owner.userId.value ?: return AppResult.Failure(GroupError.SessionExpired)
        if (!network.isOnline.value) return AppResult.Failure(GroupError.Network)
        val coordinator = mlsMessages ?: return AppResult.Failure(GroupError.EncryptionUnavailable)
        if (memberId.value == userId || mlsRouting.mode(conversationId.value) != MlsRoutingMode.MlsOnly) {
            return AppResult.Failure(GroupError.EncryptionUnavailable)
        }
        val role = try {
            remote.fetchGroup(conversationId.value)?.currentUserRole
                ?: return AppResult.Failure(GroupError.NotFound)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return AppResult.Failure(error.toGroupError())
        }
        if (owner.userId.value != userId) return AppResult.Failure(GroupError.SessionExpired)
        if (role != ConversationRole.Admin.value) return AppResult.Failure(GroupError.PermissionDenied)
        return when (coordinator.removeGroupMember(conversationId.value, memberId.value)) {
            is MlsEpochRotationOutcome.Activated -> {
                refreshCachedGroup(conversationId.value, userId)
                AppResult.Success(Unit)
            }
            MlsEpochRotationOutcome.AwaitingReceipts -> AppResult.Failure(GroupError.AwaitingEncryption)
            MlsEpochRotationOutcome.RecipientPackagesUnavailable ->
                AppResult.Failure(GroupError.EncryptionUnavailable)
            MlsEpochRotationOutcome.RetryExactCommit -> AppResult.Failure(GroupError.Network)
            MlsEpochRotationOutcome.SessionChanged -> AppResult.Failure(GroupError.SessionExpired)
            MlsEpochRotationOutcome.Conflict,
            MlsEpochRotationOutcome.AlreadyCurrent,
            MlsEpochRotationOutcome.Unavailable -> AppResult.Failure(GroupError.EncryptionUnavailable)
        }
    }

    override suspend fun updateMemberRole(
        conversationId: ConversationId, memberId: UserId, role: ConversationRole,
    ): EmptyResult<GroupError> {
        val userId = owner.userId.value ?: return AppResult.Failure(GroupError.SessionExpired)
        if (!network.isOnline.value) return AppResult.Failure(GroupError.Network)
        if (memberId.value == userId || mlsRouting.mode(conversationId.value) != MlsRoutingMode.MlsOnly) {
            return AppResult.Failure(GroupError.EncryptionUnavailable)
        }
        val coordinator = mlsMessages ?: return AppResult.Failure(GroupError.EncryptionUnavailable)
        val actorRole = try {
            remote.fetchGroup(conversationId.value)?.currentUserRole
                ?: return AppResult.Failure(GroupError.NotFound)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return AppResult.Failure(error.toGroupError())
        }
        if (owner.userId.value != userId) return AppResult.Failure(GroupError.SessionExpired)
        if (actorRole != ConversationRole.Admin.value) return AppResult.Failure(GroupError.PermissionDenied)
        return when (val outcome = coordinator.updateGroupMemberRole(
            conversationId.value, memberId.value, role.value,
        )) {
            MlsGroupRoleOutcome.Updated -> {
                if (owner.userId.value != userId) return AppResult.Failure(GroupError.SessionExpired)
                refreshCachedGroup(conversationId.value, userId)
                if (owner.userId.value != userId) AppResult.Failure(GroupError.SessionExpired)
                else AppResult.Success(Unit)
            }
            MlsGroupRoleOutcome.AwaitingCommit -> AppResult.Failure(GroupError.AwaitingEncryption)
            MlsGroupRoleOutcome.Unavailable -> AppResult.Failure(GroupError.EncryptionUnavailable)
            MlsGroupRoleOutcome.SessionChanged -> AppResult.Failure(GroupError.SessionExpired)
            is MlsGroupRoleOutcome.Failed -> AppResult.Failure(outcome.cause.toGroupError())
        }
    }

    override suspend fun leaveStatus(conversationId: ConversationId): AppResult<GroupLeaveStatus, GroupError> {
        val userId = owner.userId.value ?: return AppResult.Failure(GroupError.SessionExpired)
        if (!network.isOnline.value) return AppResult.Failure(GroupError.Network)
        val transport = mlsLeave ?: return AppResult.Failure(GroupError.EncryptionUnavailable)
        val device = installationId?.invoke()?.takeIf { it.isNotBlank() }
            ?: return AppResult.Failure(GroupError.EncryptionUnavailable)
        return try {
            val status = transport.status(device, conversationId.value)
            if (owner.userId.value != userId) return AppResult.Failure(GroupError.SessionExpired)
            if (status == MlsLeaveStatus.Left) removeConfirmedLeaveCache(conversationId.value, userId)
            if (owner.userId.value != userId) return AppResult.Failure(GroupError.SessionExpired)
            AppResult.Success(when (status) {
                MlsLeaveStatus.NotRequested -> GroupLeaveStatus.NotRequested
                MlsLeaveStatus.Pending -> GroupLeaveStatus.Pending
                MlsLeaveStatus.Left -> GroupLeaveStatus.Left
            })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            AppResult.Failure(error.toGroupError())
        }
    }

    override suspend fun leaveGroup(conversationId: ConversationId): EmptyResult<GroupError> {
        val userId = owner.userId.value ?: return AppResult.Failure(GroupError.SessionExpired)
        if (!network.isOnline.value) return AppResult.Failure(GroupError.Network)
        val transport = mlsLeave ?: return AppResult.Failure(GroupError.EncryptionUnavailable)
        val device = installationId?.invoke()?.takeIf { it.isNotBlank() }
            ?: return AppResult.Failure(GroupError.EncryptionUnavailable)
        val status = try {
            // A prior consent or peer mutation may already have revoked server membership.
            // Read its authenticated status BEFORE routing, which no longer sees a non-member.
            when (transport.status(device, conversationId.value)) {
                // Upgrade an earlier consent to an immediate server exit. This RPC cannot
                // invent consent; an in-flight incompatible epoch fails closed for retry.
                MlsLeaveStatus.Pending -> transport.finishExisting(device, conversationId.value)
                MlsLeaveStatus.Left -> MlsLeaveStatus.Left
                MlsLeaveStatus.NotRequested -> {
                    if (mlsRouting.mode(conversationId.value) != MlsRoutingMode.MlsOnly) {
                        return AppResult.Failure(GroupError.EncryptionUnavailable)
                    }
                    val native = nativeGroups ?: return AppResult.Failure(GroupError.EncryptionUnavailable)
                    if (!native.hasLocalGroup(userId, conversationId.value)) {
                        return AppResult.Failure(GroupError.EncryptionUnavailable)
                    }
                    transport.request(device, conversationId.value)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return AppResult.Failure(error.toGroupError())
        }
        if (owner.userId.value != userId) return AppResult.Failure(GroupError.SessionExpired)
        return when (status) {
            MlsLeaveStatus.Pending -> AppResult.Failure(GroupError.LeavePending)
            MlsLeaveStatus.Left -> {
                // An authenticated, completed server-side revoke authorizes the UI deletion.
                // The signed rekey for retained devices is independent and may finish later.
                removeConfirmedLeaveCache(conversationId.value, userId)
                if (owner.userId.value == userId) AppResult.Success(Unit)
                else AppResult.Failure(GroupError.SessionExpired)
            }
            MlsLeaveStatus.NotRequested -> AppResult.Failure(GroupError.EncryptionUnavailable)
        }
    }

    /** Only an explicitly legacy-routed group may erase an old plaintext photo. A protected
     * local group outranks a server claiming legacy; a locked vault denies even this old RPC. */
    private suspend fun mayUseLegacyGroupRpc(conversationId: ConversationId): Boolean {
        val userId = owner.userId.value ?: return false
        if (mlsRouting.mode(conversationId.value) != MlsRoutingMode.Legacy) return false
        val native = nativeGroups ?: return owner.userId.value == userId
        return try {
            !native.hasLocalGroup(userId, conversationId.value) && owner.userId.value == userId
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
    }

    /** A server-proven exit must not be undone by a stale fetchGroup reply. This deletion is
     * ONLY a cache projection of the already terminal/activated server result, never an exit. */
    private suspend fun removeConfirmedLeaveCache(conversationId: String, expectedOwnerId: String) {
        if (owner.userId.value != expectedOwnerId) return
        suspendRunCatching {
            if (owner.userId.value == expectedOwnerId) {
                pagers[expectedOwnerId].removeConfirmed(listOf(conversationId)) {
                    owner.userId.value == expectedOwnerId
                }
            }
        }.onFailure { log.w(it) { "Removing confirmed departed group cache failed" } }
    }

    private suspend fun refreshCachedGroup(conversationId: String, expectedOwnerId: String? = owner.userId.value) {
        if (expectedOwnerId == null || owner.userId.value != expectedOwnerId) return
        suspendRunCatching {
            val fresh = remote.fetchGroup(conversationId)
            // A role mutation may succeed remotely just as the user signs out. Never write that
            // previous account's group row into the next account's Room database.
            if (owner.userId.value != expectedOwnerId) return@suspendRunCatching
            if (fresh == null) conversations.delete(listOf(conversationId))
            else {
                val sanitized = toSafeCachedGroup(fresh.toDomain(), expectedOwnerId)
                if (owner.userId.value == expectedOwnerId) conversations.upsert(listOf(sanitized))
            }
        }.onFailure { log.w(it) { "Refreshing group $conversationId after a change failed" } }
    }

    private fun isFatal(error: Throwable): Boolean = error.toGroupError() == GroupError.SessionExpired

    private companion object {
        const val LIST_KEY: String = "groups"
        const val PAGE_SIZE: Int = 50
        const val MAX_STORED: Int = 500
    }
}

internal class GroupOperationException(
    val groupError: GroupError,
    cause: Throwable? = null,
) : Exception(groupError.toString(), cause)
