@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.sticker

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.sticker.RecentSticker
import com.metoly.metochat.core.model.sticker.StickerLibraryError
import com.metoly.metochat.core.model.sticker.StickerPack
import com.metoly.metochat.core.model.sticker.StickerRef
import kotlinx.coroutines.flow.Flow

/** Offline-first sticker packs; private Supabase backup is separate from message uploads. */
public interface StickerLibraryRepository {

    /** Whether this platform can make an on-device photo cutout. */
    public val canRemoveBackground: Boolean

    /** Observes packs in the order in which they were created, including their sticker items. */
    public fun observePacks(): Flow<List<StickerPack>>

    /** Creates a named, empty local pack. */
    public suspend fun createPack(name: String): AppResult<StickerPack, StickerLibraryError>

    /** Renames a pack; the new name is backed up like any other pack change. */
    public suspend fun renamePack(packId: String, name: String): EmptyResult<StickerLibraryError>

    /** Deletes the pack and its app-private sticker files. */
    public suspend fun deletePack(packId: String): EmptyResult<StickerLibraryError>

    /**
     * Imports sticker files into a pack: transparent WebP/PNG are kept unchanged, and animations
     * (GIF, animated WebP) are kept animated, thinned to the sticker budget when they exceed it
     * (`StickerFormats`).
     */
    public suspend fun importStickers(packId: String, files: List<LocalFile>): EmptyResult<StickerLibraryError>

    /** Saves an edited image (a still PNG/WebP or an animated GIF) as a new sticker in [packId]. */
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

    /** The stickers sent lately, newest first, at most [RECENT_STICKER_LIMIT]; device-local only. */
    public fun observeRecentStickers(): Flow<List<RecentSticker>>

    /** Notes that [ref] was just sent, so it moves to the front of the recent stickers. */
    public suspend fun recordStickerUse(ref: StickerRef)

    public companion object {
        /** How many recent stickers are kept: two rows of the picker, as every chat app keeps. */
        public const val RECENT_STICKER_LIMIT: Int = 24
    }
}
