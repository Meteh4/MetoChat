@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.platform

import kotlin.math.abs
import kotlin.math.roundToLong

/** The location on openstreetmap.org: works everywhere a browser does. */
internal fun openStreetMapUrl(latitude: Double, longitude: Double): String {
    val lat = coordinate(latitude)
    val lon = coordinate(longitude)
    return "https://www.openstreetmap.org/?mlat=$lat&mlon=$lon#map=$WEB_MAP_ZOOM/$lat/$lon"
}

/** The pair as people read and paste it: "41.286700, 36.330000" — the same text that is copied. */
internal fun displayCoordinates(latitude: Double, longitude: Double): String =
    "${coordinate(latitude)}, ${coordinate(longitude)}"

/** Six decimals (about 10 cm), never in exponent notation ("1.0E-5"), which map apps reject. */
internal fun coordinate(value: Double): String {
    val micro = (value * MICRO).roundToLong()
    val sign = if (micro < 0) "-" else ""
    val absolute = abs(micro)
    return "$sign${absolute / MICRO_LONG}.${(absolute % MICRO_LONG).toString().padStart(MICRO_DIGITS, '0')}"
}

/** RFC 3986 percent-encoding of [value] (UTF-8), for query parameters. */
internal fun percentEncode(value: String): String = buildString {
    value.encodeToByteArray().forEach { byte ->
        val code = byte.toInt() and BYTE_MASK
        val char = code.toChar()
        if (char.isLetterOrDigit() && code < ASCII_LIMIT || char in UNRESERVED) {
            append(char)
        } else {
            append('%')
            append(HEX[code shr NIBBLE_BITS])
            append(HEX[code and NIBBLE_MASK])
        }
    }
}

private const val WEB_MAP_ZOOM = 16
private const val MICRO = 1_000_000.0
private const val MICRO_LONG = 1_000_000L
private const val MICRO_DIGITS = 6
private const val BYTE_MASK = 0xFF
private const val ASCII_LIMIT = 0x80
private const val NIBBLE_BITS = 4
private const val NIBBLE_MASK = 0x0F
private const val HEX = "0123456789ABCDEF"
private const val UNRESERVED = "-._~"
