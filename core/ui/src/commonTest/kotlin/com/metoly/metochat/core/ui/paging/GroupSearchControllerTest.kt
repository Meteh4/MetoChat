@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.paging

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.model.conversation.ConversationCursor
import com.metoly.metochat.core.model.group.GroupError
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.paging.SearchPage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class GroupSearchControllerTest {

    private val dispatcher = StandardTestDispatcher()
    private val jane = ConversationPreview(id = ConversationId("jane-chat"), peer = null, lastActivityAt = Instant.fromEpochMilliseconds(1_000))
    private val joan = ConversationPreview(id = ConversationId("joan-chat"), peer = null, lastActivityAt = Instant.fromEpochMilliseconds(2_000))
    private val cursor = ConversationCursor(lastActivityAt = jane.lastActivityAt, id = jane.id)

    private class RecordingSearch {
        val queries = mutableListOf<Pair<String, ConversationCursor?>>()
        var result: GroupSearchResult = AppResult.Success(SearchPage(items = emptyList()))

        fun page(query: String, after: ConversationCursor?): GroupSearchResult {
            queries += query to after
            return result
        }
    }

    private fun TestScope.controller(
        search: RecordingSearch,
        onFailure: suspend (GroupError) -> Unit = {},
    ): GroupSearchController = GroupSearchController(
        scope = backgroundScope,
        search = search::page,
        onFailure = onFailure,
    )

    @Test
    fun aQueryReplacesTheMatchesAndLoadsTheNextPageAfterTheLastOne() = runTest(dispatcher) {
        val search = RecordingSearch()
        search.result = AppResult.Success(
            SearchPage(items = listOf(jane), nextCursor = cursor, hasMore = true),
        )
        val controller = controller(search)

        controller.search("  jane  ")
        advanceUntilIdle()

        val state = controller.state.value
        assertEquals("jane", state.query)
        assertEquals(listOf(jane), state.conversations)
        assertTrue(state.hasMore)
        assertTrue(state.isLoaded)
        assertEquals(LoadMoreStatus.Idle, state.status)

        search.result = AppResult.Success(SearchPage(items = listOf(joan)))
        controller.loadMore()
        advanceUntilIdle()

        // The second page continues after the first one and adds to it.
        assertEquals(listOf("jane" to null, "jane" to cursor), search.queries)
        assertEquals(listOf(jane, joan), controller.state.value.conversations)
        assertFalse(controller.state.value.hasMore)
    }

    @Test
    fun confirmedExitDropsAnInFlightSearchPageButDoesNotHideALaterRejoin() = runTest(dispatcher) {
        val oldPage = CompletableDeferred<GroupSearchResult>()
        val cursors = mutableListOf<ConversationCursor?>()
        var currentMembers: List<ConversationPreview> = listOf(jane)
        val controller = GroupSearchController(scope = backgroundScope, search = { _, after ->
            cursors += after
            when (cursors.size) {
                1 -> AppResult.Success(SearchPage(items = listOf(jane), nextCursor = cursor, hasMore = true))
                2 -> withContext(NonCancellable) { oldPage.await() } // Fetched before revocation.
                else -> AppResult.Success(SearchPage(items = currentMembers))
            }
        })
        controller.search("jane")
        runCurrent()
        assertEquals(listOf(jane), controller.state.value.conversations)
        controller.loadMore()
        runCurrent()
        assertEquals(LoadMoreStatus.Loading, controller.state.value.status)

        currentMembers = emptyList() // The server has now revoked membership.
        controller.remove(jane.id.value)
        runCurrent()
        assertEquals(listOf(null, cursor, null), cursors, "search must restart at page one")
        assertTrue(controller.state.value.conversations.isEmpty())
        assertEquals(LoadMoreStatus.Idle, controller.state.value.status)
        oldPage.complete(AppResult.Success(SearchPage(items = listOf(jane))))
        runCurrent()
        assertTrue(controller.state.value.conversations.isEmpty(),
            "an obsolete response cannot reinsert the departed group")

        currentMembers = listOf(jane) // A later, authorized rejoin is not tombstoned.
        controller.search("")
        controller.search("jane")
        runCurrent()
        assertEquals(listOf(jane), controller.state.value.conversations)
    }

    @Test
    fun aFailedPageStopsAutomaticLoadingUntilTheRetry() = runTest(dispatcher) {
        val search = RecordingSearch()
        search.result = AppResult.Success(
            SearchPage(items = listOf(jane), nextCursor = cursor, hasMore = true),
        )
        val failures = mutableListOf<GroupError>()
        val controller = controller(search) { failures += it }

        controller.search("jane")
        advanceUntilIdle()
        search.result = AppResult.Failure(GroupError.Unknown)

        controller.loadMore()
        advanceUntilIdle()
        controller.loadMore()
        advanceUntilIdle()

        assertEquals(LoadMoreStatus.Failed, controller.state.value.status)
        assertEquals(2, search.queries.size, "No automatic retry after a failure")
        assertEquals(listOf(jane), controller.state.value.conversations, "What was loaded stays")
        assertEquals(listOf<GroupError>(GroupError.Unknown), failures)

        search.result = AppResult.Success(SearchPage(items = listOf(joan)))
        controller.retry()
        advanceUntilIdle()

        assertEquals(LoadMoreStatus.Idle, controller.state.value.status)
        assertEquals(listOf(jane, joan), controller.state.value.conversations)
    }

    @Test
    fun aNetworkFailureIsNotReportedAndLeavesTheSearchLoaded() = runTest(dispatcher) {
        val search = RecordingSearch()
        search.result = AppResult.Failure(GroupError.Network)
        val failures = mutableListOf<GroupError>()
        val controller = controller(search) { failures += it }

        controller.search("jane")
        advanceUntilIdle()

        // Offline the stored pages answer instead, so this is not worth a toast (R-PAGE-8, §8.8).
        assertEquals(emptyList(), failures)
        assertEquals(LoadMoreStatus.Failed, controller.state.value.status)
        assertTrue(controller.state.value.isLoaded)
    }

    @Test
    fun aNewQueryDropsTheMatchesOfTheOldOne() = runTest(dispatcher) {
        val search = RecordingSearch()
        search.result = AppResult.Success(SearchPage(items = listOf(jane)))
        val controller = controller(search)

        controller.search("jane")
        advanceUntilIdle()
        assertEquals(listOf(jane), controller.state.value.conversations)

        search.result = AppResult.Success(SearchPage(items = listOf(joan)))
        controller.search("joan")
        advanceUntilIdle()
        assertEquals(listOf(joan), controller.state.value.conversations)

        controller.search("")
        advanceUntilIdle()

        val cleared = controller.state.value
        assertEquals("", cleared.query)
        assertEquals(emptyList(), cleared.conversations)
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
        controller.search(" jane ")
        advanceUntilIdle()

        assertEquals(1, search.queries.size)
    }
}
