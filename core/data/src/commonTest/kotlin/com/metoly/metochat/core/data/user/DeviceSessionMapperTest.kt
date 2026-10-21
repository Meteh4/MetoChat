@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.user

import com.metoly.metochat.core.model.user.DevicePlatform
import com.metoly.metochat.core.network.user.dto.DeviceSessionDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * The DTO → domain mapping of a device session: everything the database may leave empty has to
 * arrive at the screen as something it can render (ADR 0038).
 */
class DeviceSessionMapperTest {

    @Test
    fun `a fully reported session keeps every field`() {
        val session = dto().toDomain()

        assertEquals("session-1", session.id)
        assertEquals("Pixel 8", session.deviceName)
        assertEquals(DevicePlatform.ANDROID, session.platform)
        assertEquals("16", session.osVersion)
        assertEquals("1.4.0", session.appVersion)
        assertEquals(Instant.parse("2026-10-20T09:00:00Z"), session.createdAt)
        assertEquals(Instant.parse("2026-10-21T09:55:00Z"), session.lastSeenAt)
        assertTrue(session.isCurrent)
    }

    @Test
    fun `a backfilled session has no platform and no versions`() {
        val session = dto(platform = null, osVersion = null, appVersion = null).toDomain()

        assertEquals(DevicePlatform.UNKNOWN, session.platform)
        assertNull(session.osVersion)
        assertNull(session.appVersion)
    }

    @Test
    fun `an unrecognised platform falls back to unknown instead of failing`() {
        assertEquals(DevicePlatform.UNKNOWN, dto(platform = "harmonyos").toDomain().platform)
        assertEquals(DevicePlatform.IOS, dto(platform = " IOS ").toDomain().platform)
    }

    @Test
    fun `blank versions are dropped rather than rendered as empty separators`() {
        val session = dto(osVersion = "   ", appVersion = "").toDomain()

        assertNull(session.osVersion)
        assertNull(session.appVersion)
    }

    @Test
    fun `the device name is trimmed`() {
        assertEquals("MacBook Pro", dto(deviceName = "  MacBook Pro ").toDomain().deviceName)
    }

    @Test
    fun `an unnamed session keeps no name, so the screen can localize one`() {
        assertNull(dto(deviceName = null).toDomain().deviceName)
        assertNull(dto(deviceName = "   ").toDomain().deviceName)
    }
}

private fun dto(
    deviceName: String? = "Pixel 8",
    platform: String? = "android",
    osVersion: String? = "16",
    appVersion: String? = "1.4.0",
): DeviceSessionDto = DeviceSessionDto(
    id = "session-1",
    deviceName = deviceName,
    platform = platform,
    osVersion = osVersion,
    appVersion = appVersion,
    createdAt = Instant.parse("2026-10-20T09:00:00Z"),
    lastSeenAt = Instant.parse("2026-10-21T09:55:00Z"),
    isCurrent = true,
)
