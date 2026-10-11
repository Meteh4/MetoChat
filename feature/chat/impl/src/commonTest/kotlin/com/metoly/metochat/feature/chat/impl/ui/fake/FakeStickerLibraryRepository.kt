package com.metoly.metochat.feature.chat.impl.ui.fake

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.sticker.StickerLibraryRepository
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.sticker.StickerLibraryError
import com.metoly.metochat.core.model.sticker.StickerPack
import com.metoly.metochat.core.model.sticker.StickerPackItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

internal class FakeStickerLibraryRepository : StickerLibraryRepository {
    override val canRemoveBackground: Boolean = true
    private val packs = MutableStateFlow<List<StickerPack>>(emptyList())
    private var nextId = 1

    override fun observePacks(): Flow<List<StickerPack>> = packs

    override suspend fun createPack(name: String): AppResult<StickerPack, StickerLibraryError> {
        val pack = StickerPack(id = "pack-${nextId++}", name = name.trim(), createdAtMillis = nextId.toLong())
        packs.value = packs.value + pack
        return AppResult.Success(pack)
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
    ): AppResult<Unit, StickerLibraryError> = AppResult.Success(Unit)

    override suspend fun removeSticker(packId: String, stickerId: String): EmptyResult<StickerLibraryError> {
        packs.value = packs.value.map { pack ->
            if (pack.id == packId) pack.copy(stickers = pack.stickers.filterNot { it.id == stickerId }) else pack
        }
        return AppResult.Success(Unit)
    }

    override suspend fun loadPhoto(file: LocalFile): AppResult<ByteArray, StickerLibraryError> =
        AppResult.Success(byteArrayOf(1, 2, 3))

    override suspend fun removeBackground(file: LocalFile): AppResult<ByteArray, StickerLibraryError> =
        AppResult.Failure(StickerLibraryError.ProcessingFailed)
}
