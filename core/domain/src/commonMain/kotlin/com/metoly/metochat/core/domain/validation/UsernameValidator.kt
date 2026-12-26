@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.validation

import com.metoly.metochat.core.model.validation.UsernameValidationError

/** Usernames are 3–20 lower-case letters, digits or underscores (mirrors the database check). */
public object UsernameValidator {

    public const val MIN_LENGTH: Int = 3
    public const val MAX_LENGTH: Int = 20

    private val pattern = Regex("^[a-z0-9_]{$MIN_LENGTH,$MAX_LENGTH}$")

    /** Accepts input such as " @John_Doe " and returns "john_doe". */
    public fun normalize(username: String): String = username.trim().removePrefix("@").lowercase()

    public fun validate(username: String): UsernameValidationError? {
        val normalized = normalize(username)
        return when {
            normalized.isEmpty() -> UsernameValidationError.Blank
            !pattern.matches(normalized) -> UsernameValidationError.Invalid
            else -> null
        }
    }
}
