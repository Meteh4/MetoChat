@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.fake

import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.data.e2ee.E2eeKeyManager
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.local.OwnerWork
import com.metoly.metochat.core.database.LocalTransactions
import com.metoly.metochat.core.database.dao.ComposerDraftDao
import com.metoly.metochat.core.database.dao.MediaFileDao
import com.metoly.metochat.core.database.dao.MessageDao
import com.metoly.metochat.core.database.dao.MetadataDao
import com.metoly.metochat.core.database.dao.OutboxDao
import com.metoly.metochat.core.database.dao.PagingStateDao
import com.metoly.metochat.core.database.dao.PendingReadDao
import com.metoly.metochat.core.database.entity.ComposerDraftEntity
import com.metoly.metochat.core.database.entity.MediaFileEntity
import com.metoly.metochat.core.database.entity.MessageEntity
import com.metoly.metochat.core.database.entity.MetadataEntity
import com.metoly.metochat.core.database.entity.OutboxEntity
import com.metoly.metochat.core.database.entity.PagingStateEntity
import com.metoly.metochat.core.database.entity.PendingReadEntity
import com.metoly.metochat.core.database.entity.TimeKeyRow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** The `messages` table in memory, answering the queries like SQLite would. */
internal class FakeMessageDao : MessageDao {

    val rows = MutableStateFlow<Map<String, MessageEntity>>(emptyMap())

    override fun observeNewest(conversationId: String, limit: Int): Flow<List<MessageEntity>> = rows.map { all ->
        all.values
            .filter { it.conversationId == conversationId }
            .sortedWith(compareByDescending<MessageEntity> { it.sentAtMicros }.thenByDescending { it.id })
            .take(limit)
    }

    /** Mirrors the widget query: omit own and sealed rows, rank within each chat, then cap globally. */
    override fun observeRecentIncomingBalanced(viewerId: String, perChat: Int, limit: Int): Flow<List<MessageEntity>> =
        rows.map { all ->
            val seenPerChat = mutableMapOf<String, Int>()
            all.values
                .filter { it.senderId != viewerId && !it.isEncrypted }
                .sortedWith(compareByDescending<MessageEntity> { it.sentAtMicros }.thenByDescending { it.id })
                .filter { row ->
                    val seen = seenPerChat[row.conversationId] ?: 0
                    if (seen >= perChat) {
                        false
                    } else {
                        seenPerChat[row.conversationId] = seen + 1
                        true
                    }
                }
                .take(if (limit < 0) Int.MAX_VALUE else limit)
        }

    override suspend fun sortKeys(conversationId: String): List<TimeKeyRow> =
        rows.value.values
            .filter { it.conversationId == conversationId }
            .sortedWith(compareByDescending<MessageEntity> { it.sentAtMicros }.thenByDescending { it.id })
            .map { TimeKeyRow(id = it.id, micros = it.sentAtMicros) }

    override suspend fun keysForFirstPageReconcile(
        conversationId: String,
        firstMicros: Long,
        firstId: String,
        lastMicros: Long,
        lastId: String,
        includeBefore: Boolean,
        includeAfter: Boolean,
    ): List<TimeKeyRow> {
        fun compare(micros: Long, id: String, otherMicros: Long, otherId: String): Int =
            if (micros == otherMicros) otherId.compareTo(id) else otherMicros.compareTo(micros)

        return rows.value.values
            .filter { it.conversationId == conversationId }
            .filter { row ->
                val relativeToFirst = compare(row.sentAtMicros, row.id, firstMicros, firstId)
                val relativeToLast = compare(row.sentAtMicros, row.id, lastMicros, lastId)
                (relativeToFirst >= 0 && relativeToLast <= 0) ||
                    (includeBefore && relativeToFirst < 0) ||
                    (includeAfter && relativeToLast > 0)
            }
            .sortedWith(compareByDescending<MessageEntity> { it.sentAtMicros }.thenByDescending { it.id })
            .map { TimeKeyRow(id = it.id, micros = it.sentAtMicros) }
    }

    override suspend fun trimTo(conversationId: String, keepCount: Int): Int {
        val dropped = rows.value.values
            .filter { it.conversationId == conversationId }
            .sortedWith(compareByDescending<MessageEntity> { it.sentAtMicros }.thenByDescending { it.id })
            .drop(keepCount)
        delete(dropped.map { it.id })
        return dropped.size
    }

