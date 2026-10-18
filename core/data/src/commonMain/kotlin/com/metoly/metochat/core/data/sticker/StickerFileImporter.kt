@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.sticker

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.media.LocalFileStore
import com.metoly.metochat.core.data.media.MimeTypes
import com.metoly.metochat.core.database.dao.StickerLibraryDao
import com.metoly.metochat.core.database.entity.StickerPackItemEntity
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.sticker.StickerFormats
import com.metoly.metochat.core.model.sticker.StickerLibraryError
import kotlin.time.Clock
import kotlin.uuid.Uuid
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Writes new stickers into a pack: files picked from the device and images produced by the
 * editor. Every file goes through [StickerAnimationNormalizer], so what lands in the library is
 * within the sticker budget whatever its source; a file that cannot be made to fit is refused
 * with the matching [StickerLibraryError] and nothing is left behind on disk.
 */
internal class StickerFileImporter(
    private val dao: StickerLibraryDao,
    private val files: LocalFileStore,
    private val clock: Clock,
    private val normalizer: StickerAnimationNormalizer,
) {

    private val log = Logger.withTag("StickerFileImporter")

    /** Imports [filesToImport] in order at the end of [packId]; all or none are added. */
    suspend fun import(packId: String, filesToImport: List<LocalFile>): EmptyResult<StickerLibraryError> {
        val pack = dao.getPack(packId) ?: return AppResult.Failure(StickerLibraryError.PackNotFound)
        if (filesToImport.isEmpty()) return AppResult.Success(Unit)
        val existingItems = dao.getItems(packId)
        val basePosition = (existingItems.maxOfOrNull(StickerPackItemEntity::position) ?: -1) + 1
        val writtenPaths = mutableListOf<String>()
        return suspendRunCatching {
            try {
                val newItems = filesToImport.mapIndexed { index, file ->
                    val sourceType = MimeTypes.of(file.mimeType, file.name)
                    if (!StickerFormats.isSupported(sourceType)) failWith(StickerLibraryError.UnsupportedFile)
                    val bytes = files.readBytes(file.uri)
                    if (bytes.isEmpty()) failWith(StickerLibraryError.FileUnreadable)
                    if (bytes.size > MAX_SOURCE_BYTES) failWith(StickerLibraryError.FileTooLarge)
                    val sticker = normalizeOrFail(bytes, StickerFormats.normalize(sourceType).orEmpty())
                    val id = Uuid.random().toString()
                    val extension = StickerFormats.extensionFor(sticker.mimeType)
                        ?: failWith(StickerLibraryError.UnsupportedFile)
                    val safeName = file.name
                        .substringAfterLast('/')
                        .take(MAX_STICKER_NAME_LENGTH)
                        .ifBlank { "Sticker.$extension" }
                    val directory = files.child(files.stickerLibraryDirectory(), pack.id)
                    val uri = files.write(directory, "$id.$extension", sticker.bytes)
                    writtenPaths += uri
                    newItem(id, pack.id, safeName, uri, sticker, basePosition + index)
                }
                dao.upsertItems(newItems)
            } catch (error: Throwable) {
                withContext(NonCancellable) {
                    writtenPaths.forEach { path -> suspendRunCatching { files.delete(path) } }
                }
                throw error
            }
        }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { error ->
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

    /** Saves one image (editor output, or a received sticker being kept) at the end of [packId]. */
    suspend fun save(
        packId: String,
        name: String,
        mimeType: String,
        bytes: ByteArray,
    ): EmptyResult<StickerLibraryError> {
        val pack = dao.getPack(packId) ?: return AppResult.Failure(StickerLibraryError.PackNotFound)
        val sourceType = StickerFormats.normalize(mimeType)
        if (!StickerFormats.isSupported(sourceType)) return AppResult.Failure(StickerLibraryError.UnsupportedFile)
        if (bytes.isEmpty()) return AppResult.Failure(StickerLibraryError.FileUnreadable)
        if (bytes.size > MAX_SOURCE_BYTES) return AppResult.Failure(StickerLibraryError.FileTooLarge)
        val sticker = when (val normalized = normalizer.normalize(bytes, sourceType.orEmpty())) {
            is AppResult.Failure -> return normalized
            is AppResult.Success -> normalized.data
        }
        val extension = StickerFormats.extensionFor(sticker.mimeType)
            ?: return AppResult.Failure(StickerLibraryError.UnsupportedFile)
        val existingItems = dao.getItems(packId)
        val basePosition = (existingItems.maxOfOrNull(StickerPackItemEntity::position) ?: -1) + 1
        val id = Uuid.random().toString()
        val displayName = name.trim().take(MAX_STICKER_NAME_LENGTH).ifBlank { "Sticker.$extension" }
        val directory = files.child(files.stickerLibraryDirectory(), pack.id)
        return suspendRunCatching {
            val uri = files.write(directory, "$id.$extension", sticker.bytes)
            try {
                dao.upsertItem(newItem(id, pack.id, displayName, uri, sticker, basePosition))
            } catch (error: Throwable) {
                withContext(NonCancellable) {
                    suspendRunCatching { files.delete(uri) }
                }
                throw error
            }
        }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { error ->
                log.w(error) { "Saving a created sticker failed" }
                AppResult.Failure(StickerLibraryError.StorageFailure)
            },
        )
    }

    private suspend fun normalizeOrFail(bytes: ByteArray, mimeType: String): NormalizedSticker =
        when (val normalized = normalizer.normalize(bytes, mimeType)) {
            is AppResult.Failure -> failWith(normalized.error)
            is AppResult.Success -> normalized.data
        }

    private fun newItem(
        id: String,
        packId: String,
        name: String,
        uri: String,
        sticker: NormalizedSticker,
        position: Int,
    ): StickerPackItemEntity = StickerPackItemEntity(
        id = id,
        packId = packId,
        name = name,
        uri = uri,
        mimeType = sticker.mimeType,
        sizeBytes = sticker.bytes.size.toLong(),
        position = position,
        updatedAtMillis = clock.now().toEpochMilliseconds(),
    )

    private fun failWith(error: StickerLibraryError): Nothing = throw StickerLibraryOperationException(error)

    private class StickerLibraryOperationException(val error: StickerLibraryError) : Exception()

    private companion object {
        const val MAX_STICKER_NAME_LENGTH = 96

        /** The largest file accepted for normalisation; an animation this big is still thinned to fit. */
        const val MAX_SOURCE_BYTES = 20 * 1024 * 1024
    }
}
