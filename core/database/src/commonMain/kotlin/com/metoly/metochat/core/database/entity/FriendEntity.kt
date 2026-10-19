@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.entity

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey
import kotlinx.serialization.Serializable

/**
 * A cached friend of the signed-in user.
 *
 * @property sortKey the server's sort key of the name (`public.profile_sort_key`). Compared byte by
 * byte by both Postgres (`collate "C"`) and SQLite (`BINARY`), so both order friends identically.
 */
@Serializable
@Entity(
    tableName = "friends",
    indices = [Index(value = ["sort_key", "user_id"])],
)
public data class FriendEntity(
    @PrimaryKey
    @ColumnInfo(name = "user_id")
    val userId: String,
    @ColumnInfo(name = "sort_key")
    val sortKey: String,
    @ColumnInfo(name = "username")
    val username: String,
    @ColumnInfo(name = "display_name")
    val displayName: String?,
    @ColumnInfo(name = "avatar_url")
    val avatarUrl: String?,
)
