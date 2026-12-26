@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.validation

import com.metoly.metochat.core.model.validation.ConfirmPasswordValidationError
import com.metoly.metochat.core.model.validation.PasswordChecks
import com.metoly.metochat.core.model.validation.PasswordValidationError

/**
 * Client-side password policy. Keep it in sync with
 * Supabase Dashboard > Authentication > Providers > Email (minimum length / required characters).
 */
public object PasswordPolicy {

    public const val MIN_LENGTH: Int = 8

    public fun check(password: String): PasswordChecks = PasswordChecks(
        hasMinLength = password.length >= MIN_LENGTH,
        hasLetter = password.any { it.isLetter() },
        hasDigit = password.any { it.isDigit() },
    )

    /** Strict validation for new passwords (sign-up, reset). */
    public fun validate(password: String): PasswordValidationError? {
        if (password.isEmpty()) return PasswordValidationError.Blank
        val checks = check(password)
        return when {
            !checks.hasMinLength -> PasswordValidationError.TooShort
            !checks.hasLetter -> PasswordValidationError.MissingLetter
            !checks.hasDigit -> PasswordValidationError.MissingDigit
            else -> null
        }
    }

    /** Sign-in only requires a non-empty password; the server is the source of truth. */
    public fun validateForSignIn(password: String): PasswordValidationError? =
        if (password.isEmpty()) PasswordValidationError.Blank else null

    public fun validateConfirmation(password: String, confirmation: String): ConfirmPasswordValidationError? =
        when {
            confirmation.isEmpty() -> ConfirmPasswordValidationError.Blank
            confirmation != password -> ConfirmPasswordValidationError.Mismatch
            else -> null
        }
}
