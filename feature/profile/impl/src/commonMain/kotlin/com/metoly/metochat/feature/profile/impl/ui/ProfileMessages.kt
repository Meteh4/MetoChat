@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import com.metoly.metochat.core.model.user.ProfileError
import com.metoly.metochat.feature.profile.impl.resources.Res
import com.metoly.metochat.feature.profile.impl.resources.profile_error_bio_too_long
import com.metoly.metochat.feature.profile.impl.resources.profile_error_first_name_blank
import com.metoly.metochat.feature.profile.impl.resources.profile_error_name_too_long
import com.metoly.metochat.feature.profile.impl.resources.profile_error_name_too_short
import com.metoly.metochat.feature.profile.impl.resources.profile_error_network
import com.metoly.metochat.feature.profile.impl.resources.profile_error_photo_invalid
import com.metoly.metochat.feature.profile.impl.resources.profile_error_photo_too_large
import com.metoly.metochat.feature.profile.impl.resources.profile_error_session_expired
import com.metoly.metochat.feature.profile.impl.resources.profile_error_unknown
import com.metoly.metochat.feature.profile.impl.resources.profile_error_username_blank
import com.metoly.metochat.feature.profile.impl.resources.profile_error_username_invalid
import com.metoly.metochat.feature.profile.impl.resources.profile_error_username_taken
import com.metoly.metochat.feature.profile.impl.resources.profile_updated_bio
import com.metoly.metochat.feature.profile.impl.resources.profile_updated_details
import com.metoly.metochat.feature.profile.impl.resources.profile_updated_photo
import com.metoly.metochat.feature.profile.impl.resources.profile_updated_photo_removed
import org.jetbrains.compose.resources.StringResource

// Maps the profile's domain errors to localized, user-friendly messages. Raw server messages are never shown.

/** The toast for a change the server refused for a reason no field can show. */
internal fun ProfileError.message(): StringResource = when (this) {
    is ProfileError.InvalidFirstName -> reason.toFieldError().firstNameMessage()
    is ProfileError.InvalidLastName -> reason.toFieldError().lastNameMessage()
    is ProfileError.InvalidUsername -> reason.toFieldError().usernameMessage()
    ProfileError.UsernameTaken -> Res.string.profile_error_username_taken
    is ProfileError.InvalidBio -> Res.string.profile_error_bio_too_long
    ProfileError.InvalidPhoto -> Res.string.profile_error_photo_invalid
    ProfileError.PhotoTooLarge -> Res.string.profile_error_photo_too_large
    ProfileError.SessionExpired -> Res.string.profile_error_session_expired
    ProfileError.Network -> Res.string.profile_error_network
    ProfileError.Unknown -> Res.string.profile_error_unknown
}

internal fun ProfileChange.message(): StringResource = when (this) {
    ProfileChange.Details -> Res.string.profile_updated_details
    ProfileChange.Bio -> Res.string.profile_updated_bio
    ProfileChange.Photo -> Res.string.profile_updated_photo
    ProfileChange.PhotoRemoved -> Res.string.profile_updated_photo_removed
}

internal fun ProfileFieldError.firstNameMessage(): StringResource = when (this) {
    ProfileFieldError.Blank -> Res.string.profile_error_first_name_blank
    ProfileFieldError.TooShort -> Res.string.profile_error_name_too_short
    ProfileFieldError.TooLong, ProfileFieldError.Invalid, ProfileFieldError.Taken -> Res.string.profile_error_name_too_long
}

/** The last name is optional, so it is only ever too short or too long. */
internal fun ProfileFieldError.lastNameMessage(): StringResource = when (this) {
    ProfileFieldError.TooShort, ProfileFieldError.Blank -> Res.string.profile_error_name_too_short
    ProfileFieldError.TooLong, ProfileFieldError.Invalid, ProfileFieldError.Taken -> Res.string.profile_error_name_too_long
}

internal fun ProfileFieldError.usernameMessage(): StringResource = when (this) {
    ProfileFieldError.Blank -> Res.string.profile_error_username_blank
    ProfileFieldError.TooShort, ProfileFieldError.TooLong, ProfileFieldError.Invalid -> Res.string.profile_error_username_invalid
    ProfileFieldError.Taken -> Res.string.profile_error_username_taken
}

internal fun bioErrorMessage(): StringResource = Res.string.profile_error_bio_too_long
