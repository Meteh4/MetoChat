@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.connectivity

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

/**
 * Whether the device has a network connection that can reach the internet, as reported by the
 * platform (Android `ConnectivityManager`, Apple `Network.framework`, the JVM's network
 * interfaces).
 *
 * It is a hint, not a guarantee: requests can still fail while "online" (captive portals, a dead
 * server), so callers keep handling network errors. Offline, background work pauses instead of
 * retrying in vain, and resumes the moment the connection returns.
 */
internal interface NetworkMonitor {

    /** The current state; starts with the platform's answer at creation time. */
    val isOnline: StateFlow<Boolean>
}

/** Suspends until the device is online. Returns at once when it already is. */
internal suspend fun NetworkMonitor.awaitOnline() {
    isOnline.first { it }
}
