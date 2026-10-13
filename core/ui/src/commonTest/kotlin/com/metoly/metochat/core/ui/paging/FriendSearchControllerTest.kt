package com.metoly.metochat.core.ui.paging

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.model.friend.FriendCursor
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.friend.FriendSearchPage
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class FriendSearchControllerTest {

    private val dispatcher = StandardTestDispatcher()
    private val jane = UserProfile(id = UserId("jane-id"), username = "jane")
    private val joan = UserProfile(id = UserId("joan-id"), username = "joan")
    private val cursor = FriendCursor(sortKey = "jane", userId = UserId("jane-id"))

    private class RecordingSearch {
        val queries = mutableListOf<Pair<String, FriendCursor?>>()
        var result: AppResult<FriendSearchPage, FriendError> = AppResult.Success(FriendSearchPage(friends = emptyList()))

        suspend fun page(query: String, after: FriendCursor?): AppResult<FriendSearchPage, FriendError> {
            queries += query to after
            return result
        }
    }

    private fun TestScope.controller(
        search: RecordingSearch,
        onFailure: suspend (FriendError) -> Unit = {},
    ): FriendSearchController = FriendSearchController(
        scope = backgroundScope,
        search = search::page,
        onFailure = onFailure,
    )

    @Test
    fun aQueryReplacesTheResultsAndLoadsTheNextPageAfterTheLastMatch() = runTest(dispatcher) {
        val search = RecordingSearch()
        search.result = AppResult.Success(
            FriendSearchPage(friends = listOf(jane), nextCursor = cursor, hasMore = true),
        )
        val controller = controller(search)

        controller.search("  @jane  ")
        advanceUntilIdle()

        val state = controller.state.value
        assertEquals("jane", state.query)
        assertEquals(listOf(jane), state.friends)
        assertTrue(state.hasMore)
        assertTrue(state.isLoaded)
        assertEquals(LoadMoreStatus.Idle, state.status)

        search.result = AppResult.Success(FriendSearchPage(friends = listOf(joan)))
        controller.loadMore()
        advanceUntilIdle()

        // The second page continues after the first one and adds to it.
        assertEquals(listOf("jane" to null, "jane" to cursor), search.queries)
        assertEquals(listOf(jane, joan), controller.state.value.friends)
        assertFalse(controller.state.value.hasMore)
    }

    @Test
    fun aFailedPageStopsAutomaticLoadingUntilTheRetry() = runTest(dispatcher) {
        val search = RecordingSearch()
        search.result = AppResult.Success(
            FriendSearchPage(friends = listOf(jane), nextCursor = cursor, hasMore = true),
        )
        val failures = mutableListOf<FriendError>()
        val controller = controller(search) { failures += it }

        controller.search("jane")
        advanceUntilIdle()
        search.result = AppResult.Failure(FriendError.Unknown)

        controller.loadMore()
        advanceUntilIdle()
        controller.loadMore()
        advanceUntilIdle()

        assertEquals(LoadMoreStatus.Failed, controller.state.value.status)
        assertEquals(2, search.queries.size, "No automatic retry after a failure")
        assertEquals(listOf(jane), controller.state.value.friends, "What was loaded stays")
        assertEquals(listOf<FriendError>(FriendError.Unknown), failures)

        search.result = AppResult.Success(FriendSearchPage(friends = listOf(joan)))
        controller.retry()
        advanceUntilIdle()

        assertEquals(LoadMoreStatus.Idle, controller.state.value.status)
        assertEquals(listOf(jane, joan), controller.state.value.friends)
    }

    @Test
    fun aNetworkFailureIsNotReportedAndKeepsTheQueryLoaded() = runTest(dispatcher) {
        val search = RecordingSearch()
        search.result = AppResult.Failure(FriendError.Network)
        val failures = mutableListOf<FriendError>()
        val controller = controller(search) { failures += it }

        controller.search("jane")
        advanceUntilIdle()

        // The screens fall back to the stored friends instead, so this is not worth a toast.
        assertEquals(emptyList<FriendError>(), failures)
        assertEquals(LoadMoreStatus.Failed, controller.state.value.status)
        assertTrue(controller.state.value.isLoaded)
    }

    @Test
    fun aNewQueryDropsTheResultsOfTheOldOne() = runTest(dispatcher) {
        val search = RecordingSearch()
        search.result = AppResult.Success(FriendSearchPage(friends = listOf(jane)))
        val controller = controller(search)

        controller.search("jane")
        advanceUntilIdle()
        assertEquals(listOf(jane), controller.state.value.friends)

        search.result = AppResult.Success(FriendSearchPage(friends = listOf(joan)))
        controller.search("joan")
        advanceUntilIdle()
        assertEquals(listOf(joan), controller.state.value.friends)

        controller.search("")
        advanceUntilIdle()

        val cleared = controller.state.value
        assertEquals("", cleared.query)
        assertEquals(emptyList(), cleared.friends)
        assertNull(cleared.cursor)
        assertFalse(cleared.isActive)
        assertEquals(2, search.queries.size, "The empty query is not a search")
    }

    @Test
    fun searchingTheSameQueryTwiceAsksOnce() = runTest(dispatcher) {
        val search = RecordingSearch()
        val controller = controller(search)

        controller.search("jane")
        advanceUntilIdle()
        controller.search("@jane")
        advanceUntilIdle()

        assertEquals(1, search.queries.size)
    }
}
