@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.sticker

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.media.LocalFileStore
import com.metoly.metochat.core.database.dao.StickerLibraryDao
import com.metoly.metochat.core.database.entity.StickerPackEntity
import com.metoly.metochat.core.database.entity.StickerPackItemEntity
import com.metoly.metochat.core.database.entity.StickerRecentUseEntity
import com.metoly.metochat.core.domain.sticker.StickerBackgroundRemover
import com.metoly.metochat.core.domain.sticker.StickerBackupRepository
import com.metoly.metochat.core.domain.sticker.StickerLibraryRepository
import com.metoly.metochat.core.domain.sticker.StickerLibraryRepository.Companion.RECENT_STICKER_LIMIT
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.sticker.RecentSticker
import com.metoly.metochat.core.model.sticker.StickerLibraryError
import com.metoly.metochat.core.model.sticker.StickerPack
import com.metoly.metochat.core.model.sticker.StickerPackItem
import com.metoly.metochat.core.model.sticker.StickerRef
import kotlin.time.Clock
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/** Local-first sticker packs and files; the synchronizer backs them up to the owner's private Supabase space. */
internal class OfflineFirstStickerLibraryRepository(
    private val dao: StickerLibraryDao,
    private val files: LocalFileStore,
    private val clock: Clock,
    private val backgroundRemover: StickerBackgroundRemover,
    // The port, not the synchronizer: this repository only ever asks for a backup, and depending
    // on the narrow interface keeps the two substitutable in tests (PROJECT_RULES §6).
    private val backup: StickerBackupRepository,
    private val importer: StickerFileImporter,
) : StickerLibraryRepository {

    private val log = Logger.withTag("StickerLibraryRepository")

    override val canRemoveBackground: Boolean get() = backgroundRemover.isSupported

    override fun observePacks(): Flow<List<StickerPack>> =
        combine(dao.observePacks(), dao.observeItems()) { packs, items ->
            val itemsByPack = items.groupBy(StickerPackItemEntity::packId)
            packs.map { pack ->
                pack.toDomain(itemsByPack[pack.id].orEmpty())
            }
        }

    override suspend fun createPack(name: String): AppResult<StickerPack, StickerLibraryError> {
        val cleanedName = name.trim()
        if (cleanedName.isEmpty() || cleanedName.length > MAX_PACK_NAME_LENGTH) {
            return AppResult.Failure(StickerLibraryError.InvalidPackName)
        }
        val createdAtMillis = clock.now().toEpochMilliseconds()
        val entity = StickerPackEntity(
            id = Uuid.random().toString(),
            name = cleanedName,
            createdAtMillis = createdAtMillis,
            updatedAtMillis = createdAtMillis,
        )
        return suspendRunCatching { dao.upsertPack(entity) }
            .fold(
                onSuccess = {
                    backup.requestBackup()
                    AppResult.Success(entity.toDomain(emptyList()))
                },
                onFailure = { error ->
                    log.w(error) { "Creating a sticker pack failed" }
                    AppResult.Failure(StickerLibraryError.StorageFailure)
                },
            )
    }

    override suspend fun renamePack(packId: String, name: String): EmptyResult<StickerLibraryError> {
        val cleanedName = name.trim()
        if (cleanedName.isEmpty() || cleanedName.length > MAX_PACK_NAME_LENGTH) {
            return AppResult.Failure(StickerLibraryError.InvalidPackName)
        }
        val pack = dao.getPack(packId) ?: return AppResult.Failure(StickerLibraryError.PackNotFound)
        if (pack.name == cleanedName) return AppResult.Success(Unit)
        return suspendRunCatching { dao.renamePack(pack.id, cleanedName, clock.now().toEpochMilliseconds()) }
            .fold(
                onSuccess = {
                    backup.requestBackup()
                    AppResult.Success(Unit)
                },
                onFailure = { error ->
                    log.w(error) { "Renaming a sticker pack failed" }
                    AppResult.Failure(StickerLibraryError.StorageFailure)
                },
            )
    }

    override suspend fun deletePack(packId: String): EmptyResult<StickerLibraryError> {
        val pack = dao.getPack(packId) ?: return AppResult.Failure(StickerLibraryError.PackNotFound)
        val items = dao.getItems(packId)
        return suspendRunCatching {
            val deletedAtMillis = clock.now().toEpochMilliseconds()
            dao.markPackDeleted(pack.id, deletedAtMillis)
            dao.markPackItemsDeleted(pack.id, deletedAtMillis)
            dao.deleteRecentUsesOfPack(pack.id)
            backup.requestBackup()
            items.forEach { files.delete(it.uri) }
        }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { error ->
                log.w(error) { "Deleting a local sticker pack failed" }
                AppResult.Failure(StickerLibraryError.StorageFailure)
            },
        )
    }

    override suspend fun importStickers(packId: String, files: List<LocalFile>): EmptyResult<StickerLibraryError> =
        importer.import(packId, files).also { result -> if (result is AppResult.Success) backup.requestBackup() }

    override suspend fun saveSticker(
        packId: String,
        name: String,
        mimeType: String,
        bytes: ByteArray,
    ): AppResult<Unit, StickerLibraryError> =
        importer.save(packId, name, mimeType, bytes).also { result ->
            if (result is AppResult.Success) backup.requestBackup()
        }

    override suspend fun removeSticker(packId: String, stickerId: String): EmptyResult<StickerLibraryError> {
        val item = dao.getItem(packId, stickerId) ?: return AppResult.Failure(StickerLibraryError.StickerNotFound)
        return suspendRunCatching {
            val deletedAtMillis = clock.now().toEpochMilliseconds()
            dao.markItemDeleted(packId, stickerId, deletedAtMillis)
            dao.deleteRecentUseOfSticker(stickerId)
            backup.requestBackup()
            files.delete(item.uri)
        }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { error ->
                log.w(error) { "Removing a local sticker failed" }
                AppResult.Failure(StickerLibraryError.StorageFailure)
            },
        )
    }

    override suspend fun loadPhoto(file: LocalFile): AppResult<ByteArray, StickerLibraryError> {
        val bytes = suspendRunCatching { files.readBytes(file.uri) }.getOrElse { error ->
            log.w(error) { "Reading a photo for the sticker editor failed" }
            return AppResult.Failure(StickerLibraryError.FileUnreadable)
        }
        if (bytes.isEmpty()) return AppResult.Failure(StickerLibraryError.FileUnreadable)
        if (bytes.size > MAX_SOURCE_PHOTO_BYTES) return AppResult.Failure(StickerLibraryError.FileTooLarge)
        return AppResult.Success(bytes)
    }

    override suspend fun removeBackground(file: LocalFile): AppResult<ByteArray, StickerLibraryError> =
        when (val photo = loadPhoto(file)) {
            is AppResult.Failure -> photo
            is AppResult.Success -> backgroundRemover.removeBackground(photo.data)
        }

    override fun observeRecentStickers(): Flow<List<RecentSticker>> =
        combine(dao.observeRecentUses(RECENT_STICKER_LIMIT), dao.observeItems()) { uses, items ->
            val liveStickerIds = items.mapTo(HashSet()) { it.id }
            uses.mapNotNull { use ->
                use.toStickerRef(liveStickerIds)?.let { RecentSticker(it, use.usedAtMillis) }
            }
        }

    override suspend fun recordStickerUse(ref: StickerRef) {
        val entity = when (ref) {
            is StickerRef.Library -> StickerRecentUseEntity(
                key = "library:${ref.stickerId}",
                packId = ref.packId,
                stickerId = ref.stickerId,
                bundledId = null,
                usedAtMillis = clock.now().toEpochMilliseconds(),
            )
            is StickerRef.Bundled -> StickerRecentUseEntity(
                key = "bundled:${ref.id}",
                packId = null,
                stickerId = null,
                bundledId = ref.id,
                usedAtMillis = clock.now().toEpochMilliseconds(),
            )
        }
        suspendRunCatching {
            dao.upsertRecentUse(entity)
            dao.pruneRecentUses(RECENT_STICKER_LIMIT)
        }.onFailure { error -> log.w(error) { "Recording a recent sticker failed" } }
    }

    private fun StickerPackEntity.toDomain(items: List<StickerPackItemEntity>): StickerPack = StickerPack(
        id = id,
        name = name,
        createdAtMillis = createdAtMillis,
        stickers = items.sortedBy(StickerPackItemEntity::position).map { it.toDomain() },
    )

    private fun StickerPackItemEntity.toDomain(): StickerPackItem = StickerPackItem(
        id = id,
        packId = packId,
        name = name,
        uri = uri,
        mimeType = mimeType,
        sizeBytes = sizeBytes,
        position = position,
    )

    /** Rebuilds the reference a recent-use row points at; library rows whose sticker is gone yield null. */
    private fun StickerRecentUseEntity.toStickerRef(liveStickerIds: Set<String>): StickerRef? {
        val bundledId = bundledId
        val packId = packId
        val stickerId = stickerId
        return when {
            bundledId != null -> StickerRef.Bundled(bundledId)
            packId != null && stickerId != null && stickerId in liveStickerIds -> StickerRef.Library(packId, stickerId)
            else -> null
        }
    }

    private companion object {
        const val MAX_PACK_NAME_LENGTH = 40
        const val MAX_SOURCE_PHOTO_BYTES = 20 * 1024 * 1024
    }
}
