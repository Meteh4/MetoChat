@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.sticker

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.data.connectivity.NetworkMonitor
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.media.LocalFileStore
import com.metoly.metochat.core.database.dao.StickerLibraryDao
import com.metoly.metochat.core.database.entity.StickerPackEntity
import com.metoly.metochat.core.database.entity.StickerPackItemEntity
import com.metoly.metochat.core.model.sticker.StickerFormats
import com.metoly.metochat.core.network.sticker.StickerLibraryBackupRemoteDataSource
import com.metoly.metochat.core.network.sticker.StickerPackBackupDto
import com.metoly.metochat.core.network.sticker.StickerPackItemBackupDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration.Companion.milliseconds

/**
 * Reconciles the signed-in user's local sticker library with their private Supabase backup.
 * Local edits remain immediately available offline; reconnects and local mutations enqueue a
 * last-write-wins sync. Deletion tombstones stay in Room so an offline delete cannot resurrect.
 */
internal class StickerLibraryBackupSynchronizer(
    private val dao: StickerLibraryDao,
    private val files: LocalFileStore,
    private val remote: StickerLibraryBackupRemoteDataSource,
    private val owner: LocalDataOwner,
    private val network: NetworkMonitor,
    applicationScope: CoroutineScope,
) {

    private val log = Logger.withTag("StickerLibraryBackup")
    private val mutex = Mutex()
    private val requests = Channel<String>(capacity = Channel.CONFLATED)

    init {
        applicationScope.launch {
            combine(owner.userId, network.isOnline) { userId, online -> userId.takeIf { online } }
                .distinctUntilChanged()
                .collect { userId -> if (userId != null) requests.trySend(userId) }
        }
        applicationScope.launch {
            for (userId in requests) {
                var retryDelayMillis = INITIAL_RETRY_DELAY_MILLIS
                while (isCurrent(userId)) {
                    if (synchronizeOnce(userId)) break
                    delay(retryDelayMillis.milliseconds)
                    retryDelayMillis = (retryDelayMillis * 2).coerceAtMost(MAX_RETRY_DELAY_MILLIS)
                }
            }
        }
    }

    /** Enqueues a sync after a local pack or sticker mutation. */
    fun requestSync() {
        owner.userId.value?.takeIf { network.isOnline.value }?.let(requests::trySend)
    }

    private suspend fun synchronizeOnce(userId: String): Boolean = mutex.withLock {
        if (!isCurrent(userId)) return@withLock true
        try {
            val remotePacks = remote.fetchPacks(userId).associateBy(StickerPackBackupDto::id)
            val mergedPacks = reconcilePacks(userId, remotePacks)
            if (!isCurrent(userId)) return@withLock true

            val remoteItems = remote.fetchItems(userId).associateBy(StickerPackItemBackupDto::id)
            val localItems = dao.getAllItemsForSync().associateBy(StickerPackItemEntity::id)
            reconcileItems(userId, mergedPacks, localItems, remoteItems)
            true
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            log.w(error) { "Backing up the sticker library failed; it will retry while this account is online" }
            false
        }
    }

    /** Returns the winning pack rows after persisting them locally and remotely. */
    private suspend fun reconcilePacks(
        userId: String,
        remotePacks: Map<String, StickerPackBackupDto>,
    ): Map<String, StickerPackBackupDto> {
        val localPacks = dao.getAllPacksForSync().associateBy(StickerPackEntity::id)
        val merged = mutableMapOf<String, StickerPackBackupDto>()
        val ids = (localPacks.keys + remotePacks.keys).sorted()

        for (id in ids) {
            if (!isCurrent(userId)) return merged
            val local = localPacks[id]
            val cloud = remotePacks[id]
            when {
                local == null -> cloud?.let { pack ->
                    merged[id] = pack
                    if (!pack.isDeleted) dao.upsertPack(pack.toEntity())
                }
                cloud == null -> {
                    val uploaded = local.toBackup(userId)
                    remote.upsertPack(uploaded)
                    merged[id] = uploaded
                }
                local.preferredTo(cloud) -> {
                    val uploaded = local.toBackup(userId)
                    if (uploaded != cloud) remote.upsertPack(uploaded)
                    merged[id] = uploaded
                }
                else -> {
                    merged[id] = cloud
                    if (local != cloud.toEntity()) dao.upsertPack(cloud.toEntity())
                }
            }
        }
        return merged
    }

    private suspend fun reconcileItems(
        userId: String,
        packs: Map<String, StickerPackBackupDto>,
        localItems: Map<String, StickerPackItemEntity>,
        remoteItems: Map<String, StickerPackItemBackupDto>,
    ) {
        val ids = (localItems.keys + remoteItems.keys).sorted()
        for (id in ids) {
            if (!isCurrent(userId)) return
            var local = localItems[id]
            var cloud = remoteItems[id]

            local?.let { item ->
                val parent = packs[item.packId]
                if (parent?.isDeleted == true && !item.isDeleted) {
                    val deletedItem = item.copy(
                        isDeleted = true,
                        updatedAtMillis = maxOf(item.updatedAtMillis, parent.updatedAtMillis),
                    )
                    local = deletedItem
                    dao.upsertItem(deletedItem)
                }
            }
            cloud?.let { item ->
                val parent = packs[item.packId]
                if (parent?.isDeleted == true && !item.isDeleted) {
                    cloud = item.copy(
                        isDeleted = true,
                        updatedAtMillis = maxOf(item.updatedAtMillis, parent.updatedAtMillis),
                    )
                }
            }

            val currentLocal = local
            val currentCloud = cloud
            when {
                currentLocal == null -> currentCloud?.let { remoteItem ->
                    if (remoteItem.isDeleted || packs[remoteItem.packId]?.isDeleted == true) {
                        deleteRemoteObject(userId, remoteItem.storagePath)
                        if (remoteItem != remoteItems[id]) remote.upsertItem(remoteItem)
                    } else if (packs[remoteItem.packId] != null) {
                        restoreItem(userId, remoteItem, null)
                    } else {
                        log.w { "Skipped orphan sticker backup row ${remoteItem.id}" }
                    }
                }
                currentCloud == null -> pushLocalItem(userId, currentLocal, null)
                currentLocal.preferredTo(currentCloud) -> pushLocalItem(userId, currentLocal, currentCloud)
                else -> applyRemoteItem(userId, currentLocal, currentCloud)
            }
        }
    }

    private suspend fun pushLocalItem(
        userId: String,
        original: StickerPackItemEntity,
        cloud: StickerPackItemBackupDto?,
    ) {
        var local = original
        val targetPath = storagePath(userId, local.packId, local.id, local.mimeType)
        if (local.isDeleted) {
            cloud?.storagePath?.let { deleteRemoteObject(userId, it) }
            deleteRemoteObject(userId, targetPath)
            remote.upsertItem(local.toBackup(userId, targetPath))
            return
        }

        val bytes = if (files.exists(local.uri)) {
            files.readBytes(local.uri)
        } else {
            val backupPath = cloud?.takeUnless(StickerPackItemBackupDto::isDeleted)?.storagePath
                ?: error("Sticker file ${local.id} is missing locally and in the backup")
            val restoredBytes = remote.downloadSticker(ownedPath(userId, backupPath))
            if (!isCurrent(userId)) return
            require(
                restoredBytes.isNotEmpty() &&
                    restoredBytes.size <= MAX_STICKER_BYTES &&
                    restoredBytes.size.toLong() == cloud.sizeBytes,
            ) { "Sticker backup object does not match its metadata" }
            val localUri = writeLocalFile(local.packId, local.id, local.mimeType, restoredBytes)
            if (!isCurrent(userId)) {
                files.delete(localUri)
                return
            }
            local = local.copy(uri = localUri, sizeBytes = restoredBytes.size.toLong())
            dao.upsertItem(local)
            restoredBytes
        }
        require(bytes.isNotEmpty() && bytes.size <= MAX_STICKER_BYTES) {
            "Sticker file ${local.id} has an invalid size"
        }
        if (local.sizeBytes != bytes.size.toLong()) {
            local = local.copy(sizeBytes = bytes.size.toLong())
            dao.upsertItem(local)
        }
        val backup = local.toBackup(userId, targetPath)
        val assetAlreadyBackedUp = cloud != null &&
            !cloud.isDeleted &&
            cloud.storagePath == targetPath &&
            cloud.mimeType == local.mimeType &&
            cloud.sizeBytes == bytes.size.toLong()
        if (!assetAlreadyBackedUp) remote.uploadSticker(targetPath, bytes, local.mimeType)
        if (backup != cloud) remote.upsertItem(backup)
        cloud?.storagePath?.takeIf { it != targetPath }?.let { deleteRemoteObject(userId, it) }
    }

    private suspend fun applyRemoteItem(
        userId: String,
        local: StickerPackItemEntity?,
        cloud: StickerPackItemBackupDto,
    ) {
        if (cloud.isDeleted) {
            local?.let { item ->
                if (files.exists(item.uri)) files.delete(item.uri)
                val tombstone = item.copy(
                    isDeleted = true,
                    updatedAtMillis = maxOf(item.updatedAtMillis, cloud.updatedAtMillis),
                )
                if (tombstone != item) dao.upsertItem(tombstone)
            }
            deleteRemoteObject(userId, cloud.storagePath)
            return
        }
        restoreItem(userId, cloud, local)
    }

    private suspend fun restoreItem(
        userId: String,
        cloud: StickerPackItemBackupDto,
        local: StickerPackItemEntity?,
    ) {
        require(cloud.mimeType in SUPPORTED_STICKER_TYPES) { "Unsupported sticker MIME type in backup" }
        require(cloud.sizeBytes in 1..MAX_STICKER_BYTES.toLong()) { "Sticker backup row has an invalid size" }
        val targetPath = storagePath(userId, cloud.packId, cloud.id, cloud.mimeType)
        val localMatches = local != null &&
            !local.isDeleted &&
            local.updatedAtMillis == cloud.updatedAtMillis &&
            local.name == cloud.name &&
            local.mimeType == cloud.mimeType &&
            local.sizeBytes == cloud.sizeBytes &&
            local.position == cloud.position &&
            cloud.storagePath == targetPath &&
            files.exists(local.uri)
        if (localMatches) return

        val bytes = remote.downloadSticker(ownedPath(userId, cloud.storagePath))
        if (!isCurrent(userId)) return
        require(bytes.isNotEmpty() && bytes.size <= MAX_STICKER_BYTES && bytes.size.toLong() == cloud.sizeBytes) {
            "Sticker backup object does not match its metadata"
        }
        val uri = writeLocalFile(cloud.packId, cloud.id, cloud.mimeType, bytes)
        if (!isCurrent(userId)) {
            files.delete(uri)
            return
        }
        dao.upsertItem(cloud.toEntity(uri))
        local?.takeIf { it.uri != uri && files.exists(it.uri) }?.let { files.delete(it.uri) }
    }

    private suspend fun deleteRemoteObject(userId: String, path: String) {
        remote.deleteSticker(ownedPath(userId, path))
    }

    private suspend fun writeLocalFile(packId: String, itemId: String, mimeType: String, bytes: ByteArray): String {
        val fileName = "$itemId.${extensionFor(mimeType)}"
        val directory = files.child(files.stickerLibraryDirectory(), packId)
        val uri = files.child(directory, fileName)
        if (files.exists(uri)) files.delete(uri)
        return files.write(directory, fileName, bytes)
    }

    private fun storagePath(userId: String, packId: String, itemId: String, mimeType: String): String =
        "$userId/$packId/$itemId.${extensionFor(mimeType)}"

    private fun ownedPath(userId: String, path: String): String {
        require(path.startsWith("$userId/") && path.count { it == '/' } == 2 && ".." !in path) {
            "Sticker backup path is outside the signed-in user's folder"
        }
        return path
    }

    private fun extensionFor(mimeType: String): String =
        StickerFormats.extensionFor(mimeType) ?: error("Unsupported sticker MIME type: $mimeType")

    private fun StickerPackEntity.toBackup(userId: String) = StickerPackBackupDto(
        id = id,
        userId = userId,
        name = name,
        createdAtMillis = createdAtMillis,
        updatedAtMillis = updatedAtMillis,
        isDeleted = isDeleted,
    )

    private fun StickerPackBackupDto.toEntity() = StickerPackEntity(
        id = id,
        name = name,
        createdAtMillis = createdAtMillis,
        updatedAtMillis = updatedAtMillis,
        isDeleted = isDeleted,
    )

    private fun StickerPackEntity.preferredTo(cloud: StickerPackBackupDto): Boolean =
        shouldPreferLocalStickerBackup(updatedAtMillis, isDeleted, cloud.updatedAtMillis, cloud.isDeleted)

    private fun StickerPackItemEntity.preferredTo(cloud: StickerPackItemBackupDto): Boolean =
        shouldPreferLocalStickerBackup(updatedAtMillis, isDeleted, cloud.updatedAtMillis, cloud.isDeleted)


    private fun StickerPackItemEntity.toBackup(
        userId: String,
        path: String = storagePath(userId, packId, id, mimeType),
    ) = StickerPackItemBackupDto(
            id = id,
            userId = userId,
            packId = packId,
            name = name,
            storagePath = path,
            mimeType = mimeType,
            sizeBytes = sizeBytes,
            position = position,
            updatedAtMillis = updatedAtMillis,
            isDeleted = isDeleted,
        )

    private fun StickerPackItemBackupDto.toEntity(uri: String) = StickerPackItemEntity(
        id = id,
        packId = packId,
        name = name,
        uri = uri,
        mimeType = mimeType,
        sizeBytes = sizeBytes,
        position = position,
        updatedAtMillis = updatedAtMillis,
        isDeleted = isDeleted,
    )

    private fun isCurrent(userId: String): Boolean = owner.userId.value == userId && network.isOnline.value

    private companion object {
        const val MAX_STICKER_BYTES = StickerFormats.MAX_BYTES
        const val INITIAL_RETRY_DELAY_MILLIS = 1_000L
        const val MAX_RETRY_DELAY_MILLIS = 60_000L
        val SUPPORTED_STICKER_TYPES = StickerFormats.MIME_TYPES
    }
}
