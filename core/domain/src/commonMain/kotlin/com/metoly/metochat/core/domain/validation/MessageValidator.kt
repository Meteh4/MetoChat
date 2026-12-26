@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.validation

import com.metoly.metochat.core.model.message.MessageError

/** Text message rules (mirror the `messages` table checks). */
public object MessageValidator {

    public const val MAX_LENGTH: Int = 4000

    /** Leading and trailing whitespace is never sent. */
    public fun normalize(text: String): String = text.trim()

    /** Validates already [normalize]d text. */
    public fun validate(text: String): MessageError? = when {
        text.isBlank() -> MessageError.Blank
        text.length > MAX_LENGTH -> MessageError.TooLong(MAX_LENGTH)
        else -> null
    }
}
