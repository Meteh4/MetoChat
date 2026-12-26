@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.auth

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.common.asEmpty
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.auth.nativesignin.NativeIdTokenResult
import com.metoly.metochat.core.data.auth.nativesignin.NativeIdTokenSource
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
import io.github.jan.supabase.auth.providers.IDTokenProvider
import io.github.jan.supabase.auth.providers.OAuthProvider
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.auth.providers.builtin.IDToken
import io.github.jan.supabase.auth.status.SessionStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNot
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
    externalErrorBus: ExternalAuthErrorBus,
    private val nativeIdTokenSource: NativeIdTokenSource,
    applicationScope: CoroutineScope,
) : SessionRepository, EmailAuthRepository, SocialAuthRepository, PasswordRecoveryRepository {

    private val log = Logger.withTag("SupabaseAuthRepository")
    private val recoveryInProgress = MutableStateFlow(false)

    override val authState: StateFlow<AuthState> =
        combine(auth.sessionStatus, recoveryInProgress) { status, recovering -> status to recovering }
            .filterNot { (status, _) -> status.isNotAuthenticatedWhileRefreshing() }
            .scan<_, AuthState>(AuthState.Loading) { previous, (status, recovering) ->
                status.toAuthState(previous = previous, recoveryInProgress = recovering)
            }
            .distinctUntilChanged()
            .stateIn(applicationScope, SharingStarted.Eagerly, AuthState.Loading)

    /**
     * supabase-kt ends its start-up with "no session" when the status is still `Initializing` — also
     * when the stored session is there and its first refresh failed on the network, with the retry
     * already running. That "no session" is not a sign-out and not true: it is dropped, the retry's
     * outcome follows. A real absence of a session (nothing stored, a revoked token, a sign-out)
     * arrives with no refresh running, or as a sign-out.
     */
    private fun SessionStatus.isNotAuthenticatedWhileRefreshing(): Boolean =
        this is SessionStatus.NotAuthenticated && !isSignOut && auth.isAutoRefreshRunning

    override val externalAuthErrors: Flow<AuthError> = externalErrorBus.errors

    // region SessionRepository

    override suspend fun signOut(): EmptyResult<AuthError> {
        signOutLocally()
        recoveryInProgress.value = false
        return AppResult.Success(Unit)
    }

    override suspend fun sendReauthenticationCode(): EmptyResult<AuthError> =
        runAuth("sendReauthenticationCode") {
            auth.reauthenticate()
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

    /**
     * Native first: the platform sign-in UI returns an ID token that is exchanged for a session
     * (`id_token` grant), no browser involved. Without a native option (Apple on Android, desktop,
     * missing configuration, no Google Play services) the browser OAuth flow with PKCE is used.
     */
    override suspend fun signInWith(provider: SocialProvider): EmptyResult<AuthError> {
        if (!nativeIdTokenSource.isAvailable(provider)) return signInWithBrowser(provider)

        return when (val result = nativeIdTokenSource.requestIdToken(provider)) {
            is NativeIdTokenResult.Success -> signInWithIdToken(provider, result)
            // Dismissing the account picker is a deliberate user choice, not an error.
            NativeIdTokenResult.Cancelled -> AppResult.Success(Unit)
            NativeIdTokenResult.Unavailable -> signInWithBrowser(provider)
            is NativeIdTokenResult.Failure -> {
                log.w { "Native $provider sign-in failed: ${result.message}" }
                AppResult.Failure(AuthError.Unknown)
            }
        }
    }

    private suspend fun signInWithIdToken(
        provider: SocialProvider,
        credential: NativeIdTokenResult.Success,
    ): EmptyResult<AuthError> {
        val result = runAuth("signInWithIdToken:$provider") {
            recoveryInProgress.value = false
            auth.signInWith(IDToken) {
                idToken = credential.idToken
                this.provider = provider.toIdTokenProvider()
                // Raw value: Supabase hashes it and compares it with the token's `nonce` claim.
                nonce = credential.rawNonce
                accessToken = credential.accessToken
            }
        }
        if (result is AppResult.Success) credential.displayName?.let { storeDisplayNameIfMissing(it) }
        return result
    }

    private suspend fun signInWithBrowser(provider: SocialProvider): EmptyResult<AuthError> =
        runAuth("signInWithBrowser:$provider") {
            // Default redirect: `metochat://auth-callback` on mobile, a localhost callback server on desktop.
            auth.signInWith(provider.toOAuthProvider())
        }

    /**
     * Apple shares the user's name only on the first authorization and never inside the ID token,
     * so Supabase cannot fill it in. Persist it once; failures are logged and ignored.
     */
    private suspend fun storeDisplayNameIfMissing(displayName: String) {
        val name = displayName.trim().takeIf { it.isNotEmpty() } ?: return
        val user = auth.currentUserOrNull() ?: return
        if (user.toAuthUser().displayName != null) return
        suspendRunCatching {
            auth.updateUser { data = buildJsonObject { put(METADATA_DISPLAY_NAME, name) } }
        }.onFailure { log.w(it) { "Saving the provider display name failed" } }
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
        nativeIdTokenSource.signOut()
        suspendRunCatching { auth.signOut(SignOutScope.LOCAL) }
            .onFailure { error ->
                log.w(error) { "Remote sign-out failed, clearing the local session" }
                suspendRunCatching { auth.clearSession() }
            }
    }

    private inline fun <T> runAuth(operation: String, block: () -> T): AppResult<T, AuthError> =
        suspendRunCatching(block).fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { throwable ->
                val error = throwable.toAuthError()
                log.w(throwable) { "$operation failed -> $error" }
                AppResult.Failure(error)
            },
        )
}

private fun SocialProvider.toOAuthProvider(): OAuthProvider = toIdTokenProvider()

private fun SocialProvider.toIdTokenProvider(): IDTokenProvider = when (this) {
    SocialProvider.Google -> Google
    SocialProvider.Apple -> Apple
}
