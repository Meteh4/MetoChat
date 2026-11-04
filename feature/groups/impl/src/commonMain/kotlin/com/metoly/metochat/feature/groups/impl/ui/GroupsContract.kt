@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.groups.impl.ui

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationRole
import com.metoly.metochat.core.model.conversation.LastMessagePreview
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.group.GroupError
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.notification.MuteDuration
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.core.ui.time.DateLabel
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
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
    /** Keep an unfinished exit visible until an authenticated status confirms server revocation.
     * A retained peer's later MLS rekey does not gate completion of this account's exit. */
    val pendingLeave: Boolean = false,
    val isSearchOpen: Boolean = false,
    val query: String = "",
    val isSearchFailed: Boolean = false,
) {
    /** A loaded main list with no rows, not a loading, failed search, or narrowed result. */
    val isEmptyMainList: Boolean
        get() = !isLoading && groups.isEmpty() && query.isBlank() && !isSearchFailed

    /** An offline cache miss is not evidence that the account has no groups. */
    val isWelcomeEmpty: Boolean
        get() = isEmptyMainList && !isOffline
}

@Immutable
@Serializable
internal data class GroupRowUi(
    val id: String,
    val title: String,
    val memberCount: Int,
    val unreadCount: Int,
    val photoPath: String? = null,
    /** Authenticated inline MLS image; never persist this UI-only data URI. */
    @Transient val photoInline: String? = null,
    val lastMessage: LastMessagePreview? = null,
    val senderName: String? = null,
    val senderAvatarUrl: String? = null,
    val isLastMessageMine: Boolean = false,
    val timestamp: DateLabel? = null,
)

@Immutable
@Serializable
internal data class GroupFriendUi(
    val id: String,
    val title: String,
    val handle: String,
    val avatarUrl: String?,
    val isOnline: Boolean = false,
)

@Immutable
@Serializable
internal data class GroupMemberUi(
    val id: String,
    val title: String,
    val handle: String,
    val avatarUrl: String?,
    val role: ConversationRole,
    val isOnline: Boolean? = null,
)

@Immutable
@Serializable
internal sealed interface GroupDialogUi {

    /**
     * A new group: its name, an optional photo picked on the device ([photoUri], uploaded once the
     * group exists) and the friends chosen so far — [selectedFriends] in the order they were
     * picked, whatever the list below shows, so a search cannot hide a choice already made.
     */
    @Serializable
    data class Create(
        val title: String,
        val selectedFriendIds: Set<String>,
        val friends: ImmutableList<GroupFriendUi>,
        val isFriendsLoading: Boolean,
        val canLoadMoreFriends: Boolean,
        val friendLoadMoreStatus: LoadMoreStatus,
        val isCreating: Boolean,
        /** The same reserved MLS group is being retried; name and membership are frozen. */
        val isSetupPending: Boolean = false,
        /** The group is sendable; only its selected photo has not received an exact MLS ACK. */
        val isPhotoPending: Boolean = false,
        /** The normalized term [friends] are the matches of; blank lists everybody. */
        val friendQuery: String = "",
        /** The device knows friends at all — without them there is nothing to search. */
        val hasFriends: Boolean = false,
        val selectedFriends: ImmutableList<GroupFriendUi> = persistentListOf(),
        val photoUri: String? = null,
    ) : GroupDialogUi

    /**
     * A group's settings (ADR 0018): the overview sheet and, over it, whichever [page] is open.
     * [title] is the group's name as stored; the rename page keeps its own draft.
     *
     * @property members Administrators first, then the rest in list order.
     * @property pendingRemoval The member the administrator is about to remove, while asked to confirm.
     */
    @Serializable
    data class Manage(
        val groupId: String,
        val title: String,
        val members: ImmutableList<GroupMemberUi>,
        val adminCount: Int,
        val photoPath: String? = null,
        /** Authenticated inline MLS image, excluded from serialized UI state. */
        @Transient val photoInline: String? = null,
        val canManage: Boolean,
        val currentUserId: String?,
        val page: GroupSettingsPage = GroupSettingsPage.Overview,
        val notifications: GroupNotificationsUi = GroupNotificationsUi(),
        val friends: ImmutableList<GroupFriendUi>,
        val isFriendsLoading: Boolean,
        val selectedFriendIds: Set<String>,
        val canLoadMoreFriends: Boolean,
        val friendLoadMoreStatus: LoadMoreStatus,
        val isAddingMembers: Boolean,
        val isSavingTitle: Boolean,
        val isSavingMembers: Boolean,
        val isSavingPhoto: Boolean = false,
        val pendingRemoval: GroupMemberUi? = null,
        val isLeaveConfirmationVisible: Boolean = false,
        val isLeaving: Boolean = false,
        val leavePending: Boolean = false,
        /** The normalized term [friends] are the matches of; blank lists everybody. */
        val friendQuery: String = "",
        /** The device knows friends at all — without them there is nothing to add. */
        val hasFriends: Boolean = false,
        /** The friends chosen to add, in the order they were picked, whatever [friends] shows. */
        val selectedFriends: ImmutableList<GroupFriendUi> = persistentListOf(),
    ) : GroupDialogUi {
        /** A request is on its way; the sheets wait for it and cannot be dismissed meanwhile. */
        val isBusy: Boolean
            get() = isSavingTitle || isSavingMembers || isSavingPhoto || notifications.isSaving || isLeaving
    }
}

