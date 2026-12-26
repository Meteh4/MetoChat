@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.paging

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.model.paging.PagedList

/** Maps the events of a [KeysetPager] to repository results. */
internal inline fun <T, R, E> PagerEvent<T>.toResult(
    mapError: (Throwable) -> E,
    transform: (T) -> R,
): AppResult<PagedList<R>, E> = when (this) {
    is PagerEvent.Loaded -> AppResult.Success(
        PagedList(items = list.items.map(transform), hasMore = list.hasMore, isLoaded = list.isLoaded),
    )
    is PagerEvent.RefreshFailed -> AppResult.Failure(mapError(error))
}