    override suspend fun upsert(messages: List<MessageEntity>) {
        rows.update { current -> current + messages.associateBy { it.id } }
    }

    override suspend fun setStarred(id: String, starred: Boolean) {
        rows.update { current ->
            val row = current[id] ?: return@update current
            current + (id to row.copy(isStarred = starred))
        }
    }

    override suspend fun delete(ids: List<String>) {
        rows.update { current -> current - ids.toSet() }
    }

    override suspend fun get(id: String): MessageEntity? = rows.value[id]

    override suspend fun count(conversationId: String): Int =
        rows.value.values.count { it.conversationId == conversationId }

    override suspend fun storedIds(ids: List<String>): List<String> = ids.filter { it in rows.value }

    override suspend fun deleteSentUpTo(conversationId: String, sentAtMicros: Long) {
        rows.update { current -> current.filterValues { it.conversationId != conversationId || it.sentAtMicros > sentAtMicros } }
    }

    override suspend fun deleteConversation(conversationId: String) {
        rows.update { current -> current.filterValues { it.conversationId != conversationId } }
    }
}

/** The `composer_drafts` table in memory: one row per conversation, replaced on every write. */
internal class FakeComposerDraftDao : ComposerDraftDao {

    val rows = MutableStateFlow<Map<String, ComposerDraftEntity>>(emptyMap())

    override suspend fun get(conversationId: String): ComposerDraftEntity? = rows.value[conversationId]

    override suspend fun upsert(draft: ComposerDraftEntity) {
        rows.update { current -> current + (draft.conversationId to draft) }
    }

    override suspend fun delete(conversationId: String) {
        rows.update { current -> current - conversationId }
    }
}

/** The `media_files` table in memory: the record of what this device downloaded and kept. */
internal class FakeMediaFileDao : MediaFileDao {

    val rows = MutableStateFlow<Map<String, MediaFileEntity>>(emptyMap())

    override fun observeAll(): Flow<List<MediaFileEntity>> =
        rows.map { all -> all.values.sortedByDescending { it.downloadedAtMicros } }

    override suspend fun find(path: String): MediaFileEntity? = rows.value[path]

    override suspend fun upsert(file: MediaFileEntity) {
        rows.update { current -> current + (file.path to file) }
    }

    override suspend fun markSavedToDevice(path: String) {
        rows.update { current ->
            val row = current[path] ?: return@update current
            current + (path to row.copy(savedToDevice = true))
        }
    }

    override suspend fun delete(path: String) {
        rows.update { current -> current - path }
    }

    override suspend fun deleteAll() {
        rows.value = emptyMap()
    }
}

/** The `metadata` table in memory. */
internal class FakeMetadataDao : MetadataDao {

    val rows = MutableStateFlow<Map<String, String>>(emptyMap())
    var failDesignations: Boolean = false

    override suspend fun get(name: String): String? = rows.value[name]

    override fun observe(name: String): Flow<String?> = rows.map { it[name] }

    override fun observeByPrefix(prefix: String): Flow<List<MetadataEntity>> = rows.map { all ->
        all.filterKeys { it.startsWith(prefix) }
            .toSortedMap()
            .map { (name, value) -> MetadataEntity(name, value) }
    }

    override suspend fun put(entry: MetadataEntity) {
        if (failDesignations && entry.name.startsWith(E2eeKeyManager.DESIGNATED_PREFIX)) {
            throw IllegalStateException("Designation storage unavailable")
        }
        rows.update { it + (entry.name to entry.value) }
    }

    override suspend fun delete(name: String) {
        rows.update { it - name }
    }
}

/** The `outbox` table in memory. */
internal class FakeOutboxDao : OutboxDao {

    val rows = MutableStateFlow<Map<String, OutboxEntity>>(emptyMap())
    var failWrites: Boolean = false

    private val oldestFirst = compareBy<OutboxEntity> { it.createdAtMicros }.thenBy { it.clientId }

    override fun observeByConversation(conversationId: String): Flow<List<OutboxEntity>> = rows.map { all ->
        all.values.filter { it.conversationId == conversationId }.sortedWith(oldestFirst).reversed()
    }

    override suspend fun all(): List<OutboxEntity> = rows.value.values.sortedWith(oldestFirst)

    override suspend fun get(clientId: String): OutboxEntity? = rows.value[clientId]

