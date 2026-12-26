@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.dao

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import com.metoly.metochat.core.database.entity.StickerPackEntity
import com.metoly.metochat.core.database.entity.StickerPackItemEntity
import com.metoly.metochat.core.database.entity.StickerRecentUseEntity
import kotlinx.coroutines.flow.Flow

@Dao
public interface StickerLibraryDao {

    @Query("SELECT * FROM sticker_packs WHERE is_deleted = 0 ORDER BY created_at_millis, id")
    public fun observePacks(): Flow<List<StickerPackEntity>>

    @Query("SELECT * FROM sticker_pack_items WHERE is_deleted = 0 ORDER BY pack_id, position, id")
    public fun observeItems(): Flow<List<StickerPackItemEntity>>

    @Query("SELECT * FROM sticker_packs WHERE id = :packId AND is_deleted = 0")
    public suspend fun getPack(packId: String): StickerPackEntity?

    @Query("SELECT * FROM sticker_pack_items WHERE pack_id = :packId AND is_deleted = 0 ORDER BY position, id")
    public suspend fun getItems(packId: String): List<StickerPackItemEntity>

    @Query("SELECT * FROM sticker_pack_items WHERE id = :stickerId AND pack_id = :packId AND is_deleted = 0")
    public suspend fun getItem(packId: String, stickerId: String): StickerPackItemEntity?

    /** Includes tombstones, used only by the account-scoped cloud backup synchronizer. */
    @Query("SELECT * FROM sticker_packs ORDER BY id")
    public suspend fun getAllPacksForSync(): List<StickerPackEntity>

    /** Includes tombstones, used only by the account-scoped cloud backup synchronizer. */
    @Query("SELECT * FROM sticker_pack_items ORDER BY pack_id, position, id")
    public suspend fun getAllItemsForSync(): List<StickerPackItemEntity>

    /** How many packs still wait for the account's private backup (ADR 0041). */
    @Query("SELECT COUNT(*) FROM sticker_packs WHERE backup_pending = 1")
    public fun observePendingPackCount(): Flow<Int>

    /** How many stickers still wait for the account's private backup (ADR 0041). */
    @Query("SELECT COUNT(*) FROM sticker_pack_items WHERE backup_pending = 1")
    public fun observePendingItemCount(): Flow<Int>

    /** The account's backup accepted this pack (or its tombstone). */
    @Query("UPDATE sticker_packs SET backup_pending = 0 WHERE id = :packId")
    public suspend fun markPackBackedUp(packId: String)

    /** The account's backup accepted this sticker (or its tombstone). */
    @Query("UPDATE sticker_pack_items SET backup_pending = 0 WHERE id = :stickerId")
    public suspend fun markItemBackedUp(stickerId: String)

    @Upsert
    public suspend fun upsertPack(pack: StickerPackEntity)

    @Upsert
    public suspend fun upsertItems(items: List<StickerPackItemEntity>)

    @Upsert
    public suspend fun upsertItem(item: StickerPackItemEntity)

    @Query(
        "UPDATE sticker_packs SET name = :name, updated_at_millis = :updatedAtMillis, backup_pending = 1 " +
            "WHERE id = :packId",
    )
    public suspend fun renamePack(packId: String, name: String, updatedAtMillis: Long)

    @Query(
        "UPDATE sticker_packs SET is_deleted = 1, updated_at_millis = :updatedAtMillis, backup_pending = 1 " +
            "WHERE id = :packId",
    )
    public suspend fun markPackDeleted(packId: String, updatedAtMillis: Long)

    @Query(
        "UPDATE sticker_pack_items SET is_deleted = 1, updated_at_millis = :updatedAtMillis, backup_pending = 1 " +
            "WHERE pack_id = :packId AND is_deleted = 0",
    )
    public suspend fun markPackItemsDeleted(packId: String, updatedAtMillis: Long)

    @Query(
        "UPDATE sticker_pack_items SET is_deleted = 1, updated_at_millis = :updatedAtMillis, backup_pending = 1 " +
            "WHERE id = :stickerId AND pack_id = :packId",
    )
    public suspend fun markItemDeleted(packId: String, stickerId: String, updatedAtMillis: Long)

    @Query("SELECT * FROM sticker_recent_uses ORDER BY used_at_millis DESC, `key` LIMIT :limit")
    public fun observeRecentUses(limit: Int): Flow<List<StickerRecentUseEntity>>

    @Upsert
    public suspend fun upsertRecentUse(use: StickerRecentUseEntity)

    /** Keeps the [keep] newest recent uses and drops the rest. */
    @Query(
        "DELETE FROM sticker_recent_uses WHERE `key` NOT IN " +
            "(SELECT `key` FROM sticker_recent_uses ORDER BY used_at_millis DESC, `key` LIMIT :keep)",
    )
    public suspend fun pruneRecentUses(keep: Int)

    @Query("DELETE FROM sticker_recent_uses WHERE sticker_id = :stickerId")
    public suspend fun deleteRecentUseOfSticker(stickerId: String)

    @Query("DELETE FROM sticker_recent_uses WHERE pack_id = :packId")
    public suspend fun deleteRecentUsesOfPack(packId: String)
}
