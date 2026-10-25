@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.friend

import kotlinx.serialization.Serializable

/** Errors of the friends feature. Infrastructure exceptions are mapped to these in `core:data`. */
@Serializable
public sealed interface FriendError {

    @Serializable
    public data object UserNotFound : FriendError

    @Serializable
    public data object CannotAddYourself : FriendError

    @Serializable
    public data object AlreadyFriends : FriendError

    @Serializable
    public data object RequestAlreadySent : FriendError

    /** The request was withdrawn or already answered (e.g. on another device). */
    @Serializable
    public data object RequestNotFound : FriendError

    /**
     * Nothing passes between the two users: one of them has blocked the other (ADR 0029 §3).
     * The reason is private: the UI reports this with the same generic failure text as [Unknown],
     * while `core:data` records `Blocked` in a Kermit log. Never render the reason to the user.
     */
    @Serializable
    public data object Blocked : FriendError

    @Serializable
    public data object SessionExpired : FriendError

    @Serializable
    public data object Network : FriendError

    @Serializable
    public data object Unknown : FriendError
}
