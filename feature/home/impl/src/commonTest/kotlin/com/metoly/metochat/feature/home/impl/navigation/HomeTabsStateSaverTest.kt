@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.home.impl.navigation

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * What the Home tab stack saves, and what it accepts back (PROJECT_RULES §11.3). A tab that no
 * longer exists — a rename is one release away — must not keep the app from opening.
 */
class HomeTabsStateSaverTest {

    @Test
    fun `unknown tabs are dropped, and the rest of the stack is kept`() {
        val restored = HomeTabsState.Saver.restore(listOf("Chats", "Suggestions", "Profile"))!!

        assertEquals(listOf(HomeTab.Chats, HomeTab.Profile), restored.backStack.toList())
    }

    @Test
    fun `a stack with nothing recognisable lands on the start tab`() {
        val restored = HomeTabsState.Saver.restore(listOf("Nowhere"))!!

        assertEquals(listOf(HomeTab.Start), restored.backStack.toList())
    }

    @Test
    fun `an empty saved stack still lands on the start tab`() {
        val restored = HomeTabsState.Saver.restore(emptyList<Any>())!!

        assertEquals(listOf(HomeTab.Start), restored.backStack.toList())
    }
}
