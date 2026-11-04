@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.groups.impl.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.connectivity.usecase.ObserveConnectivityUseCase
import com.metoly.metochat.core.domain.conversation.usecase.ObserveConversationUseCase
import com.metoly.metochat.core.domain.friend.usecase.LoadMoreFriendsUseCase
import com.metoly.metochat.core.domain.friend.usecase.ObserveFriendsUseCase
import com.metoly.metochat.core.domain.friend.usecase.SearchFriendsUseCase
import com.metoly.metochat.core.domain.group.usecase.AddGroupMembersUseCase
import com.metoly.metochat.core.domain.group.usecase.CreateGroupUseCase
import com.metoly.metochat.core.domain.group.usecase.LeaveGroupUseCase
import com.metoly.metochat.core.domain.group.usecase.GetGroupLeaveStatusUseCase
import com.metoly.metochat.core.domain.group.usecase.LoadMoreGroupsUseCase
import com.metoly.metochat.core.domain.group.usecase.ObserveGroupsUseCase
import com.metoly.metochat.core.domain.group.usecase.SearchGroupsUseCase
import com.metoly.metochat.core.domain.group.usecase.RemoveGroupMemberUseCase
import com.metoly.metochat.core.domain.group.usecase.RemoveGroupPhotoUseCase
import com.metoly.metochat.core.domain.group.usecase.RenameGroupUseCase
import com.metoly.metochat.core.domain.group.usecase.UpdateGroupMemberRoleUseCase
import com.metoly.metochat.core.domain.group.usecase.UpdateGroupPhotoUseCase
import com.metoly.metochat.core.domain.notification.usecase.SetConversationMutedUseCase
import com.metoly.metochat.core.domain.presence.usecase.ObserveOnlineUsersUseCase
import com.metoly.metochat.core.domain.user.usecase.ObserveCurrentUserProfileUseCase
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationKind
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.conversation.ConversationRole
import com.metoly.metochat.core.model.conversation.foldConversationSearch
import com.metoly.metochat.core.model.group.GroupError
import com.metoly.metochat.core.model.group.GroupLeaveStatus
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.notification.MuteDuration
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.core.ui.paging.GroupSearchController
import com.metoly.metochat.core.ui.paging.GroupSearchState
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.core.ui.paging.FriendSearchController
import com.metoly.metochat.core.ui.paging.FriendSearchState
import com.metoly.metochat.core.ui.paging.LoadMoreController
import com.metoly.metochat.core.ui.time.MetoDateTimeFormatter
import com.metoly.metochat.core.ui.user.MetoUserSearch
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.uuid.Uuid
import kotlin.time.Duration.Companion.seconds
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone

/**
 * Group list, creation and role-based member management. With a [pinnedGroupId] the view model
 * serves the group info screen instead of the tab (ADR 0029): that group's settings are open
 * from the start, and the group is read on its own — it need not be among the loaded pages of
 * the list — so the screen shows it whatever the list holds.
 */
