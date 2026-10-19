@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.friend

import kotlinx.serialization.Serializable

/** Result of sending a friend request. */
@Serializable
public sealed interface FriendRequestOutcome {

    /** The request is waiting for the other user's answer. */
    @Serializable
    public data object RequestSent : FriendRequestOutcome

    /** The other user had already asked us, so the friendship was accepted right away. */
    @Serializable
    public data object BecameFriends : FriendRequestOutcome
}
