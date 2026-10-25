@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.friend

import com.metoly.metochat.core.network.friend.dto.BlockedUserDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

/** The network row becomes the domain row the sheet names people from. */
class BlockedUserMapperTest {

    @Test
    fun profileColumnsBecomeTheDomainFields() {
        val dto = BlockedUserDto(
            userId = "u1",
            username = "elif",
            displayName = "  Elif Yilmaz  ",
            avatarUrl = "  https://example.test/a.png ",
            blockedAt = Instant.parse("2026-10-25T03:00:00Z"),
        )

        val user = dto.toDomain()

        assertEquals("u1", user.userId.value)
        assertEquals("Elif Yilmaz", user.displayName)
        assertEquals("https://example.test/a.png", user.avatarUrl)
        assertEquals("Elif Yilmaz", user.name)
        assertEquals("@elif", user.handle)
    }

    @Test
    fun aBlankDisplayNameFallsBackToTheHandle() {
        val dto = BlockedUserDto(
            userId = "u2",
            username = "bot",
            displayName = "   ",
            avatarUrl = "",
            blockedAt = Instant.parse("2026-10-26T03:00:00Z"),
        )

        val user = dto.toDomain()

        assertNull(user.displayName)
        assertNull(user.avatarUrl)
        assertEquals("@bot", user.name)
    }
}
