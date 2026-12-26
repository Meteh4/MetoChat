@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.user.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.user.repository.ProfileRepository
import com.metoly.metochat.core.domain.validation.PersonNameValidator
import com.metoly.metochat.core.domain.validation.UsernameValidator
import com.metoly.metochat.core.model.user.ProfileDetails
import com.metoly.metochat.core.model.user.ProfileError

/**
 * Saves the first name, last name and username of the signed-in user. The fields are validated
 * on the device first, in field order, so the first invalid field is the one reported; what the
 * server refuses afterward (a taken username) comes back as [ProfileError.UsernameTaken].
 */
public class UpdateProfileDetailsUseCase(private val repository: ProfileRepository) {

    public suspend operator fun invoke(firstName: String, lastName: String, username: String): EmptyResult<ProfileError> {
        PersonNameValidator.validateFirstName(firstName)?.let { return AppResult.Failure(ProfileError.InvalidFirstName(it)) }
        PersonNameValidator.validateLastName(lastName)?.let { return AppResult.Failure(ProfileError.InvalidLastName(it)) }
        UsernameValidator.validate(username)?.let { return AppResult.Failure(ProfileError.InvalidUsername(it)) }

        return repository.updateDetails(
            ProfileDetails(
                firstName = PersonNameValidator.normalize(firstName),
                lastName = PersonNameValidator.normalize(lastName).ifEmpty { null },
                username = UsernameValidator.normalize(username),
            ),
        )
    }
}
