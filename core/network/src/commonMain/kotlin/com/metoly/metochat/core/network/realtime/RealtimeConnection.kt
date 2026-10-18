@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.realtime

/** The Realtime socket that carries every live update of the app. */
public interface RealtimeConnection {

    /**
     * Drops the socket and joins every held channel again on a new one. For moments when the
     * socket is likely dead without knowing it yet (the app returns from the background, the
     * network comes back): waiting for the heartbeat to notice can take more than 30 seconds.
     * Every rejoin makes the channels' users refetch, so nothing missed meanwhile is lost.
     */
    public fun reconnect()
}
