@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Timing contract of the typing indicator, shared by senders and receivers.
 *
 * A typing client repeats "typing" every [HEARTBEAT] (rate limit, PROJECT_RULES §8.5) and says
 * "stopped" after [IDLE] without keystrokes. Receivers drop a participant [EXPIRY] after their
 * last "typing" signal, so a lost "stopped" signal (app killed, connection lost) self-heals.
 */
public object TypingTimings {
    public val HEARTBEAT: Duration = 3.seconds
    public val IDLE: Duration = 4.seconds
    public val EXPIRY: Duration = 6.seconds
}
