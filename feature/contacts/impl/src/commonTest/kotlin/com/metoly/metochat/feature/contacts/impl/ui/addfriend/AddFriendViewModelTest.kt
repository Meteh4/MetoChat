@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.ui.addfriend

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.friend.usecase.LoadMoreIncomingFriendRequestsUseCase
import com.metoly.metochat.core.domain.friend.usecase.ObserveIncomingFriendRequestsUseCase
import com.metoly.metochat.core.domain.friend.usecase.RespondToFriendRequestUseCase
import com.metoly.metochat.core.domain.friend.usecase.SendFriendRequestUseCase
import com.metoly.metochat.core.domain.user.usecase.ObserveCurrentUserProfileUseCase
import com.metoly.metochat.core.domain.user.usecase.SearchUserByUsernameUseCase
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.friend.FriendRequestId
import com.metoly.metochat.core.model.friend.FriendRequestOutcome
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.validation.UsernameValidationError
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.feature.contacts.impl.fake.FakeFriendRepository
import com.metoly.metochat.feature.contacts.impl.fake.FakeQrCodeScanner
import com.metoly.metochat.feature.contacts.impl.fake.FakeSessionRepository
import com.metoly.metochat.feature.contacts.impl.fake.FakeUserRepository
import com.metoly.metochat.feature.contacts.impl.fake.friendRequest
import com.metoly.metochat.feature.contacts.impl.fake.loaded
import com.metoly.metochat.feature.contacts.impl.fake.profile
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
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
class AddFriendViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val jane = profile("jane-id", username = "jane")
    private val bob = profile("bob-id", username = "bob")
    private lateinit var friends: FakeFriendRepository
    private lateinit var qrScanner: FakeQrCodeScanner

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        friends = FakeFriendRepository()
        qrScanner = FakeQrCodeScanner()
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun scanAction(accentArgb: Long = 0): AddFriendAction.ScanQrCodeClicked =
        AddFriendAction.ScanQrCodeClicked(
            accentArgb = accentArgb,
            title = "Scan a friend's QR code",
            subtitle = "Point the camera at their code",
            cancelLabel = "Cancel",
        )

    /** Creates the ViewModel and keeps its state and effects collected, like the screen does. */
    private fun TestScope.createViewModel(): Pair<AddFriendViewModel, List<AddFriendEffect>> {
        val viewModel = AddFriendViewModel(
            observeIncomingRequests = ObserveIncomingFriendRequestsUseCase(friends),
            loadMoreIncomingRequests = LoadMoreIncomingFriendRequestsUseCase(friends),
            searchUserByUsername = SearchUserByUsernameUseCase(
                FakeUserRepository(listOf(jane, bob)),
                FakeSessionRepository(),
            ),
            sendFriendRequest = SendFriendRequestUseCase(friends),
            respondToFriendRequest = RespondToFriendRequestUseCase(friends),
            observeCurrentUserProfile = ObserveCurrentUserProfileUseCase(FakeUserRepository()),
            qrCodeScanner = qrScanner,
        )
        val effects = mutableListOf<AddFriendEffect>()
        backgroundScope.launch { viewModel.state.collect {} }
        backgroundScope.launch { viewModel.effects.collect { effects += it } }
        return viewModel to effects
    }

    @Test
    fun malformedNicknameShowsAFieldError() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()

        viewModel.onAction(AddFriendAction.SearchClicked("no spaces"))
        advanceUntilIdle()

        assertEquals(UsernameValidationError.Invalid, viewModel.state.value.search.nicknameError)
        assertTrue(effects.isEmpty())

        viewModel.onAction(AddFriendAction.NicknameEdited)
        advanceUntilIdle()
        assertNull(viewModel.state.value.search.nicknameError)
    }

    @Test
    fun unknownNicknameReportsUserNotFound() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()

        viewModel.onAction(AddFriendAction.SearchClicked("ghost"))
        advanceUntilIdle()

        assertNull(viewModel.state.value.search.foundUser)
        assertEquals(listOf<AddFriendEffect>(AddFriendEffect.ShowError(FriendError.UserNotFound)), effects)
    }

    @Test
    fun foundUserCanBeSentARequest() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()

        viewModel.onAction(AddFriendAction.SearchClicked("@Jane"))
        advanceUntilIdle()
        assertEquals("@jane", viewModel.state.value.search.foundUser?.user?.nickname)

        viewModel.onAction(AddFriendAction.SendRequestClicked)
        advanceUntilIdle()

        assertEquals(listOf(UserId("jane-id")), friends.sentTo)
        assertEquals(OutgoingRequestStatus.Sent, viewModel.state.value.search.foundUser?.requestStatus)
        assertEquals(listOf<AddFriendEffect>(AddFriendEffect.RequestSent("@jane")), effects)
    }

    @Test
    fun editingUsernameClearsThePreviousSearchResult() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel()
        advanceUntilIdle()

        viewModel.onAction(AddFriendAction.SearchClicked("jane"))
        advanceUntilIdle()
        assertEquals("@jane", viewModel.state.value.search.foundUser?.user?.nickname)

        viewModel.onAction(AddFriendAction.NicknameEdited)
        advanceUntilIdle()

        assertNull(viewModel.state.value.search.foundUser)
        assertFalse(viewModel.state.value.search.isSearching)
    }

    @Test
    fun sendingToSomeoneWhoAlreadyAskedUsMakesFriends() = runTest(dispatcher) {
        friends.sendResult = AppResult.Success(FriendRequestOutcome.BecameFriends)
        val (viewModel, effects) = createViewModel()

        viewModel.onAction(AddFriendAction.SearchClicked("jane"))
        advanceUntilIdle()
        viewModel.onAction(AddFriendAction.SendRequestClicked)
        advanceUntilIdle()

        assertEquals(OutgoingRequestStatus.Friends, viewModel.state.value.search.foundUser?.requestStatus)
        assertEquals(listOf<AddFriendEffect>(AddFriendEffect.NowFriends("@jane")), effects)
    }

    @Test
    fun alreadySentRequestIsShownAsSentWithInformationalFeedback() = runTest(dispatcher) {
        friends.sendResult = AppResult.Failure(FriendError.RequestAlreadySent)
        val (viewModel, effects) = createViewModel()

        viewModel.onAction(AddFriendAction.SearchClicked("jane"))
        advanceUntilIdle()
        viewModel.onAction(AddFriendAction.SendRequestClicked)
        advanceUntilIdle()

        assertEquals(OutgoingRequestStatus.Sent, viewModel.state.value.search.foundUser?.requestStatus)
        assertEquals(
            listOf<AddFriendEffect>(AddFriendEffect.ShowInfo(FriendError.RequestAlreadySent)),
            effects,
        )
    }

    @Test
    fun alreadyFriendsIsShownAsDoneWithInformationalFeedback() = runTest(dispatcher) {
        friends.sendResult = AppResult.Failure(FriendError.AlreadyFriends)
        val (viewModel, effects) = createViewModel()

        viewModel.onAction(AddFriendAction.SearchClicked("jane"))
        advanceUntilIdle()
        viewModel.onAction(AddFriendAction.SendRequestClicked)
        advanceUntilIdle()

        assertEquals(OutgoingRequestStatus.Friends, viewModel.state.value.search.foundUser?.requestStatus)
        assertEquals(
            listOf<AddFriendEffect>(AddFriendEffect.ShowInfo(FriendError.AlreadyFriends)),
            effects,
        )
    }

    @Test
    fun failedSendCanBeRetried() = runTest(dispatcher) {
        friends.sendResult = AppResult.Failure(FriendError.Network)
        val (viewModel, effects) = createViewModel()

        viewModel.onAction(AddFriendAction.SearchClicked("jane"))
        advanceUntilIdle()
        viewModel.onAction(AddFriendAction.SendRequestClicked)
        advanceUntilIdle()

        assertEquals(OutgoingRequestStatus.NotSent, viewModel.state.value.search.foundUser?.requestStatus)
        assertEquals(listOf<AddFriendEffect>(AddFriendEffect.ShowError(FriendError.Network)), effects)
    }

    @Test
    fun answeredRequestDisappearsBeforeTheRealtimeRefresh() = runTest(dispatcher) {
        friends.incomingRequests.value = loaded(friendRequest("r1", jane), friendRequest("r2", bob))
        val (viewModel, effects) = createViewModel()
        advanceUntilIdle()
        assertEquals(listOf("r1", "r2"), viewModel.state.value.incomingRequests.requests.map { it.id })

        viewModel.onAction(AddFriendAction.RespondClicked(requestId = "r1", accept = true))
        advanceUntilIdle()

        assertEquals(listOf(FriendRequestId("r1") to true), friends.responses)
        assertEquals(listOf("r2"), viewModel.state.value.incomingRequests.requests.map { it.id })
        assertEquals(listOf<AddFriendEffect>(AddFriendEffect.NowFriends("@jane")), effects)
    }

    @Test
    fun failedRefreshKeepsTheLastRequests() = runTest(dispatcher) {
        friends.incomingRequests.value = loaded(friendRequest("r1", jane))
        val (viewModel, effects) = createViewModel()
        advanceUntilIdle()

        friends.incomingRequests.value = AppResult.Failure(FriendError.Network)
        advanceUntilIdle()

        assertEquals(listOf("r1"), viewModel.state.value.incomingRequests.requests.map { it.id })
        assertEquals(listOf<AddFriendEffect>(AddFriendEffect.ShowError(FriendError.Network)), effects)
    }

    @Test
    fun failedPageLoadWaitsForRetry() = runTest(dispatcher) {
        friends.incomingRequests.value = loaded(friendRequest("r1", jane), hasMore = true)
        friends.loadMoreResult = AppResult.Failure(FriendError.Network)
        val (viewModel, effects) = createViewModel()
        advanceUntilIdle()
        assertTrue(viewModel.state.value.incomingRequests.canLoadMore)

        viewModel.onAction(AddFriendAction.LoadMoreRequests)
        advanceUntilIdle()
        viewModel.onAction(AddFriendAction.LoadMoreRequests)
        advanceUntilIdle()

        assertEquals(1, friends.requestPageLoads, "No automatic retry after a failure")
        assertEquals(LoadMoreStatus.Failed, viewModel.state.value.incomingRequests.loadMoreStatus)
        assertEquals(listOf<AddFriendEffect>(AddFriendEffect.ShowError(FriendError.Network)), effects)

        friends.loadMoreResult = AppResult.Success(Unit)
        viewModel.onAction(AddFriendAction.RetryLoadMoreRequests)
        advanceUntilIdle()

        assertEquals(2, friends.requestPageLoads)
        assertEquals(LoadMoreStatus.Idle, viewModel.state.value.incomingRequests.loadMoreStatus)
    }

    @Test
    fun pastedInviteLinkSearchesForItsHandle() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()

        viewModel.onAction(AddFriendAction.SearchClicked("metochat://user/@Jane"))
        advanceUntilIdle()

        assertEquals("@jane", viewModel.state.value.search.foundUser?.user?.nickname)
        assertTrue(effects.isEmpty())
    }

    @Test
    fun validScannedInviteOpensTheConfirmation() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()

        viewModel.onAction(scanAction(0xFF123456))
        assertEquals(1, qrScanner.starts)
        assertEquals(0xFF123456, qrScanner.accentArgb)
        qrScanner.code("metochat://user/@Jane")
        advanceUntilIdle()

        assertEquals(listOf<AddFriendEffect>(AddFriendEffect.OpenInvite("jane")), effects)
    }

    @Test
    fun malformedScannedCodeIsRejectedBeforeNavigation() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()

        viewModel.onAction(scanAction(0))
        qrScanner.code("https://example.com/not-an-invite")
        advanceUntilIdle()

        assertEquals(listOf<AddFriendEffect>(AddFriendEffect.InvalidQrCode), effects)
    }

    @Test
    fun bareHandleQrIsRejectedBecauseOnlyTheTextFieldAcceptsIt() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()

        viewModel.onAction(scanAction(0))
        qrScanner.code("jane")
        advanceUntilIdle()

        assertEquals(listOf<AddFriendEffect>(AddFriendEffect.InvalidQrCode), effects)
    }

    @Test
    fun scannerIsStartedOnlyOnceUntilItsCallbackFinishes() = runTest(dispatcher) {
        val (viewModel, _) = createViewModel()

        viewModel.onAction(scanAction(1))
        viewModel.onAction(scanAction(2))
        assertEquals(1, qrScanner.starts)

        qrScanner.cancel()
        viewModel.onAction(scanAction(3))
        assertEquals(2, qrScanner.starts)
    }

    @Test
    fun scannerStartExceptionBecomesUnavailableAndAllowsARetry() = runTest(dispatcher) {
        qrScanner.startError = IllegalStateException("scanner service failed")
        val (viewModel, effects) = createViewModel()

        viewModel.onAction(scanAction(1))
        advanceUntilIdle()

        assertEquals(listOf<AddFriendEffect>(AddFriendEffect.ScanUnavailable), effects)
        qrScanner.startError = null
        viewModel.onAction(scanAction(2))
        assertEquals(2, qrScanner.starts)
    }

    @Test
    fun racingNativeTerminalCallbacksProduceExactlyOneOutcome() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()

        viewModel.onAction(scanAction())
        qrScanner.codeThenUnavailable("metochat://user/jane")
        advanceUntilIdle()

        assertEquals(listOf<AddFriendEffect>(AddFriendEffect.OpenInvite("jane")), effects)
    }

    @Test
    fun deniedCameraOffersTheSettingsPath() = runTest(dispatcher) {
        val (viewModel, effects) = createViewModel()

        viewModel.onAction(scanAction(0))
        qrScanner.denyPermission()
        advanceUntilIdle()

        assertEquals(listOf<AddFriendEffect>(AddFriendEffect.ScanPermissionDenied), effects)
    }

    @Test
    fun unavailableScannerIsHiddenAndNeverStarted() = runTest(dispatcher) {
        qrScanner.isAvailable = false
        val (viewModel, effects) = createViewModel()
        advanceUntilIdle()
        assertFalse(viewModel.state.value.canScanQrCode)

        viewModel.onAction(scanAction(0))
        advanceUntilIdle()

        assertEquals(0, qrScanner.starts)
        assertEquals(listOf<AddFriendEffect>(AddFriendEffect.ScanUnavailable), effects)
    }

    @Test
    fun capabilityExceptionAlsoFallsBackWithoutCrashingConstruction() = runTest(dispatcher) {
        qrScanner.availabilityError = IllegalStateException("framework lookup failed")
        val (viewModel, effects) = createViewModel()
        advanceUntilIdle()

        assertFalse(viewModel.state.value.canScanQrCode)
        viewModel.onAction(scanAction())
        advanceUntilIdle()

        assertEquals(0, qrScanner.starts)
        assertEquals(listOf<AddFriendEffect>(AddFriendEffect.ScanUnavailable), effects)
    }
}
