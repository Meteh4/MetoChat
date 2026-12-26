@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.validation

import com.metoly.metochat.core.model.validation.DisplayNameValidationError

public object DisplayNameValidator {

    public const val MIN_LENGTH: Int = 2
    public const val MAX_LENGTH: Int = 32

    public fun normalize(displayName: String): String = displayName.trim()

    public fun validate(displayName: String): DisplayNameValidationError? {
        val normalized = normalize(displayName)
        return when {
            normalized.isEmpty() -> DisplayNameValidationError.Blank
            normalized.length < MIN_LENGTH -> DisplayNameValidationError.TooShort
            normalized.length > MAX_LENGTH -> DisplayNameValidationError.TooLong
            else -> null
        }
    }
}
