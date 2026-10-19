@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.validation

import kotlinx.serialization.Serializable

/** Live result of the password policy checks, used to render the requirements checklist. */
@Serializable
public data class PasswordChecks(
    val hasMinLength: Boolean = false,
    val hasLetter: Boolean = false,
    val hasDigit: Boolean = false,
) {
    public val isSatisfied: Boolean get() = hasMinLength && hasLetter && hasDigit
}
