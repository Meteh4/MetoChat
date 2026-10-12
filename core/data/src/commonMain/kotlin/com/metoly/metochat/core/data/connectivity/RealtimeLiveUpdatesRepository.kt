package com.metoly.metochat.core.data.connectivity

import com.metoly.metochat.core.domain.connectivity.repository.LiveUpdatesRepository
import com.metoly.metochat.core.network.realtime.RealtimeConnection
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.launch

/**
 * Renews the Realtime socket whenever it is likely dead without knowing it: the app returns after
 * [reconnectAfter] in the background (mobile platforms suspend or cut connections of background
 * apps), or the network comes back. The socket's heartbeat would notice too, but only after up to
 * 30 seconds plus a reconnect delay, during which no message would arrive. Every rejoined channel
 * makes its lists refetch, so nothing sent meanwhile is missed.
 *
 * It also publishes whether the app is on screen: notifications split on it — the OS push covers the
 * background, the in-app banner the foreground (ADR 0013).
 */
internal class RealtimeLiveUpdatesRepository(
    private val connection: RealtimeConnection,
    private val monitor: NetworkMonitor,
    scope: CoroutineScope,
    private val timeSource: TimeSource = TimeSource.Monotonic,
    private val reconnectAfter: Duration = RECONNECT_AFTER_BACKGROUND,
) : LiveUpdatesRepository {

    private val backgroundSince = MutableStateFlow<TimeMark?>(null)

    private val foreground = MutableStateFlow(true)

    override val isAppInForeground: StateFlow<Boolean> = foreground.asStateFlow()

    init {
        scope.launch {
            var wasOnline = monitor.isOnline.value
            monitor.isOnline.collect { online ->
                if (online && !wasOnline) connection.reconnect()
                wasOnline = online
            }
        }
    }

    override fun setAppInForeground(isInForeground: Boolean) {
        foreground.value = isInForeground
        if (!isInForeground) {
            backgroundSince.compareAndSet(expect = null, update = timeSource.markNow())
            return
        }
        val since = backgroundSince.getAndUpdate { null } ?: return
        // Offline, the network's return reconnects.
        if (since.elapsedNow() >= reconnectAfter && monitor.isOnline.value) connection.reconnect()
    }

    private companion object {
        /** Shorter stays (switching apps for a moment, rotating) keep the socket. */
        val RECONNECT_AFTER_BACKGROUND: Duration = 10.seconds
    }
}
