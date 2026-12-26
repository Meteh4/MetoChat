@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.user.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.user.repository.ProfileRepository
import com.metoly.metochat.core.domain.validation.UsernameValidator
import com.metoly.metochat.core.model.user.ProfileError
import com.metoly.metochat.core.model.user.UsernameAvailability

/**
 * Tells, while the user types, whether a username can still be chosen. A malformed username is
 * reported as [ProfileError.InvalidUsername] without asking the server.
 */
public class CheckUsernameAvailabilityUseCase(private val repository: ProfileRepository) {

    public suspend operator fun invoke(username: String): AppResult<UsernameAvailability, ProfileError> {
        UsernameValidator.validate(username)?.let { return AppResult.Failure(ProfileError.InvalidUsername(it)) }
        return repository.checkUsernameAvailability(UsernameValidator.normalize(username))
    }
}
