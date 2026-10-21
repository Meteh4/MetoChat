@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.auth

import com.metoly.metochat.core.model.auth.AuthError
import io.github.jan.supabase.auth.exception.AuthErrorCode
import io.github.jan.supabase.auth.exception.AuthRestException
import io.github.jan.supabase.auth.exception.AuthWeakPasswordException
import io.github.jan.supabase.exceptions.HttpRequestException
import io.github.jan.supabase.exceptions.RestException
import io.ktor.client.plugins.HttpRequestTimeoutException

private const val HTTP_TOO_MANY_REQUESTS = 429

/** Maps Supabase/Ktor exceptions to domain [AuthError]s. Raw messages never reach the UI. */
internal fun Throwable.toAuthError(): AuthError = when (this) {
    is AuthWeakPasswordException -> AuthError.WeakPassword
    is AuthRestException -> when {
        isEmailDeliveryFailure() -> AuthError.EmailDeliveryFailed
        else -> errorCode?.toAuthError() ?: statusCode.toAuthError()
    }
    is RestException -> statusCode.toAuthError()
    is HttpRequestTimeoutException, is HttpRequestException -> AuthError.Network
    else -> AuthError.Unknown
}

/** Maps the raw `error_code` delivered in an auth redirect URL. */
internal fun authErrorFromCallbackCode(errorCode: String?, error: String?): AuthError {
    if (error == "access_denied" && errorCode == null) return AuthError.SignInCancelled
    return errorCode?.let(AuthErrorCode::fromValue)?.toAuthError()
        ?: if (error == "access_denied") AuthError.SignInCancelled else AuthError.Unknown
}

/**
 * Supabase Auth reports SMTP failures as `unexpected_failure` with a description such as
 * "Error sending confirmation email" / "Error sending recovery email".
 */
private fun AuthRestException.isEmailDeliveryFailure(): Boolean =
    errorCode == AuthErrorCode.UnexpectedFailure && errorDescription.contains("error sending", ignoreCase = true)

private fun Int.toAuthError(): AuthError =
    if (this == HTTP_TOO_MANY_REQUESTS) AuthError.RateLimited else AuthError.Unknown

@Suppress("CyclomaticComplexMethod")
private fun AuthErrorCode.toAuthError(): AuthError? = when (this) {
    AuthErrorCode.InvalidCredentials -> AuthError.InvalidCredentials
    AuthErrorCode.EmailNotConfirmed -> AuthError.EmailNotConfirmed
    AuthErrorCode.EmailExists, AuthErrorCode.UserAlreadyExists -> AuthError.EmailAlreadyRegistered
    AuthErrorCode.EmailAddressInvalid, AuthErrorCode.EmailAddressNotAuthorized -> AuthError.InvalidEmail
    AuthErrorCode.WeakPassword -> AuthError.WeakPassword
    AuthErrorCode.SamePassword -> AuthError.SamePassword
    AuthErrorCode.OtpExpired,
    AuthErrorCode.ReauthenticationNotValid,
    AuthErrorCode.ReauthNonceMissing,
    -> AuthError.InvalidOrExpiredCode
    AuthErrorCode.OverRequestRateLimit -> AuthError.RateLimited
    AuthErrorCode.OverEmailSendRateLimit -> AuthError.EmailSendLimitReached
    AuthErrorCode.SignupDisabled -> AuthError.SignUpDisabled
    AuthErrorCode.ProviderDisabled,
    AuthErrorCode.EmailProviderDisabled,
    AuthErrorCode.OauthProviderNotSupported,
    -> AuthError.ProviderDisabled
    AuthErrorCode.SessionExpired,
    AuthErrorCode.SessionNotFound,
    AuthErrorCode.RefreshTokenNotFound,
    AuthErrorCode.RefreshTokenAlreadyUsed,
    AuthErrorCode.FlowStateExpired,
    AuthErrorCode.FlowStateNotFound,
    -> AuthError.SessionExpired
    AuthErrorCode.RequestTimeout -> AuthError.Network
    else -> null
}
