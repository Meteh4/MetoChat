@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.dao

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import com.metoly.metochat.core.database.entity.MlsIncomingEventEntity

/** Room access for encrypted canonical incoming MLS events. */
@Dao
public interface MlsIncomingEventDao {

    /** Checks the exact owner/group/canonical identity before an insert. */
    @Query(
        "SELECT EXISTS(SELECT 1 FROM mls_incoming_events " +
            "WHERE owner_id = :ownerId AND group_id = :groupId AND canonical_id = :canonicalId)",
    )
    public suspend fun exists(ownerId: String, groupId: ByteArray, canonicalId: String): Boolean

    /** Reads the committed encrypted event for a replay result. */
    @Query(
        "SELECT * FROM mls_incoming_events " +
            "WHERE owner_id = :ownerId AND group_id = :groupId AND canonical_id = :canonicalId",
    )
    public suspend fun find(ownerId: String, groupId: ByteArray, canonicalId: String): MlsIncomingEventEntity?

    /**
     * Inserts without replacing an accepted event. Room returns -1 when the primary key already
     * exists, allowing the data boundary to return a typed refusal instead of leaking SQL details.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    public suspend fun insert(event: MlsIncomingEventEntity): Long
}
