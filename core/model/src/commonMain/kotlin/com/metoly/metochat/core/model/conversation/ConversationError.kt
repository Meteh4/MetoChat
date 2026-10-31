@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.conversation

import kotlinx.serialization.Serializable

/** Errors of the conversations feature. Infrastructure exceptions are mapped to these in `core:data`. */
@Serializable
public sealed interface ConversationError {

    /** Direct chats can only be started with accepted friends. */
    @Serializable
    public data object NotFriends : ConversationError

    /**
     * No chat can be started: one of the two users has blocked the other (ADR 0029 §3).
     * The reason is private: the UI reports this with the same generic failure text as [Unknown],
     * while `core:data` records `Blocked` in a Kermit log. Never render the reason to the user.
     */
    @Serializable
    public data object Blocked : ConversationError

    @Serializable
    public data object SessionExpired : ConversationError

    @Serializable
    public data object Network : ConversationError

    /** A new chat cannot use the legacy E2EE transport or an unprepared native MLS device. */
    @Serializable
    public data object EncryptionUnavailable : ConversationError

    /** The native initial Welcome is published but the other devices have not all joined yet. */
    @Serializable
    public data object EncryptionSetupPending : ConversationError

    @Serializable
    public data object Unknown : ConversationError
}
