package com.metoly.metochat.core.model.message

import kotlinx.serialization.Serializable

/** Errors of messaging. Infrastructure exceptions are mapped to these in `core:data`. */
@Serializable
public sealed interface MessageError {

    /** The text is empty or only whitespace. */
    @Serializable
    public data object Blank : MessageError

    /** The text is longer than the allowed maximum. */
    @Serializable
    public data class TooLong(val maxLength: Int) : MessageError

    /** The conversation does not exist or the user is not a participant (anymore). */
    @Serializable
    public data object ConversationNotFound : MessageError

    @Serializable
    public data object SessionExpired : MessageError

    @Serializable
    public data object Network : MessageError

    @Serializable
    public data object Unknown : MessageError
}
