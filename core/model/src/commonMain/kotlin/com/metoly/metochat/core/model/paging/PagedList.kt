@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.paging

import kotlinx.serialization.Serializable

/**
 * The loaded part of a long list that is read page by page (PROJECT_RULES §8.4).
 *
 * @property items the items loaded so far, in the list's order.
 * @property hasMore more items can be loaded right now (`loadMore…`): either already on this
 * device or, while online, on the server. Offline it turns `false` at the end of what is stored
 * on the device, and back to `true` when the connection returns.
 * @property isLoaded the list is known: it was fetched before (possibly in an earlier session) or
 * has items. `false` means nothing is known yet, e.g. first start without a connection.
 */
@Serializable
public data class PagedList<T>(
    val items: List<T> = emptyList(),
    val hasMore: Boolean = false,
    val isLoaded: Boolean = false,
)
