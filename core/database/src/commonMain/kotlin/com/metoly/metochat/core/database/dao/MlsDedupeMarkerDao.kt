@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.dao

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import com.metoly.metochat.core.database.entity.MlsDedupeMarkerEntity

/** Room access for durable incoming MLS dedupe identities. */
@Dao
public interface MlsDedupeMarkerDao {

    /** Checks the exact owner/group/canonical identity before an insert. */
    @Query(
        "SELECT EXISTS(SELECT 1 FROM mls_dedupe_markers " +
            "WHERE owner_id = :ownerId AND group_id = :groupId AND canonical_id = :canonicalId)",
    )
    public suspend fun exists(ownerId: String, groupId: ByteArray, canonicalId: String): Boolean

    /** Reads the marker identity before an incoming state mutation. */
    @Query(
        "SELECT * FROM mls_dedupe_markers " +
            "WHERE owner_id = :ownerId AND group_id = :groupId AND canonical_id = :canonicalId",
    )
    public suspend fun find(ownerId: String, groupId: ByteArray, canonicalId: String): MlsDedupeMarkerEntity?

    /**
     * Inserts without replacing a marker. Room returns -1 when the primary key already exists,
     * keeping replay/refusal semantics typed at the data boundary.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    public suspend fun insert(marker: MlsDedupeMarkerEntity): Long
}
