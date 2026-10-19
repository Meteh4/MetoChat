@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.auth.usecase

import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.auth.repository.EmailAuthRepository
import com.metoly.metochat.core.domain.validation.EmailValidator
import com.metoly.metochat.core.domain.validation.OtpCodeValidator
import com.metoly.metochat.core.model.auth.AuthError

public class VerifySignUpCodeUseCase(private val repository: EmailAuthRepository) {
    public suspend operator fun invoke(email: String, code: String): EmptyResult<AuthError> =
        repository.verifySignUpCode(
            email = EmailValidator.normalize(email),
            code = OtpCodeValidator.normalize(code),
        )
}
