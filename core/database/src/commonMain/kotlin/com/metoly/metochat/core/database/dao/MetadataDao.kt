@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.dao

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import com.metoly.metochat.core.database.entity.MetadataEntity

@Dao
public interface MetadataDao {

    @Query("SELECT value FROM metadata WHERE name = :name")
    public suspend fun get(name: String): String?

    /** Owner-scoped MLS bootstrap IDs and direct-peer birth reservations are routing metadata,
     * never native protocol secrets. Callers enforce their own pending-list bounds. */
    @Query("SELECT name, value FROM metadata WHERE name LIKE :prefix || '%' ORDER BY name")
    public suspend fun listByPrefix(prefix: String): List<MetadataEntity>

    @Upsert
    public suspend fun put(entry: MetadataEntity)

    @Query("DELETE FROM metadata WHERE name = :name")
    public suspend fun delete(name: String)
}
