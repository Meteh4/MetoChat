@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.conversations.impl.ui.model

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.ui.paging.ConversationSearchState
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

class ConversationSearchDisplayTest {

    private fun preview(id: String) = ConversationPreview(
        id = ConversationId(id),
        peer = null,
        lastActivityAt = Instant.fromEpochMilliseconds(1_000),
    )

    private val stored = PagedList(items = listOf(preview("stored-1"), preview("stored-2")), hasMore = true, isLoaded = true)
    private val jane = preview("jane-chat")

    @Test
    fun noTermIsTheStoredListWithItsOwnPaging() {
        val shown = displayedConversations(stored, ConversationSearchState(), isOnline = true)

        assertEquals(stored, shown.list)
        assertFalse(shown.isServerAnswer)
        assertFalse(isServerAnswering(ConversationSearchState(), isOnline = true))
    }

    @Test
    fun onlineTheServerMatchesReplaceTheListAndKeepTheSearchPaging() {
        val search = ConversationSearchState(
            query = "jane",
            conversations = listOf(jane),
            hasMore = true,
            isLoaded = true,
        )

        val shown = displayedConversations(stored, search, isOnline = true)

        assertEquals(listOf(jane), shown.list.items)
        assertTrue(shown.list.hasMore)
        assertTrue(shown.isServerAnswer)
        assertTrue(isServerAnswering(search, isOnline = true))
    }

    @Test
    fun aMatchTheStoreAlsoHoldsIsShownFromTheStore() {
        // The answer is a snapshot: the chat was read (or muted, or got a message) since it was
        // taken, and the stored copy is where that landed.
        val stale = jane.copy(unreadCount = 3)
        val fresh = jane.copy(unreadCount = 0)
        val search = ConversationSearchState(query = "jane", conversations = listOf(stale), isLoaded = true)

        val shown = displayedConversations(
            stored = PagedList(items = listOf(fresh), isLoaded = true),
            search = search,
            isOnline = true,
        )

        assertEquals(listOf(fresh), shown.list.items)
        assertTrue(shown.isServerAnswer)
    }

    @Test
    fun beforeTheServerAnswersTheListIsNotKnownNotEmpty() {
        val search = ConversationSearchState(query = "jane", isLoaded = false, status = LoadMoreStatus.Loading)

        val shown = displayedConversations(stored, search, isOnline = true)

        assertTrue(shown.list.items.isEmpty())
        // Not known: the screen draws placeholders, not "no chats match".
        assertFalse(shown.list.isLoaded)
    }

    @Test
    fun onlineAnEmptyAnswerIsTheEmptyResultNotAHuntThroughTheStoredPages() {
        val search = ConversationSearchState(query = "zzz", isLoaded = true)

        val shown = displayedConversations(stored, search, isOnline = true)

        // R-PAGE-8: the server was asked and found nothing; the device may not answer instead.
        assertTrue(shown.list.items.isEmpty())
        assertTrue(shown.list.isLoaded)
        assertTrue(shown.isServerAnswer)
        // "More" stays with the search, but there is nothing more to ask for.
        assertTrue(isServerAnswering(search, isOnline = true))
        assertFalse(shown.list.hasMore)
    }

    @Test
    fun offlineTheStoredPagesAnswer() {
        val search = ConversationSearchState(
            query = "jane",
            isLoaded = true,
            status = LoadMoreStatus.Failed,
        )

        val shown = displayedConversations(stored, search, isOnline = false)

        assertEquals(stored, shown.list)
        assertFalse(shown.isServerAnswer)
        // The pager's paging and its failures, not the search's (a search offline is no news).
        assertFalse(isServerAnswering(search, isOnline = false))
    }

    @Test
    fun anOfflineSearchThatStillWaitsShowsNothingRatherThanTheWholeList() {
        val search = ConversationSearchState(query = "jane", isLoaded = false, status = LoadMoreStatus.Loading)

        val shown = displayedConversations(stored, search, isOnline = false)

        assertTrue(shown.list.items.isEmpty())
        assertFalse(shown.list.isLoaded)
    }
}
