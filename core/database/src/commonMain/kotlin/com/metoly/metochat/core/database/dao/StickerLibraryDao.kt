package com.metoly.metochat.core.database.dao

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import com.metoly.metochat.core.database.entity.StickerPackEntity
import com.metoly.metochat.core.database.entity.StickerPackItemEntity
import kotlinx.coroutines.flow.Flow

@Dao
public interface StickerLibraryDao {

    @Query("SELECT * FROM sticker_packs ORDER BY created_at_millis, id")
    public fun observePacks(): Flow<List<StickerPackEntity>>

    @Query("SELECT * FROM sticker_pack_items ORDER BY pack_id, position, id")
    public fun observeItems(): Flow<List<StickerPackItemEntity>>

    @Query("SELECT * FROM sticker_packs WHERE id = :packId")
    public suspend fun getPack(packId: String): StickerPackEntity?

    @Query("SELECT * FROM sticker_pack_items WHERE pack_id = :packId ORDER BY position, id")
    public suspend fun getItems(packId: String): List<StickerPackItemEntity>

    @Query("SELECT * FROM sticker_pack_items WHERE id = :stickerId AND pack_id = :packId")
    public suspend fun getItem(packId: String, stickerId: String): StickerPackItemEntity?

    @Upsert
    public suspend fun upsertPack(pack: StickerPackEntity)

    @Upsert
    public suspend fun upsertItems(items: List<StickerPackItemEntity>)

    @Upsert
    public suspend fun upsertItem(item: StickerPackItemEntity)

    @Query("DELETE FROM sticker_packs WHERE id = :packId")
    public suspend fun deletePack(packId: String)

    @Query("DELETE FROM sticker_pack_items WHERE id = :stickerId AND pack_id = :packId")
    public suspend fun deleteItem(packId: String, stickerId: String)
}
