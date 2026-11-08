@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.fake

import com.metoly.metochat.core.data.local.instantOfEpochMicros
import com.metoly.metochat.core.data.paging.ConversationKey
import com.metoly.metochat.core.data.paging.NewestFirst
import com.metoly.metochat.core.data.paging.PinnedFirstNewest
import com.metoly.metochat.core.data.paging.TimeKey
import com.metoly.metochat.core.database.dao.ConversationDao
import com.metoly.metochat.core.database.entity.ConversationEntity
import com.metoly.metochat.core.database.entity.ConversationKeyRow
import com.metoly.metochat.core.database.entity.TimeKeyRow
import com.metoly.metochat.core.database.entity.UnreadCountRow
import com.metoly.metochat.core.network.conversation.ConversationRemoteDataSource
import com.metoly.metochat.core.network.conversation.dto.ConversationCursorDto
import com.metoly.metochat.core.network.conversation.dto.ConversationPreviewDto
import com.metoly.metochat.core.network.group.GroupRemoteDataSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * The `conversations` table in memory, answering the two lists the way the DAO's SQL does: the
 * chats the user has not archived and their Archive are disjoint, both ordered pinned first and
 * then by the newest activity (ADR 0032, ADR 0033).
 */
internal class FakeConversationDao : ConversationDao {

    val rows = MutableStateFlow<Map<String, ConversationEntity>>(emptyMap())

    override suspend fun get(id: String): ConversationEntity? = rows.value[id]

    /** Seeds one stored conversation, with only what a list reads filled in. */
    fun store(
        id: String,
        activityMicros: Long,
        unreadCount: Int = 0,
        pinnedAtMicros: Long? = null,
        archivedAtMicros: Long? = null,
        kind: String = "direct",
    ) {
        rows.update { current ->
            current + (
                id to ConversationEntity(
                    id = id,
                    lastActivityMicros = activityMicros,
                    peerId = "peer-$id",
                    peerUsername = "peer_$id",
                    peerDisplayName = null,
                    peerAvatarUrl = null,
                    peerLastReadMicros = null,
                    unreadCount = unreadCount,
                    lastMessageId = null,
                    lastMessageSenderId = null,
                    lastMessageKind = null,
                    lastMessageText = null,
                    lastMessageSentMicros = null,
                    lastMessageAttachmentCount = 0,
                    lastMessageFileName = null,
                    lastMessageDurationMillis = null,
                    kind = kind,
                    pinnedAtMicros = pinnedAtMicros,
                    archivedAtMicros = archivedAtMicros,
                )
                )
        }
    }

    private fun Collection<ConversationEntity>.ordered(limit: Int): List<ConversationEntity> =
        sortedWith(
            compareByDescending<ConversationEntity> { it.pinnedAtMicros != null }
                .thenByDescending { it.lastActivityMicros }
                .thenByDescending { it.id },
        ).take(limit)

    override fun observeWidgetConversations(): Flow<List<ConversationEntity>> = rows.map { all ->
        all.values.ordered(Int.MAX_VALUE)
    }

    override fun observeFirst(kind: String, limit: Int): Flow<List<ConversationEntity>> = rows.map { all ->
        all.values.filter { it.kind == kind }.ordered(limit)
    }

    override fun observeFirstPinned(kind: String, limit: Int): Flow<List<ConversationEntity>> = rows.map { all ->
        all.values.filter { it.kind == kind && it.archivedAtMicros == null }.ordered(limit)
    }

    override fun observeFirstArchived(kind: String, limit: Int): Flow<List<ConversationEntity>> = rows.map { all ->
        all.values.filter { it.kind == kind && it.archivedAtMicros != null }.ordered(limit)
    }

    override fun observe(id: String): Flow<ConversationEntity?> = rows.map { it[id] }

    override suspend fun sortKeys(kind: String): List<TimeKeyRow> =
        rows.value.values
            .filter { it.kind == kind }
            .sortedWith(compareByDescending<ConversationEntity> { it.lastActivityMicros }.thenByDescending { it.id })
            .map { TimeKeyRow(id = it.id, micros = it.lastActivityMicros) }

    override suspend fun pinnedKeys(kind: String): List<ConversationKeyRow> =
        rows.value.values
            .filter { it.kind == kind && it.archivedAtMicros == null }
            .sortedWith(
                compareByDescending<ConversationEntity> { it.pinnedAtMicros != null }
                    .thenByDescending { it.lastActivityMicros }
                    .thenByDescending { it.id },
            )
            .map { ConversationKeyRow(id = it.id, pinnedAtMicros = it.pinnedAtMicros, micros = it.lastActivityMicros) }

    override suspend fun archivedKeys(kind: String): List<ConversationKeyRow> =
        rows.value.values
            .filter { it.kind == kind && it.archivedAtMicros != null }
            .sortedWith(
                compareByDescending<ConversationEntity> { it.pinnedAtMicros != null }
                    .thenByDescending { it.lastActivityMicros }
                    .thenByDescending { it.id },
            )
            .map { ConversationKeyRow(id = it.id, pinnedAtMicros = it.pinnedAtMicros, micros = it.lastActivityMicros) }