/** Which sheet of the group settings is open over the overview. */
@Serializable
internal enum class GroupSettingsPage { Overview, Photo, Name, Members }

/**
 * Whether this group is silenced for the signed-in user, and until when.
 *
 * @property mutedUntil When the mute ends, or `null` while not muted or muted until further notice.
 */
@Immutable
@Serializable
internal data class GroupNotificationsUi(
    val isMuted: Boolean = false,
    val mutedUntil: MuteEndUi? = null,
    val isSaving: Boolean = false,
)

/** The end of a mute, ready to show: a time today, or a day and a time. */
@Immutable
@Serializable
internal sealed interface MuteEndUi {
    @Serializable
    data class Today(val time: String) : MuteEndUi

    @Serializable
    data class OnDay(val day: DateLabel, val time: String) : MuteEndUi
}

@Serializable
internal sealed interface GroupsAction {

    @Serializable
    data object OpenSearch : GroupsAction

    @Serializable
    data object CloseSearch : GroupsAction

    @Serializable
    data class SearchQueryChanged(val query: String) : GroupsAction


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

    /** The title is confirmed; enter the group without pretending its photo was saved. */
    @Serializable
    data object OpenCreatedGroup : GroupsAction

    @Serializable
    data class ManageClicked(val groupId: String) : GroupsAction

    /** A member of the open group was tapped: their contact info opens (ADR 0029). */
    @Serializable
    data class OpenMember(val memberId: String) : GroupsAction

    /** Opens one of the group settings sheets over the overview. */
    @Serializable
    data class OpenSettingsPage(val page: GroupSettingsPage) : GroupsAction

    /** Closes the open settings sheet; the overview stays. */
    @Serializable
    data object CloseSettingsPage : GroupsAction

    @Serializable
    data class SaveTitle(val title: String) : GroupsAction

    @Serializable
    data class GroupPhotoSelected(val photo: LocalFile) : GroupsAction

    @Serializable
    data object RemoveGroupPhoto : GroupsAction

    @Serializable
    data class MuteGroup(val duration: MuteDuration) : GroupsAction

    @Serializable
    data object UnmuteGroup : GroupsAction

    @Serializable
    data object ToggleAddMembers : GroupsAction

    @Serializable
    data class ToggleAddFriend(val friendId: String) : GroupsAction

    @Serializable
    data object ConfirmAddMembers : GroupsAction

    /** Asks to confirm removing this member; [ConfirmRemoveMember] removes them. */
    @Serializable
    data class RemoveMember(val memberId: String) : GroupsAction

    @Serializable
    data object ConfirmRemoveMember : GroupsAction

    @Serializable
    data object DismissRemoveMember : GroupsAction

    @Serializable
    data class ChangeRole(val memberId: String, val role: ConversationRole) : GroupsAction

    @Serializable
    data object RequestLeave : GroupsAction

    @Serializable
    data object ConfirmLeave : GroupsAction

    @Serializable
    data object DismissLeave : GroupsAction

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

    /** The contact info of a member (ADR 0029). */
    @Serializable
    data class OpenContact(val userId: String) : GroupsEffect

    /** The signed-in user left the group: whatever showed it is left too. */
    @Serializable
    data class LeftGroup(val conversationId: String) : GroupsEffect

    /** The request was persisted, but this account has NOT left the MLS group. */
    @Serializable
    data object LeaveRequested : GroupsEffect

    @Serializable
    data class ShowGroupError(val error: GroupError) : GroupsEffect

    @Serializable
    data class ShowFriendError(val error: FriendError) : GroupsEffect

    /** Silencing the group, or switching its notifications back on, was refused. */
    @Serializable
    data class ShowMuteError(val error: ConversationError) : GroupsEffect

    /**
     * The group exists and opens, but the photo picked for it could not be uploaded; it can be
     * added from the group's settings. Sent after [OpenChat], so it is shown over the chat.
     */
    @Serializable
    data object ShowGroupPhotoNotUploaded : GroupsEffect
}
