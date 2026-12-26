@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui.blocked

import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.feature.profile.impl.resources.Res
import com.metoly.metochat.feature.profile.impl.resources.profile_error_network
import com.metoly.metochat.feature.profile.impl.resources.profile_error_session_expired
import com.metoly.metochat.feature.profile.impl.resources.profile_error_unknown
import org.jetbrains.compose.resources.StringResource

/**
 * The toast/banner wording of a failed blocked-accounts request. ADR 0029 §3: `Blocked` is a
 * private reason and must read exactly like an unexplained failure, even here on the blocker's own
 * screen — a distinct sentence would be a differential oracle.
 */
internal fun FriendError.message(): StringResource = when (this) {
    FriendError.Network -> Res.string.profile_error_network
    FriendError.SessionExpired -> Res.string.profile_error_session_expired
    FriendError.UserNotFound,
    FriendError.CannotAddYourself,
    FriendError.AlreadyFriends,
    FriendError.RequestAlreadySent,
    FriendError.RequestNotFound,
    FriendError.Blocked,
    FriendError.Unknown,
    -> Res.string.profile_error_unknown
}
