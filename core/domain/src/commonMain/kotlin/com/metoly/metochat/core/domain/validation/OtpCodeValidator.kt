@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.validation

import com.metoly.metochat.core.model.validation.CodeValidationError

/** Supabase email OTP length is configurable between 6 and 10 digits (default 6). */
public object OtpCodeValidator {

    public const val MIN_LENGTH: Int = 6
    public const val MAX_LENGTH: Int = 10

    public fun normalize(code: String): String = code.filter { !it.isWhitespace() }

    public fun validate(code: String): CodeValidationError? {
        val normalized = normalize(code)
        return when {
            normalized.isEmpty() -> CodeValidationError.Blank
            normalized.length !in MIN_LENGTH..MAX_LENGTH || !normalized.all { it in '0'..'9' } ->
                CodeValidationError.Invalid
            else -> null
        }
    }
}
