@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.connectivity

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.core.content.getSystemService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn

/**
 * Follows the default network (the one apps use) with `registerDefaultNetworkCallback`
 * (API 24+). Requires `ACCESS_NETWORK_STATE`.
 *
 * Only `NET_CAPABILITY_INTERNET` is required, not `VALIDATED`: validation pings a Google server,
 * which is unreachable on some networks that work fine for Supabase.
 */
internal class AndroidNetworkMonitor(context: Context, scope: CoroutineScope) : NetworkMonitor {

    private val connectivityManager: ConnectivityManager? = context.getSystemService()

    override val isOnline: StateFlow<Boolean> = callbackFlow {
        val manager = connectivityManager
        if (manager == null) {
            // No connectivity service (some test environments): assume online, requests decide.
            trySend(true)
            awaitClose()
            return@callbackFlow
        }
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                trySend(capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))
            }

            override fun onLost(network: Network) {
                trySend(false)
            }

            override fun onUnavailable() {
                trySend(false)
            }
        }
        trySend(manager.currentlyOnline())
        manager.registerDefaultNetworkCallback(callback)
        awaitClose { manager.unregisterNetworkCallback(callback) }
    }
        .conflate()
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, initialValue = connectivityManager?.currentlyOnline() ?: true)

    private fun ConnectivityManager.currentlyOnline(): Boolean {
        val capabilities = activeNetwork?.let(::getNetworkCapabilities) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
