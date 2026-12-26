@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import com.metoly.metochat.core.model.presence.PresenceError
import com.metoly.metochat.core.model.user.AccountDeletionError
import com.metoly.metochat.core.model.user.DataExportError
import com.metoly.metochat.core.model.user.ProfileError
import com.metoly.metochat.core.model.validation.CodeValidationError
import com.metoly.metochat.core.model.validation.EmailValidationError
import com.metoly.metochat.feature.profile.impl.resources.Res
import com.metoly.metochat.feature.profile.impl.resources.profile_error_bio_too_long
import com.metoly.metochat.feature.profile.impl.resources.profile_error_data_export_in_progress
import com.metoly.metochat.feature.profile.impl.resources.profile_error_data_export_invalid_method
import com.metoly.metochat.feature.profile.impl.resources.profile_error_data_export_not_ready
import com.metoly.metochat.feature.profile.impl.resources.profile_error_data_export_rate_limited
import com.metoly.metochat.feature.profile.impl.resources.profile_error_data_export_unknown
import com.metoly.metochat.feature.profile.impl.resources.profile_error_delete_code_blank
import com.metoly.metochat.feature.profile.impl.resources.profile_error_delete_code_expired
import com.metoly.metochat.feature.profile.impl.resources.profile_error_delete_code_invalid
import com.metoly.metochat.feature.profile.impl.resources.profile_error_delete_email_blank
import com.metoly.metochat.feature.profile.impl.resources.profile_error_delete_email_delivery
import com.metoly.metochat.feature.profile.impl.resources.profile_error_delete_email_invalid
import com.metoly.metochat.feature.profile.impl.resources.profile_error_delete_email_limit
import com.metoly.metochat.feature.profile.impl.resources.profile_error_delete_email_mismatch
import com.metoly.metochat.feature.profile.impl.resources.profile_error_delete_failed
import com.metoly.metochat.feature.profile.impl.resources.profile_error_delete_rate_limited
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
import com.metoly.metochat.feature.profile.impl.resources.profile_presence_privacy_error_network
import com.metoly.metochat.feature.profile.impl.resources.profile_presence_privacy_error_session_expired
import com.metoly.metochat.feature.profile.impl.resources.profile_presence_privacy_error_unknown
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

internal fun AccountDeletionError.message(): StringResource = when (this) {
    is AccountDeletionError.InvalidEmail -> when (reason) {
        EmailValidationError.Blank -> Res.string.profile_error_delete_email_blank
        EmailValidationError.Invalid -> Res.string.profile_error_delete_email_invalid
    }
    AccountDeletionError.EmailMismatch -> Res.string.profile_error_delete_email_mismatch
    is AccountDeletionError.InvalidCode -> when (reason) {
        CodeValidationError.Blank -> Res.string.profile_error_delete_code_blank
        CodeValidationError.Invalid -> Res.string.profile_error_delete_code_invalid
    }
    AccountDeletionError.InvalidOrExpiredCode -> Res.string.profile_error_delete_code_expired
    AccountDeletionError.RateLimited -> Res.string.profile_error_delete_rate_limited
    AccountDeletionError.EmailSendLimitReached -> Res.string.profile_error_delete_email_limit
    AccountDeletionError.EmailDeliveryFailed -> Res.string.profile_error_delete_email_delivery
    AccountDeletionError.SessionExpired -> Res.string.profile_error_session_expired
    AccountDeletionError.Network -> Res.string.profile_error_network
    AccountDeletionError.Unknown -> Res.string.profile_error_delete_failed
}

internal fun DeleteAccountEmailError.message(): StringResource = when (this) {
    DeleteAccountEmailError.Blank -> Res.string.profile_error_delete_email_blank
    DeleteAccountEmailError.InvalidFormat -> Res.string.profile_error_delete_email_invalid
    DeleteAccountEmailError.Mismatch -> Res.string.profile_error_delete_email_mismatch
}

internal fun DeleteAccountCodeError.message(): StringResource = when (this) {
    DeleteAccountCodeError.Blank -> Res.string.profile_error_delete_code_blank
    DeleteAccountCodeError.InvalidFormat -> Res.string.profile_error_delete_code_invalid
    DeleteAccountCodeError.InvalidOrExpired -> Res.string.profile_error_delete_code_expired
}

internal fun DataExportError.message(): StringResource = when (this) {
    DataExportError.RateLimited -> Res.string.profile_error_data_export_rate_limited
    DataExportError.AlreadyInProgress -> Res.string.profile_error_data_export_in_progress
    DataExportError.ArchiveNotReady -> Res.string.profile_error_data_export_not_ready
    DataExportError.InvalidDeliveryMethod -> Res.string.profile_error_data_export_invalid_method
    DataExportError.SessionExpired -> Res.string.profile_error_session_expired
    DataExportError.Network -> Res.string.profile_error_network
    DataExportError.Unknown -> Res.string.profile_error_data_export_unknown
}

internal fun PresenceError.message(): StringResource = when (this) {
    PresenceError.Network -> Res.string.profile_presence_privacy_error_network
    PresenceError.Unauthorized -> Res.string.profile_presence_privacy_error_session_expired
    PresenceError.InvalidVisibility, PresenceError.Unknown -> Res.string.profile_presence_privacy_error_unknown
}

