@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.time

import com.metoly.metochat.core.model.presence.UserPresence
import com.metoly.metochat.core.model.user.UserId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

@OptIn(ExperimentalCoroutinesApi::class)
class MetoDateTimeFormatterTest {

    private val utc = TimeZone.UTC
    private val today = LocalDate(2026, 10, 8) // A Thursday.

    private fun at(iso: String): Instant = Instant.parse(iso)

    @Test
    fun timeUsesTheTwentyFourHourClock() {
        assertEquals("09:05", MetoDateTimeFormatter.time(at("2026-10-08T09:05:59Z"), utc))
        assertEquals("21:30", MetoDateTimeFormatter.time(at("2026-10-08T21:30:00Z"), utc))
    }

    @Test
    fun timeFollowsTheTimeZone() {
        assertEquals("03:00", MetoDateTimeFormatter.time(at("2026-10-08T00:00:00Z"), TimeZone.of("Europe/Istanbul")))
    }

    @Test
    fun dayHeadings() {
        assertEquals(DateLabel.Today, MetoDateTimeFormatter.dayHeading(today, today))
        assertEquals(DateLabel.Yesterday, MetoDateTimeFormatter.dayHeading(LocalDate(2026, 10, 7), today))
        assertEquals(DateLabel.Text("Monday, 5 October"), MetoDateTimeFormatter.dayHeading(LocalDate(2026, 10, 5), today))
        assertEquals(DateLabel.Text("31 December 2025"), MetoDateTimeFormatter.dayHeading(LocalDate(2025, 12, 31), today))
    }

    @Test
    fun messageDays() {
        assertEquals(DateLabel.Today, MetoDateTimeFormatter.messageDay(today, today))
        assertEquals(DateLabel.Yesterday, MetoDateTimeFormatter.messageDay(LocalDate(2026, 10, 7), today))
        assertEquals(DateLabel.Text("3 October"), MetoDateTimeFormatter.messageDay(LocalDate(2026, 10, 3), today))
        assertEquals(DateLabel.Text("31 December 2025"), MetoDateTimeFormatter.messageDay(LocalDate(2025, 12, 31), today))
    }

    @Test
    fun listTimestamps() {
        assertEquals(DateLabel.Text("14:05"), MetoDateTimeFormatter.listTimestamp(at("2026-10-08T14:05:00Z"), utc, today))
        assertEquals(DateLabel.Text("14:05"), MetoDateTimeFormatter.listTimestamp(at("2026-10-08T14:05:00Z"), utc, today))
        assertEquals(DateLabel.Yesterday, MetoDateTimeFormatter.listTimestamp(at("2026-10-07T23:59:00Z"), utc, today))
        assertEquals(DateLabel.Text("Fri"), MetoDateTimeFormatter.listTimestamp(at("2026-10-02T10:00:00Z"), utc, today))
        assertEquals(DateLabel.Text("1 Oct"), MetoDateTimeFormatter.listTimestamp(at("2026-10-01T10:00:00Z"), utc, today))
        assertEquals(DateLabel.Text("3 Mar 2025"), MetoDateTimeFormatter.listTimestamp(at("2025-03-03T10:00:00Z"), utc, today))
    }

    @Test
    fun clockSkewIntoTheFutureCountsAsToday() {
        assertEquals(DateLabel.Text("00:01"), MetoDateTimeFormatter.listTimestamp(at("2026-10-09T00:01:00Z"), utc, today))
    }

