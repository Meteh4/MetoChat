@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.local

import kotlin.time.Instant

/**
 * The database stores instants as microseconds since the epoch: Postgres `timestamptz` has
 * microsecond precision, so keys built from them compare exactly like on the server (keyset
 * cursors, PROJECT_RULES §8.4).
 */
internal fun Instant.toEpochMicros(): Long = epochSeconds * MICROS_PER_SECOND + nanosecondsOfSecond / NANOS_PER_MICRO

internal fun instantOfEpochMicros(micros: Long): Instant = Instant.fromEpochSeconds(
    epochSeconds = micros.floorDiv(MICROS_PER_SECOND),
    nanosecondAdjustment = micros.mod(MICROS_PER_SECOND) * NANOS_PER_MICRO,
)

private const val MICROS_PER_SECOND = 1_000_000L
private const val NANOS_PER_MICRO = 1_000L
