@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.notification.InAppNotification
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest

/**
 * P01-031: an announcement belongs to the account that was signed in when it was decided, and is
 * delivered only while **that** account is still the one on the device.
 *
 * The cases are written against `flowOf(...)` rather than a real buffer on purpose: the buffer's
 * contents are not the subject, the comparison is. What has to hold is that an item decided for A,
 * collected after B signed in, never reaches the banner.
 */
class OwnerScopedAnnouncementsTest {

    private val now: Instant = Instant.parse("2026-11-12T09:00:00Z")

    @Test
    fun anAnnouncementIsDeliveredWhileItsOwnersSessionIsTheCurrentOne() = runTest {
        val delivered = flowOf(OwnedAnnouncement("user-a", notification("m1")))
            .forCurrentOwner { "user-a" }
            .toList()

        assertEquals(listOf("m1"), delivered.map(InAppNotification::id))
    }

    @Test
    fun anAnnouncementDecidedForThePreviousOwnerIsDroppedAfterTheSwitch() = runTest {
        val delivered = flowOf(OwnedAnnouncement("user-a", notification("m1")))
            .forCurrentOwner { "user-b" }
            .toList()

        assertTrue(delivered.isEmpty())
    }

    @Test
    fun aSignedOutDevicePresentsNothing() = runTest {
        val delivered = flowOf(
            OwnedAnnouncement("user-a", notification("m1")),
            OwnedAnnouncement("user-b", notification("m2")),
        ).forCurrentOwner { null }.toList()

        assertTrue(delivered.isEmpty())
    }

    @Test
    fun theOwnerAndTheOrderOfItsAnnouncementsAreKept() = runTest {
        val delivered = flowOf(
            OwnedAnnouncement("user-b", notification("m1")),
            OwnedAnnouncement("user-b", notification("m2")),
            OwnedAnnouncement("user-a", notification("m3")),
            OwnedAnnouncement("user-b", notification("m4")),
        ).forCurrentOwner { "user-b" }.toList()

        assertEquals(listOf("m1", "m2", "m4"), delivered.map(InAppNotification::id))
    }

    @Test
    fun aDeliveredAnnouncementIsTheSameNotificationThatWasDecided() = runTest {
        val decided = notification("m1")

        val delivered = flowOf(OwnedAnnouncement("user-a", decided)).forCurrentOwner { "user-a" }.toList()

        assertEquals(decided, delivered.single())
    }

    private fun notification(id: String): InAppNotification = InAppNotification(
        id = id,
        conversationId = ConversationId("conversation-1"),
        sender = null,
        text = "hello",
        receivedAt = now,
    )
}
