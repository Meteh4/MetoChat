package com.metoly.metochat.core.model.notification

import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlinx.serialization.Serializable

/**
 * How long a conversation stays silenced. A duration instead of a timestamp, so the server's clock
 * decides when the mute ends (`docs/adr/0013-notifications.md`).
 */
@Serializable
public enum class MuteDuration(public val duration: Duration?) {
    OneHour(1.hours),
    EightHours(8.hours),
    OneWeek(7.days),

    /** Silenced until it is switched on again; the server stores a far-future instant. */
    Always(null);

    /** The instant the mute ends, or `null` for [Always]. */
    public fun endsAt(now: Instant): Instant? = duration?.let { now + it }

    public companion object {
        /** Stored for [Always]; anything later than a device clock can realistically reach. */
        public val Forever: Instant = Instant.parse("9999-12-31T23:59:59Z")
    }
}
