package com.metoly.metochat.feature.groups.impl.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.connectivity.usecase.ObserveConnectivityUseCase
import com.metoly.metochat.core.domain.friend.usecase.LoadMoreFriendsUseCase
import com.metoly.metochat.core.domain.friend.usecase.ObserveFriendsUseCase
import com.metoly.metochat.core.domain.friend.usecase.SearchFriendsUseCase
import com.metoly.metochat.core.domain.group.usecase.AddGroupMembersUseCase
import com.metoly.metochat.core.domain.group.usecase.CreateGroupUseCase
import com.metoly.metochat.core.domain.group.usecase.LeaveGroupUseCase
import com.metoly.metochat.core.domain.group.usecase.LoadMoreGroupsUseCase
import com.metoly.metochat.core.domain.group.usecase.ObserveGroupsUseCase
import com.metoly.metochat.core.domain.group.usecase.RemoveGroupMemberUseCase
import com.metoly.metochat.core.domain.group.usecase.RenameGroupUseCase
import com.metoly.metochat.core.domain.group.usecase.UpdateGroupMemberRoleUseCase
import com.metoly.metochat.core.domain.group.usecase.UpdateGroupPhotoUseCase
import com.metoly.metochat.core.domain.user.usecase.ObserveCurrentUserProfileUseCase
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationKind
import com.metoly.metochat.core.model.conversation.ConversationParticipant
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.conversation.ConversationRole
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.core.ui.paging.FriendSearchController
import com.metoly.metochat.core.ui.paging.FriendSearchState
import com.metoly.metochat.core.ui.paging.LoadMoreController
import com.metoly.metochat.core.ui.user.MetoUserSearch
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch

