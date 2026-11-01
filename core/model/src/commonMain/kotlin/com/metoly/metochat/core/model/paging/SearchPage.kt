@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.paging

import kotlinx.serialization.Serializable

/**
 * One page of a search over a paginated list (PROJECT_RULES §8.4, R-PAGE-8).
 *
 * Legacy plaintext search asks the server because the device holds only the pages it has shown.
 * MLS search scans authenticated native history locally and never sends the query to the server.
 * Either way, the answer is ordered like the list and carries a cursor for continued scanning.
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
