@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.user.usecase

import com.metoly.metochat.core.domain.user.repository.DeviceSessionRepository
import com.metoly.metochat.core.model.user.DeviceSession
import kotlinx.coroutines.flow.StateFlow

/** The account's signed-in devices, as the last server answer left them (ADR 0038). */
public class ObserveDeviceSessionsUseCase(
    private val repository: DeviceSessionRepository,
) {
    public operator fun invoke(): StateFlow<List<DeviceSession>?> = repository.sessions
}