    override suspend fun keysForKindPageReconcile(
        kind: String,
        firstMicros: Long,
        firstId: String,
        lastMicros: Long,
        lastId: String,
        includeBefore: Boolean,
        includeAfter: Boolean,
    ): List<TimeKeyRow> {
        val first = TimeKey(firstMicros, firstId)
        val last = TimeKey(lastMicros, lastId)
        return rows.value.values.filter { it.kind == kind }.filter { row ->
            val key = TimeKey(row.lastActivityMicros, row.id)
            val relativeToFirst = NewestFirst.compare(key, first)
            val relativeToLast = NewestFirst.compare(key, last)
            (relativeToFirst >= 0 && relativeToLast <= 0) ||
                (includeBefore && relativeToFirst < 0) ||
                (includeAfter && relativeToLast > 0)
        }.sortedWith(compareByDescending<ConversationEntity> { it.lastActivityMicros }.thenByDescending { it.id })
            .map { TimeKeyRow(id = it.id, micros = it.lastActivityMicros) }
    }

    override suspend fun pinnedKeysForPageReconcile(
        kind: String,
        firstPinned: Boolean,
        firstMicros: Long,
        firstId: String,
        lastPinned: Boolean,
        lastMicros: Long,
        lastId: String,
        includeBefore: Boolean,
        includeAfter: Boolean,
    ): List<ConversationKeyRow> = conversationKeysForPageReconcile(
        kind = kind,
        archived = false,
        first = ConversationKey(firstPinned, firstMicros, firstId),
        last = ConversationKey(lastPinned, lastMicros, lastId),
        includeBefore = includeBefore,
        includeAfter = includeAfter,
    )

    override suspend fun archivedKeysForPageReconcile(
        kind: String,
        firstPinned: Boolean,
        firstMicros: Long,
        firstId: String,
        lastPinned: Boolean,
        lastMicros: Long,
        lastId: String,
        includeBefore: Boolean,
        includeAfter: Boolean,
    ): List<ConversationKeyRow> = conversationKeysForPageReconcile(
        kind = kind,
        archived = true,
        first = ConversationKey(firstPinned, firstMicros, firstId),
        last = ConversationKey(lastPinned, lastMicros, lastId),
        includeBefore = includeBefore,
        includeAfter = includeAfter,
    )

    private fun conversationKeysForPageReconcile(
        kind: String,
        archived: Boolean,
        first: ConversationKey,
        last: ConversationKey,
        includeBefore: Boolean,
        includeAfter: Boolean,
    ): List<ConversationKeyRow> = rows.value.values.filter {
        it.kind == kind && (it.archivedAtMicros != null) == archived
    }.filter { row ->
        val key = ConversationKey(row.pinnedAtMicros != null, row.lastActivityMicros, row.id)
        val relativeToFirst = PinnedFirstNewest.compare(key, first)
        val relativeToLast = PinnedFirstNewest.compare(key, last)
        (relativeToFirst >= 0 && relativeToLast <= 0) ||
            (includeBefore && relativeToFirst < 0) ||
            (includeAfter && relativeToLast > 0)
    }.sortedWith(
        compareByDescending<ConversationEntity> { it.pinnedAtMicros != null }
            .thenByDescending { it.lastActivityMicros }
            .thenByDescending { it.id },
    ).map { ConversationKeyRow(id = it.id, pinnedAtMicros = it.pinnedAtMicros, micros = it.lastActivityMicros) }

    override suspend fun trimKindTo(kind: String, keepCount: Int): Int {
        val dropped = rows.value.values
            .filter { it.kind == kind }
            .sortedWith(compareByDescending<ConversationEntity> { it.lastActivityMicros }.thenByDescending { it.id })
            .drop(keepCount)
        delete(dropped.map { it.id })
        return dropped.size
    }

    override suspend fun trimPinnedTo(kind: String, keepCount: Int): Int {
        val dropped = rows.value.values
            .filter { it.kind == kind && it.archivedAtMicros == null }
            .ordered(Int.MAX_VALUE)
            .drop(keepCount)
        delete(dropped.map { it.id })
        return dropped.size
    }

    override suspend fun trimArchivedTo(kind: String, keepCount: Int): Int {
        val dropped = rows.value.values
            .filter { it.kind == kind && it.archivedAtMicros != null }
            .ordered(Int.MAX_VALUE)
            .drop(keepCount)
        delete(dropped.map { it.id })
        return dropped.size
    }

    override fun observeArchivedUnreadCounts(kind: String): Flow<List<UnreadCountRow>> = rows.map { all ->
        all.values
            .filter { it.kind == kind && it.archivedAtMicros != null }
            .map { UnreadCountRow(unreadCount = it.unreadCount) }
    }

    override suspend fun upsert(conversations: List<ConversationEntity>) {
        rows.update { current -> current + conversations.associateBy { it.id } }
    }

    override suspend fun delete(ids: List<String>) {
        rows.update { current -> current - ids.toSet() }
    }

