@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.sticker

/** Private Supabase database rows and Storage objects for each signed-in user's sticker library. */
public interface StickerLibraryBackupRemoteDataSource {

    /** Returns every pack row (including deletion tombstones) for [userId], read in keyset pages. */
    public suspend fun fetchPacks(userId: String): List<StickerPackBackupDto>

    /** Returns every sticker row (including deletion tombstones) for [userId], read in keyset pages. */
    public suspend fun fetchItems(userId: String): List<StickerPackItemBackupDto>

    public suspend fun upsertPack(pack: StickerPackBackupDto)

    public suspend fun upsertItem(item: StickerPackItemBackupDto)

    public suspend fun uploadSticker(path: String, bytes: ByteArray, mimeType: String)

    public suspend fun downloadSticker(path: String): ByteArray

    public suspend fun deleteSticker(path: String)
}
