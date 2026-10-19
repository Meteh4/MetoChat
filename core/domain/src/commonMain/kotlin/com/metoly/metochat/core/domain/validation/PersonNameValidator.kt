@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.validation

import com.metoly.metochat.core.model.validation.DisplayNameValidationError

/**
 * The first and last name of a profile. The first name is required and follows the display
 * name's bounds ([DisplayNameValidator], 2–32 characters) because it may stand alone as the
 * display name; the last name is optional and only bounded above.
 */
public object PersonNameValidator {

    public const val MAX_LENGTH: Int = DisplayNameValidator.MAX_LENGTH

    /** Trims and collapses inner whitespace, so "  Ada   Lovelace " becomes "Ada Lovelace". */
    public fun normalize(name: String): String = name.trim().replace(InnerWhitespace, " ")

    public fun validateFirstName(name: String): DisplayNameValidationError? =
        DisplayNameValidator.validate(normalize(name))

    /** `null` for an empty last name as well: it is optional. */
    public fun validateLastName(name: String): DisplayNameValidationError? =
        if (normalize(name).length > MAX_LENGTH) DisplayNameValidationError.TooLong else null

    private val InnerWhitespace = Regex("\\s+")
}
