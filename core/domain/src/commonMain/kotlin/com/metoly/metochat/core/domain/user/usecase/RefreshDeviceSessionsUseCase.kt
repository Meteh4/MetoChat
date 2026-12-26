@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.user.usecase

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.user.repository.DeviceSessionRepository
import com.metoly.metochat.core.model.user.DeviceSessionError

/** Asks the server for the signed-in devices again (ADR 0038). */
public class RefreshDeviceSessionsUseCase(
    private val repository: DeviceSessionRepository,
) {
    public suspend operator fun invoke(): EmptyResult<DeviceSessionError> = repository.refresh()
}
