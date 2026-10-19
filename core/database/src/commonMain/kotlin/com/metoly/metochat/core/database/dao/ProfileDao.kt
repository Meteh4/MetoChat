@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.dao

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert
import com.metoly.metochat.core.database.entity.ProfileEntity
import kotlinx.coroutines.flow.Flow

@Dao
public interface ProfileDao {

    @Query("SELECT * FROM profiles WHERE id = :id")
    public fun observe(id: String): Flow<ProfileEntity?>

    @Upsert
    public suspend fun upsert(profile: ProfileEntity)
}
