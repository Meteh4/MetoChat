@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.connectivity

import com.metoly.metochat.core.domain.connectivity.repository.ConnectivityRepository
import kotlinx.coroutines.flow.Flow

internal class NetworkConnectivityRepository(private val monitor: NetworkMonitor) : ConnectivityRepository {

    override fun observeIsOnline(): Flow<Boolean> = monitor.isOnline
}
