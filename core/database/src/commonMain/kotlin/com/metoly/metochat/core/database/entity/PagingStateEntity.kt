@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database.entity

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.PrimaryKey
import kotlinx.serialization.Serializable

/**
 * What is known about one cached, keyset-paged list. A row exists once the list's first page was
 * fetched.
 *
 * @property listKey e.g. `conversations` or `messages/<conversation id>`.
 * @property endReached the cache holds the list down to its very end.
 * @property anchorJson sort key (JSON) of the first item of the last fetched first page: lists
 * ordered by time use it to tell whether a new first page still connects to the cached rows.
 */
@Serializable
@Entity(tableName = "paging_state")
public data class PagingStateEntity(
    @PrimaryKey
    @ColumnInfo(name = "list_key")
    val listKey: String,
    @ColumnInfo(name = "end_reached")
    val endReached: Boolean,
    @ColumnInfo(name = "anchor_json")
    val anchorJson: String?,
)
