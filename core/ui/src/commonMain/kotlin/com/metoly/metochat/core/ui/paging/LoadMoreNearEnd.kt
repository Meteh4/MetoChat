@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.paging

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState

/** Rows before the end of the list at which the next page is requested. */
public const val LOAD_MORE_THRESHOLD: Int = 10

/**
 * Requests the next page when the last visible row of [listState] gets within [threshold] rows of
 * the end of the list (the top of a `reverseLayout` list). Works for any lazy list.
 *
 * Re-evaluated after every load, so a short page keeps loading until the screen is full; reading
 * the scroll position through `derivedStateOf` recomposes only when "near the end" flips, not on
 * every scrolled pixel (R-PERF).
 */
@Composable
public fun LoadMoreNearEnd(
    listState: LazyListState,
    canLoadMore: Boolean,
    status: LoadMoreStatus,
    onLoadMore: () -> Unit,
    threshold: Int = LOAD_MORE_THRESHOLD,
) {
    val currentOnLoadMore by rememberUpdatedState(onLoadMore)
    val isNearEnd by remember(listState, threshold) {
        derivedStateOf {
            val layout = listState.layoutInfo
            val lastVisible = layout.visibleItemsInfo.lastOrNull()?.index ?: return@derivedStateOf false
            lastVisible >= layout.totalItemsCount - 1 - threshold
        }
    }
    LaunchedEffect(isNearEnd, canLoadMore, status) {
        if (isNearEnd && canLoadMore && status == LoadMoreStatus.Idle) currentOnLoadMore()
    }
}
