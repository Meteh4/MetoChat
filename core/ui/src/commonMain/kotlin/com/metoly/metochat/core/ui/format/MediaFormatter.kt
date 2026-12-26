@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.format

import kotlin.math.roundToLong

/** Locale-independent formatting of media facts (durations, file sizes). */
public object MediaFormatter {

    /** `0:07`, `12:34`, `1:02:03`. Negative values count as zero. */
    public fun duration(millis: Long): String {
        val totalSeconds = millis.coerceAtLeast(0) / MILLIS_PER_SECOND
        val hours = totalSeconds / SECONDS_PER_HOUR
        val minutes = (totalSeconds % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE
        val seconds = totalSeconds % SECONDS_PER_MINUTE
        val secondsText = seconds.toString().padStart(2, '0')
        return if (hours > 0) "$hours:${minutes.toString().padStart(2, '0')}:$secondsText" else "$minutes:$secondsText"
    }

    /** `0:04.2`, `12:34.8`, `1:02:03.5` (tenth-of-a-second precision). Negative values count as zero. */
    public fun preciseDuration(millis: Long): String {
        val clamped = millis.coerceAtLeast(0L)
        val tenths = (clamped % MILLIS_PER_SECOND) / MILLIS_PER_TENTH
        return "${duration(clamped)}.$tenths"
    }

    /** `512 B`, `12 KB`, `3.4 MB`, `1.2 GB` (1 KB = 1024 B, one decimal below 10). */
    public fun fileSize(bytes: Long): String {
        if (bytes < KILO) return "${bytes.coerceAtLeast(0)} B"
        var value = bytes.toDouble()
        var unit = 0
        while (value >= KILO && unit < UNITS.lastIndex) {
            value /= KILO
            unit++
        }
        val text = if (value < 10) {
            val tenths = (value * 10).roundToLong()
            "${tenths / 10}.${tenths % 10}"
        } else {
            value.roundToLong().toString()
        }
        return "$text ${UNITS[unit]}"
    }

    private const val MILLIS_PER_TENTH = 100L
    private const val MILLIS_PER_SECOND = 1000L
    private const val SECONDS_PER_MINUTE = 60L
    private const val SECONDS_PER_HOUR = 3600L
    private const val KILO = 1024.0
    private val UNITS = listOf("B", "KB", "MB", "GB", "TB")
}
