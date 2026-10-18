@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.auth.usecase

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.domain.notification.repository.PushRegistrationRepository
import com.metoly.metochat.core.model.auth.AuthError

/**
 * Signs the user out. The push registration of this installation is removed first: the server
 * deletes it for the *signed-in* account, and after the sign-out it would no longer know whose
 * registration to delete (the next account on this device must not be pushed the first one's
 * messages). A failure there never blocks the sign-out.
 */
public class SignOutUseCase(
    private val sessionRepository: SessionRepository,
    private val pushRegistration: PushRegistrationRepository,
) {
    public suspend operator fun invoke(): EmptyResult<AuthError> {
        pushRegistration.removeCurrentTarget()
        return sessionRepository.signOut()
    }
}
