package com.metoly.metochat.core.data.sticker

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.media.LocalFileStore
import com.metoly.metochat.core.data.media.MimeTypes
import com.metoly.metochat.core.database.dao.StickerLibraryDao
import com.metoly.metochat.core.database.entity.StickerPackEntity
import com.metoly.metochat.core.database.entity.StickerPackItemEntity
import com.metoly.metochat.core.domain.sticker.StickerBackgroundRemover
import com.metoly.metochat.core.domain.sticker.StickerLibraryRepository
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.sticker.StickerLibraryError
import com.metoly.metochat.core.model.sticker.StickerPack
import com.metoly.metochat.core.model.sticker.StickerPackItem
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
    private val backup: StickerLibraryBackupSynchronizer,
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
                    backup.requestSync()
                    AppResult.Success(entity.toDomain(emptyList()))
                },
                onFailure = { error ->
                    log.w(error) { "Creating a sticker pack failed" }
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
            backup.requestSync()
            items.forEach { files.delete(it.uri) }
        }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { error ->
                log.w(error) { "Deleting a local sticker pack failed" }
                AppResult.Failure(StickerLibraryError.StorageFailure)
            },
        )
    }

    override suspend fun importStickers(
        packId: String,
        filesToImport: List<LocalFile>,
    ): EmptyResult<StickerLibraryError> {
        val pack = dao.getPack(packId) ?: return AppResult.Failure(StickerLibraryError.PackNotFound)
        if (filesToImport.isEmpty()) return AppResult.Success(Unit)
        val existingItems = dao.getItems(packId)
        val writtenPaths = mutableListOf<String>()
        return suspendRunCatching {
            val newItems = filesToImport.mapIndexed { index, file ->
                val mimeType = MimeTypes.of(file.mimeType, file.name)?.lowercase()
                    ?: throw StickerLibraryOperationException(StickerLibraryError.UnsupportedFile)
                if (mimeType !in SUPPORTED_STICKER_TYPES) {
                    throw StickerLibraryOperationException(StickerLibraryError.UnsupportedFile)
                }
                val bytes = files.readBytes(file.uri)
                if (bytes.isEmpty()) throw StickerLibraryOperationException(StickerLibraryError.FileUnreadable)
                if (bytes.size > MAX_STICKER_BYTES) {
                    throw StickerLibraryOperationException(StickerLibraryError.FileTooLarge)
                }
                val id = Uuid.random().toString()
                val extension = mimeType.substringAfter('/')
                val safeName = file.name
                    .substringAfterLast('/')
                    .take(MAX_STICKER_NAME_LENGTH)
                    .ifBlank { "Sticker.$extension" }
                val directory = files.child(files.stickerLibraryDirectory(), pack.id)
                val uri = files.write(directory, "$id.$extension", bytes)
                writtenPaths += uri
                StickerPackItemEntity(
                    id = id,
                    packId = pack.id,
                    name = safeName,
                    uri = uri,
                    mimeType = mimeType,
                    sizeBytes = bytes.size.toLong(),
                    position = existingItems.size + index,
                    updatedAtMillis = clock.now().toEpochMilliseconds(),
                )
            }
            dao.upsertItems(newItems)
        }.fold(
            onSuccess = {
                backup.requestSync()
                AppResult.Success(Unit)
            },
            onFailure = { error ->
                writtenPaths.forEach { path -> suspendRunCatching { files.delete(path) } }
                when (error) {
                    is StickerLibraryOperationException -> AppResult.Failure(error.error)
                    else -> {
                        log.w(error) { "Importing local sticker files failed" }
                        AppResult.Failure(StickerLibraryError.StorageFailure)
                    }
                }
            },
        )
    }

    override suspend fun saveSticker(
        packId: String,
        name: String,
        mimeType: String,
        bytes: ByteArray,
    ): AppResult<Unit, StickerLibraryError> {
        val pack = dao.getPack(packId) ?: return AppResult.Failure(StickerLibraryError.PackNotFound)
        val normalizedType = mimeType.substringBefore(';').trim().lowercase()
        if (normalizedType !in SUPPORTED_STICKER_TYPES) return AppResult.Failure(StickerLibraryError.UnsupportedFile)
        if (bytes.isEmpty()) return AppResult.Failure(StickerLibraryError.FileUnreadable)
        if (bytes.size > MAX_STICKER_BYTES) return AppResult.Failure(StickerLibraryError.FileTooLarge)
        val existingItems = dao.getItems(packId)
        val id = Uuid.random().toString()
        val extension = normalizedType.substringAfter('/')
        val displayName = name.trim().take(MAX_STICKER_NAME_LENGTH).ifBlank { "Sticker.$extension" }
        val directory = files.child(files.stickerLibraryDirectory(), pack.id)
        return suspendRunCatching {
            val uri = files.write(directory, "$id.$extension", bytes)
            try {
                dao.upsertItem(
                    StickerPackItemEntity(
                        id = id,
                        packId = pack.id,
                        name = displayName,
                        uri = uri,
                        mimeType = normalizedType,
                        sizeBytes = bytes.size.toLong(),
                        position = existingItems.size,
                        updatedAtMillis = clock.now().toEpochMilliseconds(),
                    ),
                )
            } catch (error: Throwable) {
                files.delete(uri)
                throw error
            }
        }.fold(
            onSuccess = {
                backup.requestSync()
                AppResult.Success(Unit)
            },
            onFailure = { error ->
                log.w(error) { "Saving a created sticker failed" }
                AppResult.Failure(StickerLibraryError.StorageFailure)
            },
        )
    }

    override suspend fun removeSticker(packId: String, stickerId: String): EmptyResult<StickerLibraryError> {
        val item = dao.getItem(packId, stickerId) ?: return AppResult.Failure(StickerLibraryError.StickerNotFound)
        return suspendRunCatching {
            val deletedAtMillis = clock.now().toEpochMilliseconds()
            dao.markItemDeleted(packId, stickerId, deletedAtMillis)
            backup.requestSync()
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

    private class StickerLibraryOperationException(val error: StickerLibraryError) : Exception()

    private companion object {
        const val MAX_PACK_NAME_LENGTH = 40
        const val MAX_STICKER_NAME_LENGTH = 96
        const val MAX_STICKER_BYTES = 5 * 1024 * 1024
        const val MAX_SOURCE_PHOTO_BYTES = 20 * 1024 * 1024
        val SUPPORTED_STICKER_TYPES = setOf("image/webp", "image/png")
    }
}
