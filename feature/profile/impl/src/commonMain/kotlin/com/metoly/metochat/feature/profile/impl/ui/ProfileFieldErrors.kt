@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import com.metoly.metochat.core.model.validation.DisplayNameValidationError
import com.metoly.metochat.core.model.validation.UsernameValidationError

// The domain's validation errors as the sheets' per-field errors (the sheet words them per field).

internal fun DisplayNameValidationError.toFieldError(): ProfileFieldError = when (this) {
    DisplayNameValidationError.Blank -> ProfileFieldError.Blank
    DisplayNameValidationError.TooShort -> ProfileFieldError.TooShort
    DisplayNameValidationError.TooLong -> ProfileFieldError.TooLong
}

internal fun UsernameValidationError.toFieldError(): ProfileFieldError = when (this) {
    UsernameValidationError.Blank -> ProfileFieldError.Blank
    UsernameValidationError.Invalid -> ProfileFieldError.Invalid
}
