package com.metoly.metochat.core.ui.avatar

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PersonAvatarColorTest {
    @Test
    fun stableAndWithinPaletteForAnyId() {
        val ids = listOf("user-1", "user-2", "", "şğü-🙂", "f".repeat(1000))
        ids.forEach { id ->
            val index = personAvatarColorIndex(id)
            assertTrue(index in 0..7)
            assertEquals(index, personAvatarColorIndex(id))
        }
    }

    @Test
    fun groupIdColorsGroupGlyphButUnknownOrUncreatedGroupsStayNeutral() {
        assertEquals("group-1", avatarColorKey(null, "group-1", hasCustomPlaceholder = true))
        assertNull(avatarColorKey(null, null, hasCustomPlaceholder = true))
        assertNull(avatarColorKey(null, " ", hasCustomPlaceholder = true))
        assertEquals("user-1", avatarColorKey("user-1", null, hasCustomPlaceholder = false))
        assertNull(avatarColorKey("user-1", null, hasCustomPlaceholder = true))
    }

    @Test
    fun differentIdsCanUseDifferentColors() {
        assertTrue((0..50).map { personAvatarColorIndex("user-$it") }.distinct().size > 1)
    }
}
