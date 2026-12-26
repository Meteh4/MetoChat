@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.auth.impl.ui.component

import androidx.compose.runtime.Composable
import com.metoly.metochat.core.domain.validation.DisplayNameValidator
import com.metoly.metochat.core.domain.validation.OtpCodeValidator
import com.metoly.metochat.core.domain.validation.PasswordPolicy
import com.metoly.metochat.core.model.auth.AuthError
import com.metoly.metochat.core.model.validation.CodeValidationError
import com.metoly.metochat.core.model.validation.ConfirmPasswordValidationError
import com.metoly.metochat.core.model.validation.DisplayNameValidationError
import com.metoly.metochat.core.model.validation.EmailValidationError
import com.metoly.metochat.core.model.validation.PasswordValidationError
import com.metoly.metochat.feature.auth.impl.resources.Res
import com.metoly.metochat.feature.auth.impl.resources.auth_error_code_blank
import com.metoly.metochat.feature.auth.impl.resources.auth_error_code_invalid
import com.metoly.metochat.feature.auth.impl.resources.auth_error_confirm_blank
import com.metoly.metochat.feature.auth.impl.resources.auth_error_confirm_mismatch
import com.metoly.metochat.feature.auth.impl.resources.auth_error_display_name_blank
import com.metoly.metochat.feature.auth.impl.resources.auth_error_display_name_too_long
import com.metoly.metochat.feature.auth.impl.resources.auth_error_display_name_too_short
import com.metoly.metochat.feature.auth.impl.resources.auth_error_email_already_registered
import com.metoly.metochat.feature.auth.impl.resources.auth_error_email_blank
import com.metoly.metochat.feature.auth.impl.resources.auth_error_email_invalid
import com.metoly.metochat.feature.auth.impl.resources.auth_error_email_not_confirmed
import com.metoly.metochat.feature.auth.impl.resources.auth_error_invalid_code
import com.metoly.metochat.feature.auth.impl.resources.auth_error_invalid_credentials
import com.metoly.metochat.feature.auth.impl.resources.auth_error_invalid_email
import com.metoly.metochat.feature.auth.impl.resources.auth_error_network
import com.metoly.metochat.feature.auth.impl.resources.auth_error_password_blank
import com.metoly.metochat.feature.auth.impl.resources.auth_error_password_missing_digit
import com.metoly.metochat.feature.auth.impl.resources.auth_error_password_missing_letter
import com.metoly.metochat.feature.auth.impl.resources.auth_error_password_too_short
import com.metoly.metochat.feature.auth.impl.resources.auth_error_provider_disabled
import com.metoly.metochat.feature.auth.impl.resources.auth_error_email_delivery_failed
import com.metoly.metochat.feature.auth.impl.resources.auth_error_email_send_limit
import com.metoly.metochat.feature.auth.impl.resources.auth_error_rate_limited
import com.metoly.metochat.feature.auth.impl.resources.auth_error_same_password
import com.metoly.metochat.feature.auth.impl.resources.auth_error_session_expired
import com.metoly.metochat.feature.auth.impl.resources.auth_error_sign_in_cancelled
import com.metoly.metochat.feature.auth.impl.resources.auth_error_sign_up_disabled
import com.metoly.metochat.feature.auth.impl.resources.auth_error_unknown
import com.metoly.metochat.feature.auth.impl.resources.auth_error_weak_password
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

// Maps domain errors to localized, user-friendly messages. Raw server messages are never shown.

internal fun AuthError.toStringResource(): StringResource = when (this) {
    AuthError.InvalidCredentials -> Res.string.auth_error_invalid_credentials
    AuthError.EmailNotConfirmed -> Res.string.auth_error_email_not_confirmed
    AuthError.EmailAlreadyRegistered -> Res.string.auth_error_email_already_registered
    AuthError.InvalidEmail -> Res.string.auth_error_invalid_email
    AuthError.WeakPassword -> Res.string.auth_error_weak_password
    AuthError.SamePassword -> Res.string.auth_error_same_password
    AuthError.InvalidOrExpiredCode -> Res.string.auth_error_invalid_code
    AuthError.RateLimited -> Res.string.auth_error_rate_limited
    AuthError.EmailSendLimitReached -> Res.string.auth_error_email_send_limit
    AuthError.EmailDeliveryFailed -> Res.string.auth_error_email_delivery_failed
    AuthError.SignUpDisabled -> Res.string.auth_error_sign_up_disabled
    AuthError.ProviderDisabled -> Res.string.auth_error_provider_disabled
    AuthError.SessionExpired -> Res.string.auth_error_session_expired
    AuthError.SignInCancelled -> Res.string.auth_error_sign_in_cancelled
    AuthError.Network -> Res.string.auth_error_network
    AuthError.Unknown -> Res.string.auth_error_unknown
}

@Composable
internal fun AuthError.message(): String = stringResource(toStringResource())

@Composable
internal fun EmailValidationError.message(): String = when (this) {
    EmailValidationError.Blank -> stringResource(Res.string.auth_error_email_blank)
    EmailValidationError.Invalid -> stringResource(Res.string.auth_error_email_invalid)
}

@Composable
internal fun PasswordValidationError.message(): String = when (this) {
    PasswordValidationError.Blank -> stringResource(Res.string.auth_error_password_blank)
    PasswordValidationError.TooShort -> stringResource(Res.string.auth_error_password_too_short, PasswordPolicy.MIN_LENGTH)
    PasswordValidationError.MissingLetter -> stringResource(Res.string.auth_error_password_missing_letter)
    PasswordValidationError.MissingDigit -> stringResource(Res.string.auth_error_password_missing_digit)
}

@Composable
internal fun ConfirmPasswordValidationError.message(): String = when (this) {
    ConfirmPasswordValidationError.Blank -> stringResource(Res.string.auth_error_confirm_blank)
    ConfirmPasswordValidationError.Mismatch -> stringResource(Res.string.auth_error_confirm_mismatch)
}

@Composable
internal fun DisplayNameValidationError.message(): String = when (this) {
    DisplayNameValidationError.Blank -> stringResource(Res.string.auth_error_display_name_blank)
    DisplayNameValidationError.TooShort ->
        stringResource(Res.string.auth_error_display_name_too_short, DisplayNameValidator.MIN_LENGTH)
    DisplayNameValidationError.TooLong ->
        stringResource(Res.string.auth_error_display_name_too_long, DisplayNameValidator.MAX_LENGTH)
}

@Composable
internal fun CodeValidationError.message(): String = when (this) {
    CodeValidationError.Blank -> stringResource(Res.string.auth_error_code_blank)
    CodeValidationError.Invalid ->
        stringResource(Res.string.auth_error_code_invalid, OtpCodeValidator.MIN_LENGTH, OtpCodeValidator.MAX_LENGTH)
}
