@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.groups.impl.ui

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.connectivity.repository.ConnectivityRepository
import com.metoly.metochat.core.domain.connectivity.usecase.ObserveConnectivityUseCase
import com.metoly.metochat.core.domain.conversation.repository.ConversationRepository
import com.metoly.metochat.core.domain.conversation.usecase.ObserveConversationUseCase
import com.metoly.metochat.core.domain.friend.repository.FriendRepository
import com.metoly.metochat.core.domain.friend.usecase.LoadMoreFriendsUseCase
import com.metoly.metochat.core.domain.friend.usecase.ObserveFriendsUseCase
import com.metoly.metochat.core.domain.friend.usecase.SearchFriendsUseCase
import com.metoly.metochat.core.domain.group.repository.GroupRepository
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
import com.metoly.metochat.core.domain.notification.repository.NotificationRepository
import com.metoly.metochat.core.domain.notification.usecase.SetConversationMutedUseCase
import com.metoly.metochat.core.domain.presence.repository.PresenceRepository
import com.metoly.metochat.core.domain.presence.usecase.ObserveOnlineUsersUseCase
import com.metoly.metochat.core.domain.user.repository.UserRepository
import com.metoly.metochat.core.domain.user.usecase.ObserveCurrentUserProfileUseCase
import com.metoly.metochat.core.model.conversation.ConversationCursor
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationKind
import com.metoly.metochat.core.model.conversation.ConversationList
import com.metoly.metochat.core.model.conversation.ConversationParticipant
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.conversation.ConversationRole
import com.metoly.metochat.core.model.friend.FriendCursor
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.friend.FriendRequest
import com.metoly.metochat.core.model.friend.FriendRequestId
import com.metoly.metochat.core.model.friend.FriendRequestOutcome
import com.metoly.metochat.core.model.friend.ReportReason
import com.metoly.metochat.core.model.friend.UserRelationship
import com.metoly.metochat.core.model.group.GroupError
import com.metoly.metochat.core.model.group.GroupLeaveStatus
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.notification.NotificationError
import com.metoly.metochat.core.model.notification.NotificationPreferences
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.model.paging.SearchPage
import com.metoly.metochat.core.model.presence.PresenceError
import com.metoly.metochat.core.model.presence.PresenceVisibility
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class GroupsPresenceViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val me = UserProfile(id = UserId("me"), username = "me", displayName = "Me")
    private val riley = UserProfile(id = UserId("riley"), username = "rileychen", displayName = "Riley Chen")
    private val sana = UserProfile(id = UserId("sana"), username = "sanapatel", displayName = "Sana Patel")
    private val leo = UserProfile(id = UserId("leo"), username = "leomartin", displayName = "Leo Martin")

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `group info members and friend pickers reflect live privacy-filtered presence and hide self dot`() =
        runTest(dispatcher) {
            val onlineUsers = MutableStateFlow(setOf(me.id, riley.id, leo.id))
            val groupPreview = ConversationPreview(
                id = ConversationId("design-circle"),
                kind = ConversationKind.Group,
                title = "Design Circle",
                currentUserRole = ConversationRole.Admin,
                participants = listOf(
                    ConversationParticipant(profile = me, role = ConversationRole.Admin),
                    ConversationParticipant(profile = riley, role = ConversationRole.Admin),
                    ConversationParticipant(profile = sana, role = ConversationRole.Member),
                ),
            )
            val viewModel = createViewModel(groupPreview = groupPreview, onlineUsers = onlineUsers)
            backgroundScope.launch { viewModel.state.collect {} }
            advanceUntilIdle()

            // `pinnedGroupId` opens the group's Manage dialog automatically on startup.
            val initialDialog = viewModel.state.value.dialog as GroupDialogUi.Manage
            val byId = initialDialog.members.associateBy { it.id }
            assertNull(byId.getValue("me").isOnline)
            assertEquals(true, byId.getValue("riley").isOnline)
            assertEquals(false, byId.getValue("sana").isOnline)
            assertTrue(initialDialog.friends.single { it.id == "leo" }.isOnline)

            // Riley goes offline and Sana comes online -> UI state updates reactively.
            onlineUsers.value = setOf(sana.id)
            advanceUntilIdle()

            val updatedDialog = viewModel.state.value.dialog as GroupDialogUi.Manage
            val updatedById = updatedDialog.members.associateBy { it.id }
            assertNull(updatedById.getValue("me").isOnline)
            assertEquals(false, updatedById.getValue("riley").isOnline)
            assertEquals(true, updatedById.getValue("sana").isOnline)
            assertFalse(updatedDialog.friends.single { it.id == "leo" }.isOnline)
        }

    @Test
    fun `group picker passes every selected friend in one add call`() = runTest(dispatcher) {
        val group = ConversationPreview(
            id = ConversationId("design-circle"),
            kind = ConversationKind.Group,
            title = "Design Circle",
            currentUserRole = ConversationRole.Admin,
            participants = listOf(ConversationParticipant(profile = me, role = ConversationRole.Admin)),
        )
        val calls = mutableListOf<List<UserId>>()
        val viewModel = createViewModel(group, MutableStateFlow(emptySet<UserId>()),
            onAddMembers = { id, members ->
                assertEquals(group.id, id)
                calls += members
                AppResult.Success(Unit)
            })
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        viewModel.onAction(GroupsAction.ToggleAddMembers)
        advanceUntilIdle()
        viewModel.onAction(GroupsAction.ToggleAddFriend(riley.id.value))
        viewModel.onAction(GroupsAction.ToggleAddFriend(sana.id.value))
        advanceUntilIdle()
        val selected = viewModel.state.value.dialog as GroupDialogUi.Manage
        assertEquals(setOf(riley.id.value, sana.id.value), selected.selectedFriendIds)
        viewModel.onAction(GroupsAction.ConfirmAddMembers)
        advanceUntilIdle()
        assertEquals(listOf(listOf(riley.id, sana.id)), calls)
        val completed = viewModel.state.value.dialog as GroupDialogUi.Manage
        assertFalse(completed.isAddingMembers)
        assertTrue(completed.selectedFriendIds.isEmpty())
    }

    @Test
    fun `confirmed server exit closes the group immediately without waiting for peer rekey`() =
        runTest(dispatcher) {
            val group = ConversationPreview(
                id = ConversationId("design-circle"), kind = ConversationKind.Group,
                title = "Design Circle", currentUserRole = ConversationRole.Member,
                participants = listOf(ConversationParticipant(profile = me, role = ConversationRole.Member),
                    ConversationParticipant(profile = riley, role = ConversationRole.Admin)),
            )
            var status = GroupLeaveStatus.NotRequested
            var statusReads = 0
            var exits = 0
            val viewModel = createViewModel(group, MutableStateFlow(emptySet<UserId>()),
                onLeaveStatus = { statusReads++; AppResult.Success(status) },
                onLeave = {
                    exits++
                    status = GroupLeaveStatus.Left // The authenticated server revoked membership.
                    AppResult.Success(Unit) // Retained devices have NOT rekeyed yet.
                })
            backgroundScope.launch { viewModel.state.collect {} }
            advanceUntilIdle()
            viewModel.onAction(GroupsAction.RequestLeave)
            runCurrent()
            assertTrue((viewModel.state.value.dialog as GroupDialogUi.Manage).isLeaveConfirmationVisible)
            assertEquals(0, exits, "opening settings or confirmation cannot submit an exit")
            viewModel.onAction(GroupsAction.ConfirmLeave)
            runCurrent()
            assertEquals(1, exits)
            assertEquals(GroupsEffect.LeftGroup(group.id.value), viewModel.effects.first())
            assertNull(viewModel.state.value.dialog)
            assertFalse(viewModel.state.value.pendingLeave)
            val readsAfterExit = statusReads
            advanceTimeBy(15_000)
            runCurrent()
            assertEquals(readsAfterExit, statusReads, "peer rekey must not keep exit polling alive")
        }

    @Test
    fun `unfinished server exit stays visible until authenticated status reports Left`() = runTest(dispatcher) {
        val group = ConversationPreview(
            id = ConversationId("design-circle"), kind = ConversationKind.Group,
            title = "Design Circle", currentUserRole = ConversationRole.Admin,
            participants = listOf(ConversationParticipant(profile = me, role = ConversationRole.Admin),
                ConversationParticipant(profile = riley, role = ConversationRole.Member)),
        )
        var status = GroupLeaveStatus.NotRequested
        var requests = 0
        val viewModel = createViewModel(group, MutableStateFlow(emptySet<UserId>()),
            onLeaveStatus = { AppResult.Success(status) },
            onLeave = {
                requests++
                status = GroupLeaveStatus.Pending
                AppResult.Failure(GroupError.LeavePending)
            })
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle() // No watcher until a request has been submitted.
        viewModel.onAction(GroupsAction.RequestLeave)
        runCurrent()
        assertTrue((viewModel.state.value.dialog as GroupDialogUi.Manage).isLeaveConfirmationVisible)
        assertEquals(0, requests, "opening settings is not consent")
        viewModel.onAction(GroupsAction.ConfirmLeave)
        runCurrent()
        assertEquals(1, requests)
        assertEquals(GroupsEffect.LeaveRequested, viewModel.effects.first())
        assertTrue((viewModel.state.value.dialog as GroupDialogUi.Manage).leavePending)
        assertTrue(viewModel.state.value.pendingLeave)
        status = GroupLeaveStatus.Left // Server revoked the earlier consent; peer rekey is independent.
        advanceTimeBy(15_000)
        runCurrent()
        assertEquals(GroupsEffect.LeftGroup(group.id.value), viewModel.effects.first())
        assertNull(viewModel.state.value.dialog)
        assertEquals(1, requests, "a status read never sends another leave request")
    }

    @Test
    fun `pending earlier consent can finish server exit without asking for consent again`() =
        runTest(dispatcher) {
            val group = ConversationPreview(
                id = ConversationId("design-circle"), kind = ConversationKind.Group,
                title = "Design Circle", currentUserRole = ConversationRole.Admin,
                participants = listOf(ConversationParticipant(profile = me, role = ConversationRole.Admin)),
            )
            var calls = 0
            val viewModel = createViewModel(group, MutableStateFlow(emptySet<UserId>()),
                onLeaveStatus = { AppResult.Success(GroupLeaveStatus.Pending) },
                onLeave = { calls++; AppResult.Success(Unit) })
            backgroundScope.launch { viewModel.state.collect {} }
            runCurrent()
            assertTrue((viewModel.state.value.dialog as GroupDialogUi.Manage).leavePending)
            viewModel.onAction(GroupsAction.RequestLeave)
            runCurrent()
            assertEquals(1, calls)
            assertEquals(GroupsEffect.LeftGroup(group.id.value), viewModel.effects.first())
            assertNull(viewModel.state.value.dialog)
        }

    @Test
    fun `pending group finishes with one ID and then sends its selected photo`() = runTest(dispatcher) {
        val group = ConversationPreview(
            id = ConversationId("design-circle"), kind = ConversationKind.Group,
            title = "Design Circle", currentUserRole = ConversationRole.Admin,
            participants = listOf(ConversationParticipant(profile = me, role = ConversationRole.Admin)),
        )
        val pendingId = ConversationId("44444444-4444-4444-4444-444444444444")
        val selected = LocalFile("test-photo.jpg", "photo.jpg", 2048, "image/jpeg")
        val created = mutableListOf<Pair<String, List<UserId>>>()
        val resumed = mutableListOf<Triple<ConversationId, String, List<UserId>>>()
        val photos = mutableListOf<Triple<ConversationId, LocalFile, String>>()
        val viewModel = createViewModel(group, MutableStateFlow(emptySet<UserId>()),
            onCreate = { title, members ->
                created += title to members
                AppResult.Failure(GroupError.CreationPending(pendingId, GroupError.AwaitingEncryption))
            },
            onResumeCreate = { id, title, members ->
                resumed += Triple(id, title, members)
                AppResult.Success(id)
            },
            onPhoto = { id, photo, clientId ->
                photos += Triple(id, photo, clientId)
                AppResult.Success(Unit)
            },
        )
        backgroundScope.launch { viewModel.state.collect {} }
        runCurrent()
        viewModel.onAction(GroupsAction.CreateClicked)
        runCurrent()
        viewModel.onAction(GroupsAction.CreateTitleChanged("Family"))
        runCurrent()
        viewModel.onAction(GroupsAction.ToggleCreateFriend("riley"))
        viewModel.onAction(GroupsAction.GroupPhotoSelected(selected))
        runCurrent()
        viewModel.onAction(GroupsAction.ConfirmCreate)
        runCurrent()
        val pending = viewModel.state.value.dialog as GroupDialogUi.Create
        assertTrue(pending.isSetupPending)
        assertEquals(selected.uri, pending.photoUri)
        viewModel.onAction(GroupsAction.CreateTitleChanged("Wrong group"))
        viewModel.onAction(GroupsAction.ToggleCreateFriend("leo"))
        runCurrent()
        val unchanged = viewModel.state.value.dialog as GroupDialogUi.Create
        assertEquals("Family", unchanged.title)
        assertEquals(setOf("riley"), unchanged.selectedFriendIds)
        assertEquals(GroupsEffect.ShowGroupError(GroupError.CreationPending(
            pendingId, GroupError.AwaitingEncryption)), viewModel.effects.first())
        advanceTimeBy(15_000)
        runCurrent()
        assertEquals(listOf("Family" to listOf(riley.id)), created)
        assertEquals(listOf(Triple(pendingId, "Family", listOf(riley.id))), resumed)
        assertEquals(listOf(pendingId to selected), photos.map { it.first to it.second })
        assertTrue(photos.single().third.isNotBlank())
        assertEquals(GroupsEffect.OpenChat(pendingId.value), viewModel.effects.first())
        assertNull(viewModel.state.value.dialog)
    }

    @Test
    fun `a cross-group resume result never receives the selected photo`() = runTest(dispatcher) {
        val group = ConversationPreview(
            id = ConversationId("design-circle"), kind = ConversationKind.Group,
            title = "Design Circle", currentUserRole = ConversationRole.Admin,
            participants = listOf(ConversationParticipant(profile = me, role = ConversationRole.Admin)),
        )
        val reserved = ConversationId("44444444-4444-4444-4444-444444444444")
        val other = ConversationId("55555555-5555-5555-5555-555555555555")
        val selected = LocalFile("test-photo.jpg", "photo.jpg", 2048, "image/jpeg")
        var photoCalls = 0
        val viewModel = createViewModel(group, MutableStateFlow(emptySet<UserId>()),
            onCreate = { _, _ -> AppResult.Failure(GroupError.CreationPending(
                reserved, GroupError.AwaitingEncryption)) },
            onResumeCreate = { _, _, _ -> AppResult.Success(other) },
            onPhoto = { _, _, _ -> photoCalls++; AppResult.Success(Unit) },
        )
        backgroundScope.launch { viewModel.state.collect {} }
        runCurrent()
        viewModel.onAction(GroupsAction.CreateClicked)
        runCurrent()
        viewModel.onAction(GroupsAction.CreateTitleChanged("Family"))
        runCurrent()
        viewModel.onAction(GroupsAction.ToggleCreateFriend("riley"))
        viewModel.onAction(GroupsAction.GroupPhotoSelected(selected))
        runCurrent()
        viewModel.onAction(GroupsAction.ConfirmCreate)
        runCurrent()
        assertEquals(GroupsEffect.ShowGroupError(GroupError.CreationPending(
            reserved, GroupError.AwaitingEncryption)), viewModel.effects.first())
        viewModel.onAction(GroupsAction.ConfirmCreate)
        runCurrent()
        assertEquals(GroupsEffect.ShowGroupError(GroupError.ConfirmationUnknown), viewModel.effects.first())
        assertEquals(0, photoCalls)
        assertEquals(selected.uri, (viewModel.state.value.dialog as GroupDialogUi.Create).photoUri)
        assertTrue((viewModel.state.value.dialog as GroupDialogUi.Create).isSetupPending)
    }

    @Test
    fun `photo failure keeps its copy and reuses the same MLS event without remaking the group`() =
        runTest(dispatcher) {
            val group = ConversationPreview(
                id = ConversationId("design-circle"), kind = ConversationKind.Group,
                title = "Design Circle", currentUserRole = ConversationRole.Admin,
                participants = listOf(ConversationParticipant(profile = me, role = ConversationRole.Admin)),
            )
            val groupId = ConversationId("44444444-4444-4444-4444-444444444444")
            val selected = LocalFile("test-photo.jpg", "photo.jpg", 2048, "image/jpeg")
            var creates = 0
            val attempts = mutableListOf<Triple<ConversationId, LocalFile, String>>()
            val viewModel = createViewModel(group, MutableStateFlow(emptySet<UserId>()),
                onCreate = { _, _ -> creates++; AppResult.Success(groupId) },
                onPhoto = { id, photo, clientId ->
                    attempts += Triple(id, photo, clientId)
                    if (attempts.size == 1) AppResult.Failure(GroupError.ConfirmationUnknown)
                    else AppResult.Success(Unit)
                },
            )
            backgroundScope.launch { viewModel.state.collect {} }
            runCurrent()
            viewModel.onAction(GroupsAction.CreateClicked)
            runCurrent()
            viewModel.onAction(GroupsAction.CreateTitleChanged("Family"))
            runCurrent()
            viewModel.onAction(GroupsAction.ToggleCreateFriend("riley"))
            viewModel.onAction(GroupsAction.GroupPhotoSelected(selected))
            runCurrent()
            viewModel.onAction(GroupsAction.ConfirmCreate)
            runCurrent()
            val pending = viewModel.state.value.dialog as GroupDialogUi.Create
            assertTrue(pending.isPhotoPending)
            assertEquals(selected.uri, pending.photoUri)
            assertEquals(GroupsEffect.ShowGroupPhotoNotUploaded, viewModel.effects.first())
            viewModel.onAction(GroupsAction.CreateTitleChanged("Different"))
            viewModel.onAction(GroupsAction.ToggleCreateFriend("leo"))
            viewModel.onAction(GroupsAction.GroupPhotoSelected(LocalFile("other.jpg", "other.jpg", 8, "image/jpeg")))
            runCurrent()
            assertEquals("Family", (viewModel.state.value.dialog as GroupDialogUi.Create).title)
            assertEquals(selected.uri, (viewModel.state.value.dialog as GroupDialogUi.Create).photoUri)
            advanceTimeBy(15_000)
            runCurrent()
            assertEquals(1, creates)
            assertEquals(2, attempts.size)
            assertEquals(attempts[0], attempts[1], "photo must retry the exact client-bound attempt")
            assertEquals(GroupsEffect.OpenChat(groupId.value), viewModel.effects.first())
            assertNull(viewModel.state.value.dialog)
        }

    @Test
    fun `user can enter the confirmed group while photo is unresolved without a false success`() =
        runTest(dispatcher) {
            val group = ConversationPreview(
                id = ConversationId("design-circle"), kind = ConversationKind.Group,
                title = "Design Circle", currentUserRole = ConversationRole.Admin,
                participants = listOf(ConversationParticipant(profile = me, role = ConversationRole.Admin)),
            )
            val groupId = ConversationId("44444444-4444-4444-4444-444444444444")
            var attempts = 0
            val viewModel = createViewModel(group, MutableStateFlow(emptySet<UserId>()),
                onCreate = { _, _ -> AppResult.Success(groupId) },
                onPhoto = { _, _, _ -> attempts++; AppResult.Failure(GroupError.Network) },
            )
            backgroundScope.launch { viewModel.state.collect {} }
            runCurrent()
            viewModel.onAction(GroupsAction.CreateClicked)
            runCurrent()
            viewModel.onAction(GroupsAction.CreateTitleChanged("Family"))
            runCurrent()
            viewModel.onAction(GroupsAction.ToggleCreateFriend("riley"))
            viewModel.onAction(GroupsAction.GroupPhotoSelected(
                LocalFile("test-photo.jpg", "photo.jpg", 2048, "image/jpeg")))
            runCurrent()
            viewModel.onAction(GroupsAction.ConfirmCreate)
            runCurrent()
            assertTrue((viewModel.state.value.dialog as GroupDialogUi.Create).isPhotoPending)
            assertEquals(GroupsEffect.ShowGroupPhotoNotUploaded, viewModel.effects.first())
            viewModel.onAction(GroupsAction.OpenCreatedGroup)
            assertEquals(GroupsEffect.OpenChat(groupId.value), viewModel.effects.first())
            assertNull(viewModel.state.value.dialog)
            advanceTimeBy(30_000)
            runCurrent()
            assertEquals(1, attempts, "opening a chat cancels draft photo retries")
        }

    @Test
    fun `closing a pending group draft cancels its photo retry`() = runTest(dispatcher) {
        val group = ConversationPreview(
            id = ConversationId("design-circle"), kind = ConversationKind.Group,
            title = "Design Circle", currentUserRole = ConversationRole.Admin,
            participants = listOf(ConversationParticipant(profile = me, role = ConversationRole.Admin)),
        )
        val pendingId = ConversationId("44444444-4444-4444-4444-444444444444")
        var resumes = 0
        val viewModel = createViewModel(group, MutableStateFlow(emptySet<UserId>()),
            onCreate = { _, _ -> AppResult.Failure(GroupError.CreationPending(
                pendingId, GroupError.AwaitingEncryption)) },
            onResumeCreate = { _, _, _ -> resumes++; AppResult.Success(pendingId) },
        )
        backgroundScope.launch { viewModel.state.collect {} }
        runCurrent()
        viewModel.onAction(GroupsAction.CreateClicked)
        runCurrent()
        viewModel.onAction(GroupsAction.CreateTitleChanged("Family"))
        runCurrent()
        viewModel.onAction(GroupsAction.ToggleCreateFriend("riley"))
        runCurrent()
        viewModel.onAction(GroupsAction.ConfirmCreate)
        runCurrent()
        assertTrue((viewModel.state.value.dialog as GroupDialogUi.Create).isSetupPending)
        viewModel.onAction(GroupsAction.DismissDialog)
        runCurrent()
        advanceTimeBy(30_000)
        runCurrent()
        assertEquals(0, resumes)
        assertNull(viewModel.state.value.dialog)
    }

    private fun createViewModel(
        groupPreview: ConversationPreview,
        onlineUsers: MutableStateFlow<Set<UserId>>,
        onCreate: suspend (String, List<UserId>) -> AppResult<ConversationId, GroupError> = { _, _ -> error("Unused") },
        onResumeCreate: suspend (ConversationId, String, List<UserId>) -> AppResult<ConversationId, GroupError> =
            { _, _, _ -> error("Unused") },
        onPhoto: suspend (ConversationId, LocalFile, String) -> EmptyResult<GroupError> =
            { _, _, _ -> error("Unused") },
        onAddMembers: suspend (ConversationId, List<UserId>) -> EmptyResult<GroupError> = { _, _ -> error("Unused") },
        onLeaveStatus: suspend (ConversationId) -> AppResult<GroupLeaveStatus, GroupError> =
            { AppResult.Success(GroupLeaveStatus.NotRequested) },
        onLeave: suspend (ConversationId) -> EmptyResult<GroupError> = { error("Unused") },
    ): GroupsViewModel {
        val groupRepository = object : GroupRepository {
            override fun observeGroups(): Flow<AppResult<PagedList<ConversationPreview>, GroupError>> =
                flowOf(AppResult.Success(PagedList(items = listOf(groupPreview), isLoaded = true)))
            override suspend fun loadMoreGroups(): EmptyResult<GroupError> = AppResult.Success(Unit)
            override suspend fun createGroup(
                title: String,
                memberIds: List<UserId>,
            ): AppResult<ConversationId, GroupError> = onCreate(title, memberIds)
            override suspend fun resumeGroupCreation(
                conversationId: ConversationId, title: String, memberIds: List<UserId>,
            ): AppResult<ConversationId, GroupError> = onResumeCreate(conversationId, title, memberIds)
            override suspend fun renameGroup(conversationId: ConversationId, title: String): EmptyResult<GroupError> =
                error("Unused")
            override suspend fun updateGroupPhoto(
                conversationId: ConversationId,
                photo: LocalFile,
            ): EmptyResult<GroupError> = onPhoto(conversationId, photo, "")
            override suspend fun updateGroupCreationPhoto(
                conversationId: ConversationId, photo: LocalFile, clientId: String,
            ): EmptyResult<GroupError> = onPhoto(conversationId, photo, clientId)
            override suspend fun removeGroupPhoto(conversationId: ConversationId): EmptyResult<GroupError> =
                error("Unused")
            override suspend fun addMembers(
                conversationId: ConversationId,
                memberIds: List<UserId>,
            ): EmptyResult<GroupError> = onAddMembers(conversationId, memberIds)
            override suspend fun removeMember(conversationId: ConversationId, memberId: UserId): EmptyResult<GroupError> =
                error("Unused")
            override suspend fun updateMemberRole(
                conversationId: ConversationId,
                memberId: UserId,
                role: ConversationRole,
            ): EmptyResult<GroupError> = error("Unused")
            override suspend fun leaveGroup(conversationId: ConversationId): EmptyResult<GroupError> =
                onLeave(conversationId)
            override suspend fun leaveStatus(conversationId: ConversationId): AppResult<GroupLeaveStatus, GroupError> =
                onLeaveStatus(conversationId)
        }
        val friendRepository = object : FriendRepository {
            override fun observeIncomingRequests(): Flow<AppResult<PagedList<FriendRequest>, FriendError>> =
                flowOf(AppResult.Success(PagedList(isLoaded = true)))
            override suspend fun loadMoreIncomingRequests(): EmptyResult<FriendError> = AppResult.Success(Unit)
            override fun observeFriends(): Flow<AppResult<PagedList<UserProfile>, FriendError>> =
                flowOf(AppResult.Success(PagedList(items = listOf(riley, sana, leo), isLoaded = true)))
            override suspend fun loadMoreFriends(): EmptyResult<FriendError> = AppResult.Success(Unit)
            override suspend fun searchFriends(
                query: String,
                after: FriendCursor?,
            ): AppResult<SearchPage<UserProfile, FriendCursor>, FriendError> =
                AppResult.Success(SearchPage(items = emptyList(), nextCursor = null))
            override suspend fun sendFriendRequest(userId: UserId): AppResult<FriendRequestOutcome, FriendError> =
                error("Unused")
            override suspend fun respondToFriendRequest(
                requestId: FriendRequestId,
                accept: Boolean,
            ): EmptyResult<FriendError> = error("Unused")
            override fun observeRelationship(userId: UserId): Flow<AppResult<UserRelationship, FriendError>> =
                error("Unused")
            override suspend fun removeFriend(userId: UserId): EmptyResult<FriendError> = error("Unused")
            override suspend fun blockUser(userId: UserId): EmptyResult<FriendError> = error("Unused")
            override suspend fun unblockUser(userId: UserId): EmptyResult<FriendError> = error("Unused")
            override suspend fun reportUser(
                userId: UserId,
                reason: ReportReason,
                details: String?,
                conversationId: ConversationId?,
            ): EmptyResult<FriendError> = error("Unused")
        }
        val conversationRepository = object : ConversationRepository {
            override fun observeConversations(
                list: ConversationList,
            ): Flow<AppResult<PagedList<ConversationPreview>, ConversationError>> = error("Unused")
            override suspend fun loadMoreConversations(list: ConversationList): EmptyResult<ConversationError> =
                error("Unused")
            override fun observeArchivedUnreadCount(): Flow<Int> = flowOf(0)
            override suspend fun searchConversations(
                query: String,
                after: ConversationCursor?,
                list: ConversationList,
            ): AppResult<SearchPage<ConversationPreview, ConversationCursor>, ConversationError> = error("Unused")
            override fun observeConversation(
                id: ConversationId,
            ): Flow<AppResult<ConversationPreview?, ConversationError>> =
                flowOf(AppResult.Success(groupPreview))
            override suspend fun createDirectConversation(
                friendId: UserId,
            ): AppResult<ConversationId, ConversationError> = error("Unused")
            override suspend fun setConversationPinned(
                conversationId: ConversationId,
                pinned: Boolean,
            ): EmptyResult<ConversationError> = error("Unused")
            override suspend fun setConversationArchived(
                conversationId: ConversationId,
                archived: Boolean,
            ): EmptyResult<ConversationError> = error("Unused")
            override suspend fun markAsRead(
                conversationId: ConversationId,
                lastMessageId: MessageId,
            ): EmptyResult<ConversationError> = error("Unused")
            override suspend fun deleteConversation(conversationId: ConversationId): EmptyResult<ConversationError> =
                error("Unused")
        }
        val presenceRepository = object : PresenceRepository {
            private val visibility = MutableStateFlow(PresenceVisibility.EVERYONE)
            override fun observeOnlineUserIds(): Flow<Set<UserId>> = onlineUsers
            override fun observeOwnVisibility(): StateFlow<PresenceVisibility> = visibility
            override suspend fun refreshOwnVisibility(): AppResult<PresenceVisibility, PresenceError> =
                AppResult.Success(visibility.value)
            override suspend fun setOwnVisibility(visibility: PresenceVisibility): EmptyResult<PresenceError> =
                AppResult.Success(Unit)
        }
        val connectivityRepository = object : ConnectivityRepository {
            override fun observeIsOnline(): Flow<Boolean> = flowOf(true)
        }
        val userRepository = object : UserRepository {
            override fun observeCurrentUserProfile(): Flow<UserProfile?> = flowOf(me)
            override suspend fun findByUsername(username: String): AppResult<UserProfile?, FriendError> =
                AppResult.Success(null)
            override suspend fun getProfile(userId: UserId): AppResult<UserProfile?, FriendError> =
                AppResult.Success(null)
        }
        val notificationRepository = object : NotificationRepository {
            override fun observePreferences(): Flow<AppResult<NotificationPreferences, NotificationError>> =
                error("Unused")
            override suspend fun updatePreferences(
                preferences: NotificationPreferences,
            ): EmptyResult<NotificationError> = error("Unused")
            override suspend fun setConversationMuted(
                conversationId: ConversationId,
                mutedUntil: Instant?,
            ): EmptyResult<ConversationError> = AppResult.Success(Unit)
        }
        return GroupsViewModel(
            observeGroups = ObserveGroupsUseCase(groupRepository),
            loadMoreGroups = LoadMoreGroupsUseCase(groupRepository),
            observeFriends = ObserveFriendsUseCase(friendRepository),
            loadMoreFriends = LoadMoreFriendsUseCase(friendRepository),
            searchFriends = SearchFriendsUseCase(friendRepository),
            searchGroups = SearchGroupsUseCase(groupRepository),
            observeConnectivity = ObserveConnectivityUseCase(connectivityRepository),
            observeOnlineUsers = ObserveOnlineUsersUseCase(presenceRepository),
            observeCurrentUserProfile = ObserveCurrentUserProfileUseCase(userRepository),
            createGroup = CreateGroupUseCase(groupRepository),
            renameGroup = RenameGroupUseCase(groupRepository),
            addGroupMembers = AddGroupMembersUseCase(groupRepository),
            removeGroupMember = RemoveGroupMemberUseCase(groupRepository),
            updateGroupMemberRole = UpdateGroupMemberRoleUseCase(groupRepository),
            updateGroupPhoto = UpdateGroupPhotoUseCase(groupRepository),
            removeGroupPhoto = RemoveGroupPhotoUseCase(groupRepository),
            leaveGroup = LeaveGroupUseCase(groupRepository),
            getLeaveStatus = GetGroupLeaveStatusUseCase(groupRepository),
            setConversationMuted = SetConversationMutedUseCase(notificationRepository),
            clock = object : Clock {
                override fun now(): Instant = Instant.parse("2026-10-21T12:00:00Z")
            },
            observeConversation = ObserveConversationUseCase(conversationRepository),
            pinnedGroupId = "design-circle",
        )
    }
}
