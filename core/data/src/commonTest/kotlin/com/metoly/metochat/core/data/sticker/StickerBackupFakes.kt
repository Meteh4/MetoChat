@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.sticker

import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.media.LocalFileEntry
import com.metoly.metochat.core.data.media.LocalFileStore
import com.metoly.metochat.core.database.dao.StickerLibraryDao
import com.metoly.metochat.core.database.entity.StickerPackEntity
import com.metoly.metochat.core.database.entity.StickerPackItemEntity
import com.metoly.metochat.core.database.entity.StickerRecentUseEntity
import com.metoly.metochat.core.domain.connectivity.repository.LiveUpdatesRepository
import com.metoly.metochat.core.network.sticker.StickerLibraryBackupRemoteDataSource
import com.metoly.metochat.core.network.sticker.StickerPackBackupDto
import com.metoly.metochat.core.network.sticker.StickerPackItemBackupDto
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.io.RawSink
import kotlinx.io.RawSource

/**
 * In-memory doubles for the sticker backup tests. They deliberately mirror the parts of the real
 * contracts the synchronizer relies on — the DAO's pending counts are computed from its rows, the
 * remote keeps the objects it was given — so a test can assert what reached the account instead of
 * what the code intended.
 */
internal class FakeStickerLibraryDao : StickerLibraryDao {

    val packs = MutableStateFlow<Map<String, StickerPackEntity>>(emptyMap())
    val items = MutableStateFlow<Map<String, StickerPackItemEntity>>(emptyMap())

    val pack: StickerPackEntity? get() = packs.value.values.singleOrNull()
    val item: StickerPackItemEntity? get() = items.value.values.singleOrNull()

    override fun observePacks(): Flow<List<StickerPackEntity>> = packs.map { rows ->
        rows.values.filterNot(StickerPackEntity::isDeleted).sortedBy(StickerPackEntity::createdAtMillis)
    }

    override fun observeItems(): Flow<List<StickerPackItemEntity>> = items.map { rows ->
        rows.values.filterNot(StickerPackItemEntity::isDeleted).sortedBy(StickerPackItemEntity::position)
    }

    override suspend fun getPack(packId: String): StickerPackEntity? =
        packs.value[packId]?.takeUnless(StickerPackEntity::isDeleted)

    override suspend fun getItems(packId: String): List<StickerPackItemEntity> =
        items.value.values.filter { it.packId == packId && !it.isDeleted }.sortedBy(StickerPackItemEntity::position)

    override suspend fun getItem(packId: String, stickerId: String): StickerPackItemEntity? =
        items.value[stickerId]?.takeIf { it.packId == packId && !it.isDeleted }

    override suspend fun getAllPacksForSync(): List<StickerPackEntity> = packs.value.values.toList()

    override suspend fun getAllItemsForSync(): List<StickerPackItemEntity> = items.value.values.toList()

    /** Room answers this from the table, so the fake counts the same rows. */
    override fun observePendingPackCount(): Flow<Int> = packs
        .map { rows -> rows.values.count(StickerPackEntity::backupPending) }
        .distinctUntilChanged()

    override fun observePendingItemCount(): Flow<Int> = items
        .map { rows -> rows.values.count(StickerPackItemEntity::backupPending) }
        .distinctUntilChanged()

    override suspend fun markPackBackedUp(packId: String) {
        packs.value[packId]?.let { packs.value = packs.value + (packId to it.copy(backupPending = false)) }
    }

    override suspend fun markItemBackedUp(stickerId: String) {
        items.value[stickerId]?.let { items.value = items.value + (stickerId to it.copy(backupPending = false)) }
    }

    override suspend fun upsertPack(pack: StickerPackEntity) {
        packs.value = packs.value + (pack.id to pack)
    }

    override suspend fun upsertItems(items: List<StickerPackItemEntity>) {
        this.items.value = this.items.value + items.associateBy(StickerPackItemEntity::id)
    }

    override suspend fun upsertItem(item: StickerPackItemEntity) {
        items.value = items.value + (item.id to item)
    }

    override suspend fun renamePack(packId: String, name: String, updatedAtMillis: Long) {
        packs.value[packId]?.let {
            packs.value = packs.value + (packId to it.copy(name = name, updatedAtMillis = updatedAtMillis, backupPending = true))
        }
    }

    override suspend fun markPackDeleted(packId: String, updatedAtMillis: Long) {
        packs.value[packId]?.let {
            packs.value = packs.value +
                (packId to it.copy(isDeleted = true, updatedAtMillis = updatedAtMillis, backupPending = true))
        }
    }

    override suspend fun markPackItemsDeleted(packId: String, updatedAtMillis: Long) {
        items.value = items.value.mapValues { (_, item) ->
            if (item.packId == packId && !item.isDeleted) {
                item.copy(isDeleted = true, updatedAtMillis = updatedAtMillis, backupPending = true)
            } else {
                item
            }
        }
    }

    override suspend fun markItemDeleted(packId: String, stickerId: String, updatedAtMillis: Long) {
        items.value[stickerId]?.takeIf { it.packId == packId }?.let {
            items.value = items.value +
                (stickerId to it.copy(isDeleted = true, updatedAtMillis = updatedAtMillis, backupPending = true))
        }
    }

    override fun observeRecentUses(limit: Int): Flow<List<StickerRecentUseEntity>> = emptyFlow()

    override suspend fun upsertRecentUse(use: StickerRecentUseEntity) = Unit

