@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.time

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.model.presence.UserPresence
import com.metoly.metochat.core.ui.resources.Res
import com.metoly.metochat.core.ui.resources.ui_presence_last_seen_just_now
import com.metoly.metochat.core.ui.resources.ui_presence_last_seen_minutes_ago
import com.metoly.metochat.core.ui.resources.ui_presence_last_seen_on_date
import com.metoly.metochat.core.ui.resources.ui_presence_last_seen_today_at
import com.metoly.metochat.core.ui.resources.ui_presence_last_seen_yesterday_at
import com.metoly.metochat.core.ui.resources.ui_presence_online
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.datetime.TimeZone
import kotlinx.serialization.Serializable
import org.jetbrains.compose.resources.stringResource

/**
 * Presence and last-seen subtitle ready for display across chat headers and contact info (ADR 0039).
 *
 * All calendar arithmetic and clock-skew clamping happen outside composition in
 * [MetoDateTimeFormatter.presenceStatus] (`PROJECT_RULES.md` §12 `R-PERF-8`), keeping UI models
 * immutable and serializable while resolving localized strings cleanly at render time.
 */
@Immutable
@Serializable
public sealed interface PresenceStatusLabel {

    @Serializable
    public data object Online : PresenceStatusLabel

    @Serializable
    public data object JustNow : PresenceStatusLabel

    @Serializable
    public data class MinutesAgo(val minutes: Int) : PresenceStatusLabel

    @Serializable
    public data class TodayAt(val time: String) : PresenceStatusLabel

    @Serializable
    public data class YesterdayAt(val time: String) : PresenceStatusLabel

    @Serializable
    public data class OnDate(val date: String) : PresenceStatusLabel
}

@Composable
public fun PresenceStatusLabel.asString(): String = when (this) {
    PresenceStatusLabel.Online -> stringResource(Res.string.ui_presence_online)
    PresenceStatusLabel.JustNow -> stringResource(Res.string.ui_presence_last_seen_just_now)
    is PresenceStatusLabel.MinutesAgo -> stringResource(Res.string.ui_presence_last_seen_minutes_ago, minutes)
    is PresenceStatusLabel.TodayAt -> stringResource(Res.string.ui_presence_last_seen_today_at, time)
    is PresenceStatusLabel.YesterdayAt -> stringResource(Res.string.ui_presence_last_seen_yesterday_at, time)
    is PresenceStatusLabel.OnDate -> stringResource(Res.string.ui_presence_last_seen_on_date, date)
}

/**
 * Converts a live [UserPresence] snapshot into a time-updating [PresenceStatusLabel] stream.
 *
 * Emits immediately with zero timer wake-ups while [presence] is online or hidden (`null`
 * `lastSeenAt`), ticks on exact minute boundaries while within the first hour (`JustNow` ->
 * `1m`..`59m` -> `TodayAt`), and checks across the next 48 hours for midnight date rollovers before
 * completing cleanly so `kotlinx.coroutines.test.advanceUntilIdle()` always terminates finitely
 * even when tests pass a fixed [Clock].
 */
public fun presenceStatusFlow(
    presence: UserPresence,
    clock: Clock,
    timeZoneProvider: () -> TimeZone = TimeZone::currentSystemDefault,
): Flow<PresenceStatusLabel?> {
    if (presence.isOnline) return flowOf(PresenceStatusLabel.Online)
    val seenAt = presence.lastSeenAt ?: return flowOf(null)
    return flow {
        val baseNow = clock.now()
        var waited = Duration.ZERO
        while (true) {
            val effectiveNow = maxOf(clock.now(), baseNow + waited)
            val zone = timeZoneProvider()
            emit(
                MetoDateTimeFormatter.presenceStatus(
                    isOnline = false,
                    lastSeenAt = seenAt,
                    now = effectiveNow,
                    timeZone = zone,
                ),
            )
            val elapsed = (effectiveNow - seenAt).coerceAtLeast(Duration.ZERO)
            val wait = when {
                elapsed < 60.minutes -> {
                    val intoMinute = elapsed - elapsed.inWholeMinutes.minutes
                    (1.minutes - intoMinute).coerceAtLeast(1.seconds)
                }
                elapsed < 48.hours -> 1.hours
                else -> break
            }
            delay(wait)
            waited += wait
        }
    }.distinctUntilChanged()
}
