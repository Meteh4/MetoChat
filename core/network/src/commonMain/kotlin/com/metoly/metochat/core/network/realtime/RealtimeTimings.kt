@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.realtime

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Timing of [RealtimeChannelSupervisor].
 *
 * @property joinTimeout how long a channel may stay not joined while something is still bringing
 *   it back (joining, or the socket reconnecting: supabase-kt waits 7 s between attempts).
 * @property abandonedGrace how long a channel may stay unsubscribed on a connected socket. Nothing
 *   rejoins such a channel, so it is replaced soon.
 * @property leaveTimeout how long leaving waits for the server's reply.
 * @property closeTimeout how long leaving waits for the server's `phx_close` after its reply.
 * @property settleDelay a pause after leaving, so stray replies to the left channel never reach
 *   the next channel of the same topic.
 * @property stableAfter a channel that stayed joined this long resets the retry backoff.
 * @property firstRetryDelay the first delay before replacing a failed channel; doubles per
 *   consecutive failure up to [maxRetryDelay].
 */
internal data class RealtimeTimings(
    val joinTimeout: Duration = 30.seconds,
    val abandonedGrace: Duration = 3.seconds,
    val leaveTimeout: Duration = 5.seconds,
    val closeTimeout: Duration = 1.seconds,
    val settleDelay: Duration = 250.milliseconds,
    val stableAfter: Duration = 60.seconds,
    val firstRetryDelay: Duration = 1.seconds,
    val maxRetryDelay: Duration = 30.seconds,
) {

    /** Delay before the next channel after [failures] consecutive failures (at least 1). */
    fun retryDelay(failures: Int): Duration {
        val doublings = (failures - 1).coerceIn(0, MAX_DOUBLINGS)
        return (firstRetryDelay * (1 shl doublings)).coerceAtMost(maxRetryDelay)
    }

    private companion object {
        const val MAX_DOUBLINGS = 10
    }
}
