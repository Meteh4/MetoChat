@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.user.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.user.MAX_AVATAR_SOURCE_BYTES
import com.metoly.metochat.core.domain.user.repository.ProfileRepository
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.user.ProfileError

/** Makes a picked photo the signed-in user's profile photo, consuming the picked temporary copy. */
public class UpdateAvatarUseCase(private val repository: ProfileRepository) {

    public suspend operator fun invoke(photo: LocalFile): EmptyResult<ProfileError> {
        if (photo.sizeBytes > MAX_AVATAR_SOURCE_BYTES) return AppResult.Failure(ProfileError.PhotoTooLarge)
        return repository.updateAvatar(photo)
    }
}
