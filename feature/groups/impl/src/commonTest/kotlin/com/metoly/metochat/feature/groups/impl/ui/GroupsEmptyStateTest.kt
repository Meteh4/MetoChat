@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.groups.impl.ui

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.collections.immutable.persistentListOf

class GroupsEmptyStateTest {
    private val empty = GroupsUiState(isLoading = false)

    @Test
    fun `only the loaded empty online main list gets the first-use welcome`() {
        assertTrue(empty.isEmptyMainList)
        assertTrue(empty.isWelcomeEmpty)
        assertTrue(empty.copy(isSearchOpen = true).isWelcomeEmpty)
        assertFalse(empty.copy(isLoading = true).isEmptyMainList)
        assertFalse(empty.copy(query = "friends").isEmptyMainList)
        assertFalse(empty.copy(isSearchFailed = true).isEmptyMainList)
        assertFalse(empty.copy(query = "friends").isWelcomeEmpty)
    }

    @Test
    fun `an offline cache miss uses a quieter message and an existing group uses the list`() {
        val offline = empty.copy(isOffline = true)
        assertTrue(offline.isEmptyMainList)
        assertFalse(offline.isWelcomeEmpty)
        val populated = empty.copy(
            groups = persistentListOf(GroupRowUi(id = "group", title = "Friends", memberCount = 2, unreadCount = 0)),
        )
        assertFalse(populated.isEmptyMainList)
        assertFalse(populated.isWelcomeEmpty)
    }
}
