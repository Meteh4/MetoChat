@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.paging

import kotlinx.serialization.Serializable

/**
 * One page of a search over a paginated list (PROJECT_RULES §8.4, R-PAGE-8).
 *
 * Legacy message search may ask the server. MLS message search scans authenticated native history,
 * while group-title search scans server membership pages but filters opened titles locally; neither
 * sends a potentially protected query to the server. Results carry a list-order cursor.
 *
 * @property items the matches of the query, in the list's order.
 * @property nextCursor where the next page of the same query starts; `null` when there is nothing
 *   more to ask for.
 * @property hasMore more results may exist on the server or in the next local scan window.
 */
@Serializable
public data class SearchPage<T, C>(
    val items: List<T>,
    val nextCursor: C? = null,
    val hasMore: Boolean = false,
)
