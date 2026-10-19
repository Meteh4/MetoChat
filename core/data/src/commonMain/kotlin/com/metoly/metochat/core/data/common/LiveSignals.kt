@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.common

import co.touchlab.kermit.Logger
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.retryWhen

/**
 * Keeps listening to Realtime change signals after a failure (with [retryDelay] backoff) instead
 * of ending: an ended signal flow would silently stop every live update of the screen. Every new
 * subscription signals at once when joined, so the caller refetches what it missed.
 */
internal fun Flow<Unit>.keepListening(log: Logger, description: String): Flow<Unit> =
    retryWhen { error, attempt ->
        val wait = retryDelay(attempt.toInt())
        log.w(error) { "Live updates of $description failed; listening again in $wait" }
        delay(wait)
        true
    }
