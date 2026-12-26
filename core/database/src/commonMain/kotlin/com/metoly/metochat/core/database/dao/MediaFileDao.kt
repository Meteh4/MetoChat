@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.dao

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import com.metoly.metochat.core.database.entity.MediaFileEntity
import kotlinx.coroutines.flow.Flow

/** The record of the message files this device downloaded and kept. */
@Dao
public interface MediaFileDao {

    /** Every file, newest first: the order the storage list shows. */
    @Query("SELECT * FROM media_files ORDER BY downloaded_at_micros DESC")
    public fun observeAll(): Flow<List<MediaFileEntity>>

    /** The record of one file, `null` when this device never downloaded it (or forgot it). */
    @Query("SELECT * FROM media_files WHERE path = :path")
    public suspend fun find(path: String): MediaFileEntity?

    @Upsert
    public suspend fun upsert(file: MediaFileEntity)

    /** Notes that the file was saved to the device gallery, so it is not offered as new again. */
    @Query("UPDATE media_files SET saved_to_device = 1 WHERE path = :path")
    public suspend fun markSavedToDevice(path: String)

    @Query("DELETE FROM media_files WHERE path = :path")
    public suspend fun delete(path: String)

    @Query("DELETE FROM media_files")
    public suspend fun deleteAll()
}
