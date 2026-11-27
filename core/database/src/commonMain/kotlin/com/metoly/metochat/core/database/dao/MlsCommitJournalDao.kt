@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.dao

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import com.metoly.metochat.core.database.entity.MlsCommitJournalEntity

/** Room access for the durable OpenMLS/app-database receive fence. */
@Dao
public interface MlsCommitJournalDao {

    /** Reads one journal entry using the authenticated owner and opaque binary group scope. */
    @Query(
        "SELECT * FROM mls_commit_journal " +
            "WHERE owner_id = :ownerId AND local_device_id = :localDeviceId " +
            "AND group_id = :groupId AND canonical_id = :canonicalId LIMIT 1",
    )
    public suspend fun find(
        ownerId: String,
        localDeviceId: String,
        groupId: ByteArray,
        canonicalId: String,
    ): List<MlsCommitJournalEntity>

    /** Reads all journal rows for recovery; the data layer validates the phase and byte lengths. */
    @Query(
        "SELECT * FROM mls_commit_journal " +
            "WHERE owner_id = :ownerId " +
            "ORDER BY created_at_millis ASC, local_device_id ASC, canonical_id ASC",
    )
    public suspend fun all(ownerId: String): List<MlsCommitJournalEntity>

    /** Inserts without replacing an existing operation fence. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    public suspend fun insert(entry: MlsCommitJournalEntity): Long

    /**
     * Advances a prepared row only when the recorded post-state digest is the one observed by the
     * provider. The phase predicate prevents a stale worker from moving a completed row backward.
     */
    @Query(
        "UPDATE mls_commit_journal SET phase = :providerAppliedPhase, updated_at_millis = :updatedAtMillis " +
            "WHERE owner_id = :ownerId AND local_device_id = :localDeviceId " +
            "AND group_id = :groupId AND canonical_id = :canonicalId " +
            "AND phase = :preparedPhase AND post_state_digest = :postStateDigest",
    )
    public suspend fun markProviderApplied(
        ownerId: String,
        localDeviceId: String,
        groupId: ByteArray,
        canonicalId: String,
        postStateDigest: ByteArray,
        preparedPhase: String,
        providerAppliedPhase: String,
        updatedAtMillis: Long,
    ): Int

    /** Deletes the exact owner/device/group/canonical row and returns the affected-row count. */
    @Query(
        "DELETE FROM mls_commit_journal " +
            "WHERE owner_id = :ownerId AND local_device_id = :localDeviceId " +
            "AND group_id = :groupId AND canonical_id = :canonicalId",
    )
    public suspend fun delete(
        ownerId: String,
        localDeviceId: String,
        groupId: ByteArray,
        canonicalId: String,
    ): Int
}
