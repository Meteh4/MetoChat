@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.conversations.impl.ui.model

import com.metoly.metochat.core.model.conversation.ConversationList
import com.metoly.metochat.feature.conversations.impl.ui.ConversationsUiState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Which repository list each filter pill reads (ADR 0033): the pills that narrow the chat list all
 * read the same one, and only the Archive reads the other — a pill is a place a chat is in, not a
 * flag on one list.
 */
class ConversationListMappingTest {

    @Test
    fun theNarrowingPillsReadTheChatList() {
        assertEquals(ConversationList.Chats, ConversationListFilter.All.toConversationList())
        assertEquals(ConversationList.Chats, ConversationListFilter.Unread.toConversationList())
        assertEquals(ConversationList.Chats, ConversationListFilter.Muted.toConversationList())
    }

    @Test
    fun theArchivePillReadsTheArchive() {
        assertEquals(ConversationList.Archive, ConversationListFilter.Archived.toConversationList())
    }

    @Test
    fun onlyTheArchivePillLeavesTheChatList() {
        assertTrue(ConversationListFilter.entries.filter { it.toConversationList() == ConversationList.Archive } == listOf(ConversationListFilter.Archived))
    }

    @Test
    fun theArchiveIsAListNotAFilter() {
        val inArchive = ConversationsUiState(filter = ConversationListFilter.Archived, query = "")
        val narrowed = ConversationsUiState(filter = ConversationListFilter.Unread, query = "")
        val searchedInArchive = ConversationsUiState(filter = ConversationListFilter.Archived, query = "jane")

        assertTrue(inArchive.isArchiveSelected)
        // "Nothing matches" is the face of a narrowed list; the Archive has an empty state of its own.
        assertFalse(inArchive.isFiltering)
        assertTrue(narrowed.isFiltering)
        // A term typed inside the Archive still narrows it, and still earns the search's empty state.
        assertTrue(searchedInArchive.isFiltering)
    }
}
