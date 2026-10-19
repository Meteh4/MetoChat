@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.friend

import kotlinx.serialization.Serializable

/**
 * Where the signed-in user stands with another user (ADR 0029): the friendship between them and
 * whether the signed-in user has blocked the other. A block the other user made is never revealed.
 */
@Serializable
public data class UserRelationship(
    val friendship: FriendshipState = FriendshipState.None,
    val isBlockedByMe: Boolean = false,
) {
    public companion object {
        /** Two users with nothing between them. */
        public val None: UserRelationship = UserRelationship()
    }
}

/** The friendship between the signed-in user and another user. */
@Serializable
public sealed interface FriendshipState {

    /** Not friends, no request pending. */
    @Serializable
    public data object None : FriendshipState

    /** The signed-in user asked and waits for the answer. */
    @Serializable
    public data object RequestSent : FriendshipState

    /** The other user asked; [requestId] answers it. */
    @Serializable
    public data class RequestReceived(val requestId: FriendRequestId) : FriendshipState

    @Serializable
    public data object Friends : FriendshipState
}

/** Why a user is reported; the keys are what the server stores. */
@Serializable
public enum class ReportReason(public val key: String) {
    Spam("spam"),
    Harassment("harassment"),
    Inappropriate("inappropriate"),
    Impersonation("impersonation"),
    Other("other"),
    ;

    public companion object {
        /** Mirrors the database check on `user_reports.details`. */
        public const val MAX_DETAILS_LENGTH: Int = 500
    }
}