    override suspend fun clearUnread(id: String) {
        rows.update { current -> current[id]?.let { current + (id to it.copy(unreadCount = 0)) } ?: current }
    }

    override suspend fun mutedUntil(id: String): Long? = rows.value[id]?.mutedUntilMicros

    override suspend fun setMutedUntil(id: String, mutedUntilMicros: Long?) {
        rows.update { current -> current[id]?.let { current + (id to it.copy(mutedUntilMicros = mutedUntilMicros)) } ?: current }
    }

    override suspend fun pinnedAt(id: String): Long? = rows.value[id]?.pinnedAtMicros

    override suspend fun setPinnedAt(id: String, pinnedAtMicros: Long?) {
        rows.update { current -> current[id]?.let { current + (id to it.copy(pinnedAtMicros = pinnedAtMicros)) } ?: current }
    }

    override suspend fun archivedAt(id: String): Long? = rows.value[id]?.archivedAtMicros

    override suspend fun setArchivedAt(id: String, archivedAtMicros: Long?) {
        rows.update { current -> current[id]?.let { current + (id to it.copy(archivedAtMicros = archivedAtMicros)) } ?: current }
    }
}

/**
 * The conversation RPCs of a test: it records what was asked and answers the two lists with what
 * [rows] says the server holds, so a refresh after a write reconciles against a real page.
 * [failArchiveWith] makes an archive fail the way the server would.
 */
internal class FakeConversationRemote(
    private val rows: () -> List<ConversationEntity> = { emptyList() },
) : ConversationRemoteDataSource {

    val archiveCalls = mutableListOf<Pair<String, Boolean>>()
    val pinCalls = mutableListOf<Pair<String, Boolean>>()
    val deleteCalls = mutableListOf<String>()
    var failArchiveWith: Exception? = null

    override suspend fun fetchMyConversations(
        before: ConversationCursorDto?,
        limit: Int,
        archived: Boolean,
    ): List<ConversationPreviewDto> = rows()
        .filter { (it.archivedAtMicros != null) == archived }
        .take(limit)
        .map { it.toPreviewDto() }

    override suspend fun searchMyConversations(
        query: String,
        before: ConversationCursorDto?,
        limit: Int,
        archived: Boolean,
    ): List<ConversationPreviewDto> = emptyList()

    override suspend fun fetchConversation(conversationId: String): ConversationPreviewDto? = null

    /** The id [createDirectConversation] answers with; the E2EE designation test uses it. */
    var createdConversationId: String = "created-chat"

    /** The peer of every [createDirectConversation] call, in order. */
    val createDirectCalls: MutableList<String> = mutableListOf()

    override suspend fun createDirectConversation(friendId: String): String {
        createDirectCalls += friendId
        return createdConversationId
    }

    override suspend fun deleteConversation(conversationId: String) {
        deleteCalls += conversationId
    }

    override suspend fun markAsRead(conversationId: String, lastMessageId: String) = error("Not used")

    override suspend fun setConversationPinned(conversationId: String, pinned: Boolean) {
        pinCalls += conversationId to pinned
    }

    override suspend fun setConversationArchived(conversationId: String, archived: Boolean) {
        failArchiveWith?.let { throw it }
        archiveCalls += conversationId to archived
    }

    override fun conversationChanges(userId: String, conversationId: String?): Flow<Unit> = MutableSharedFlow()
}

private fun ConversationEntity.toPreviewDto(): ConversationPreviewDto = ConversationPreviewDto(
    conversationId = id,
    createdAt = instantOfEpochMicros(lastActivityMicros),
    lastMessageAt = instantOfEpochMicros(lastActivityMicros),
    peerId = peerId,
    peerUsername = peerUsername,
    peerDisplayName = peerDisplayName,
    peerAvatarUrl = peerAvatarUrl,
    unreadCount = unreadCount,
    pinnedAt = pinnedAtMicros?.let(::instantOfEpochMicros),
    archivedAt = archivedAtMicros?.let(::instantOfEpochMicros),
)

/** The group RPCs of a test: the chat list never asks them anything. */
internal class NoGroupRemote : GroupRemoteDataSource {

    override suspend fun fetchMyGroups(before: ConversationCursorDto?, limit: Int): List<ConversationPreviewDto> =
        error("Not used")

    override suspend fun fetchGroup(conversationId: String): ConversationPreviewDto? = error("Not used")

    override suspend fun createGroup(title: String, memberIds: List<String>): String = error("Not used")

    override suspend fun renameGroup(conversationId: String, title: String) = error("Not used")

    override suspend fun setGroupPhoto(conversationId: String, photoPath: String) = error("Not used")

    override suspend fun removeGroupPhoto(conversationId: String) = error("Not used")

    override suspend fun addMembers(conversationId: String, memberIds: List<String>) = error("Not used")

    override suspend fun removeMember(conversationId: String, memberId: String) = error("Not used")

    override suspend fun updateMemberRole(conversationId: String, memberId: String, role: String) = error("Not used")

    override suspend fun leaveGroup(conversationId: String) = error("Not used")
}
