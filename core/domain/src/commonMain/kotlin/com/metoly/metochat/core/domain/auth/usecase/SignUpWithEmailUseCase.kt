@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.auth.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.auth.repository.EmailAuthRepository
import com.metoly.metochat.core.domain.validation.DisplayNameValidator
import com.metoly.metochat.core.domain.validation.EmailValidator
import com.metoly.metochat.core.model.auth.AuthError
import com.metoly.metochat.core.model.auth.SignUpResult

public class SignUpWithEmailUseCase(private val repository: EmailAuthRepository) {
    public suspend operator fun invoke(
        email: String,
        password: String,
        displayName: String,
    ): AppResult<SignUpResult, AuthError> = repository.signUp(
        email = EmailValidator.normalize(email),
        password = password,
        displayName = DisplayNameValidator.normalize(displayName),
    )
}
