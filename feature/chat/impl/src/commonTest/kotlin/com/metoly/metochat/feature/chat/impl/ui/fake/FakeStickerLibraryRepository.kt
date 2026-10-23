@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.fake

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.sticker.RECENT_STICKER_LIMIT
import com.metoly.metochat.core.domain.sticker.StickerLibraryRepository
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.sticker.RecentSticker
import com.metoly.metochat.core.model.sticker.StickerLibraryError
import com.metoly.metochat.core.model.sticker.StickerPack
import com.metoly.metochat.core.model.sticker.StickerPackItem
import com.metoly.metochat.core.model.sticker.StickerRef
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

internal class FakeStickerLibraryRepository : StickerLibraryRepository {
    override val canRemoveBackground: Boolean = true
    private val packs = MutableStateFlow<List<StickerPack>>(emptyList())
    private val recents = MutableStateFlow<List<RecentSticker>>(emptyList())
    private var nextId = 1
    val savedStickers = mutableListOf<SavedSticker>()

    override fun observePacks(): Flow<List<StickerPack>> = packs

    override suspend fun createPack(name: String): AppResult<StickerPack, StickerLibraryError> {
        val pack = StickerPack(id = "pack-${nextId++}", name = name.trim(), createdAtMillis = nextId.toLong())
        packs.value += pack
        return AppResult.Success(pack)
    }

    override suspend fun renamePack(packId: String, name: String): EmptyResult<StickerLibraryError> {
        if (name.isBlank()) return AppResult.Failure(StickerLibraryError.InvalidPackName)
        if (packs.value.none { it.id == packId }) return AppResult.Failure(StickerLibraryError.PackNotFound)
        packs.value = packs.value.map { if (it.id == packId) it.copy(name = name.trim()) else it }
        return AppResult.Success(Unit)
    }

    override suspend fun deletePack(packId: String): EmptyResult<StickerLibraryError> {
        packs.value = packs.value.filterNot { it.id == packId }
        return AppResult.Success(Unit)
    }

    override suspend fun importStickers(packId: String, files: List<LocalFile>): EmptyResult<StickerLibraryError> {
        val target = packs.value.firstOrNull { it.id == packId } ?: return AppResult.Failure(StickerLibraryError.PackNotFound)
        val additions = files.mapIndexed { index, file ->
            StickerPackItem(
                id = "sticker-${nextId++}",
                packId = target.id,
                name = file.name,
                uri = "/local/${file.name}",
                mimeType = file.mimeType ?: "image/webp",
                sizeBytes = file.sizeBytes,
                position = target.stickers.size + index,
            )
        }
        packs.value = packs.value.map { if (it.id == packId) it.copy(stickers = it.stickers + additions) else it }
        return AppResult.Success(Unit)
    }

    override suspend fun saveSticker(
        packId: String,
        name: String,
        mimeType: String,
        bytes: ByteArray,
    ): AppResult<Unit, StickerLibraryError> {
        if (packs.value.none { it.id == packId }) return AppResult.Failure(StickerLibraryError.PackNotFound)
        savedStickers += SavedSticker(packId, name, mimeType, bytes.size)
        return AppResult.Success(Unit)
    }

    override suspend fun removeSticker(packId: String, stickerId: String): EmptyResult<StickerLibraryError> {
        packs.value = packs.value.map { pack ->
            if (pack.id == packId) pack.copy(stickers = pack.stickers.filterNot { it.id == stickerId }) else pack
        }
        return AppResult.Success(Unit)
    }

    override suspend fun loadPhoto(file: LocalFile): AppResult<ByteArray, StickerLibraryError> =
        AppResult.Success(byteArrayOf(1, 2, 3))

    /** What the next automatic cutout returns; the device has none by default. */
    var cutoutResult: AppResult<ByteArray, StickerLibraryError> = AppResult.Failure(StickerLibraryError.ProcessingFailed)

    override suspend fun removeBackground(file: LocalFile): AppResult<ByteArray, StickerLibraryError> = cutoutResult

    override fun observeRecentStickers(): Flow<List<RecentSticker>> = recents

    override suspend fun recordStickerUse(ref: StickerRef) {
        val usedAt = (nextId++).toLong()
        recents.value = (listOf(RecentSticker(ref, usedAt)) + recents.value.filterNot { it.ref == ref })
            .take(RECENT_STICKER_LIMIT)
    }

    data class SavedSticker(val packId: String, val name: String, val mimeType: String, val sizeBytes: Int)
}
