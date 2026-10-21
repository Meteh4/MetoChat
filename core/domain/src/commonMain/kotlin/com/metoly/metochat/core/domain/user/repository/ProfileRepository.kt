@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.user.repository

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.user.AccountDeletionError
import com.metoly.metochat.core.model.user.ProfileDetails
import com.metoly.metochat.core.model.user.ProfileError
import com.metoly.metochat.core.model.user.UsernameAvailability

/**
 * Edits the signed-in user's own profile. Every change is stored on the server first and then
 * written to the stored copy that [UserRepository.observeCurrentUserProfile] shows, so the screen
 * reflects a change the moment it is confirmed. Edits are online-only: offline they fail at once
 * with [ProfileError.Network] (PROJECT_RULES R-OFF-10).
 */
public interface ProfileRepository {

    /** Stores already validated and normalized identity fields (see `UpdateProfileDetailsUseCase`). */
    public suspend fun updateDetails(details: ProfileDetails): EmptyResult<ProfileError>

    /** Stores an already validated bio; `null` removes it. */
    public suspend fun updateBio(bio: String?): EmptyResult<ProfileError>

    /**
     * Re-encodes the picked photo, uploads it and makes it the profile photo. The picked temporary
     * copy is deleted afterward, whether the upload succeeded or not.
     */
    public suspend fun updateAvatar(photo: LocalFile): EmptyResult<ProfileError>

    /** Removes the profile photo; the placeholder is shown again. */
    public suspend fun removeAvatar(): EmptyResult<ProfileError>

    /** Asks the server whether an already normalized username is free. */
    public suspend fun checkUsernameAvailability(username: String): AppResult<UsernameAvailability, ProfileError>

    /**
     * Permanently deletes the signed-in user's account and all associated server data after
     * verifying [email] and the reauthentication OTP [code] (ADR 0036).
     */
    public suspend fun deleteAccount(email: String, code: String): EmptyResult<AccountDeletionError>
}
