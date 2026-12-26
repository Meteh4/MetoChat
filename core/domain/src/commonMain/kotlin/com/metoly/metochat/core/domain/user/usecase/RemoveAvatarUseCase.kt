@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.user.usecase

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.user.repository.ProfileRepository
import com.metoly.metochat.core.model.user.ProfileError

/** Removes the signed-in user's profile photo. */
public class RemoveAvatarUseCase(private val repository: ProfileRepository) {

    public suspend operator fun invoke(): EmptyResult<ProfileError> = repository.removeAvatar()
}
