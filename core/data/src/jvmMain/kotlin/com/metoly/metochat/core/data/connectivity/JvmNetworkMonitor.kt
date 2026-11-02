@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.connectivity

import java.net.NetworkInterface
import java.net.SocketException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn

/**
 * The JDK has no connectivity callbacks, so desktop polls its network interfaces: online while a
 * non-loopback interface is up and has an address. Virtual/VPN adapters count too: a working
 * Supabase connection may use only one of those. This is a hint, not a request-level verdict.
 * Cheap (no traffic), checked every few seconds.
 */
internal class JvmNetworkMonitor(scope: CoroutineScope) : NetworkMonitor {

    override val isOnline: StateFlow<Boolean> = flow {
        while (true) {
            emit(hasActiveInterface())
            delay(POLL_INTERVAL)
        }
    }
        .flowOn(Dispatchers.IO)
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, initialValue = true)

    private fun hasActiveInterface(): Boolean = try {
        NetworkInterface.getNetworkInterfaces()?.asSequence().orEmpty().any { networkInterface ->
            networkInterface.isUp &&
                !networkInterface.isLoopback &&
                networkInterface.inetAddresses.hasMoreElements()
        }
    } catch (_: SocketException) {
        // Unknown: let requests decide.
        true
    }

    private companion object {
        val POLL_INTERVAL: Duration = 3.seconds
    }
}
