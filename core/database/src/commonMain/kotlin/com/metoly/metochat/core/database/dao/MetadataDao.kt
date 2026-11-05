@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.dao

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import com.metoly.metochat.core.database.entity.MetadataEntity
import kotlinx.coroutines.flow.Flow

@Dao
public interface MetadataDao {

    @Query("SELECT value FROM metadata WHERE name = :name")
    public suspend fun get(name: String): String?

    /** React to a local pin becoming available without polling the key directory. */
    @Query("SELECT value FROM metadata WHERE name = :name")
    public fun observe(name: String): Flow<String?>

    /** Re-open cached chat previews when any locally pinned peer key changes. */
    @Query("SELECT name, value FROM metadata WHERE name GLOB :prefix || '*' ORDER BY name")
    public fun observeByPrefix(prefix: String): Flow<List<MetadataEntity>>

    @Upsert
    public suspend fun put(entry: MetadataEntity)

    @Query("DELETE FROM metadata WHERE name = :name")
    public suspend fun delete(name: String)
}