    override suspend fun pruneRecentUses(keep: Int) = Unit

    override suspend fun deleteRecentUseOfSticker(stickerId: String) = Unit

    override suspend fun deleteRecentUsesOfPack(packId: String) = Unit
}

/** A file system in memory: paths are plain strings, so a test can point a row at a missing file. */
internal class FakeLocalFileStore : LocalFileStore {

    private val files = MutableStateFlow<Map<String, ByteArray>>(emptyMap())

    val paths: Set<String> get() = files.value.keys

    fun seed(path: String, bytes: ByteArray): String {
        files.value = files.value + (path to bytes)
        return path
    }

    fun contains(path: String): Boolean = path in files.value

    override suspend fun readBytes(uri: String): ByteArray =
        files.value[uri] ?: error("No such file: $uri")

    override fun open(uri: String): RawSource = error("Not needed by these tests")

    override fun size(uri: String): Long = files.value[uri]?.size?.toLong() ?: 0L

    override fun exists(uri: String): Boolean = uri in files.value

    override fun child(directory: String, name: String): String = "$directory/$name"

    override suspend fun write(directory: String, name: String, bytes: ByteArray): String =
        seed("$directory/$name", bytes)

    override fun createDirectory(path: String) = Unit

    override fun create(path: String): RawSink = error("Not needed by these tests")

    override suspend fun move(from: String, to: String) {
        files.value[from]?.let { seed(to, it) }
        files.value = files.value - from
    }

    override suspend fun copy(from: String, to: String) {
        files.value[from]?.let { seed(to, it) }
    }

    override suspend fun delete(path: String) {
        files.value = files.value.filterKeys { it != path && !it.startsWith("$path/") }
    }

    override suspend fun entries(directory: String, recursive: Boolean): List<LocalFileEntry> =
        error("Not needed by these tests")

    override fun outboxDirectory(clientId: String): String = "/files/outbox/$clientId"

    override fun outboxRoot(): String = "/files/outbox"

    override fun downloadsDirectory(): String = "/cache/downloads"

    override fun mediaDirectory(): String = "/files/media"

    override fun recordingsDirectory(): String = "/cache/recordings"

    override fun stickerLibraryDirectory(): String = "/files/stickers"

    override fun exportsDirectory(): String = "/cache/exports"
}

/** The account's private space: rows and objects, plus what the synchronizer asked of it. */
internal class FakeStickerLibraryBackupRemote : StickerLibraryBackupRemoteDataSource {

    val packs = mutableMapOf<String, StickerPackBackupDto>()
    val items = mutableMapOf<String, StickerPackItemBackupDto>()
    val objects = mutableMapOf<String, ByteArray>()

    var fetchPacksCount: Int = 0
        private set
    var fetchItemsCount: Int = 0
        private set
    val uploaded = mutableListOf<String>()
    val downloaded = mutableListOf<String>()
    val deleted = mutableListOf<String>()

    /** Every call in the order it was made, so the tests can pin the order that makes retries cheap. */
    val calls = mutableListOf<String>()

    /** Makes every call fail, as a dead connection would. */
    var failing: Boolean = false

    /** When set, the metadata reads wait for it, so a test can inspect a pass that is in flight. */
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun fetchPacks(userId: String): List<StickerPackBackupDto> {
        fetchPacksCount += 1
        gate?.await()
        failIfAsked()
        return packs.values.filter { it.userId == userId }
    }

    override suspend fun fetchItems(userId: String): List<StickerPackItemBackupDto> {
        fetchItemsCount += 1
        gate?.await()
        failIfAsked()
        return items.values.filter { it.userId == userId }
    }

    override suspend fun upsertPack(pack: StickerPackBackupDto) {
        failIfAsked()
        calls += "upsertPack:${pack.id}"
        packs[pack.id] = pack
    }

    override suspend fun upsertItem(item: StickerPackItemBackupDto) {
        failIfAsked()
        calls += "upsertItem:${item.id}"
        items[item.id] = item
    }

    override suspend fun uploadSticker(path: String, bytes: ByteArray, mimeType: String) {
        failIfAsked()
        calls += "upload:$path"
        uploaded += path
        objects[path] = bytes
    }

    override suspend fun downloadSticker(path: String): ByteArray {
        failIfAsked()
        calls += "download:$path"
        downloaded += path
        return objects[path] ?: error("No object at $path")
    }

    override suspend fun deleteSticker(path: String) {
        failIfAsked()
        calls += "delete:$path"
        deleted += path
        objects.remove(path)
    }

    private fun failIfAsked() {
        if (failing) error("The backup is unreachable")
    }
}

internal class FakeLocalDataOwner(userId: String? = USER) : LocalDataOwner {

    /** What the session says right now; a test flips it as a sign-in or sign-out would. */
    val current = MutableStateFlow(userId)

    override val userId: StateFlow<String?> = current

    companion object {
        const val USER: String = "user-1"
    }
}

internal class FakeNetworkMonitor(online: Boolean = true) : NetworkMonitor {

    val current = MutableStateFlow(online)

    override val isOnline: StateFlow<Boolean> = current
}

internal class FakeLiveUpdates(foreground: Boolean = false) : LiveUpdatesRepository {

    val current = MutableStateFlow(foreground)

    override val isAppInForeground: StateFlow<Boolean> = current

    override fun setAppInForeground(isInForeground: Boolean) {
        current.value = isInForeground
    }
}