    @Test
    fun presenceStatusBucketsCoverOnlineHiddenSubHourTodayYesterdayAndDates() {
        val now = at("2026-10-21T15:30:00Z")

        assertEquals(
            PresenceStatusLabel.Online,
            MetoDateTimeFormatter.presenceStatus(isOnline = true, lastSeenAt = null, now = now, timeZone = utc),
        )
        assertNull(
            MetoDateTimeFormatter.presenceStatus(isOnline = false, lastSeenAt = null, now = now, timeZone = utc),
        )
        assertEquals(
            PresenceStatusLabel.JustNow,
            MetoDateTimeFormatter.presenceStatus(
                isOnline = false,
                lastSeenAt = at("2026-10-21T15:29:01Z"),
                now = now,
                timeZone = utc,
            ),
        )
        assertEquals(
            PresenceStatusLabel.JustNow,
            MetoDateTimeFormatter.presenceStatus(
                isOnline = false,
                lastSeenAt = at("2026-10-21T15:35:00Z"), // Future clock skew clamps cleanly to JustNow.
                now = now,
                timeZone = utc,
            ),
        )
        assertEquals(
            PresenceStatusLabel.MinutesAgo(1),
            MetoDateTimeFormatter.presenceStatus(
                isOnline = false,
                lastSeenAt = at("2026-10-21T15:29:00Z"),
                now = now,
                timeZone = utc,
            ),
        )
        assertEquals(
            PresenceStatusLabel.MinutesAgo(59),
            MetoDateTimeFormatter.presenceStatus(
                isOnline = false,
                lastSeenAt = at("2026-10-21T14:31:00Z"),
                now = now,
                timeZone = utc,
            ),
        )
        assertEquals(
            PresenceStatusLabel.TodayAt("14:30"),
            MetoDateTimeFormatter.presenceStatus(
                isOnline = false,
                lastSeenAt = at("2026-10-21T14:30:00Z"),
                now = now,
                timeZone = utc,
            ),
        )
        assertEquals(
            PresenceStatusLabel.YesterdayAt("22:15"),
            MetoDateTimeFormatter.presenceStatus(
                isOnline = false,
                lastSeenAt = at("2026-10-20T22:15:00Z"),
                now = now,
                timeZone = utc,
            ),
        )
        assertEquals(
            PresenceStatusLabel.OnDate("18 Oct"),
            MetoDateTimeFormatter.presenceStatus(
                isOnline = false,
                lastSeenAt = at("2026-10-18T11:00:00Z"),
                now = now,
                timeZone = utc,
            ),
        )
        assertEquals(
            PresenceStatusLabel.OnDate("31 Dec 2025"),
            MetoDateTimeFormatter.presenceStatus(
                isOnline = false,
                lastSeenAt = at("2025-12-31T23:55:00Z"),
                now = now,
                timeZone = utc,
            ),
        )
    }

    @Test
    fun presenceStatusFlowTicksAcrossMinuteBoundariesAndTerminatesCleanly() = runTest {
        val seenAt = at("2026-10-21T15:00:00Z")
        var current = at("2026-10-21T15:00:30Z")
        val mutableClock = object : Clock {
            override fun now(): Instant = current
        }

        val collected = mutableListOf<PresenceStatusLabel?>()
        val job = backgroundScope.launch {
            presenceStatusFlow(
                presence = UserPresence(userId = UserId("peer"), isOnline = false, lastSeenAt = seenAt),
                clock = mutableClock,
                timeZoneProvider = { utc },
            ).collect { collected += it }
        }

        runCurrent()
        assertEquals(listOf<PresenceStatusLabel?>(PresenceStatusLabel.JustNow), collected)

        current = seenAt + 60.seconds
        advanceTimeBy(30_000L)
        runCurrent()
        assertEquals(
            listOf<PresenceStatusLabel?>(PresenceStatusLabel.JustNow, PresenceStatusLabel.MinutesAgo(1)),
            collected,
        )

        current = seenAt + 60.minutes
        advanceUntilIdle()
        assertEquals(
            listOf<PresenceStatusLabel?>(
                PresenceStatusLabel.JustNow,
                PresenceStatusLabel.MinutesAgo(1),
                PresenceStatusLabel.TodayAt("15:00"),
                PresenceStatusLabel.YesterdayAt("15:00"),
                PresenceStatusLabel.OnDate("21 Oct"),
            ),
            collected,
        )
        job.cancel()
    }
}