internal class GroupsViewModel(
    observeGroups: ObserveGroupsUseCase,
    loadMoreGroups: LoadMoreGroupsUseCase,
    observeFriends: ObserveFriendsUseCase,
    loadMoreFriends: LoadMoreFriendsUseCase,
    searchFriends: SearchFriendsUseCase,
    searchGroups: SearchGroupsUseCase,
    observeConnectivity: ObserveConnectivityUseCase,
    observeOnlineUsers: ObserveOnlineUsersUseCase,
    observeCurrentUserProfile: ObserveCurrentUserProfileUseCase,
    private val createGroup: CreateGroupUseCase,
    private val renameGroup: RenameGroupUseCase,
    private val addGroupMembers: AddGroupMembersUseCase,
    private val removeGroupMember: RemoveGroupMemberUseCase,
    private val updateGroupMemberRole: UpdateGroupMemberRoleUseCase,
    private val updateGroupPhoto: UpdateGroupPhotoUseCase,
    private val removeGroupPhoto: RemoveGroupPhotoUseCase,
    private val leaveGroup: LeaveGroupUseCase,
    private val setConversationMuted: SetConversationMutedUseCase,
    private val clock: Clock,
    observeConversation: ObserveConversationUseCase,
    pinnedGroupId: String? = null,
    private val getLeaveStatus: GetGroupLeaveStatusUseCase,
) : ViewModel() {

    private val _effects = Channel<GroupsEffect>(Channel.BUFFERED)
    val effects: Flow<GroupsEffect> = _effects.receiveAsFlow()

    private val local = MutableStateFlow(GroupsLocalState())
    private val log = Logger.withTag("GroupsViewModel")
    private var leaveWatch: Job? = null
    private var leaveWatchedGroup: String? = null
    private var creationRetry: Job? = null
    private var createDraftVersion = 0L

    private val groupSearch = GroupSearchController(
        scope = viewModelScope,
        search = { query, cursor -> searchGroups(query, cursor) },
    )
    private val groupSearchOpen = MutableStateFlow(false)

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

    private val listedGroups: Flow<PagedList<ConversationPreview>> = flow {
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

    /** The pinned group read on its own; `null` without one, or once it is gone (left, removed). */
    private val pinnedGroup: Flow<ConversationPreview?> = if (pinnedGroupId == null) {
        flowOf(null)
    } else {
        observeConversation(ConversationId(pinnedGroupId)).map { result ->
            (result as? AppResult.Success)?.data?.takeIf { it.kind == ConversationKind.Group }
        }
    }

    /** The list's pages, with the pinned group among them when the pages do not hold it. */
    private val groups: Flow<PagedList<ConversationPreview>> = combine(listedGroups, pinnedGroup) { page, pinned ->
        when {
            pinned == null -> page
            page.items.any { it.id == pinned.id } -> page
            else -> page.copy(items = page.items + pinned, isLoaded = true)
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

    private val pages = combine(groups, friends, friendSearch.state, groupSearch.state, groupSearchOpen) { groupPage, friendPage, search, groupSearchState, searchOpen ->
        FriendsPage(groupPage, friendPage, search, groupSearchState, searchOpen)
    }
    private val pagingStatus = combine(groupsLoadMore.status, friendsLoadMore.status) { group, friend ->
        group to friend
    }
    private val presenceAndConnectivity = combine(
        observeConnectivity().onStart { emit(true) },
        observeOnlineUsers().onStart { emit(emptySet()) },
    ) { online, onlineUsers ->
        online to onlineUsers
    }

    val state: StateFlow<GroupsUiState> = combine(
        pages,
        pagingStatus,
        presenceAndConnectivity,
        observeCurrentUserProfile(),
        local,
    ) { page, (groupLoadStatus, friendLoadStatus), (online, onlineUsers), currentUser, localState ->
        val (groupPage, friendPage, search, groupSearchState, searchOpen) = page
        val cachedGroups = groupPage.items.filter { it.kind == ConversationKind.Group }
        val serverSearch = groupSearchState.isActive && online
        val visibleGroups = when {
            serverSearch -> groupSearchState.conversations
            groupSearchState.isActive -> cachedGroups.filter {
                it.title.orEmpty().foldConversationSearch().contains(groupSearchState.query.foldConversationSearch())
            }
            else -> cachedGroups
        }
        val now = clock.now()
        val groupRows = visibleGroups.map { it.toGroupRowUi(currentUser?.id, now) }.toImmutableList()
        // What the friend boxes list: the search results while a query is active, otherwise the
        // stored friends — and, with the server unreachable, the stored ones that match the query.
        val shownFriends = when {
            !search.isActive -> friendPage.items
            search.friends.isNotEmpty() -> search.friends
            !search.isLoaded -> emptyList()
            else -> MetoUserSearch.filter(friendPage.items, search.query)
        }
        val friendOptions = shownFriends.map { it.toGroupFriendUi(onlineUsers) }.toImmutableList()
        val canLoadMoreFriends = if (search.isActive) search.hasMore else friendPage.hasMore
        // The pager's status while the list itself is shown, the search's own one while a query runs.
        val friendLoadMoreStatus = if (search.isActive) search.status else friendLoadStatus
        val currentUserId = currentUser?.id?.value
        val dialog = when (val active = localState.dialog) {
            null -> null
            is GroupsLocalDialog.Create -> GroupDialogUi.Create(
                title = active.title,
                selectedFriendIds = active.selectedFriends.keys,
                friends = friendOptions,
                isFriendsLoading = if (search.isActive) !search.isLoaded else !friendPage.isLoaded,
                canLoadMoreFriends = canLoadMoreFriends,
                friendLoadMoreStatus = friendLoadMoreStatus,
                isCreating = active.isCreating,
                isSetupPending = active.pendingId != null || active.photoPendingId != null,
                isPhotoPending = active.photoPendingId != null,
                friendQuery = search.query,
                hasFriends = friendPage.items.isNotEmpty(),
                selectedFriends = active.selectedFriends.values
                    .map { it.copy(isOnline = UserId(it.id) in onlineUsers) }
                    .toImmutableList(),
                photoUri = active.photo?.uri,
            )
            is GroupsLocalDialog.Manage -> {
                val group = (cachedGroups + groupSearchState.conversations).firstOrNull { it.id.value == active.groupId }
                if (group == null) {
                    null
                } else {
                    val memberIds = group.participants.mapTo(mutableSetOf()) { it.profile.id.value }
                    val members = group.participants
                        .sortedByDescending { it.role == ConversationRole.Admin }
                        .map { it.toGroupMemberUi(onlineUserIds = onlineUsers, currentUserId = currentUser?.id) }
                    GroupDialogUi.Manage(
                        groupId = active.groupId,
                        title = group.title.orEmpty(),
                        members = members.toImmutableList(),
                        adminCount = group.participants.count { it.role == ConversationRole.Admin },
                        photoPath = group.groupPhotoPath,
                        photoInline = group.groupPhotoInline,
                        canManage = group.currentUserRole == ConversationRole.Admin,
                        currentUserId = currentUserId,
                        page = active.page,
                        notifications = group.mutedUntil.toNotificationsUi(isSaving = active.isSavingMute),
                        friends = friendOptions.filterNot { it.id in memberIds }.toImmutableList(),
                        isFriendsLoading = if (search.isActive) !search.isLoaded else !friendPage.isLoaded,
                        selectedFriendIds = active.selectedFriends.keys,
                        selectedFriends = active.selectedFriends.values
                            .map { it.copy(isOnline = UserId(it.id) in onlineUsers) }
                            .toImmutableList(),
                        canLoadMoreFriends = canLoadMoreFriends,
                        friendLoadMoreStatus = friendLoadMoreStatus,
                        isAddingMembers = active.isAddingMembers,
                        friendQuery = search.query,
                        hasFriends = friendPage.items.isNotEmpty(),
                        isSavingTitle = active.isSavingTitle,
                        isSavingMembers = active.isSavingMembers,
                        isSavingPhoto = active.isSavingPhoto,
                        pendingRemoval = active.pendingRemovalId?.let { id -> members.firstOrNull { it.id == id } },
                        isLeaveConfirmationVisible = active.isLeaveConfirmationVisible,
                        isLeaving = active.isLeaving,
                        leavePending = active.leavePending,
                    )
                }
            }
        }
        GroupsUiState(
            isLoading = if (serverSearch) !groupSearchState.isLoaded else !groupPage.isLoaded,
            groups = groupRows,
            isOffline = !online,
            canLoadMore = if (serverSearch) groupSearchState.hasMore else groupPage.hasMore,
            loadMoreStatus = if (serverSearch) groupSearchState.status else groupLoadStatus,
            isSearchOpen = searchOpen,
            query = groupSearchState.query,
            isSearchFailed = serverSearch && groupSearchState.isLoaded && groupSearchState.conversations.isEmpty() && groupSearchState.status == LoadMoreStatus.Failed,
            dialog = dialog,
            pendingLeave = (localState.dialog as? GroupsLocalDialog.Manage)?.leavePending == true,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), GroupsUiState())

    init {
        viewModelScope.launch {
            observeConnectivity().distinctUntilChanged().collect { online ->
                val current = groupSearch.state.value
                if (online && current.isActive && current.status == LoadMoreStatus.Failed) groupSearch.retry()
            }
        }
        // The info screen: the pinned group's settings are open from the start (not through
        // openManage, which wants the group in the list).
        if (pinnedGroupId != null) {
            friendSearch.search("")
            local.value = GroupsLocalState(dialog = GroupsLocalDialog.Manage(groupId = pinnedGroupId))
            refreshLeaveStatus(pinnedGroupId)
        }
    }

    fun onAction(action: GroupsAction) {
        when (action) {
            GroupsAction.OpenSearch -> groupSearchOpen.value = true
            GroupsAction.CloseSearch -> { groupSearchOpen.value = false; groupSearch.search("") }
            is GroupsAction.SearchQueryChanged -> groupSearch.search(action.query)
            is GroupsAction.OpenMember -> _effects.trySend(GroupsEffect.OpenContact(action.memberId))
            GroupsAction.CreateClicked -> {
                val previous = local.value.dialog as? GroupsLocalDialog.Create
                if (previous?.isCreating == true) return
                creationRetry?.cancel()
                creationRetry = null
                createDraftVersion++
                previous?.photo?.let(::discardPhoto)
                friendSearch.search("")
                local.update { it.copy(dialog = GroupsLocalDialog.Create()) }
            }
            GroupsAction.DismissDialog -> dismissDialog()
            is GroupsAction.CreateTitleChanged -> updateCreate {
                if (isCreating || pendingId != null) this
                else copy(title = action.title.take(MAX_GROUP_TITLE_LENGTH))
            }
            is GroupsAction.ToggleCreateFriend -> toggleCreateFriend(action.friendId)
            GroupsAction.ConfirmCreate -> create()
            GroupsAction.OpenCreatedGroup -> openCreatedGroup()
            is GroupsAction.ManageClicked -> openManage(action.groupId)
            is GroupsAction.OpenSettingsPage -> openSettingsPage(action.page)
            GroupsAction.CloseSettingsPage -> closeSettingsPage()
            is GroupsAction.SaveTitle -> saveTitle(action.title)
            is GroupsAction.GroupPhotoSelected -> photoSelected(action.photo)
            GroupsAction.RemoveGroupPhoto -> removePhoto()
            is GroupsAction.MuteGroup -> setMuted(action.duration.endsAt(clock.now()))
            GroupsAction.UnmuteGroup -> setMuted(null)
            GroupsAction.ToggleAddMembers -> toggleAddMembers()
            is GroupsAction.ToggleAddFriend -> toggleAddFriend(action.friendId)
            GroupsAction.ConfirmAddMembers -> addMembers()
            is GroupsAction.RemoveMember -> requestRemoveMember(action.memberId)
            GroupsAction.ConfirmRemoveMember -> removeMember()
            GroupsAction.DismissRemoveMember -> updateManage { copy(pendingRemovalId = null) }
            is GroupsAction.ChangeRole -> changeRole(action.memberId, action.role)
            GroupsAction.RequestLeave -> {
                val manage = local.value.dialog as? GroupsLocalDialog.Manage
                if (manage?.leavePending == true) leave(continuePending = true)
                else updateManage { copy(isLeaveConfirmationVisible = true) }
            }
            GroupsAction.ConfirmLeave -> leave()
            GroupsAction.DismissLeave -> updateManage {
                if (isLeaving) this else copy(isLeaveConfirmationVisible = false)
            }
            GroupsAction.LoadMoreGroups -> if (groupSearch.state.value.isActive && !state.value.isOffline) groupSearch.loadMore() else groupsLoadMore.loadMore()
            GroupsAction.RetryLoadMoreGroups -> if (groupSearch.state.value.isActive && !state.value.isOffline) groupSearch.retry() else groupsLoadMore.retry()
            is GroupsAction.FriendQueryChanged -> friendSearch.search(action.query)
            GroupsAction.LoadMoreFriends -> {
                if (friendSearch.state.value.isActive) friendSearch.loadMore() else friendsLoadMore.loadMore()
            }
            GroupsAction.RetryLoadMoreFriends -> {
                if (friendSearch.state.value.isActive) friendSearch.retry() else friendsLoadMore.retry()
            }
        }
    }

    /** Keep one pending native conversation ID and picked photo across foreground retries. The
     * name and member set stay frozen once the first native reservation is known; a completion
     * on the global MLS worker cannot turn a retry into a second group. */
    private fun create(automatic: Boolean = false) {
        val active = local.value.dialog as? GroupsLocalDialog.Create ?: return
        if (active.isCreating) return
        if (active.photoPendingId != null) {
            retryCreationPhoto(active, automatic)
            return
        }
        val title = active.title.trim()
        if (title.isBlank() || active.selectedFriends.isEmpty()) return
        val version = createDraftVersion
        val members = active.selectedFriends.keys.map(::UserId)
        local.update { it.copy(dialog = active.copy(isCreating = true)) }
        viewModelScope.launch {
            val result = if (active.pendingId == null) createGroup(title, members)
                else createGroup.resume(active.pendingId, title, members)
            if (version != createDraftVersion) return@launch
            when (result) {
                is AppResult.Success -> {
                    // The repository also rejects a cross-group resume; enforce the same bound
                    // draft at the UI boundary before even reading its picked photo.
                    if (active.pendingId != null && result.data != active.pendingId) {
                        updateCreate { copy(isCreating = false) }
                        if (!automatic) _effects.send(GroupsEffect.ShowGroupError(GroupError.ConfirmationUnknown))
                        return@launch
                    }
                    // A picked copy is consumed only for THIS draft, AFTER the native title ACK.
                    // A dismissed/replaced sheet must not open a different chat or reuse its photo.
                    val latest = local.value.dialog as? GroupsLocalDialog.Create ?: return@launch
                    if (latest.pendingId != active.pendingId) return@launch
                    val photo = latest.photo
                    if (photo != null) {
                        val clientId = latest.photoClientId ?: Uuid.random().toString()
                        updateCreate { copy(pendingId = null, photoPendingId = result.data,
                            photoClientId = clientId) }
                        val photoResult = updateGroupPhoto.retryCreationPhoto(result.data, photo, clientId)
                        if (version != createDraftVersion) return@launch
                        if (photoResult is AppResult.Failure) {
                            creationPhotoFailed(result.data, photoResult.error, automatic)
                            return@launch
                        }
                    }
                    finishCreatedGroup(result.data, version)
                }
                is AppResult.Failure -> {
                    val pending = result.error as? GroupError.CreationPending
                    val mismatched = active.pendingId != null && pending != null &&
                        active.pendingId != pending.conversationId
                    local.update { current ->
                        val dialog = current.dialog as? GroupsLocalDialog.Create
                        if (dialog == null) current else current.copy(dialog = dialog.copy(
                            isCreating = false,
                            pendingId = if (mismatched) active.pendingId else pending?.conversationId ?: active.pendingId,
                        ))
                    }
                    if (pending != null && !mismatched) startCreationRetry()
                    if (!automatic) _effects.send(GroupsEffect.ShowGroupError(
                        if (mismatched) GroupError.ConfirmationUnknown else result.error))
                }
            }
        }
    }

    /** Retry only the ORIGINAL photo ciphertext; this must never reenter group creation. */
    private fun retryCreationPhoto(active: GroupsLocalDialog.Create, automatic: Boolean) {
        val groupId = active.photoPendingId ?: return
        val photo = active.photo ?: return
        val clientId = active.photoClientId ?: return
        val version = createDraftVersion
        updateCreate { copy(isCreating = true) }
        viewModelScope.launch {
            val result = updateGroupPhoto.retryCreationPhoto(groupId, photo, clientId)
            if (version != createDraftVersion) return@launch
            when (result) {
                is AppResult.Success -> finishCreatedGroup(groupId, version)
                is AppResult.Failure -> creationPhotoFailed(groupId, result.error, automatic)
            }
        }
    }

    private suspend fun creationPhotoFailed(groupId: ConversationId, error: GroupError, automatic: Boolean) {
        val draft = local.value.dialog as? GroupsLocalDialog.Create ?: return
        if (draft.photoPendingId != groupId) return
        updateCreate { copy(isCreating = false) }
        if (error !in setOf(GroupError.InvalidPhoto, GroupError.PhotoTooLarge,
                GroupError.PermissionDenied, GroupError.SessionExpired)) startCreationRetry()
        else {
            creationRetry?.cancel()
            creationRetry = null
        }
        if (!automatic) _effects.send(GroupsEffect.ShowGroupPhotoNotUploaded)
    }

    private suspend fun finishCreatedGroup(groupId: ConversationId, version: Long) {
        if (version != createDraftVersion || local.value.dialog !is GroupsLocalDialog.Create) return
        creationRetry?.cancel()
        creationRetry = null
        local.update { current ->
            if (current.dialog is GroupsLocalDialog.Create) current.copy(dialog = null) else current
        }
        _effects.send(GroupsEffect.OpenChat(groupId.value))
    }

    private fun openCreatedGroup() {
        val draft = local.value.dialog as? GroupsLocalDialog.Create ?: return
        val id = draft.photoPendingId ?: return
        if (draft.isCreating) return
        // Closing explicitly discards the temporary photo. An already committed native MLS
        // outbox remains durable; opening the group is NOT evidence that its photo was saved.
        dismissDialog()
        _effects.trySend(GroupsEffect.OpenChat(id.value))
    }

    private fun startCreationRetry() {
        if (creationRetry?.isActive == true) return
        creationRetry = viewModelScope.launch {
            while (isActive) {
                delay(15.seconds)
                val draft = local.value.dialog as? GroupsLocalDialog.Create ?: break
                if (draft.pendingId == null && draft.photoPendingId == null) break
                if (!draft.isCreating && !state.value.isOffline) create(automatic = true)
            }
        }
    }

    private fun openManage(groupId: String) {
        if (state.value.groups.none { it.id == groupId }) return
        friendSearch.search("")
        local.value = GroupsLocalState(dialog = GroupsLocalDialog.Manage(groupId = groupId))
        refreshLeaveStatus(groupId)
    }

    private fun openSettingsPage(page: GroupSettingsPage) {
        val manageUi = state.value.dialog as? GroupDialogUi.Manage ?: return
        // Only an administrator changes the photo or the name; everybody may look at the members.
        if (!manageUi.canManage && page != GroupSettingsPage.Members) return
        updateManage { copy(page = page) }
    }

    /** Leaves the open sheet; a member picker left half-way is dropped with its search. */
    private fun closeSettingsPage() {
        val active = local.value.dialog as? GroupsLocalDialog.Manage ?: return
        if (active.isBusy) return
        if (active.isAddingMembers) friendSearch.search("")
        updateManage {
            copy(page = GroupSettingsPage.Overview, isAddingMembers = false, selectedFriends = emptyMap())
        }
    }

    private fun saveTitle(title: String) {
        val manageUi = state.value.dialog as? GroupDialogUi.Manage ?: return
        val normalized = title.trim()
        if (!manageUi.canManage || normalized.isBlank() || normalized == manageUi.title) return
        mutateGroup(
            canStart = { !isSavingTitle },
            begin = { copy(isSavingTitle = true) },
            end = { copy(isSavingTitle = false) },
            // The name is saved: the sheet that edited it has done its job.
            onSuccess = { copy(isSavingTitle = false, page = GroupSettingsPage.Overview) },
        ) { renameGroup(ConversationId(it.groupId), normalized) }
    }

    /** A photo came back from the picker: for a group being created it waits; for an open one it is saved. */
    private fun photoSelected(file: LocalFile) {
        when (val dialog = local.value.dialog) {
            is GroupsLocalDialog.Create -> if (dialog.isCreating || dialog.photoPendingId != null) {
                // An uncertain MLS photo event is bound to the original bytes and client ID.
                discardPhoto(file)
            } else {
                updateCreate { copy(photo = file, photoClientId = Uuid.random().toString()) }
                dialog.photo?.let(::discardPhoto)
            }
            is GroupsLocalDialog.Manage -> savePhoto(file)
            null -> discardPhoto(file) // The picker returned after its sheet closed.
        }
    }

    private fun savePhoto(photo: LocalFile) {
        val manageUi = state.value.dialog as? GroupDialogUi.Manage
        val localManage = local.value.dialog as? GroupsLocalDialog.Manage
        if (manageUi?.canManage != true || localManage?.isBusy != false) {
            discardPhoto(photo)
            return
        }
        mutateGroup(
            canStart = { !isBusy },
            begin = { copy(isSavingPhoto = true, page = GroupSettingsPage.Overview) },
            end = { copy(isSavingPhoto = false) },
        ) { updateGroupPhoto(ConversationId(it.groupId), photo) }
    }

    private fun removePhoto() {
        val manageUi = state.value.dialog as? GroupDialogUi.Manage ?: return
        if (!manageUi.canManage || manageUi.photoPath == null && manageUi.photoInline == null) return
        mutateGroup(
            canStart = { !isBusy },
            begin = { copy(isSavingPhoto = true, page = GroupSettingsPage.Overview) },
            end = { copy(isSavingPhoto = false) },
        ) { removeGroupPhoto(ConversationId(it.groupId)) }
    }

    /**
     * Silences this group until [mutedUntil], or switches its notifications back on with `null`.
     * The server stores the mute per participant and the stored group row changes at once, so the
     * sheet shows the new state through the group stream, as the chat list does.
     */
    private fun setMuted(mutedUntil: Instant?) {
        val active = local.value.dialog as? GroupsLocalDialog.Manage ?: return
        if (active.isSavingMute) return
        local.update { it.copy(dialog = active.copy(isSavingMute = true)) }
        viewModelScope.launch {
            val result = setConversationMuted(ConversationId(active.groupId), mutedUntil)
            updateManage { copy(isSavingMute = false) }
            if (result is AppResult.Failure) _effects.send(GroupsEffect.ShowMuteError(result.error))
        }
    }

    private fun addMembers() {
        val manageUi = state.value.dialog as? GroupDialogUi.Manage ?: return
        if (!manageUi.canManage) return
        mutateGroup(
            canStart = { !isSavingMembers && selectedFriends.isNotEmpty() },
            begin = { copy(isSavingMembers = true) },
            end = { copy(isSavingMembers = false) },
            onSuccess = {
                // The members arrived: the picker closes, and its search goes with it.
                friendSearch.search("")
                copy(isAddingMembers = false, selectedFriends = emptyMap(), isSavingMembers = false)
            },
        ) { addGroupMembers(ConversationId(it.groupId), it.selectedFriends.keys.map(::UserId)) }
    }

    private fun requestRemoveMember(memberId: String) {
        val manageUi = state.value.dialog as? GroupDialogUi.Manage ?: return
        if (!manageUi.canManage || manageUi.currentUserId == memberId) return
        if (manageUi.members.none { it.id == memberId }) return
        updateManage { copy(pendingRemovalId = memberId) }
    }

    private fun removeMember() {
        val manageUi = state.value.dialog as? GroupDialogUi.Manage ?: return
        val memberId = manageUi.pendingRemoval?.id ?: return
        if (!manageUi.canManage || manageUi.currentUserId == memberId) return
        mutateGroup(
            canStart = { !isSavingMembers },
            begin = { copy(isSavingMembers = true) },
            end = { copy(isSavingMembers = false, pendingRemovalId = null) },
        ) { removeGroupMember(ConversationId(it.groupId), UserId(memberId)) }
    }

    private fun changeRole(memberId: String, role: ConversationRole) {
        val manageUi = state.value.dialog as? GroupDialogUi.Manage ?: return
        if (!manageUi.canManage || manageUi.currentUserId == memberId) return
        mutateGroup(
            canStart = { !isSavingMembers },
            begin = { copy(isSavingMembers = true) },
            end = { copy(isSavingMembers = false) },
        ) { updateGroupMemberRole(ConversationId(it.groupId), UserId(memberId), role) }
    }

    private fun refreshLeaveStatus(groupId: String) {
        viewModelScope.launch { readLeaveStatus(groupId) }
    }

    private suspend fun readLeaveStatus(groupId: String) {
        val result = try {
            getLeaveStatus(ConversationId(groupId))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return // A failed read is NEVER evidence of completion.
        }
        if ((local.value.dialog as? GroupsLocalDialog.Manage)?.groupId != groupId) return
        if (result !is AppResult.Success) return
        when (result.data) {
            // A read started before the confirmation can finish after a newer pending reply.
            GroupLeaveStatus.NotRequested -> updateManage { if (leavePending) this else copy(leavePending = false) }
            GroupLeaveStatus.Pending -> {
                updateManage { copy(leavePending = true, isLeaveConfirmationVisible = false) }
                watchPendingLeave(groupId)
            }
            GroupLeaveStatus.Left -> {
                local.update { it.copy(dialog = null) }
                groupSearch.remove(groupId)
                _effects.send(GroupsEffect.LeftGroup(groupId))
            }
        }
    }

    private fun watchPendingLeave(groupId: String) {
        if (leaveWatchedGroup == groupId && leaveWatch?.isActive == true) return
        leaveWatch?.cancel()
        leaveWatchedGroup = groupId
        leaveWatch = viewModelScope.launch {
            // Poll only an unfinished exit through the read-only authenticated status RPC.
            // A competing mutation may need retry; no peer approval or local timeout ends access.
            while (isActive && (local.value.dialog as? GroupsLocalDialog.Manage)?.let {
                    it.groupId == groupId && it.leavePending
                } == true
            ) {
                delay(15.seconds)
                readLeaveStatus(groupId)
            }
        }
    }

    private fun leave(continuePending: Boolean = false) {
        val active = local.value.dialog as? GroupsLocalDialog.Manage ?: return
        if (active.isLeaving || (!active.isLeaveConfirmationVisible &&
                !(continuePending && active.leavePending))) return
        local.update { it.copy(dialog = active.copy(isLeaving = true)) }
        viewModelScope.launch {
            when (val result = leaveGroup(ConversationId(active.groupId))) {
                // Server membership has ended; close this UI without erasing native history.
                is AppResult.Success -> {
                    local.update { it.copy(dialog = null) }
                    groupSearch.remove(active.groupId)
                    _effects.send(GroupsEffect.LeftGroup(active.groupId))
                }
                is AppResult.Failure -> {
                    if (result.error == GroupError.LeavePending) {
                        updateManage { copy(isLeaving = false, isLeaveConfirmationVisible = false, leavePending = true) }
                        watchPendingLeave(active.groupId)
                        if (!continuePending) _effects.send(GroupsEffect.LeaveRequested)
                    } else {
                        updateManage { copy(isLeaving = false, isLeaveConfirmationVisible = false) }
                        _effects.send(GroupsEffect.ShowGroupError(result.error))
                    }
                }
            }
        }
    }

    /**
     * One change to the open group: marks the dialog busy with [begin], runs [operation], then
     * [onSuccess] or [end] (and the error toast). The dialog may have been closed by the time the
     * answer arrives; then the answer changes nothing.
     */
    private fun mutateGroup(
        canStart: GroupsLocalDialog.Manage.() -> Boolean,
        begin: GroupsLocalDialog.Manage.() -> GroupsLocalDialog.Manage,
        end: GroupsLocalDialog.Manage.() -> GroupsLocalDialog.Manage,
        onSuccess: GroupsLocalDialog.Manage.() -> GroupsLocalDialog.Manage = end,
        operation: suspend (GroupsLocalDialog.Manage) -> EmptyResult<GroupError>,
    ) {
        val active = local.value.dialog as? GroupsLocalDialog.Manage ?: return
        if (!canStart(active)) return
        local.update { it.copy(dialog = begin(active)) }
        viewModelScope.launch {
            when (val result = operation(active)) {
                is AppResult.Success -> updateManage(onSuccess)
                is AppResult.Failure -> {
                    updateManage(end)
                    _effects.send(GroupsEffect.ShowGroupError(result.error))
                }
            }
        }
    }

    private fun Instant?.toNotificationsUi(isSaving: Boolean): GroupNotificationsUi {
        val now = clock.now()
        if (this == null || this <= now) return GroupNotificationsUi(isSaving = isSaving)
        if (MuteDuration.isForever(this)) return GroupNotificationsUi(isMuted = true, isSaving = isSaving)
        val timeZone = TimeZone.currentSystemDefault()
        val today = MetoDateTimeFormatter.localDate(now, timeZone)
        val day = MetoDateTimeFormatter.localDate(this, timeZone)
        val time = MetoDateTimeFormatter.time(this, timeZone)
        val end = if (day == today) {
            MuteEndUi.Today(time)
        } else {
            MuteEndUi.OnDay(MetoDateTimeFormatter.messageDay(day, today), time)
        }
        return GroupNotificationsUi(isMuted = true, mutedUntil = end, isSaving = isSaving)
    }

    private fun toggleCreateFriend(friendId: String) {
        val createUi = state.value.dialog as? GroupDialogUi.Create ?: return
        if (createUi.isCreating || createUi.isSetupPending) return
        val friend = createUi.friends.firstOrNull { it.id == friendId }
        updateCreate { copy(selectedFriends = selectedFriends.toggled(friendId, friend)) }
    }

    /**
     * Picks [friend] or drops the friend with [id] again. The picked friend is kept as shown, so the
     * choice stays visible (and undoable) while a search lists other people.
     */
    private fun Map<String, GroupFriendUi>.toggled(id: String, friend: GroupFriendUi?): Map<String, GroupFriendUi> =
        when {
            id in this -> this - id
            friend != null -> this + (id to friend)
            else -> this
        }

    private fun toggleAddMembers() {
        val manageUi = state.value.dialog as? GroupDialogUi.Manage ?: return
        if (!manageUi.canManage || manageUi.isSavingMembers) return
        // Hiding the list also drops the query that filtered it: the box is gone with the list.
        if (manageUi.isAddingMembers) friendSearch.search("")
        updateManage {
            copy(isAddingMembers = !isAddingMembers, selectedFriends = emptyMap())
        }
    }

    private fun toggleAddFriend(friendId: String) {
        val manageUi = state.value.dialog as? GroupDialogUi.Manage ?: return
        if (!manageUi.canManage || !manageUi.isAddingMembers || manageUi.isSavingMembers) return
        val friend = manageUi.friends.firstOrNull { it.id == friendId }
        // Keep the whole selection until confirmation: the repository reserves one native MLS
        // Commit for all chosen accounts and never sends a partial subset to the server.
        updateManage {
            copy(selectedFriends = when {
                friendId in selectedFriends -> selectedFriends - friendId
                friend != null && selectedFriends.size < 99 -> selectedFriends + (friendId to friend)
                else -> selectedFriends
            })
        }
    }

    private inline fun updateCreate(transform: GroupsLocalDialog.Create.() -> GroupsLocalDialog.Create) {
        local.update { current ->
            val active = current.dialog as? GroupsLocalDialog.Create ?: return@update current
            current.copy(dialog = transform(active))
        }
    }

    private inline fun updateManage(transform: GroupsLocalDialog.Manage.() -> GroupsLocalDialog.Manage) {
        local.update { current ->
            val active = current.dialog as? GroupsLocalDialog.Manage ?: return@update current
            current.copy(dialog = transform(active))
        }
    }

    private fun dismissDialog() {
        val before = local.value
        val dismissed = local.updateAndGet { current ->
            when (val active = current.dialog) {
                is GroupsLocalDialog.Create -> if (active.isCreating) current else GroupsLocalState()
                is GroupsLocalDialog.Manage -> if (active.isBusy) current else GroupsLocalState()
                null -> current
            }
        }
        // The next dialog starts from its own list, not from what the closed one searched for — but a
        // refusal to close (a running request) keeps everything, search included.
        if (dismissed != before) {
            if (before.dialog is GroupsLocalDialog.Create) {
                createDraftVersion++
                creationRetry?.cancel()
                creationRetry = null
                before.dialog.photo?.let(::discardPhoto)
            }
            friendSearch.search("")
        }
    }

    /** The staging directory contains only our picker copies. A canceled/dismissed sheet must
     * not leave a raw private image in cache, nor delete the original selected file. */
    private fun discardPhoto(photo: LocalFile) {
        viewModelScope.launch {
            try {
                discardPickedGroupPhoto(photo)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                log.w { "Discarding a staged group photo failed" }
            }
        }
    }

    /** The three lists one dialog needs: the groups, the friends and the current friend search. */
    private data class FriendsPage(
        val groups: PagedList<ConversationPreview>,
        val friends: PagedList<UserProfile>,
        val search: FriendSearchState,
        val groupSearch: GroupSearchState,
        val searchOpen: Boolean,
    )

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
        const val MAX_GROUP_TITLE_LENGTH = 64
    }
}
