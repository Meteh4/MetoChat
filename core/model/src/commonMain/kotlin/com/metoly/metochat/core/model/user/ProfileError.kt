@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.user

import com.metoly.metochat.core.model.validation.BioValidationError
import com.metoly.metochat.core.model.validation.DisplayNameValidationError
import com.metoly.metochat.core.model.validation.UsernameValidationError
import kotlinx.serialization.Serializable

/**
 * Errors of editing the signed-in user's own profile. The validation errors are decided on the
 * device before anything is sent; infrastructure exceptions are mapped to the rest in `core:data`.
 */
@Serializable
public sealed interface ProfileError {

    @Serializable
    public data class InvalidFirstName(val reason: DisplayNameValidationError) : ProfileError

    @Serializable
    public data class InvalidLastName(val reason: DisplayNameValidationError) : ProfileError

    @Serializable
    public data class InvalidUsername(val reason: UsernameValidationError) : ProfileError

    /** Another user owns the username (the database's unique constraint refused it). */
    @Serializable
    public data object UsernameTaken : ProfileError

    @Serializable
    public data class InvalidBio(val reason: BioValidationError) : ProfileError

    /** The picked file is not an image this device can read and re-encode. */
    @Serializable
    public data object InvalidPhoto : ProfileError

    @Serializable
    public data object PhotoTooLarge : ProfileError

    @Serializable
    public data object SessionExpired : ProfileError

    @Serializable
    public data object Network : ProfileError

    @Serializable
    public data object Unknown : ProfileError
}
