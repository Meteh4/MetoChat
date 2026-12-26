@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.validation

import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.core.model.validation.BioValidationError

/** The short "about me" text: at most [MAX_LENGTH] characters (mirrors the database check). */
public object BioValidator {

    public const val MAX_LENGTH: Int = UserProfile.MAX_BIO_LENGTH

    /** Trims the text and collapses runs of blank lines; an empty result means "no bio" (`null`). */
    public fun normalize(bio: String): String? =
        bio.trim().replace(BlankLines, "\n\n").ifEmpty { null }

    public fun validate(bio: String): BioValidationError? {
        val normalized = normalize(bio) ?: return null
        return if (normalized.length > MAX_LENGTH) BioValidationError.TooLong else null
    }

    private val BlankLines = Regex("\\n\\s*\\n(\\s*\\n)+")
}
