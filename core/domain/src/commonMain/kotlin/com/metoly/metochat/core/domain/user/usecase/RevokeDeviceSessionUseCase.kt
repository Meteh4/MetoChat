@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.user.usecase

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.user.repository.DeviceSessionRepository
import com.metoly.metochat.core.model.user.DeviceSessionError

/**
 * Signs one device out (ADR 0038).
 *
 * The screen never offers this for the current device (the Profile tab's Log out does that), and
 * the caller does not say whether the target is this device: only the server knows which GoTrue
 * session the access token belongs to. Ending this device's own session is therefore detected by
 * the follow-up list in the repository, which answers `MC028` and clears the local session (the
 * device database follows through `SessionLocalDataOwner`, R-OFF-6). Revoking another device
 * leaves this one signed in.
 */
public class RevokeDeviceSessionUseCase(
    private val repository: DeviceSessionRepository,
) {
    public suspend operator fun invoke(deviceSessionId: String): EmptyResult<DeviceSessionError> =
        repository.revoke(deviceSessionId)
}
