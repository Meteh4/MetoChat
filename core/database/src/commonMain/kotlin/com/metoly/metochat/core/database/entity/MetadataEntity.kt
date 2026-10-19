@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.entity

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.PrimaryKey
import kotlinx.serialization.Serializable

/** Small named facts about the database itself, e.g. [OWNER_USER_ID]. */
@Serializable
@Entity(tableName = "metadata")
public data class MetadataEntity(
    @PrimaryKey
    @ColumnInfo(name = "name")
    val name: String,
    @ColumnInfo(name = "value")
    val value: String,
) {
    public companion object {
        /** Id of the user whose data the database holds. */
        public const val OWNER_USER_ID: String = "owner_user_id"
    }
}
