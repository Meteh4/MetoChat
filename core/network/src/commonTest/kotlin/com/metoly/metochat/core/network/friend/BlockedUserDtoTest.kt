@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.friend

import com.metoly.metochat.core.network.SupabaseJson
import com.metoly.metochat.core.network.friend.dto.BlockedUserDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

/**
 * The DTO decoded by `get_blocked_users`. Decoding through [SupabaseJson] resolves
 * `serializer(typeOf<T>())` exactly as `decodeList<T>()` does — on Kotlin/Native a missing
 * `@Serializable` would crash here (R-DC-1).
 */
class BlockedUserDtoTest {

    @Test
    fun aBlockedAccountDecodesFromPostgrestJson() {
        val rows = """[{"user_id":"u1","username":"elif","display_name":"Elif Yilmaz",
            "avatar_url":null,"created_at":"2026-10-25T03:00:00.123456+00:00"}]"""

        val row = SupabaseJson.decodeFromString<List<BlockedUserDto>>(rows).single()

        assertEquals("u1", row.userId)
        assertEquals("elif", row.username)
        assertEquals("Elif Yilmaz", row.displayName)
        assertNull(row.avatarUrl)
        assertEquals(Instant.parse("2026-10-25T03:00:00.123456+00:00"), row.blockedAt)
    }

    @Test
    fun missingProfileColumnsAndUnknownKeysAreTolerated() {
        val row = """{"user_id":"u2","username":"bot","created_at":"2026-10-26T03:00:00+00:00",
            "display_name":null,"avatar_url":null,"a_new_server_column":true}"""

        val decoded = SupabaseJson.decodeFromString<BlockedUserDto>(row)

        assertNull(decoded.displayName)
        assertNull(decoded.avatarUrl)
        assertEquals("bot", decoded.username)
    }
}
