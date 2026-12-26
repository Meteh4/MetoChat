@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.auth.impl.fake

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.auth.repository.EmailAuthRepository
import com.metoly.metochat.core.domain.auth.repository.PasswordRecoveryRepository
import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.domain.auth.repository.SocialAuthRepository
import com.metoly.metochat.core.model.auth.AuthError
import com.metoly.metochat.core.model.auth.AuthState
import com.metoly.metochat.core.model.auth.AuthUser
import com.metoly.metochat.core.model.auth.SignUpResult
import com.metoly.metochat.core.model.auth.SocialProvider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** In-memory test double for every auth repository; results are configurable per test. */
class FakeAuthRepositories :
    SessionRepository,
    EmailAuthRepository,
    SocialAuthRepository,
    PasswordRecoveryRepository {

    val authStateFlow = MutableStateFlow<AuthState>(AuthState.SignedOut)
    override val authState: StateFlow<AuthState> = authStateFlow

    val externalErrors = MutableSharedFlow<AuthError>(extraBufferCapacity = 1)
    override val externalAuthErrors: Flow<AuthError> = externalErrors

    var signInResult: EmptyResult<AuthError> = AppResult.Success(Unit)
    var signUpResult: AppResult<SignUpResult, AuthError> = AppResult.Success(SignUpResult.SignedIn)
    var verifySignUpResult: EmptyResult<AuthError> = AppResult.Success(Unit)
    var resendResult: EmptyResult<AuthError> = AppResult.Success(Unit)
    var socialResult: EmptyResult<AuthError> = AppResult.Success(Unit)
    var sendRecoveryResult: EmptyResult<AuthError> = AppResult.Success(Unit)
    var verifyRecoveryResult: EmptyResult<AuthError> = AppResult.Success(Unit)
    var updatePasswordResult: EmptyResult<AuthError> = AppResult.Success(Unit)

    val signInCalls = mutableListOf<Pair<String, String>>()
    val resendCalls = mutableListOf<String>()
    val verifyRecoveryCalls = mutableListOf<Pair<String, String>>()
    val updatePasswordCalls = mutableListOf<String>()
    var cancelRecoveryCalls = 0
        private set

    private val recoveringUser = AuthUser(id = "user-1", email = "user@example.com")

    override suspend fun signOut(): EmptyResult<AuthError> {
        authStateFlow.value = AuthState.SignedOut
        return AppResult.Success(Unit)
    }

    override suspend fun sendReauthenticationCode(): EmptyResult<AuthError> = AppResult.Success(Unit)

    override suspend fun signIn(email: String, password: String): EmptyResult<AuthError> {
        signInCalls += email to password
        return signInResult
    }

    override suspend fun signUp(email: String, password: String, displayName: String) = signUpResult

    override suspend fun verifySignUpCode(email: String, code: String) = verifySignUpResult

    override suspend fun resendSignUpCode(email: String): EmptyResult<AuthError> {
        resendCalls += email
        return resendResult
    }

    override suspend fun signInWith(provider: SocialProvider) = socialResult

    override suspend fun sendRecoveryCode(email: String) = sendRecoveryResult

    override suspend fun verifyRecoveryCode(email: String, code: String): EmptyResult<AuthError> {
        verifyRecoveryCalls += email to code
        if (verifyRecoveryResult is AppResult.Success) {
            authStateFlow.value = AuthState.PasswordRecovery(recoveringUser)
        }
        return verifyRecoveryResult
    }

    override suspend fun updatePassword(newPassword: String): EmptyResult<AuthError> {
        updatePasswordCalls += newPassword
        if (updatePasswordResult is AppResult.Success) {
            authStateFlow.value = AuthState.SignedIn(recoveringUser)
        }
        return updatePasswordResult
    }

    override suspend fun cancelRecovery(): EmptyResult<AuthError> {
        cancelRecoveryCalls++
        authStateFlow.value = AuthState.SignedOut
        return AppResult.Success(Unit)
    }
}
