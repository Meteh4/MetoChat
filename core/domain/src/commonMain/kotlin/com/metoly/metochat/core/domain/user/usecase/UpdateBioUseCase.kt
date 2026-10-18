@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.user.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.user.repository.ProfileRepository
import com.metoly.metochat.core.domain.validation.BioValidator
import com.metoly.metochat.core.model.user.ProfileError

/** Saves the signed-in user's bio; an empty text removes it. */
public class UpdateBioUseCase(private val repository: ProfileRepository) {

    public suspend operator fun invoke(bio: String): EmptyResult<ProfileError> {
        BioValidator.validate(bio)?.let { return AppResult.Failure(ProfileError.InvalidBio(it)) }
        return repository.updateBio(BioValidator.normalize(bio))
    }
}
