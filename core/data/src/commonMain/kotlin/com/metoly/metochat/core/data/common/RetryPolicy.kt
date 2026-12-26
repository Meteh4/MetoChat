@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.common

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private val FIRST_RETRY_DELAY: Duration = 2.seconds
private val MAX_RETRY_DELAY: Duration = 30.seconds
private const val MAX_DOUBLINGS = 4

/** Exponential backoff for background retries: 2 s, 4 s, 8 s, 16 s, then every 30 s. */
internal fun retryDelay(attempt: Int): Duration =
    (FIRST_RETRY_DELAY * (1 shl attempt.coerceIn(0, MAX_DOUBLINGS))).coerceAtMost(MAX_RETRY_DELAY)
