@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.format

import kotlin.test.Test
import kotlin.test.assertEquals

class MediaFormatterTest {

    @Test
    fun durationsUseMinutesAndSeconds() {
        assertEquals("0:00", MediaFormatter.duration(0))
        assertEquals("0:07", MediaFormatter.duration(7_999))
        assertEquals("12:34", MediaFormatter.duration((12 * 60 + 34) * 1_000L))
    }

    @Test
    fun longDurationsShowHours() {
        assertEquals("1:02:03", MediaFormatter.duration((3_600 + 2 * 60 + 3) * 1_000L))
    }

    @Test
    fun negativeDurationIsZero() {
        assertEquals("0:00", MediaFormatter.duration(-5_000))
    }

    @Test
    fun preciseDurationsIncludeTenthOfASecond() {
        assertEquals("0:00.0", MediaFormatter.preciseDuration(0))
        assertEquals("0:04.2", MediaFormatter.preciseDuration(4_260))
        assertEquals("1:02:03.9", MediaFormatter.preciseDuration(3_723_950))
        assertEquals("0:00.0", MediaFormatter.preciseDuration(-400))
    }

    @Test
    fun fileSizesUseBinaryUnits() {
        assertEquals("0 B", MediaFormatter.fileSize(-1))
        assertEquals("512 B", MediaFormatter.fileSize(512))
        assertEquals("1.0 KB", MediaFormatter.fileSize(1_024))
        assertEquals("12 KB", MediaFormatter.fileSize(12 * 1_024))
        assertEquals("1.5 MB", MediaFormatter.fileSize(1_572_864))
        assertEquals("50 MB", MediaFormatter.fileSize(50L * 1_024 * 1_024))
        assertEquals("1.2 GB", MediaFormatter.fileSize(1_288_490_189))
    }
}
