@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.time

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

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
        assertEquals(DateLabel.Yesterday, MetoDateTimeFormatter.listTimestamp(at("2026-10-07T23:59:00Z"), utc, today))
        assertEquals(DateLabel.Text("Fri"), MetoDateTimeFormatter.listTimestamp(at("2026-10-02T10:00:00Z"), utc, today))
        assertEquals(DateLabel.Text("1 Oct"), MetoDateTimeFormatter.listTimestamp(at("2026-10-01T10:00:00Z"), utc, today))
        assertEquals(DateLabel.Text("3 Mar 2025"), MetoDateTimeFormatter.listTimestamp(at("2025-03-03T10:00:00Z"), utc, today))
    }

    @Test
    fun clockSkewIntoTheFutureCountsAsToday() {
        assertEquals(DateLabel.Text("00:01"), MetoDateTimeFormatter.listTimestamp(at("2026-10-09T00:01:00Z"), utc, today))
    }
}
