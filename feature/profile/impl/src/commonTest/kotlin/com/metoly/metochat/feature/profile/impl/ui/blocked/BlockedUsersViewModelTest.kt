@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui.blocked

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.friend.repository.BlockedUsersRepository
import com.metoly.metochat.core.domain.friend.usecase.LoadBlockedUsersPageUseCase
import com.metoly.metochat.core.domain.friend.usecase.SetBlockedUserUseCase
import com.metoly.metochat.core.model.friend.BlockedUser
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.user.UserId
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class BlockedUsersViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun user(index: Int) = BlockedUser(
        userId = UserId("u$index"),
        username = "user$index",
        displayName = "Person $index",
        avatarUrl = null,
        blockedAt = Instant.parse("2026-10-25T03:00:00Z"),
    )

    @Test
    fun `opening the sheet reads the first page`() = runTest(dispatcher) {
        val repository = FakeRepository(firstPage = listOf(user(1), user(2)))
        val viewModel = viewModel(repository)

        viewModel.onAction(BlockedUsersAction.Open)
        advanceUntilIdle()

        assertEquals(listOf("u1", "u2"), viewModel.state.value.users.map { it.userId.value })
        assertTrue(viewModel.state.value.isLoaded)
        assertFalse(viewModel.state.value.hasMore)
        assertNull(viewModel.state.value.loadError)
    }

    @Test
    fun `a failed first read is an error state and a retry recovers`() = runTest(dispatcher) {
        val repository = FakeRepository(firstPage = listOf(user(1))).apply {
            failLoads = 1
        }
        val viewModel = viewModel(repository)

        viewModel.onAction(BlockedUsersAction.Open)
        advanceUntilIdle()

        assertEquals(FriendError.Network, viewModel.state.value.loadError)
        assertTrue(viewModel.state.value.users.isEmpty())

        viewModel.onAction(BlockedUsersAction.RetryClicked)
        advanceUntilIdle()

        assertNull(viewModel.state.value.loadError)
        assertEquals(1, viewModel.state.value.users.size)
    }

    @Test
    fun `unblocking asks first then removes the row and offers undo`() = runTest(dispatcher) {
        val repository = FakeRepository(firstPage = listOf(user(1), user(2)))
        val viewModel = viewModel(repository)
        viewModel.onAction(BlockedUsersAction.Open)
        advanceUntilIdle()
        val target = viewModel.state.value.users.first()

        viewModel.onAction(BlockedUsersAction.UnblockClicked(target))
        assertEquals(target, viewModel.state.value.confirmation)

        viewModel.onAction(BlockedUsersAction.ConfirmUnblock)
        advanceUntilIdle()

        assertEquals(listOf("u2"), viewModel.state.value.users.map { it.userId.value })
        assertNull(viewModel.state.value.confirmation)
        assertEquals(listOf(BlockCall("u1", false)), repository.calls)
        val effect = viewModel.effects.first()
        assertTrue(effect is BlockedUsersEffect.Unblocked)
        assertEquals(target, effect.user)
    }

    @Test
    fun `dismissing the confirmation changes nothing`() = runTest(dispatcher) {
        val repository = FakeRepository(firstPage = listOf(user(1)))
        val viewModel = viewModel(repository)
        viewModel.onAction(BlockedUsersAction.Open)
        advanceUntilIdle()

        viewModel.onAction(BlockedUsersAction.UnblockClicked(viewModel.state.value.users.first()))
        viewModel.onAction(BlockedUsersAction.DismissConfirmation)

        assertNull(viewModel.state.value.confirmation)
        assertEquals(1, viewModel.state.value.users.size)
        assertTrue(repository.calls.isEmpty())
    }

    @Test
    fun `a refused unblock keeps the row and reports the failure`() = runTest(dispatcher) {
        val repository = FakeRepository(firstPage = listOf(user(1))).apply { failSet = true }
        val viewModel = viewModel(repository)
        viewModel.onAction(BlockedUsersAction.Open)
        advanceUntilIdle()

        viewModel.onAction(BlockedUsersAction.UnblockClicked(viewModel.state.value.users.first()))
        viewModel.onAction(BlockedUsersAction.ConfirmUnblock)
        advanceUntilIdle()

        assertEquals(1, viewModel.state.value.users.size)
        val effect = viewModel.effects.first()
        assertTrue(effect is BlockedUsersEffect.Failed)
        assertEquals(FriendError.Unknown, effect.error)
    }

    @Test
    fun `undo puts the block back and refreshes the list`() = runTest(dispatcher) {
        val repository = FakeRepository(firstPage = listOf(user(1)))
        val viewModel = viewModel(repository)
        viewModel.onAction(BlockedUsersAction.Open)
        advanceUntilIdle()
        val target = viewModel.state.value.users.first()

        viewModel.onAction(BlockedUsersAction.Undo(target))
        advanceUntilIdle()

        assertEquals(listOf(BlockCall("u1", true)), repository.calls)
        assertEquals(1, viewModel.state.value.users.size)
        val effect = viewModel.effects.first()
        assertTrue(effect is BlockedUsersEffect.Restored)
    }

    @Test
    fun `a full page keeps hasMore and loadMore appends the next one`() = runTest(dispatcher) {
        val firstPage = List(LoadBlockedUsersPageUseCase.PAGE_SIZE) { user(it) }
        val repository = FakeRepository(firstPage = firstPage).apply {
            secondPage = listOf(user(99))
        }
        val viewModel = viewModel(repository)
        viewModel.onAction(BlockedUsersAction.Open)
        advanceUntilIdle()

        assertTrue(viewModel.state.value.hasMore)
        viewModel.onAction(BlockedUsersAction.LoadMore)
        advanceUntilIdle()

        assertEquals(LoadBlockedUsersPageUseCase.PAGE_SIZE + 1, viewModel.state.value.users.size)
        assertFalse(viewModel.state.value.hasMore)
        assertEquals("u49", repository.lastAfter?.userId?.value)
    }

    private fun viewModel(repository: FakeRepository) = BlockedUsersViewModel(
        loadPage = LoadBlockedUsersPageUseCase(repository),
        setBlocked = SetBlockedUserUseCase(repository),
    )

    private data class BlockCall(val userId: String, val blocked: Boolean)

    private class FakeRepository(
        private var firstPage: List<BlockedUser>,
        var secondPage: List<BlockedUser> = emptyList(),
    ) : BlockedUsersRepository {
        var failLoads: Int = 0
        var failSet: Boolean = false
        val calls = mutableListOf<BlockCall>()
        var lastAfter: BlockedUser? = null
            private set
        private var loads = 0

        override suspend fun loadPage(after: BlockedUser?, limit: Int): AppResult<List<BlockedUser>, FriendError> {
            lastAfter = after
            if (failLoads > 0 && after == null) {
                failLoads--
                return AppResult.Failure(FriendError.Network)
            }
            loads++
            return AppResult.Success(if (loads == 1) firstPage else secondPage)
        }

        override suspend fun setBlocked(userId: UserId, blocked: Boolean): EmptyResult<FriendError> {
            calls += BlockCall(userId.value, blocked)
            return if (failSet) AppResult.Failure(FriendError.Unknown) else {
                firstPage = if (blocked) listOf(user(1)) else firstPage.filterNot { it.userId == userId }
                loads = 0
                AppResult.Success(Unit)
            }
        }

        private fun user(index: Int) = BlockedUser(
            userId = UserId("u$index"),
            username = "user$index",
            displayName = "Person $index",
            avatarUrl = null,
            blockedAt = Instant.parse("2026-10-25T03:00:00Z"),
        )
    }
}
