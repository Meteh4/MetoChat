@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.entity

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey
import kotlinx.serialization.Serializable

/** A cached pending friend request addressed to the signed-in user. */
@Serializable
@Entity(
    tableName = "friend_requests",
    indices = [Index(value = ["sent_at_micros", "id"])],
)
public data class FriendRequestEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "sent_at_micros")
    val sentAtMicros: Long,
    @ColumnInfo(name = "requester_id")
    val requesterId: String,
    @ColumnInfo(name = "requester_username")
    val requesterUsername: String,
    @ColumnInfo(name = "requester_display_name")
    val requesterDisplayName: String?,
    @ColumnInfo(name = "requester_avatar_url")
    val requesterAvatarUrl: String?,
)
