package com.metoly.metochat.core.network.giphy

import kotlin.time.Clock
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * A conservative per-process budget for beta GIPHY API/analytics calls. CDN rendition downloads are
 * not API requests and do not consume this budget. Keep ten calls of headroom below GIPHY's
 * 100-requests/hour beta ceiling for retries or other integrations using the same target key.
 */
internal class GiphyRequestBudget(
    private val clock: Clock = Clock.System,
    private val maxRequests: Int = LOCAL_BETA_REQUEST_LIMIT,
    private val windowMillis: Long = ONE_HOUR_MILLIS,
) {
    private val mutex = Mutex()
    private val requestTimes = ArrayDeque<Long>()

    suspend fun tryAcquire(): Boolean = mutex.withLock {
        val now = clock.now().toEpochMilliseconds()
        while (requestTimes.firstOrNull()?.let { now - it >= windowMillis } == true) {
            requestTimes.removeFirst()
        }
        if (requestTimes.size >= maxRequests) {
            false
        } else {
            requestTimes.addLast(now)
            true
        }
    }

    private companion object {
        const val LOCAL_BETA_REQUEST_LIMIT = 90
        const val ONE_HOUR_MILLIS = 60L * 60L * 1_000L
    }
}
