@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.time

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.format
import kotlinx.datetime.format.DayOfWeekNames
import kotlinx.datetime.format.MonthNames
import kotlinx.datetime.format.Padding
import kotlinx.datetime.format.char
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime

/**
 * Date and time texts of the chat screens. Pure functions of their inputs: callers pass the time
 * zone and "today", which keeps them testable and lets a whole list share one clock reading.
 */
public object MetoDateTimeFormatter {

    private const val DAYS_IN_WEEK = 7

    private val clockTime = LocalTime.Format {
        hour()
        char(':')
        minute()
    }

    private val weekdayShort = LocalDate.Format { dayOfWeek(DayOfWeekNames.ENGLISH_ABBREVIATED) }

    private val monthYearFull = LocalDate.Format {
        monthName(MonthNames.ENGLISH_FULL)
        char(' ')
        year()
    }

    private val dayMonthShort = LocalDate.Format {
        day(padding = Padding.NONE)
        char(' ')
        monthName(MonthNames.ENGLISH_ABBREVIATED)
    }

    private val dayMonthYearShort = LocalDate.Format {
        day(padding = Padding.NONE)
        char(' ')
        monthName(MonthNames.ENGLISH_ABBREVIATED)
        char(' ')
        year()
    }

    private val weekdayDayMonth = LocalDate.Format {
        dayOfWeek(DayOfWeekNames.ENGLISH_FULL)
        char(',')
        char(' ')
        day(padding = Padding.NONE)
        char(' ')
        monthName(MonthNames.ENGLISH_FULL)
    }

    private val dayMonth = LocalDate.Format {
        day(padding = Padding.NONE)
        char(' ')
        monthName(MonthNames.ENGLISH_FULL)
    }

    private val dayMonthYear = LocalDate.Format {
        day(padding = Padding.NONE)
        char(' ')
        monthName(MonthNames.ENGLISH_FULL)
        char(' ')
        year()
    }

    /** The calendar day of [instant] in [timeZone]. */
    public fun localDate(instant: Instant, timeZone: TimeZone): LocalDate = instant.toLocalDateTime(timeZone).date

    /** "14:05" (24-hour clock). */
    /** The month a date falls in, as a gallery's section heading: "October 2026". */
    public fun monthYear(date: LocalDate): String = date.format(monthYearFull)

    public fun time(instant: Instant, timeZone: TimeZone): String = instant.toLocalDateTime(timeZone).time.format(clockTime)

    /** Full date and 24-hour time in [timeZone]: "21 Oct 2026, 14:05". */
    public fun dateTime(
        instant: Instant,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
    ): String {
        val local = instant.toLocalDateTime(timeZone)
        return "${local.date.format(dayMonthYearShort)}, ${local.time.format(clockTime)}"
    }

    /**
     * Heading of a day in a conversation: Today, Yesterday, "Monday, 5 October" this year,
     * "5 October 2025" before.
     */
    public fun dayHeading(date: LocalDate, today: LocalDate): DateLabel = when {
        date == today -> DateLabel.Today
        date == today.minus(1, DateTimeUnit.DAY) -> DateLabel.Yesterday
        date.year == today.year -> DateLabel.Text(date.format(weekdayDayMonth))
        else -> DateLabel.Text(date.format(dayMonthYear))
    }

    /**
     * The day of a single message, e.g. above a photo in the media viewer: Today, Yesterday,
     * "3 October" this year, "3 October 2025" before.
     */
    public fun messageDay(date: LocalDate, today: LocalDate): DateLabel = when {
        date == today -> DateLabel.Today
        date == today.minus(1, DateTimeUnit.DAY) -> DateLabel.Yesterday
        date.year == today.year -> DateLabel.Text(date.format(dayMonth))
        else -> DateLabel.Text(date.format(dayMonthYear))
    }

    /**
     * Compact timestamp of the chat list: "14:05" today, Yesterday, the weekday within the last
     * week, "5 Oct" this year, "5 Oct 2025" before.
     */
    public fun listTimestamp(instant: Instant, timeZone: TimeZone, today: LocalDate): DateLabel {
        val date = localDate(instant, timeZone)
        val daysAgo = date.daysUntil(today)
        return when {
            daysAgo <= 0 -> DateLabel.Text(time(instant, timeZone))
            daysAgo == 1 -> DateLabel.Yesterday
            daysAgo < DAYS_IN_WEEK -> DateLabel.Text(date.format(weekdayShort))
            date.year == today.year -> DateLabel.Text(date.format(dayMonthShort))
            else -> DateLabel.Text(date.format(dayMonthYearShort))
        }
    }

    /**
     * Presence subtitle for a peer in chat headers and contact info (ADR 0039).
     *
     * Clamps server clock skew (`lastSeenAt > now`) to [Duration.ZERO] so devices whose clock lags
     * server time render [PresenceStatusLabel.JustNow] rather than a negative minute count. Returns
     * `null` when offline without a visible timestamp (hidden by privacy, reciprocal `nobody`,
     * blocked, or never connected).
     */
    public fun presenceStatus(
        isOnline: Boolean,
        lastSeenAt: Instant?,
        now: Instant,
        timeZone: TimeZone,
    ): PresenceStatusLabel? {
        if (isOnline) return PresenceStatusLabel.Online
        val seenAt = lastSeenAt ?: return null
        val elapsed = (now - seenAt).coerceAtLeast(Duration.ZERO)
        if (elapsed < 1.minutes) return PresenceStatusLabel.JustNow
        if (elapsed < 60.minutes) return PresenceStatusLabel.MinutesAgo(elapsed.inWholeMinutes.toInt())

        val today = localDate(now, timeZone)
        val seenDate = localDate(seenAt, timeZone)
        val daysAgo = seenDate.daysUntil(today)
        return when {
            daysAgo <= 0 -> PresenceStatusLabel.TodayAt(time(seenAt, timeZone))
            daysAgo == 1 -> PresenceStatusLabel.YesterdayAt(time(seenAt, timeZone))
            seenDate.year == today.year -> PresenceStatusLabel.OnDate(seenDate.format(dayMonthShort))
            else -> PresenceStatusLabel.OnDate(seenDate.format(dayMonthYearShort))
        }
    }
}
