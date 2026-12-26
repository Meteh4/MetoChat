@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.user.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.user.repository.DeviceSessionRepository
import com.metoly.metochat.core.model.user.DeviceSessionError

/**
 * Signs every other device out at once (ADR 0038): the one-tap answer to a lost or stolen phone.
 * Returns how many sessions the server ended, which can differ from the rows the user saw — the
 * screen reports it as an outcome ("3 devices were signed out"), not as a list count.
 */
public class RevokeOtherDeviceSessionsUseCase(
    private val repository: DeviceSessionRepository,
) {
    public suspend operator fun invoke(): AppResult<Int, DeviceSessionError> = repository.revokeOthers()
}
