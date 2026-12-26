@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.paging

import kotlinx.serialization.Serializable

/**
 * One page of a search over a paginated list (PROJECT_RULES §8.4, R-PAGE-8).
 *
 * Searching asks the server, because the device holds only the pages it has shown; the answer is a
 * page of the matches in the list's own order, with the cursor the next page continues from.
 *
 * @property items the matches of the query, in the list's order.
 * @property nextCursor where the next page of the same query starts; `null` when there is nothing
 *   more to ask for.
 * @property hasMore more matches are waiting on the server.
 */
@Serializable
public data class SearchPage<T, C>(
    val items: List<T>,
    val nextCursor: C? = null,
    val hasMore: Boolean = false,
)