/** Group list, creation and role-based member management. */
internal class GroupsViewModel(
    observeGroups: ObserveGroupsUseCase,
    loadMoreGroups: LoadMoreGroupsUseCase,
    observeFriends: ObserveFriendsUseCase,
    loadMoreFriends: LoadMoreFriendsUseCase,
    searchFriends: SearchFriendsUseCase,
    observeConnectivity: ObserveConnectivityUseCase,
    observeCurrentUserProfile: ObserveCurrentUserProfileUseCase,
    private val createGroup: CreateGroupUseCase,
    private val renameGroup: RenameGroupUseCase,
    private val addGroupMembers: AddGroupMembersUseCase,
    private val removeGroupMember: RemoveGroupMemberUseCase,
    private val updateGroupMemberRole: UpdateGroupMemberRoleUseCase,
    private val updateGroupPhoto: UpdateGroupPhotoUseCase,
    private val leaveGroup: LeaveGroupUseCase,
) : ViewModel() {

    private val _effects = Channel<GroupsEffect>(Channel.BUFFERED)
    val effects: Flow<GroupsEffect> = _effects.receiveAsFlow()

    private val local = MutableStateFlow(GroupsLocalState())

    private val groupsLoadMore = LoadMoreController(
        scope = viewModelScope,
        load = { loadMoreGroups() },
        onFailure = { error -> _effects.send(GroupsEffect.ShowGroupError(error)) },
    )
    private val friendsLoadMore = LoadMoreController(
        scope = viewModelScope,
        load = { loadMoreFriends() },
        onFailure = { error -> _effects.send(GroupsEffect.ShowFriendError(error)) },
    )

    /**
     * The friend search of the open dialog. It asks the server (the device only stores the pages it
     * has shown, R-PAGE-2) and falls back to matching the stored friends while the network is gone —
     * the dialogs show whichever is current.
     */
    private val friendSearch = FriendSearchController(
        scope = viewModelScope,
        search = { query, cursor -> searchFriends(query, cursor) },
        onFailure = { error -> _effects.send(GroupsEffect.ShowFriendError(error)) },
    )

    private val groups: Flow<PagedList<ConversationPreview>> = flow {
        emit(PagedList())
        var lastLoaded: PagedList<ConversationPreview>? = null
        observeGroups().collect { result ->
            when (result) {
                is AppResult.Success -> {
                    lastLoaded = result.data
                    emit(result.data)
                }
                is AppResult.Failure -> {
                    _effects.send(GroupsEffect.ShowGroupError(result.error))
                    emit(lastLoaded ?: PagedList(isLoaded = true))
                }
            }
        }
    }

    private val friends: Flow<PagedList<UserProfile>> = flow {
        emit(PagedList())
        var lastLoaded: PagedList<UserProfile>? = null
        observeFriends().collect { result ->
            when (result) {
                is AppResult.Success -> {
                    lastLoaded = result.data
                    emit(result.data)
                }
                is AppResult.Failure -> {
                    _effects.send(GroupsEffect.ShowFriendError(result.error))
                    emit(lastLoaded ?: PagedList(isLoaded = true))
                }
            }
        }
    }

    private val pages = combine(groups, friends, friendSearch.state) { groupPage, friendPage, search ->
        FriendsPage(groupPage, friendPage, search)
    }
    private val pagingStatus = combine(groupsLoadMore.status, friendsLoadMore.status) { group, friend ->
        group to friend
    }

    val state: StateFlow<GroupsUiState> = combine(
        pages,
        pagingStatus,
        observeConnectivity().onStart { emit(true) },
        observeCurrentUserProfile(),
        local,
    ) { page, (groupLoadStatus, friendLoadStatus), online, currentUser, localState ->
        val (groupPage, friendPage, search) = page
        val visibleGroups = groupPage.items.filter { it.kind == ConversationKind.Group }
        val groupRows = visibleGroups.map { it.toGroupRowUi() }.toImmutableList()
        // What the friend boxes list: the search results while a query is active, otherwise the
        // stored friends — and, with the server unreachable, the stored ones that match the query.
        val shownFriends = when {
            !search.isActive -> friendPage.items
            search.friends.isNotEmpty() -> search.friends
            !search.isLoaded -> emptyList()
            else -> MetoUserSearch.filter(friendPage.items, search.query)
        }
        val friendOptions = shownFriends.map { it.toGroupFriendUi() }.toImmutableList()
        val canLoadMoreFriends = if (search.isActive) search.hasMore else friendPage.hasMore
        // The pager's status while the list itself is shown, the search's own one while a query runs.
        val friendLoadMoreStatus = if (search.isActive) search.status else friendLoadStatus
        val currentUserId = currentUser?.id?.value
        val dialog = when (val active = localState.dialog) {
            null -> null
            is GroupsLocalDialog.Create -> GroupDialogUi.Create(
                title = active.title,
                selectedFriendIds = active.selectedFriendIds,
                friends = friendOptions,
                isFriendsLoading = if (search.isActive) !search.isLoaded else !friendPage.isLoaded,
                canLoadMoreFriends = canLoadMoreFriends,
                friendLoadMoreStatus = friendLoadMoreStatus,
                isCreating = active.isCreating,
                friendQuery = search.query,
                hasFriends = friendPage.items.isNotEmpty(),
            )
            is GroupsLocalDialog.Manage -> {
                val group = visibleGroups.firstOrNull { it.id.value == active.groupId }
                if (group == null) {
                    null
                } else {
                    val memberIds = group.participants.mapTo(mutableSetOf()) { it.profile.id.value }
                    GroupDialogUi.Manage(
                        groupId = active.groupId,
                        title = active.title,
                        currentTitle = group.title.orEmpty(),
                        members = group.participants.map { it.toGroupMemberUi() }.toImmutableList(),
                        photoPath = group.groupPhotoPath,
                        canManage = group.currentUserRole == ConversationRole.Admin,
                        currentUserId = currentUserId,
                        friends = friendOptions.filterNot { it.id in memberIds }.toImmutableList(),
                        isFriendsLoading = if (search.isActive) !search.isLoaded else !friendPage.isLoaded,
                        selectedFriendIds = active.selectedFriendIds,
                        canLoadMoreFriends = canLoadMoreFriends,
                        friendLoadMoreStatus = friendLoadMoreStatus,
                        isAddingMembers = active.isAddingMembers,
                        friendQuery = search.query,
                        hasFriends = friendPage.items.isNotEmpty(),
                        isSavingTitle = active.isSavingTitle,
                        isSavingMembers = active.isSavingMembers,
                        isSavingPhoto = active.isSavingPhoto,
                    )
                }
            }
            is GroupsLocalDialog.ConfirmLeave -> GroupDialogUi.ConfirmLeave(
                groupId = active.groupId,
                title = active.title,
                isLeaving = active.isLeaving,
            )
        }
        GroupsUiState(
            isLoading = !groupPage.isLoaded,
            groups = groupRows,
            isOffline = !online,
            canLoadMore = groupPage.hasMore,
            loadMoreStatus = groupLoadStatus,
            dialog = dialog,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), GroupsUiState())

    fun onAction(action: GroupsAction) {
        when (action) {
            GroupsAction.CreateClicked -> {
                friendSearch.search("")
                local.update { it.copy(dialog = GroupsLocalDialog.Create()) }
            }
            GroupsAction.DismissDialog -> dismissDialog()
            is GroupsAction.CreateTitleChanged -> updateCreate {
                copy(title = action.title.take(MAX_GROUP_TITLE_LENGTH))
            }
            is GroupsAction.ToggleCreateFriend -> toggleCreateFriend(action.friendId)
            GroupsAction.ConfirmCreate -> create()
            is GroupsAction.ManageClicked -> openManage(action.groupId)
            is GroupsAction.ManageTitleChanged -> updateManage {
                copy(title = action.title.take(MAX_GROUP_TITLE_LENGTH))
            }
            GroupsAction.SaveTitle -> saveTitle()
            is GroupsAction.GroupPhotoSelected -> savePhoto(action.photo)
            GroupsAction.ToggleAddMembers -> toggleAddMembers()
            is GroupsAction.ToggleAddFriend -> toggleAddFriend(action.friendId)
            GroupsAction.ConfirmAddMembers -> addMembers()
            is GroupsAction.RemoveMember -> removeMember(action.memberId)
            is GroupsAction.ChangeRole -> changeRole(action.memberId, action.role)
            GroupsAction.RequestLeave -> requestLeave()
            GroupsAction.ConfirmLeave -> leave()
            GroupsAction.LoadMoreGroups -> groupsLoadMore.loadMore()
            GroupsAction.RetryLoadMoreGroups -> groupsLoadMore.retry()
            is GroupsAction.FriendQueryChanged -> friendSearch.search(action.query)
            GroupsAction.LoadMoreFriends -> {
                if (friendSearch.state.value.isActive) friendSearch.loadMore() else friendsLoadMore.loadMore()
            }
            GroupsAction.RetryLoadMoreFriends -> {
                if (friendSearch.state.value.isActive) friendSearch.retry() else friendsLoadMore.retry()
            }
        }
    }

    private fun create() {
        val active = local.value.dialog as? GroupsLocalDialog.Create ?: return
        val title = active.title.trim()
        if (active.isCreating || title.isBlank() || active.selectedFriendIds.isEmpty()) return
        local.update { it.copy(dialog = active.copy(isCreating = true)) }
        viewModelScope.launch {
            when (val result = createGroup(title, active.selectedFriendIds.map(::UserId))) {
                is AppResult.Success -> {
                    local.update { it.copy(dialog = null) }
                    _effects.send(GroupsEffect.OpenChat(result.data.value))
                }
                is AppResult.Failure -> {
                    local.update { current ->
                        val dialog = current.dialog as? GroupsLocalDialog.Create
                        if (dialog == null) current else current.copy(dialog = dialog.copy(isCreating = false))
                    }
                    _effects.send(GroupsEffect.ShowGroupError(result.error))
                }
            }
        }
    }

    private fun openManage(groupId: String) {
        val group = state.value.groups.firstOrNull { it.id == groupId } ?: return
        friendSearch.search("")
        local.value = GroupsLocalState(
            dialog = GroupsLocalDialog.Manage(groupId = groupId, title = group.title),
        )
    }

    private fun saveTitle() {
        val active = local.value.dialog as? GroupsLocalDialog.Manage ?: return
        val manageUi = state.value.dialog as? GroupDialogUi.Manage ?: return
        val title = active.title.trim()
        val currentTitle = manageUi.currentTitle
        if (!manageUi.canManage || active.isSavingTitle || title.isBlank() || title == currentTitle) return
        local.update { it.copy(dialog = active.copy(title = title, isSavingTitle = true)) }
        viewModelScope.launch {
            when (val result = renameGroup(ConversationId(active.groupId), title)) {
                is AppResult.Success -> local.update { current ->
                    val dialog = current.dialog as? GroupsLocalDialog.Manage
                    if (dialog == null) current else current.copy(
                        dialog = dialog.copy(title = title, isSavingTitle = false),
                    )
                }
                is AppResult.Failure -> {
                    local.update { current ->
                        val dialog = current.dialog as? GroupsLocalDialog.Manage
                        if (dialog == null) current else current.copy(dialog = dialog.copy(isSavingTitle = false))
                    }
                    _effects.send(GroupsEffect.ShowGroupError(result.error))
                }
            }
        }
    }

    private fun savePhoto(photo: LocalFile) {
        val active = local.value.dialog as? GroupsLocalDialog.Manage ?: return
        val manageUi = state.value.dialog as? GroupDialogUi.Manage ?: return
        if (!manageUi.canManage || active.isSavingPhoto || active.isSavingTitle || active.isSavingMembers) return
        local.update { it.copy(dialog = active.copy(isSavingPhoto = true)) }
        viewModelScope.launch {
            when (val result = updateGroupPhoto(ConversationId(active.groupId), photo)) {
                is AppResult.Success -> local.update { current ->
                    val dialog = current.dialog as? GroupsLocalDialog.Manage
                    if (dialog == null) current else current.copy(dialog = dialog.copy(isSavingPhoto = false))
                }
                is AppResult.Failure -> {
                    local.update { current ->
                        val dialog = current.dialog as? GroupsLocalDialog.Manage
                        if (dialog == null) current else current.copy(dialog = dialog.copy(isSavingPhoto = false))
                    }
                    _effects.send(GroupsEffect.ShowGroupError(result.error))
                }
            }
        }
    }

    private fun addMembers() {
        val active = local.value.dialog as? GroupsLocalDialog.Manage ?: return
        val manageUi = state.value.dialog as? GroupDialogUi.Manage ?: return
        if (!manageUi.canManage || active.isSavingMembers || active.selectedFriendIds.isEmpty()) return
        local.update { it.copy(dialog = active.copy(isSavingMembers = true)) }
        viewModelScope.launch {
            when (val result = addGroupMembers(
                ConversationId(active.groupId),
                active.selectedFriendIds.map(::UserId),
            )) {
                is AppResult.Success -> {
                    // The members arrived: the picker closes, and its search goes with it.
                    friendSearch.search("")
                    local.update { current ->
                        val dialog = current.dialog as? GroupsLocalDialog.Manage
                        if (dialog == null) current else current.copy(
                            dialog = dialog.copy(
                                isAddingMembers = false,
                                selectedFriendIds = emptySet(),
                                isSavingMembers = false,
                            ),
                        )
                    }
                }
                is AppResult.Failure -> {
                    local.update { current ->
                        val dialog = current.dialog as? GroupsLocalDialog.Manage
                        if (dialog == null) current else current.copy(dialog = dialog.copy(isSavingMembers = false))
                    }
                    _effects.send(GroupsEffect.ShowGroupError(result.error))
                }
            }
        }
    }

    private fun removeMember(memberId: String) {
        val active = local.value.dialog as? GroupsLocalDialog.Manage ?: return
        if (active.isSavingMembers || state.value.dialog !is GroupDialogUi.Manage) return
        val manageUi = state.value.dialog as GroupDialogUi.Manage
        if (!manageUi.canManage || manageUi.currentUserId == memberId) return
        local.update { it.copy(dialog = active.copy(isSavingMembers = true)) }
        viewModelScope.launch {
            when (val result = removeGroupMember(ConversationId(active.groupId), UserId(memberId))) {
                is AppResult.Success -> local.update { current ->
                    val dialog = current.dialog as? GroupsLocalDialog.Manage
                    if (dialog == null) current else current.copy(dialog = dialog.copy(isSavingMembers = false))
                }
                is AppResult.Failure -> {
                    local.update { current ->
                        val dialog = current.dialog as? GroupsLocalDialog.Manage
                        if (dialog == null) current else current.copy(dialog = dialog.copy(isSavingMembers = false))
                    }
                    _effects.send(GroupsEffect.ShowGroupError(result.error))
                }
            }
        }
    }

    private fun changeRole(memberId: String, role: ConversationRole) {
        val active = local.value.dialog as? GroupsLocalDialog.Manage ?: return
        val manageUi = state.value.dialog as? GroupDialogUi.Manage ?: return
        if (active.isSavingMembers || !manageUi.canManage || manageUi.currentUserId == memberId) return
        local.update { it.copy(dialog = active.copy(isSavingMembers = true)) }
        viewModelScope.launch {
            when (val result = updateGroupMemberRole(ConversationId(active.groupId), UserId(memberId), role)) {
                is AppResult.Success -> local.update { current ->
                    val dialog = current.dialog as? GroupsLocalDialog.Manage
                    if (dialog == null) current else current.copy(dialog = dialog.copy(isSavingMembers = false))
                }
                is AppResult.Failure -> {
                    local.update { current ->
                        val dialog = current.dialog as? GroupsLocalDialog.Manage
                        if (dialog == null) current else current.copy(dialog = dialog.copy(isSavingMembers = false))
                    }
                    _effects.send(GroupsEffect.ShowGroupError(result.error))
                }
            }
        }
    }

    private fun requestLeave() {
        val active = local.value.dialog as? GroupsLocalDialog.Manage ?: return
        local.value = GroupsLocalState(dialog = GroupsLocalDialog.ConfirmLeave(active.groupId, active.title))
    }

    private fun leave() {
        val active = local.value.dialog as? GroupsLocalDialog.ConfirmLeave ?: return
        if (active.isLeaving) return
        local.update { it.copy(dialog = active.copy(isLeaving = true)) }
        viewModelScope.launch {
            when (val result = leaveGroup(ConversationId(active.groupId))) {
                is AppResult.Success -> local.update { it.copy(dialog = null) }
                is AppResult.Failure -> {
                    local.update { current ->
                        val dialog = current.dialog as? GroupsLocalDialog.ConfirmLeave
                        if (dialog == null) current else current.copy(dialog = dialog.copy(isLeaving = false))
                    }
                    _effects.send(GroupsEffect.ShowGroupError(result.error))
                }
            }
        }
    }

    private fun toggleCreateFriend(friendId: String) {
        updateCreate {
            val selected = selectedFriendIds
            copy(selectedFriendIds = if (friendId in selected) selected - friendId else selected + friendId)
        }
    }

    private fun toggleAddMembers() {
        val manageUi = state.value.dialog as? GroupDialogUi.Manage ?: return
        if (!manageUi.canManage) return
        // Hiding the list also drops the query that filtered it: the box is gone with the list.
        if (manageUi.isAddingMembers) friendSearch.search("")
        updateManage {
            copy(isAddingMembers = !isAddingMembers, selectedFriendIds = emptySet())
        }
    }

    private fun toggleAddFriend(friendId: String) {
        val manageUi = state.value.dialog as? GroupDialogUi.Manage ?: return
        if (!manageUi.canManage || !manageUi.isAddingMembers) return
        updateManage {
            val selected = selectedFriendIds
            copy(selectedFriendIds = if (friendId in selected) selected - friendId else selected + friendId)
        }
    }

    private inline fun updateCreate(transform: GroupsLocalDialog.Create.() -> GroupsLocalDialog.Create) {
        local.update { current ->
            val active = current.dialog as? GroupsLocalDialog.Create ?: return@update current
            current.copy(dialog = active.transform())
        }
    }

    private inline fun updateManage(transform: GroupsLocalDialog.Manage.() -> GroupsLocalDialog.Manage) {
        local.update { current ->
            val active = current.dialog as? GroupsLocalDialog.Manage ?: return@update current
            current.copy(dialog = active.transform())
        }
    }

    private fun dismissDialog() {
        val before = local.value
        val dismissed = local.updateAndGet { current ->
            when (val active = current.dialog) {
                is GroupsLocalDialog.Create -> if (active.isCreating) current else GroupsLocalState()
                is GroupsLocalDialog.Manage -> {
                    if (active.isSavingTitle || active.isSavingMembers || active.isSavingPhoto) current else GroupsLocalState()
                }
                is GroupsLocalDialog.ConfirmLeave -> if (active.isLeaving) current else {
                    GroupsLocalState(dialog = GroupsLocalDialog.Manage(active.groupId, active.title))
                }
                null -> current
            }
        }
        // The next dialog starts from its own list, not from what the closed one searched for — but a
        // refusal to close (a running request) keeps everything, search included.
        if (dismissed != before) friendSearch.search("")
    }

    private fun ConversationPreview.toGroupRowUi(): GroupRowUi = GroupRowUi(
        id = id.value,
        title = title.orEmpty(),
        memberCount = participants.size,
        unreadCount = unreadCount,
        photoPath = groupPhotoPath,
    )

    private fun UserProfile.toGroupFriendUi(): GroupFriendUi = GroupFriendUi(
        id = id.value,
        title = displayName?.takeIf(String::isNotBlank) ?: "@$username",
        handle = "@$username",
        avatarUrl = avatarUrl,
    )

    private fun ConversationParticipant.toGroupMemberUi(): GroupMemberUi = GroupMemberUi(
        id = profile.id.value,
        title = profile.displayName?.takeIf(String::isNotBlank) ?: "@${profile.username}",
        handle = "@${profile.username}",
        avatarUrl = profile.avatarUrl,
        role = role,
    )

    /** The three lists one dialog needs: the groups, the friends and the current friend search. */
    private data class FriendsPage(
        val groups: PagedList<ConversationPreview>,
        val friends: PagedList<UserProfile>,
        val search: FriendSearchState,
    )

    private data class GroupsLocalState(val dialog: GroupsLocalDialog? = null)

    private sealed interface GroupsLocalDialog {
        data class Create(
            val title: String = "",
            val selectedFriendIds: Set<String> = emptySet(),
            val isCreating: Boolean = false,
        ) : GroupsLocalDialog

        data class Manage(
            val groupId: String,
            val title: String,
            val selectedFriendIds: Set<String> = emptySet(),
            val isAddingMembers: Boolean = false,
            val isSavingTitle: Boolean = false,
            val isSavingMembers: Boolean = false,
            val isSavingPhoto: Boolean = false,
        ) : GroupsLocalDialog

        data class ConfirmLeave(
            val groupId: String,
            val title: String,
            val isLeaving: Boolean = false,
        ) : GroupsLocalDialog
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
        const val MAX_GROUP_TITLE_LENGTH = 64
    }
}
