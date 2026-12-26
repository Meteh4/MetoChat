@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.paging

import com.metoly.metochat.core.common.AppResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Runs the "load the next page" requests of one paged list for a ViewModel: one at a time, and
 * after a failure automatic loading pauses ([LoadMoreStatus.Failed]) until [retry]. Pair it with
 * [LoadMoreNearEnd] and [LoadMoreFooter].
 *
 * @param load asks the repository for the next page.
 * @param onFailure reports a failed request (e.g. as a toast).
 */
public class LoadMoreController<E>(
    private val scope: CoroutineScope,
    private val load: suspend () -> AppResult<Unit, E>,
    private val onFailure: suspend (E) -> Unit = {},
) {

    private val _status = MutableStateFlow(LoadMoreStatus.Idle)
    public val status: StateFlow<LoadMoreStatus> = _status.asStateFlow()

    /** Loads the next page unless a request is running or the last one failed. */
    public fun loadMore() {
        if (_status.value != LoadMoreStatus.Idle) return
        start()
    }

    /** Loads the next page after a failure (the footer's retry action). */
    public fun retry() {
        if (_status.value == LoadMoreStatus.Loading) return
        start()
    }

    /**
     * Forgets the last attempt, so a list that is no longer on screen starts clean: a footer's
     * retry from the previous list must not be worn by the next one (ADR 0033). The request on its
     * way, if any, still finishes and reports its own failure.
     */
    public fun reset() {
        _status.value = LoadMoreStatus.Idle
    }

    private fun start() {
        _status.value = LoadMoreStatus.Loading
        scope.launch {
            var failure: AppResult.Failure<E>? = null
            try {
                when (val result = load()) {
                    is AppResult.Failure -> failure = result
                    is AppResult.Success -> Unit
                }
            } finally {
                _status.value = if (failure == null) LoadMoreStatus.Idle else LoadMoreStatus.Failed
            }
            failure?.let { onFailure(it.error) }
        }
    }
}
