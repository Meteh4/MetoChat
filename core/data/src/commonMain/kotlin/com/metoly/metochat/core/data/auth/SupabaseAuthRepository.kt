package com.metoly.metochat.core.data.auth

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.common.asEmpty
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.domain.auth.repository.EmailAuthRepository
import com.metoly.metochat.core.domain.auth.repository.PasswordRecoveryRepository
import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.domain.auth.repository.SocialAuthRepository
import com.metoly.metochat.core.model.auth.AuthError
import com.metoly.metochat.core.model.auth.AuthState
import com.metoly.metochat.core.model.auth.SignUpResult
import com.metoly.metochat.core.model.auth.SocialProvider
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.OtpType
import io.github.jan.supabase.auth.SignOutScope
import io.github.jan.supabase.auth.providers.Apple
import io.github.jan.supabase.auth.providers.Google
import io.github.jan.supabase.auth.providers.OAuthProvider
import io.github.jan.supabase.auth.providers.builtin.Email
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Supabase Auth implementation of all auth repositories (segregated interfaces, one data source).
 *
 * Password recovery is OTP based. Between a verified recovery code and the new password being
 * saved, the user holds a real session; [recoveryInProgress] keeps the app in
 * [AuthState.PasswordRecovery] during that window so the main UI is never shown prematurely.
 */
internal class SupabaseAuthRepository(
    private val auth: Auth,
    private val externalErrorBus: ExternalAuthErrorBus,
    applicationScope: CoroutineScope,
) : SessionRepository, EmailAuthRepository, SocialAuthRepository, PasswordRecoveryRepository {

    private val log = Logger.withTag("SupabaseAuthRepository")
    private val recoveryInProgress = MutableStateFlow(false)

    override val authState: StateFlow<AuthState> =
        combine(auth.sessionStatus, recoveryInProgress) { status, recovering -> status to recovering }
            .scan<_, AuthState>(AuthState.Loading) { previous, (status, recovering) ->
                status.toAuthState(previous = previous, recoveryInProgress = recovering)
            }
            .distinctUntilChanged()
            .stateIn(applicationScope, SharingStarted.Eagerly, AuthState.Loading)

    override val externalAuthErrors: Flow<AuthError> = externalErrorBus.errors

    // region SessionRepository

    override suspend fun signOut(): EmptyResult<AuthError> {
        signOutLocally()
        recoveryInProgress.value = false
        return AppResult.Success(Unit)
    }

    // endregion

    // region EmailAuthRepository

    override suspend fun signIn(email: String, password: String): EmptyResult<AuthError> = runAuth("signIn") {
        // A fresh sign-in always supersedes an abandoned recovery.
        recoveryInProgress.value = false
        auth.signInWith(Email) {
            this.email = email
            this.password = password
        }
    }

    override suspend fun signUp(
        email: String,
        password: String,
        displayName: String,
    ): AppResult<SignUpResult, AuthError> {
        val result = runAuth("signUp") {
            auth.signUpWith(Email) {
                this.email = email
                this.password = password
                data = buildJsonObject { put(METADATA_DISPLAY_NAME, displayName) }
            }
        }
        return when (result) {
            is AppResult.Failure -> result
            is AppResult.Success -> when {
                // Email confirmation disabled on the project: a session was issued right away.
                auth.currentSessionOrNull() != null -> AppResult.Success(SignUpResult.SignedIn)
                // Supabase returns an obfuscated user without identities for an already registered email.
                result.data?.identities?.isEmpty() == true -> AppResult.Failure(AuthError.EmailAlreadyRegistered)
                else -> AppResult.Success(SignUpResult.ConfirmationRequired(email))
            }
        }
    }

    override suspend fun verifySignUpCode(email: String, code: String): EmptyResult<AuthError> =
        runAuth("verifySignUpCode") {
            auth.verifyEmailOtp(type = OtpType.Email.SIGNUP, email = email, token = code)
        }.asEmpty()

    override suspend fun resendSignUpCode(email: String): EmptyResult<AuthError> = runAuth("resendSignUpCode") {
        auth.resendEmail(type = OtpType.Email.SIGNUP, email = email)
    }

    // endregion

    // region SocialAuthRepository

    override suspend fun signInWith(provider: SocialProvider): EmptyResult<AuthError> =
        runAuth("signInWith:$provider") {
            // Default redirect: `metochat://auth-callback` on mobile, a localhost callback server on desktop.
            auth.signInWith(provider.toOAuthProvider())
        }

    // endregion

    // region PasswordRecoveryRepository

    override suspend fun sendRecoveryCode(email: String): EmptyResult<AuthError> = runAuth("sendRecoveryCode") {
        auth.resetPasswordForEmail(email = email)
    }

    override suspend fun verifyRecoveryCode(email: String, code: String): EmptyResult<AuthError> {
        // Must be set BEFORE verification: the session is imported inside verifyEmailOtp.
        recoveryInProgress.value = true
        var verified = false
        try {
            val result = runAuth("verifyRecoveryCode") {
                auth.verifyEmailOtp(type = OtpType.Email.RECOVERY, email = email, token = code)
            }.asEmpty()
            verified = result is AppResult.Success
            return result
        } finally {
            // Also runs on cancellation, so the flag can never get stuck.
            if (!verified) recoveryInProgress.value = false
        }
    }

    override suspend fun updatePassword(newPassword: String): EmptyResult<AuthError> {
        val result = runAuth("updatePassword") {
            auth.updateUser { password = newPassword }
        }.asEmpty()
        if (result is AppResult.Success) recoveryInProgress.value = false
        return result
    }

    override suspend fun cancelRecovery(): EmptyResult<AuthError> {
        // Sign out first; clearing the flag earlier would briefly expose the main UI.
        signOutLocally()
        recoveryInProgress.value = false
        return AppResult.Success(Unit)
    }

    // endregion

    /** Revokes the current session; local data is always cleared, even when offline. */
    private suspend fun signOutLocally() {
        suspendRunCatching { auth.signOut(SignOutScope.LOCAL) }
            .onFailure { error ->
                log.w(error) { "Remote sign-out failed, clearing the local session" }
                suspendRunCatching { auth.clearSession() }
            }
    }

    private suspend inline fun <T> runAuth(operation: String, block: () -> T): AppResult<T, AuthError> =
        suspendRunCatching(block).fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { throwable ->
                val error = throwable.toAuthError()
                log.w(throwable) { "$operation failed -> $error" }
                AppResult.Failure(error)
            },
        )
}

private fun SocialProvider.toOAuthProvider(): OAuthProvider = when (this) {
    SocialProvider.Google -> Google
    SocialProvider.Apple -> Apple
}
