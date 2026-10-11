package com.metoly.metochat.core.domain.sticker

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.sticker.StickerLibraryError
import com.metoly.metochat.core.model.sticker.StickerPack
import kotlinx.coroutines.flow.Flow

/** Device-local sticker packs. Imported assets are never sent anywhere until the user sends a sticker. */
public interface StickerLibraryRepository {

    /** Whether this platform can make an on-device photo cutout. */
    public val canRemoveBackground: Boolean

    /** Observes packs in the order in which they were created, including their sticker items. */
    public fun observePacks(): Flow<List<StickerPack>>

    /** Creates a named, empty local pack. */
    public suspend fun createPack(name: String): AppResult<StickerPack, StickerLibraryError>

    /** Deletes the pack and its app-private sticker files. */
    public suspend fun deletePack(packId: String): EmptyResult<StickerLibraryError>

    /** Imports WhatsApp-compatible transparent WebP/PNG sticker files unchanged into a pack. */
    public suspend fun importStickers(packId: String, files: List<LocalFile>): EmptyResult<StickerLibraryError>

    /** Saves an edited, transparent image as a new sticker in [packId]. */
    public suspend fun saveSticker(
        packId: String,
        name: String,
        mimeType: String,
        bytes: ByteArray,
    ): AppResult<Unit, StickerLibraryError>

    /** Removes one sticker and its app-private file. */
    public suspend fun removeSticker(packId: String, stickerId: String): EmptyResult<StickerLibraryError>

    /** Reads an image selected for editing, enforcing the sticker editor's source-size limit. */
    public suspend fun loadPhoto(file: LocalFile): AppResult<ByteArray, StickerLibraryError>

    /** Removes a photo background on platforms with a native foreground-segmentation engine. */
    public suspend fun removeBackground(file: LocalFile): AppResult<ByteArray, StickerLibraryError>
}
