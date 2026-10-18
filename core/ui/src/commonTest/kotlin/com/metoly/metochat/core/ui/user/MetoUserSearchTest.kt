@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.user

import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MetoUserSearchTest {

    private val alex = UserProfile(id = UserId("alex-id"), username = "alexrivera", displayName = "Alex Rivera")
    private val sam = UserProfile(id = UserId("sam-id"), username = "samlee")

    @Test
    fun normalizeAcceptsAtPrefixAndSpaces() {
        assertEquals("ALEX", MetoUserSearch.normalize("  @ALEX  "))
        assertEquals("", MetoUserSearch.normalize("   "))
    }

    @Test
    fun normalizeCapsTheTermLikeTheServer() {
        assertEquals(64, MetoUserSearch.normalize("a".repeat(100)).length)
    }

    @Test
    fun matchesUsernameAndDisplayNameCaseInsensitively() {
        assertTrue(MetoUserSearch.matches(alex, "alex"))
        assertTrue(MetoUserSearch.matches(alex, "rivera"))
        assertFalse(MetoUserSearch.matches(sam, "rivera"))
        assertFalse(MetoUserSearch.matches(sam, "samlee-rivera"))
    }

    @Test
    fun matchesEverythingWithoutATerm() {
        assertTrue(MetoUserSearch.matches(sam, ""))
    }

    @Test
    fun filterKeepsTheGivenOrderAndDropsTheRest() {
        assertEquals(listOf(alex), MetoUserSearch.filter(listOf(alex, sam), "@alex"))
        assertEquals(listOf(alex, sam), MetoUserSearch.filter(listOf(alex, sam), "  "))
        assertEquals(emptyList(), MetoUserSearch.filter(listOf(alex, sam), "unknown"))
    }
}
