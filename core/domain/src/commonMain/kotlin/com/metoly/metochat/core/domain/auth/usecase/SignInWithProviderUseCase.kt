@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.auth.usecase

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.auth.repository.SocialAuthRepository
import com.metoly.metochat.core.model.auth.AuthError
import com.metoly.metochat.core.model.auth.SocialProvider

public class SignInWithProviderUseCase(private val repository: SocialAuthRepository) {
    public suspend operator fun invoke(provider: SocialProvider): EmptyResult<AuthError> =
        repository.signInWith(provider)
}
