@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.contact

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.conversation.usecase.CreateDirectConversationUseCase
import com.metoly.metochat.core.domain.conversation.usecase.DeleteConversationUseCase
import com.metoly.metochat.core.domain.conversation.usecase.ObserveConversationUseCase
import com.metoly.metochat.core.domain.conversation.usecase.ObserveConversationsUseCase
import com.metoly.metochat.core.domain.friend.usecase.BlockUserUseCase
import com.metoly.metochat.core.domain.friend.usecase.ObserveUserRelationshipUseCase
import com.metoly.metochat.core.domain.friend.usecase.RemoveFriendUseCase
import com.metoly.metochat.core.domain.friend.usecase.ReportUserUseCase
import com.metoly.metochat.core.domain.friend.usecase.RespondToFriendRequestUseCase
import com.metoly.metochat.core.domain.friend.usecase.SendFriendRequestUseCase
import com.metoly.metochat.core.domain.group.repository.GroupRepository
import com.metoly.metochat.core.domain.group.usecase.ObserveGroupsUseCase
import com.metoly.metochat.core.domain.message.usecase.DecryptMessageUseCase
import com.metoly.metochat.core.domain.message.usecase.ObserveConversationMediaUseCase
import com.metoly.metochat.core.domain.notification.usecase.SetConversationMutedUseCase
import com.metoly.metochat.core.domain.presence.usecase.ObserveOnlineUsersUseCase
import com.metoly.metochat.core.domain.presence.usecase.ObservePresenceVisibilityUseCase
import com.metoly.metochat.core.domain.presence.usecase.ObserveUserPresenceUseCase
import com.metoly.metochat.core.domain.user.repository.UserRepository
import com.metoly.metochat.core.domain.user.usecase.GetUserProfileUseCase
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.conversation.ConversationRole
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.friend.FriendshipState
import com.metoly.metochat.core.model.friend.UserRelationship
import com.metoly.metochat.core.model.group.GroupError
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.notification.MuteDuration
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.model.presence.PresenceVisibility
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.core.ui.time.PresenceStatusLabel
import com.metoly.metochat.feature.chat.impl.ui.fake.FakeConversationRepository
import com.metoly.metochat.feature.chat.impl.ui.fake.FakeFriendRepository
import com.metoly.metochat.feature.chat.impl.ui.fake.FakeMessageRepository
import com.metoly.metochat.feature.chat.impl.ui.fake.FakeNotificationRepository
import com.metoly.metochat.feature.chat.impl.ui.fake.FakePresenceRepository
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class ContactInfoViewModelTest {

    private val cryptoPlatform = CryptoPlatform()

    private val dispatcher = StandardTestDispatcher()
    private val ayse = UserProfile(id = UserId("ayse"), username = "aysedemir", displayName = "Ayse Demir")
    private val conversationId = ConversationId("conv-ayse")
    private val now = Instant.parse("2026-10-21T12:00:00Z")

    private val conversations = FakeConversationRepository()
    private val messages = FakeMessageRepository()
    private val friends = FakeFriendRepository()
    private val presence = FakePresenceRepository()
    private val notifications = FakeNotificationRepository()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `contact info exposes Online, Last seen, hidden presence, and zero-oracle reciprocity hints cleanly`() =
        runTest(dispatcher) {
            messages.timeline.tryEmit(
                AppResult.Success(MessageTimeline(viewerId = UserId("me"), messages = emptyList(), isLoaded = true)),
            )
            conversations.conversation.value = AppResult.Success(
                ConversationPreview(id = conversationId, peer = ayse, lastActivityAt = now),
            )
            friends.relationship.value = AppResult.Success(
                UserRelationship(friendship = FriendshipState.Friends, isBlockedByMe = false),
            )

            val viewModel = createViewModel()
            advanceUntilIdle()

            assertEquals("Ayse Demir", viewModel.state.value.profile?.title)
            assertFalse(viewModel.state.value.isOnline)
            assertNull(viewModel.state.value.presenceStatus)
            assertNull(viewModel.state.value.ownPresenceRestriction)

            // Peer comes online.
            presence.online.value = setOf(ayse.id)
            advanceUntilIdle()
            assertTrue(viewModel.state.value.isOnline)
            assertEquals(PresenceStatusLabel.Online, viewModel.state.value.presenceStatus)

            // Peer disconnects 12 minutes before `now` and rolls over on minute boundary.
            presence.online.value = emptySet()
            presence.lastSeen.value = mapOf(ayse.id to Instant.parse("2026-10-21T11:48:00Z"))
            runCurrent()
            assertFalse(viewModel.state.value.isOnline)
            assertEquals(PresenceStatusLabel.MinutesAgo(12), viewModel.state.value.presenceStatus)
            advanceTimeBy(1.minutes)
            runCurrent()
            assertEquals(PresenceStatusLabel.MinutesAgo(13), viewModel.state.value.presenceStatus)

            // Viewer sets own visibility to NOBODY: hides presence and shows self-caused reciprocity hint.
            presence.lastSeen.value = emptyMap()
            presence.setOwnVisibility(PresenceVisibility.NOBODY)
            advanceUntilIdle()
            assertNull(viewModel.state.value.presenceStatus)
            assertEquals(OwnPresenceRestrictionUi.HiddenBecauseNobody, viewModel.state.value.ownPresenceRestriction)

            // Viewer sets own visibility to FRIENDS for a non-friend: shows friends-only reciprocity hint.
            presence.setOwnVisibility(PresenceVisibility.FRIENDS)
            friends.relationship.value = AppResult.Success(
                UserRelationship(friendship = FriendshipState.None, isBlockedByMe = false),
            )
            advanceUntilIdle()
            assertEquals(
                OwnPresenceRestrictionUi.HiddenBecauseFriendsOnly,
                viewModel.state.value.ownPresenceRestriction,
            )

            // Blocking suppresses reciprocity hints cleanly.
            friends.relationship.value = AppResult.Success(
                UserRelationship(friendship = FriendshipState.None, isBlockedByMe = true),
            )
            advanceUntilIdle()
            assertNull(viewModel.state.value.ownPresenceRestriction)
        }

    @Test
    fun `duration selection mutes and unmute restores notifications`() = runTest(dispatcher) {
        val viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.onAction(ContactInfoAction.MuteFor(MuteDuration.OneHour))
        advanceUntilIdle()
        assertEquals(conversationId to MuteDuration.OneHour.endsAt(now), notifications.mutes.last())
        assertNull(viewModel.state.value.dialog)

        viewModel.onAction(ContactInfoAction.MuteFor(MuteDuration.Always))
        advanceUntilIdle()
        assertEquals(conversationId to MuteDuration.Always.endsAt(now), notifications.mutes.last())

        viewModel.onAction(ContactInfoAction.Unmute)
        advanceUntilIdle()
        assertEquals(conversationId to null, notifications.mutes.last())
    }

    private fun createViewModel(): ContactInfoViewModel {
        val userRepository = object : UserRepository {
            override fun observeCurrentUserProfile(): Flow<UserProfile?> = flowOf(null)
            override suspend fun findByUsername(username: String): AppResult<UserProfile?, FriendError> =
                AppResult.Success(null)
            override suspend fun getProfile(userId: UserId): AppResult<UserProfile?, FriendError> =
                AppResult.Success(ayse)
        }
        val groupRepository = object : GroupRepository {
            override fun observeGroups(): Flow<AppResult<PagedList<ConversationPreview>, GroupError>> =
                flowOf(AppResult.Success(PagedList(isLoaded = true)))
            override suspend fun loadMoreGroups(): EmptyResult<GroupError> = AppResult.Success(Unit)
            override suspend fun createGroup(
                title: String,
                memberIds: List<UserId>,
            ): AppResult<ConversationId, GroupError> = error("Unused")
            override suspend fun renameGroup(conversationId: ConversationId, title: String): EmptyResult<GroupError> =
                error("Unused")
            override suspend fun updateGroupPhoto(
                conversationId: ConversationId,
                photo: LocalFile,
            ): EmptyResult<GroupError> = error("Unused")
            override suspend fun removeGroupPhoto(conversationId: ConversationId): EmptyResult<GroupError> =
                error("Unused")
            override suspend fun addMembers(
                conversationId: ConversationId,
                memberIds: List<UserId>,
            ): EmptyResult<GroupError> = error("Unused")
            override suspend fun removeMember(conversationId: ConversationId, memberId: UserId): EmptyResult<GroupError> =
                error("Unused")
            override suspend fun updateMemberRole(
                conversationId: ConversationId,
                memberId: UserId,
                role: ConversationRole,
            ): EmptyResult<GroupError> = error("Unused")
            override suspend fun leaveGroup(conversationId: ConversationId): EmptyResult<GroupError> = error("Unused")
        }
        return ContactInfoViewModel(
            userId = ayse.id,
            initialConversationId = conversationId,
            useCases = ContactInfoUseCases(
                getUserProfile = GetUserProfileUseCase(userRepository),
                observeConversation = ObserveConversationUseCase(conversations),
                observeConversations = ObserveConversationsUseCase(conversations),
                observeOnlineUsers = ObserveOnlineUsersUseCase(presence),
                observeUserPresence = ObserveUserPresenceUseCase(presence),
                observePresenceVisibility = ObservePresenceVisibilityUseCase(presence),
                observeRelationship = ObserveUserRelationshipUseCase(friends),
                sendFriendRequest = SendFriendRequestUseCase(friends),
                respondToFriendRequest = RespondToFriendRequestUseCase(friends),
                removeFriend = RemoveFriendUseCase(friends),
                blockUser = BlockUserUseCase(friends),
                reportUser = ReportUserUseCase(friends),
                observeConversationMedia = ObserveConversationMediaUseCase(
                    messages,
                    DecryptMessageUseCase(cryptoPlatform, messages),
                ),
                observeGroups = ObserveGroupsUseCase(groupRepository),
                setConversationMuted = SetConversationMutedUseCase(notifications),
                deleteConversation = DeleteConversationUseCase(conversations),
                createDirectConversation = CreateDirectConversationUseCase(conversations),
            ),
            clock = object : Clock {
                override fun now(): Instant = now
            },
        )
    }
}
