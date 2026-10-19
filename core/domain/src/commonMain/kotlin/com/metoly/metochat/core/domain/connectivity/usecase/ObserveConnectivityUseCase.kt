@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.connectivity.usecase

import com.metoly.metochat.core.domain.connectivity.repository.ConnectivityRepository
import kotlinx.coroutines.flow.Flow

/** `true` while online; drives the "Waiting for network…" indicators. */
public class ObserveConnectivityUseCase(private val repository: ConnectivityRepository) {
    public operator fun invoke(): Flow<Boolean> = repository.observeIsOnline()
}
