@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.common

import kotlin.coroutines.cancellation.CancellationException

/**
 * Like [runCatching] but safe for coroutines: [CancellationException] is always rethrown
 * so structured concurrency keeps working.
 */
public inline fun <T> suspendRunCatching(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (throwable: Throwable) {
        Result.failure(throwable)
    }
