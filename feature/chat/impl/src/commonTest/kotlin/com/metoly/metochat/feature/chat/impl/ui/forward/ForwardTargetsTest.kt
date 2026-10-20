@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.forward

import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.ui.paging.ConversationSearchState
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ForwardTargetsTest {

    @Test
    fun aDirectChatIsNamedByItsDisplayNameAndCarriesTheHandle() {
        val target = directChat("c1", username = "jane", displayName = "Jane Doe").toForwardTargetUi()

        assertEquals("c1", target.conversationId)
        assertEquals("Jane Doe", target.title)
        assertEquals("@jane", target.handle)
        assertEquals("https://cdn.test/jane.png", target.avatarUrl)
        assertFalse(target.isGroup)
    }

    @Test
    fun aPersonWithoutADisplayNameIsNamedByTheirHandle() {
        val blank = directChat("c2", username = "bob", displayName = "   ").toForwardTargetUi()
        val none = directChat("c3", username = "ada", displayName = null).toForwardTargetUi()

        assertEquals("@bob", blank.title)
        assertEquals("@ada", none.title)
    }

    @Test
    fun aGroupCarriesItsTitleItsCountAndItsPhotoPath() {
        val target = groupChat("g1", title = "Team", members = 4, photoPath = "photos/g1.jpg").toForwardTargetUi()

        assertEquals("Team", target.title)
        assertEquals(4, target.memberCount)
        assertEquals("photos/g1.jpg", target.photoPath)
        assertTrue(target.isGroup)
        // A group has no handle and no peer avatar: the row words the count and shows the photo.
        assertNull(target.handle)
        assertNull(target.avatarUrl)
    }

    @Test
    fun aGroupWithoutATitleLeavesTheRowToWordIt() {
        assertEquals("", groupChat("g2", title = null).toForwardTargetUi().title)
    }

    @Test
    fun withoutATermTheStoredPageIsListed() {
        val stored = PagedList(items = listOf(directChat("c1"), groupChat("g1")), hasMore = true, isLoaded = true)

        val shown = displayedForwardTargets(
            stored = stored,
            search = ConversationSearchState(),
            archived = ConversationSearchState(),
            isOnline = true,
        )

        assertEquals(listOf("c1", "g1"), shown.targets.map { it.conversationId })
        assertTrue(shown.canLoadMore)
        assertTrue(shown.isLoaded)
        assertFalse(shown.isServerAnswer)
    }

    @Test
    fun theServersMatchesKeepItsOrderButWearWhatTheStoreKnowsNow() {
        val stored = PagedList(
            // The group was renamed after the server was asked; the store has moved on.
            items = listOf(groupChat("g1", title = "Team Renamed")),
            isLoaded = true,
        )
        val search = ConversationSearchState(
            query = "team",
            conversations = listOf(groupChat("g1", title = "Team"), directChat("c1")),
            hasMore = true,
            isLoaded = true,
        )

        val shown = displayedForwardTargets(
            stored = stored,
            search = search,
            archived = ConversationSearchState(query = "team", isLoaded = true),
            isOnline = true,
        )

        // The order and the set are the server's; each row is the stored copy when there is one.
        assertEquals(listOf("g1", "c1"), shown.targets.map { it.conversationId })
        assertEquals("Team Renamed", shown.targets.first().title)
        assertTrue(shown.canLoadMore)
        assertTrue(shown.isServerAnswer)
    }

    @Test
    fun aTermStillBeingAnsweredIsNotAnEmptyResult() {
        val shown = displayedForwardTargets(
            stored = PagedList(items = listOf(directChat("c1")), isLoaded = true),
            search = ConversationSearchState(query = "jane", status = LoadMoreStatus.Loading),
            archived = ConversationSearchState(query = "jane"),
            isOnline = true,
        )

        assertTrue(shown.targets.isEmpty())
        assertFalse(shown.isLoaded)
        assertTrue(shown.isServerAnswer)
    }

    @Test
    fun onlineAnAnswerWithoutMatchesIsNeverHuntedForInTheStoredPages() {
        val shown = displayedForwardTargets(
            stored = PagedList(items = listOf(directChat("c1")), isLoaded = true),
            search = ConversationSearchState(query = "nobody", isLoaded = true),
            archived = ConversationSearchState(query = "nobody", isLoaded = true),
            isOnline = true,
        )

        assertTrue(shown.targets.isEmpty())
        assertTrue(shown.isLoaded)
        assertTrue(shown.isServerAnswer)
    }

    @Test
    fun offlineTheStoredPagesAnswerTheTermOnTheDevice() {
        val stored = PagedList(
            items = listOf(
                directChat("c1", username = "jane", displayName = "Jane Doe"),
                directChat("c2", username = "bob", displayName = "Bob"),
                groupChat("g1", title = "Jane's team"),
            ),
            hasMore = true,
            isLoaded = true,
        )

        val shown = displayedForwardTargets(
            stored = stored,
            search = ConversationSearchState(query = "jane", isLoaded = true, status = LoadMoreStatus.Failed),
            archived = ConversationSearchState(query = "jane", isLoaded = true, status = LoadMoreStatus.Failed),
            isOnline = false,
        )

        // The name and the group's title both answer; the handle would too.
        assertEquals(listOf("c1", "g1"), shown.targets.map { it.conversationId })
        assertTrue(shown.canLoadMore)
        assertFalse(shown.isServerAnswer)
    }

    @Test
    fun theOfflineMatchIsCaseInsensitiveAndReadsTheHandleToo() {
        val targets = listOf(
            directChat("c1", username = "jane", displayName = null).toForwardTargetUi(),
            directChat("c2", username = "bob", displayName = "Bobby").toForwardTargetUi(),
        )

        assertEquals(listOf("c1"), targets.matching("JAN").map { it.conversationId })
        assertEquals(listOf("c2"), targets.matching("bob").map { it.conversationId })
        assertEquals(2, targets.matching("").size)
    }

    @Test
    fun theServerIsAnsweringOnlyWhileItsMatchesAreOnScreen() {
        val idle = ConversationSearchState()
        val loading = ConversationSearchState(query = "jane")
        val answered = ConversationSearchState(query = "jane", conversations = listOf(directChat("c1")), isLoaded = true)
        val failed = ConversationSearchState(query = "jane", isLoaded = true, status = LoadMoreStatus.Failed)

        assertFalse(isServerAnswering(idle, idle, isOnline = true))
        assertFalse(isServerAnswering(loading, loading, isOnline = true))
        assertTrue(isServerAnswering(answered, idle, isOnline = true))
        // One term is one question, so both lists have to have answered before "nothing matches".
        assertFalse(isServerAnswering(failed, loading, isOnline = true))
        assertTrue(isServerAnswering(failed, failed, isOnline = true))
        // Offline the stored pages answer, so "more" belongs to the pager, not to the search.
        assertFalse(isServerAnswering(failed, failed, isOnline = false))
    }

    @Test
    fun theMatchesOfBothListsAreListedChatsBeforeArchivedOnes() {
        val shown = displayedForwardTargets(
            stored = PagedList(items = listOf(directChat("c1")), isLoaded = true),
            search = ConversationSearchState(
                query = "jane",
                conversations = listOf(directChat("c1", username = "jane")),
                hasMore = true,
                isLoaded = true,
            ),
            archived = ConversationSearchState(
                query = "jane",
                conversations = listOf(groupChat("a1", title = "Jane's archive")),
                isLoaded = true,
            ),
            isOnline = true,
        )

        // Both lists hold a target a forward can go to; the archived row says where it lives.
        assertEquals(listOf("c1", "a1"), shown.targets.map { it.conversationId })
        assertEquals(listOf(false, true), shown.targets.map { it.isArchived })
        assertTrue(shown.canLoadMore)
        assertTrue(shown.isServerAnswer)
    }

    @Test
    fun anArchivedMatchAloneIsAnAnswerNotAnEmptyResult() {
        val shown = displayedForwardTargets(
            stored = PagedList(items = listOf(directChat("c1")), isLoaded = true),
            search = ConversationSearchState(query = "jane", isLoaded = true),
            archived = ConversationSearchState(query = "jane", conversations = listOf(directChat("a1")), isLoaded = true),
            isOnline = true,
        )

        assertEquals(listOf("a1"), shown.targets.map { it.conversationId })
        assertTrue(shown.targets.single().isArchived)
        assertTrue(shown.isLoaded)
        assertTrue(shown.isServerAnswer)
    }
}
