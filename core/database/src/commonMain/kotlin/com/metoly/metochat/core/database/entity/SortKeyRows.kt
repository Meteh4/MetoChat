@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.entity

import androidx.room3.ColumnInfo
import kotlinx.serialization.Serializable

/** Id and time sort key of a row (conversations, messages, friend requests). */
@Serializable
public data class TimeKeyRow(
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "micros")
    val micros: Long,
)

/**
 * Id, pin instant and activity key of a conversation: the list order is the pinned chats first,
 * then the newest activity, then the id (ADR 0032). A `null` pin instant means "not pinned".
 */
@Serializable
public data class ConversationKeyRow(
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "pinned_at_micros")
    val pinnedAtMicros: Long?,
    @ColumnInfo(name = "micros")
    val micros: Long,
)

/** Id and name sort key of a friend. */
@Serializable
public data class NameKeyRow(
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "sort_key")
    val sortKey: String,
)

/**
 * The unread count of one archived conversation: the Archive's pill sums these (ADR 0033). A
 * projection of its own, and not `COALESCE(SUM(...), 0)`, because Room's generated code cannot type
 * an aggregate column and stops compiling.
 */
@Serializable
public data class UnreadCountRow(
    @ColumnInfo(name = "unread_count")
    val unreadCount: Int,
)
