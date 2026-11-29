@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.common.suspendRunCatching

/**
 * A failed UI incident write must not suppress an authenticated divergence or prevent the separate
 * fork-verdict write from being attempted. Cancellation still propagates; this is not durable storage
 * or a guarantee that the verdict write succeeds.
 */
internal suspend fun recordForkIncidentSafely(write: suspend () -> Boolean): Boolean =
    suspendRunCatching { write() }.getOrDefault(false)
