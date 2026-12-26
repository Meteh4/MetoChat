@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.validation

import com.metoly.metochat.core.model.validation.EmailValidationError

public object EmailValidator {

    private const val MAX_LENGTH = 254
    private val EMAIL_REGEX = Regex("^[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)*\\.[A-Za-z]{2,}$")

    /** Normalizes user input before validation and submission. */
    public fun normalize(email: String): String = email.trim()

    public fun validate(email: String): EmailValidationError? {
        val normalized = normalize(email)
        return when {
            normalized.isEmpty() -> EmailValidationError.Blank
            normalized.length > MAX_LENGTH || !EMAIL_REGEX.matches(normalized) -> EmailValidationError.Invalid
            else -> null
        }
    }
}
