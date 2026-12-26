@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.connectivity.repository

import kotlinx.coroutines.flow.Flow

/** Whether the device can reach the internet. */
public interface ConnectivityRepository {

    /**
     * `true` while the device has a network connection that can reach the internet (as reported
     * by the platform). Emits the current value at once and then every change.
     */
    public fun observeIsOnline(): Flow<Boolean>
}
