@file:Suppress("RedundantSuppression", "SpellCheckingInspection")
@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.profile.impl.ui.blocked

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import com.metoly.metochat.core.model.friend.BlockedUser
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.user.UserId
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/**
 * One row of the blocked-accounts sheet. The screen words the name and handle from the domain row
 * once, in [toUi], so a composable never decides how a person is named (R-DC-7).
 */
@Immutable
@Serializable
internal data class BlockedUserUi(
    val userId: UserId,
    val name: String,
    val handle: String,
    val avatarUrl: String?,
)

internal fun BlockedUser.toUi(): BlockedUserUi = BlockedUserUi(
    userId = userId,
    name = name,
    handle = handle,
    avatarUrl = avatarUrl,
)

/**
 * What the sheet shows. [isLoaded] is the paged-list rule (R-PAGE-4): until the first answer the
 * sheet shows placeholders, never "no blocked accounts". [loadError] keeps the old list on screen
 * and offers a retry instead of turning a failure into an empty state.
 *
 * @property confirmation the account waiting for the user to answer "Unblock?"; `null` when none.
 * @property busyUserId the row whose unblock is on its way; only one action runs at a time.
 */
@Immutable
@Serializable
internal data class BlockedUsersUiState(
    val users: ImmutableList<BlockedUserUi> = persistentListOf(),
    val isLoading: Boolean = false,
    val isLoaded: Boolean = false,
    val hasMore: Boolean = false,
    val loadError: FriendError? = null,
    val confirmation: BlockedUserUi? = null,
    val busyUserId: String? = null,
) {
    val isEmpty: Boolean get() = isLoaded && users.isEmpty() && loadError == null
}

@Serializable
internal sealed interface BlockedUsersAction {

    /** The sheet opened: read the first page. Idempotent while a read is running. */
    @Serializable
    data object Open : BlockedUsersAction

    @Serializable
    data object RetryClicked : BlockedUsersAction

    /** The list is near its end (`LoadMoreNearEnd`); the ViewModel guards duplicate requests. */
    @Serializable
    data object LoadMore : BlockedUsersAction

    @Serializable
    data object RetryLoadMore : BlockedUsersAction

    @Serializable
    data class UnblockClicked(val user: BlockedUserUi) : BlockedUsersAction

    @Serializable
    data object ConfirmUnblock : BlockedUsersAction

    @Serializable
    data object DismissConfirmation : BlockedUsersAction

    /** The toast's way back: puts the block back. */
    @Serializable
    data class Undo(val user: BlockedUserUi) : BlockedUsersAction
}

/** What the sheet says out loud; the list itself follows the repository. */
@Serializable
internal sealed interface BlockedUsersEffect {

    /** The row left the list, so a toast reports it and offers the Undo (R-COMP-43). */
    @Serializable
    data class Unblocked(val user: BlockedUserUi) : BlockedUsersEffect

    /** Undo succeeded: the account is blocked again and back at the top of the list. */
    @Serializable
    data class Restored(val user: BlockedUserUi) : BlockedUsersEffect

    @Serializable
    data class Failed(val error: FriendError) : BlockedUsersEffect
}
