@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.contacts.impl.ui.addfriend

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.validation.UsernameValidationError
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.feature.contacts.impl.ui.model.ContactUi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/**
 * Split into the independent sections of the sheet, so each recomposes only for its own changes.
 *
 * @property me The signed-in user, whose username the sheet offers to copy; `null` until the
 * profile is known (the tile is left out, not shown empty).
 */
@Immutable
@Serializable
internal data class AddFriendUiState(
    val search: UserSearchUiState = UserSearchUiState(),
    val incomingRequests: IncomingRequestsUiState = IncomingRequestsUiState(),
    val me: ContactUi? = null,
)

@Immutable
@Serializable
internal data class UserSearchUiState(
    val nicknameError: UsernameValidationError? = null,
    val isSearching: Boolean = false,
    val foundUser: FoundUserUi? = null,
)

@Immutable
@Serializable
internal data class FoundUserUi(
    val user: ContactUi,
    val requestStatus: OutgoingRequestStatus = OutgoingRequestStatus.NotSent,
)

@Serializable
internal enum class OutgoingRequestStatus { NotSent, Sending, Sent }

@Immutable
@Serializable
internal data class IncomingRequestsUiState(
    val isLoading: Boolean = true,
    val requests: ImmutableList<IncomingRequestUi> = persistentListOf(),
    val canLoadMore: Boolean = false,
    val loadMoreStatus: LoadMoreStatus = LoadMoreStatus.Idle,
)

/** @property isResponding an accept / reject call for this request is in flight. */
@Immutable
@Serializable
internal data class IncomingRequestUi(
    val id: String,
    val requester: ContactUi,
    val isResponding: Boolean = false,
)

@Serializable
internal sealed interface AddFriendAction {

    /** The nickname text lives in the screen's `TextFieldState` (R-PERF-10) and is passed on submit. */
    @Serializable
    data class SearchClicked(val nickname: String) : AddFriendAction

    @Serializable
    data object NicknameEdited : AddFriendAction

    @Serializable
    data object SendRequestClicked : AddFriendAction

    @Serializable
    data class RespondClicked(val requestId: String, val accept: Boolean) : AddFriendAction

    /** The request list was scrolled near its end. */
    @Serializable
    data object LoadMoreRequests : AddFriendAction

    @Serializable
    data object RetryLoadMoreRequests : AddFriendAction
}

@Serializable
internal sealed interface AddFriendEffect {

    @Serializable
    data class RequestSent(val nickname: String) : AddFriendEffect

    /** Sending (the other user had already asked us) or accepting made us friends. */
    @Serializable
    data class NowFriends(val nickname: String) : AddFriendEffect

    @Serializable
    data object RequestRejected : AddFriendEffect

    @Serializable
    data class ShowError(val error: FriendError) : AddFriendEffect
}