    override suspend fun upsert(message: OutboxEntity) {
        if (failWrites) throw IllegalStateException("Outbox storage unavailable")
        rows.update { current -> current + (message.clientId to message) }
    }

    override suspend fun insertIfAbsent(message: OutboxEntity): Long {
        if (failWrites) throw IllegalStateException("Outbox storage unavailable")
        while (true) {
            val current = rows.value
            if (message.clientId in current) return -1L
            if (rows.compareAndSet(current, current + (message.clientId to message))) return 1L
        }
    }

    override suspend fun replaceIfUnchanged(
        clientId: String, conversationId: String, createdAtMicros: Long, contentJson: String,
        failureJson: String?, deliveryJson: String, expectedConversationId: String,
        expectedCreatedAtMicros: Long, expectedContentJson: String, expectedFailureJson: String?,
        expectedDeliveryJson: String,
    ): Int {
        if (failWrites) throw IllegalStateException("Outbox storage unavailable")
        while (true) {
            val current = rows.value
            val old = current[clientId]
            if (old == null || old.conversationId != expectedConversationId ||
                old.createdAtMicros != expectedCreatedAtMicros || old.contentJson != expectedContentJson ||
                old.failureJson != expectedFailureJson || old.deliveryJson != expectedDeliveryJson
            ) return 0
            val replacement = OutboxEntity(clientId, conversationId, createdAtMicros, contentJson, failureJson, deliveryJson)
            if (rows.compareAndSet(current, current + (clientId to replacement))) return 1
        }
    }

    override suspend fun deleteIfUnchanged(
        clientId: String, conversationId: String, createdAtMicros: Long, contentJson: String,
        failureJson: String?, deliveryJson: String,
    ): Int {
        if (failWrites) throw IllegalStateException("Outbox storage unavailable")
        val expected = OutboxEntity(clientId, conversationId, createdAtMicros, contentJson, failureJson, deliveryJson)
        while (true) {
            val current = rows.value
            if (current[clientId] != expected) return 0
            if (rows.compareAndSet(current, current - clientId)) return 1
        }
    }

    override suspend fun delete(clientId: String) {
        rows.update { current -> current - clientId }
    }

    override suspend fun deleteConversation(conversationId: String) {
        rows.update { current -> current.filterValues { it.conversationId != conversationId } }
    }
}

/** The `paging_state` table in memory. */
internal class FakePagingStateDao : PagingStateDao {

    val rows = MutableStateFlow<Map<String, PagingStateEntity>>(emptyMap())

    override fun observe(listKey: String): Flow<PagingStateEntity?> = rows.map { it[listKey] }

    override suspend fun get(listKey: String): PagingStateEntity? = rows.value[listKey]

    override suspend fun upsert(state: PagingStateEntity) {
        rows.update { current -> current + (state.listKey to state) }
    }

    override suspend fun delete(listKey: String) {
        rows.update { it - listKey }
    }
}

/** The `pending_reads` table in memory. */
internal class FakePendingReadDao : PendingReadDao {

    val rows = MutableStateFlow<Map<Pair<String, String>, PendingReadEntity>>(emptyMap())

    override fun observeAll(): Flow<List<PendingReadEntity>> = rows.map { it.values.toList() }

    override suspend fun upsert(read: PendingReadEntity) {
        rows.update { current -> current + ((read.conversationId to read.lastMessageId) to read) }
    }

    override suspend fun delete(conversationId: String, lastMessageId: String) {
        rows.update { current -> current - (conversationId to lastMessageId) }
    }

    override suspend fun deleteConversation(conversationId: String) {
        rows.update { current -> current.filterKeys { it.first != conversationId } }
    }
}

/** Runs the block as it is: the fakes have no transactions (and tests run on one thread). */
internal object ImmediateTransactions : LocalTransactions {
    override suspend fun <R> write(block: suspend () -> R): R = block()
}

internal class FakeLocalDataOwner(
    userId: String?,
    override val work: OwnerWork = OwnerWork.None,
) : LocalDataOwner {
    override val userId: MutableStateFlow<String?> = MutableStateFlow(userId)
}

internal class FakeNetworkMonitor(isOnline: Boolean = true) : NetworkMonitor {
    override val isOnline: MutableStateFlow<Boolean> = MutableStateFlow(isOnline)
}
