@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.ui.userinvite

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.friend.usecase.SendFriendRequestUseCase
import com.metoly.metochat.core.domain.user.usecase.SearchUserByUsernameUseCase
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.friend.FriendRequestOutcome
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.feature.contacts.impl.fake.FakeFriendRepository
import com.metoly.metochat.feature.contacts.impl.fake.FakeSessionRepository
import com.metoly.metochat.feature.contacts.impl.fake.FakeUserRepository
import com.metoly.metochat.feature.contacts.impl.fake.profile
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class UserInviteViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val jane = profile("jane-id", username = "jane")
    private lateinit var friends: FakeFriendRepository

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        friends = FakeFriendRepository()
    }

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.createViewModel(
        handle: String?,
        users: List<UserProfile> = listOf(jane),
        myId: String = "me",
        findError: FriendError? = null,
    ): Pair<UserInviteViewModel, List<UserInviteEffect>> {
        val userRepository = FakeUserRepository(
            users = users,
            findResult = findError?.let { AppResult.Failure(it) },
        )
        val viewModel = UserInviteViewModel(
            handleArgument = handle.orEmpty(),
            searchUserByUsername = SearchUserByUsernameUseCase(
                userRepository,
                FakeSessionRepository(signedInUserId = myId),
            ),
            sendFriendRequest = SendFriendRequestUseCase(friends),
        )
        val effects = mutableListOf<UserInviteEffect>()
        backgroundScope.launch { viewModel.state.collect {} }
        backgroundScope.launch { viewModel.effects.collect { effects += it } }
        return viewModel to effects
    }

    @Test
    fun validHandleResolvesForConfirmationWithoutSending() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel("@Jane")

        advanceUntilIdle()

        assertEquals(InviteLoadStatus.Ready, viewModel.state.value.status)
        assertEquals("@jane", viewModel.state.value.user?.nickname)
        assertEquals(InviteRequestStatus.NotSent, viewModel.state.value.requestStatus)
        assertEquals(emptyList<UserId>(), friends.sentTo)
        assertEquals(emptyList<UserInviteEffect>(), effects)
    }

    @Test
    fun malformedLinkNeverReachesAProfile() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel(null)

        advanceUntilIdle()

        assertEquals(InviteLoadStatus.Invalid, viewModel.state.value.status)
        assertNull(viewModel.state.value.user)
    }

    @Test
    fun unknownHandleHasADedicatedNotFoundState() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel("ghost", users = emptyList())

        advanceUntilIdle()

        assertEquals(InviteLoadStatus.NotFound, viewModel.state.value.status)
    }

    @Test
    fun lookupFailureHasARetryableErrorState() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel("jane", findError = FriendError.Network)

        advanceUntilIdle()

        assertEquals(InviteLoadStatus.Failed, viewModel.state.value.status)
        assertEquals(FriendError.Network, viewModel.state.value.error)
        assertEquals(listOf<UserInviteEffect>(UserInviteEffect.ShowError(FriendError.Network)), effects)
    }

    @Test
    fun ownInviteHasAUsefulSelfState() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel("jane", myId = "jane-id")

        advanceUntilIdle()

        assertEquals(InviteLoadStatus.IsMe, viewModel.state.value.status)
    }

    @Test
    fun confirmationSendsExactlyOneRequest() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel("jane")
        advanceUntilIdle()

        viewModel.onAction(UserInviteAction.SendRequestClicked)
        viewModel.onAction(UserInviteAction.SendRequestClicked)
        advanceUntilIdle()

        assertEquals(listOf(UserId("jane-id")), friends.sentTo)
        assertEquals(InviteRequestStatus.RequestSent, viewModel.state.value.requestStatus)
        assertEquals(listOf<UserInviteEffect>(UserInviteEffect.RequestSent("@jane")), effects)
    }

    @Test
    fun reciprocalRequestReportsThatTheyAreNowFriends() = runTest(dispatcher) {
        friends.sendResult = AppResult.Success(FriendRequestOutcome.BecameFriends)
        val (viewModel, effects) = createViewModel("jane")
        advanceUntilIdle()

        viewModel.onAction(UserInviteAction.SendRequestClicked)
        advanceUntilIdle()

        assertEquals(InviteRequestStatus.Friends, viewModel.state.value.requestStatus)
        assertEquals(listOf<UserInviteEffect>(UserInviteEffect.NowFriends("@jane")), effects)
    }

    @Test
    fun alreadyFriendsCompletesWithAnInformationalOutcome() = runTest(dispatcher) {
        friends.sendResult = AppResult.Failure(FriendError.AlreadyFriends)
        val (viewModel, effects) = createViewModel("jane")
        advanceUntilIdle()

        viewModel.onAction(UserInviteAction.SendRequestClicked)
        advanceUntilIdle()

        assertEquals(InviteRequestStatus.Friends, viewModel.state.value.requestStatus)
        assertEquals(
            listOf<UserInviteEffect>(UserInviteEffect.ShowInfo(FriendError.AlreadyFriends)),
            effects,
        )
    }

    @Test
    fun requestAlreadySentCompletesWithAnInformationalOutcome() = runTest(dispatcher) {
        friends.sendResult = AppResult.Failure(FriendError.RequestAlreadySent)
        val (viewModel, effects) = createViewModel("jane")
        advanceUntilIdle()

        viewModel.onAction(UserInviteAction.SendRequestClicked)
        advanceUntilIdle()

        assertEquals(InviteRequestStatus.RequestSent, viewModel.state.value.requestStatus)
        assertEquals(
            listOf<UserInviteEffect>(UserInviteEffect.ShowInfo(FriendError.RequestAlreadySent)),
            effects,
        )
    }

    @Test
    fun failedRequestCanBeRetried() = runTest(dispatcher) {
        friends.sendResult = AppResult.Failure(FriendError.Network)
        val (viewModel, effects) = createViewModel("jane")
        advanceUntilIdle()

        viewModel.onAction(UserInviteAction.SendRequestClicked)
        advanceUntilIdle()

        assertEquals(InviteRequestStatus.NotSent, viewModel.state.value.requestStatus)
        assertEquals(listOf<UserInviteEffect>(UserInviteEffect.ShowError(FriendError.Network)), effects)
    }
}
