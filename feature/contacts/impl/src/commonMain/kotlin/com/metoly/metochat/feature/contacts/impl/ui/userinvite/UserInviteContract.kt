@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.ui.userinvite

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.feature.contacts.impl.ui.model.ContactUi
import kotlinx.serialization.Serializable

@Serializable
internal enum class InviteLoadStatus {
    Loading,
    Ready,
    Invalid,
    NotFound,
    IsMe,
    Failed,
}

@Serializable
internal enum class InviteRequestStatus { NotSent, Sending, RequestSent, Friends }

@Immutable
@Serializable
internal data class UserInviteUiState(
    val handle: String? = null,
    val status: InviteLoadStatus = InviteLoadStatus.Loading,
    val user: ContactUi? = null,
    val requestStatus: InviteRequestStatus = InviteRequestStatus.NotSent,
    val error: FriendError? = null,
)

@Serializable
internal sealed interface UserInviteAction {
    @Serializable
    data object RetryClicked : UserInviteAction

    @Serializable
    data object SendRequestClicked : UserInviteAction
}

@Serializable
internal sealed interface UserInviteEffect {
    @Serializable
    data class RequestSent(val handle: String) : UserInviteEffect

    @Serializable
    data class NowFriends(val handle: String) : UserInviteEffect

    /** An idempotent server outcome: the requested relationship state already exists. */
    @Serializable
    data class ShowInfo(val reason: FriendError) : UserInviteEffect

    @Serializable
    data class ShowError(val error: FriendError) : UserInviteEffect
}
