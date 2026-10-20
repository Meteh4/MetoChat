@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.conversations.impl.ui.model

import com.metoly.metochat.core.model.message.MessageKind
import kotlin.test.Test
import kotlin.test.assertEquals

class ConversationFilterTest {

    private fun item(
        id: String,
        fullName: String? = null,
        nickname: String = "@$id",
        lastMessage: String? = null,
        unreadBadge: String? = null,
        isMuted: Boolean = false,
    ): ConversationItemUi = ConversationItemUi(
        id = id,
        nickname = nickname,
        fullName = fullName,
        avatarUrl = null,
        isOnline = false,
        lastMessage = lastMessage?.let { LastMessageUi(kind = MessageKind.Text, text = it) },
        unreadBadge = unreadBadge,
        isMuted = isMuted,
    )

    private val istanbul = item("1", fullName = "İstanbul Ekibi", lastMessage = "Yarın görüşürüz")
    private val jane = item("2", fullName = "Jane Doe", nickname = "@jane", lastMessage = "See you at the café")
    private val quiet = item("3", fullName = "Quiet Chat", isMuted = true, unreadBadge = "99+")
    private val all = listOf(istanbul, jane, quiet)

    @Test
    fun aBlankQueryKeepsEveryChat() {
        assertEquals(all, all.filteredBy("", ConversationListFilter.All))
        assertEquals(all, all.filteredBy("   ", ConversationListFilter.All))
    }

    @Test
    fun matchesTheDisplayNameIgnoringCase() {
        assertEquals(listOf(jane), all.filteredBy("JANE", ConversationListFilter.All))
    }

    @Test
    fun turkishDottedAndDotlessIFoldTogether() {
        assertEquals(listOf(istanbul), all.filteredBy("istanbul", ConversationListFilter.All))
        assertEquals(listOf(istanbul), all.filteredBy("İstanbul", ConversationListFilter.All))
        assertEquals(listOf(istanbul), all.filteredBy("ıstanbul", ConversationListFilter.All))
    }

    @Test
    fun searchFoldMapsEveryIFormToI() {
        assertEquals("iii", "İIı".searchFold())
        assertEquals("şğüöç", "ŞĞÜÖÇ".searchFold())
    }

    @Test
    fun matchesTheHandleAndTheLastMessage() {
        assertEquals(listOf(jane), all.filteredBy("@jane", ConversationListFilter.All))
        assertEquals(listOf(jane), all.filteredBy("café", ConversationListFilter.All))
        assertEquals(listOf(istanbul), all.filteredBy("yarın", ConversationListFilter.All))
    }

    @Test
    fun aLeadingAtIsIgnored() {
        assertEquals(listOf(jane), all.filteredBy("@jane", ConversationListFilter.All))
    }

    @Test
    fun unreadKeepsOnlyChatsWithUnreadMessages() {
        assertEquals(listOf(quiet), all.filteredBy("", ConversationListFilter.Unread))
    }

    @Test
    fun mutedKeepsOnlySilencedChats() {
        assertEquals(listOf(quiet), all.filteredBy("", ConversationListFilter.Muted))
    }

    @Test
    fun theQuerySearchesInsideTheFilteredSet() {
        assertEquals(emptyList(), all.filteredBy("café", ConversationListFilter.Unread))
        assertEquals(listOf(quiet), all.filteredBy("quiet", ConversationListFilter.Muted))
    }

    @Test
    fun noMatchReturnsNoChat() {
        assertEquals(emptyList(), all.filteredBy("nothing here", ConversationListFilter.All))
    }

    @Test
    fun theArchiveKeepsTheRowsItsOwnListPicked() {
        // The archived rows come from the repository's archive list (ADR 0033), so the device's
        // second pass must not drop a row that a chat-list filter would have excluded.
        assertEquals(all, all.filteredBy("", ConversationListFilter.Archived))
    }
}
