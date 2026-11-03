package com.metoly.metochat.push

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class MlsNotificationCacheNamesTest {
    private val alice = "11111111-1111-4111-8111-111111111111"
    private val bob = "22222222-2222-4222-8222-222222222222"

    @Test fun `owner namespace preserves only current owner's in-flight or published photo`() {
        val name = MlsNotificationCacheNames.forDelivery(alice, "chat", "message", 7L)
        val sameMessage = MlsNotificationCacheNames.forDelivery(alice, "chat", "message", 7L)
        val other = MlsNotificationCacheNames.forDelivery(bob, "chat", "message", 7L)
        assertNotEquals(name, sameMessage)
        assertTrue(MlsNotificationCacheNames.isMls(name))
        assertTrue(MlsNotificationCacheNames.belongsToOwner("$name.png", alice))
        assertTrue(MlsNotificationCacheNames.belongsToOwner("$name.123456.tmp", alice))
        assertFalse(MlsNotificationCacheNames.belongsToOwner("$name.png", bob))
        assertFalse(MlsNotificationCacheNames.belongsToOwner("$other.123456.tmp", alice))
        assertFalse(name.contains(alice) || name.contains("chat") || name.contains("message"))
    }

    @Test fun `old unscoped images may be deleted but cannot impersonate a new owner`() {
        val old = "mls_${"a".repeat(64)}"
        assertTrue(MlsNotificationCacheNames.isMls(old))
        assertFalse(MlsNotificationCacheNames.belongsToOwner("$old.png", alice))
        assertFalse(MlsNotificationCacheNames.belongsToOwner("$old.123456.tmp", alice))
        assertFalse(MlsNotificationCacheNames.isMls("../$old"))
        assertFalse(MlsNotificationCacheNames.belongsToOwner(
            "${MlsNotificationCacheNames.ownerPrefix(alice)}${"a".repeat(64)}.jpg", alice))
        assertFalse(MlsNotificationCacheNames.belongsToOwner(
            "${MlsNotificationCacheNames.ownerPrefix(alice)}${"a".repeat(64)}.png/../other.png", alice))
    }
}
