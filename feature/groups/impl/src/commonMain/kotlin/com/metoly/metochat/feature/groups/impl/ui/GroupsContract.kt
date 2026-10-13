@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.groups.impl.ui

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import com.metoly.metochat.core.model.conversation.ConversationRole
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.group.GroupError
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

@Immutable
@Serializable
internal data class GroupsUiState(
    val isLoading: Boolean = true,
    val groups: ImmutableList<GroupRowUi> = persistentListOf(),
    val isOffline: Boolean = false,
    val canLoadMore: Boolean = false,
    val loadMoreStatus: LoadMoreStatus = LoadMoreStatus.Idle,
    val dialog: GroupDialogUi? = null,
)

@Immutable
@Serializable
internal data class GroupRowUi(
    val id: String,
    val title: String,
    val memberCount: Int,
    val unreadCount: Int,
    val photoPath: String? = null,
)

@Immutable
@Serializable
internal data class GroupFriendUi(
    val id: String,
    val title: String,
    val handle: String,
    val avatarUrl: String?,
)

@Immutable
@Serializable
internal data class GroupMemberUi(
    val id: String,
    val title: String,
    val handle: String,
    val avatarUrl: String?,
    val role: ConversationRole,
)

@Immutable
@Serializable
internal sealed interface GroupDialogUi {

    @Serializable
    data class Create(
        val title: String,
        val selectedFriendIds: Set<String>,
        val friends: ImmutableList<GroupFriendUi>,
        val isFriendsLoading: Boolean,
        val canLoadMoreFriends: Boolean,
        val friendLoadMoreStatus: LoadMoreStatus,
        val isCreating: Boolean,
        /** The normalized term [friends] are the matches of; blank lists everybody. */
        val friendQuery: String = "",
        /** The device knows friends at all — without them there is nothing to search. */
        val hasFriends: Boolean = false,
    ) : GroupDialogUi

    @Serializable
    data class Manage(
        val groupId: String,
        val title: String,
        val currentTitle: String,
        val members: ImmutableList<GroupMemberUi>,
        val photoPath: String? = null,
        val canManage: Boolean,
        val currentUserId: String?,
        val friends: ImmutableList<GroupFriendUi>,
        val isFriendsLoading: Boolean,
        val selectedFriendIds: Set<String>,
        val canLoadMoreFriends: Boolean,
        val friendLoadMoreStatus: LoadMoreStatus,
        val isAddingMembers: Boolean,
        val isSavingTitle: Boolean,
        val isSavingMembers: Boolean,
        val isSavingPhoto: Boolean = false,
        /** The normalized term [friends] are the matches of; blank lists everybody. */
        val friendQuery: String = "",
        /** The device knows friends at all — without them there is nothing to add. */
        val hasFriends: Boolean = false,
    ) : GroupDialogUi

    @Serializable
    data class ConfirmLeave(
        val groupId: String,
        val title: String,
        val isLeaving: Boolean,
    ) : GroupDialogUi
}

@Serializable
internal sealed interface GroupsAction {

    @Serializable
    data object CreateClicked : GroupsAction

    @Serializable
    data object DismissDialog : GroupsAction

    @Serializable
    data class CreateTitleChanged(val title: String) : GroupsAction

    @Serializable
    data class ToggleCreateFriend(val friendId: String) : GroupsAction

    @Serializable
    data object ConfirmCreate : GroupsAction

    @Serializable
    data class ManageClicked(val groupId: String) : GroupsAction

    @Serializable
    data class ManageTitleChanged(val title: String) : GroupsAction

    @Serializable
    data object SaveTitle : GroupsAction

    @Serializable
    data class GroupPhotoSelected(val photo: LocalFile) : GroupsAction

    @Serializable
    data object ToggleAddMembers : GroupsAction

    @Serializable
    data class ToggleAddFriend(val friendId: String) : GroupsAction

    @Serializable
    data object ConfirmAddMembers : GroupsAction

    @Serializable
    data class RemoveMember(val memberId: String) : GroupsAction

    @Serializable
    data class ChangeRole(val memberId: String, val role: ConversationRole) : GroupsAction

    @Serializable
    data object RequestLeave : GroupsAction

    @Serializable
    data object ConfirmLeave : GroupsAction

    @Serializable
    data object LoadMoreGroups : GroupsAction

    @Serializable
    data object RetryLoadMoreGroups : GroupsAction

    /** A friend search box settled on this query (`MetoUserSearch.DEBOUNCE_MILLIS` after the edit). */
    @Serializable
    data class FriendQueryChanged(val query: String) : GroupsAction

    @Serializable
    data object LoadMoreFriends : GroupsAction

    @Serializable
    data object RetryLoadMoreFriends : GroupsAction
}

@Serializable
internal sealed interface GroupsEffect {

    @Serializable
    data class OpenChat(val conversationId: String) : GroupsEffect

    @Serializable
    data class ShowGroupError(val error: GroupError) : GroupsEffect

    @Serializable
    data class ShowFriendError(val error: FriendError) : GroupsEffect
}
