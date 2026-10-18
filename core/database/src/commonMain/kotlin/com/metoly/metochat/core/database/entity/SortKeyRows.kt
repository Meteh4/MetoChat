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

/** Id and name sort key of a friend. */
@Serializable
public data class NameKeyRow(
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "sort_key")
    val sortKey: String,
)
