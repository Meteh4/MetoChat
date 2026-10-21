@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.auth.usecase

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.domain.notification.repository.PushRegistrationRepository
import com.metoly.metochat.core.domain.presence.repository.PresenceRepository
import com.metoly.metochat.core.model.auth.AuthError

/**
 * Signs the user out. Presence is disconnected and the push registration of this installation is
 * removed first: the server clears both for the *signed-in* account while the access token still
 * identifies it. Neither cleanup ever blocks signing out on failure.
 */
public class SignOutUseCase(
    private val sessionRepository: SessionRepository,
    private val pushRegistration: PushRegistrationRepository,
    private val presenceRepository: PresenceRepository? = null,
) {
    public suspend operator fun invoke(): EmptyResult<AuthError> {
        presenceRepository?.disconnect()
        pushRegistration.removeCurrentTarget()
        return sessionRepository.signOut()
    }
}
