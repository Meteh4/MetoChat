@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.conversations.impl.ui

import com.metoly.metochat.feature.conversations.impl.ui.model.ConversationItemUi
import com.metoly.metochat.feature.conversations.impl.ui.model.ConversationListFilter
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.collections.immutable.persistentListOf

class ConversationsEmptyStateTest {
    private val empty = ConversationsUiState(isLoading = false, isListLoaded = true)

    @Test
    fun `only the known empty online All list gets the first-use welcome`() {
        assertTrue(empty.isWelcomeEmpty)
        assertTrue(empty.copy(isSearchOpen = true).isWelcomeEmpty)
        assertFalse(empty.copy(isLoading = true).isWelcomeEmpty)
        assertFalse(empty.copy(isListLoaded = false).isWelcomeEmpty)
        assertFalse(empty.copy(isOffline = true).isWelcomeEmpty)
        assertFalse(empty.copy(isSearchFailed = true).isWelcomeEmpty)
    }

    @Test
    fun `an archive a narrowed result and a real row never become first-use welcome`() {
        assertFalse(empty.copy(filter = ConversationListFilter.Archived).isWelcomeEmpty)
        assertFalse(empty.copy(filter = ConversationListFilter.Unread).isWelcomeEmpty)
        assertFalse(empty.copy(query = "friend").isWelcomeEmpty)
        assertFalse(
            empty.copy(
                conversations = persistentListOf(
                    ConversationItemUi(id = "chat", nickname = "@friend", fullName = null, avatarUrl = null, isOnline = false),
                ),
            ).isWelcomeEmpty,
        )
    }
}
