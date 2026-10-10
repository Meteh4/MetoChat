package com.metoly.metochat.core.model.conversation

import kotlinx.serialization.Serializable

/** Errors of the conversations feature. Infrastructure exceptions are mapped to these in `core:data`. */
@Serializable
public sealed interface ConversationError {

    /** Direct chats can only be started with accepted friends. */
    @Serializable
    public data object NotFriends : ConversationError

    @Serializable
    public data object SessionExpired : ConversationError

    @Serializable
    public data object Network : ConversationError

    @Serializable
    public data object Unknown : ConversationError
}
