@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.conversation.ConversationKind
import com.metoly.metochat.core.model.conversation.ConversationParticipant
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.conversation.ConversationRole
import com.metoly.metochat.core.model.conversation.LastMessagePreview
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.model.notification.InAppNotification
import com.metoly.metochat.core.model.notification.NotificationPreferences
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * The decision table of [InAppNotificationDecider]: who the banner announces while the app is on
 * screen. The mention rows are the same rule `send-push` applies in the background (ADR 0040), so
 * the two channels cannot disagree about who is reached.
 */
class InAppNotificationDeciderTest {

    private val now: Instant = Instant.parse("2026-10-22T12:00:00Z")
    private val me: UserId = UserId("user-me")
    private val ada: UserId = UserId("user-ada")

    @Test
    fun aNewMessageOfAnotherMemberIsAnnounced() {
        val decider = InAppNotificationDecider()
        decider.reset()
        decider.decide(group(message("m1")))

        val announcements = decider.decide(group(message("m2")), at = now + 1.minutes)

        assertEquals(listOf("m2"), announcements.map(InAppNotification::id))
        assertFalse(announcements.single().isMention)
    }

    @Test
    fun aMutedConversationStaysQuiet() {
        val decider = settledDecider()

        val announcements = decider.decide(
            group(message("m2"), mutedUntil = now + 1.hours),
            at = now + 1.minutes,
        )

        assertTrue(announcements.isEmpty())
    }

    @Test
    fun aMentionOfAMutedConversationIsAnnounced() {
        val decider = settledDecider()

        val announcements = decider.decide(
            group(message("m2", mentionsMe = true), mutedUntil = now + 1.hours),
            at = now + 1.minutes,
        )

        assertEquals(listOf("m2"), announcements.map(InAppNotification::id))
        assertTrue(announcements.single().isMention)
    }

    @Test
    fun aMentionWithGroupMessagesOffIsAnnounced() {
        val decider = settledDecider()

        val announcements = decider.decide(
            group(message("m2", mentionsMe = true)),
            at = now + 1.minutes,
            preferences = prefs(groupsEnabled = false),
        )

        assertEquals(listOf("m2"), announcements.map(InAppNotification::id))
        assertTrue(announcements.single().isMention)
    }

    @Test
    fun theMentionsSwitchTurnsTheOverrideOffAndTheMuteWinsAgain() {
        val decider = settledDecider()

        val announcements = decider.decide(
            group(message("m2", mentionsMe = true), mutedUntil = now + 1.hours),
            at = now + 1.minutes,
            preferences = prefs(mentionsEnabled = false),
        )

        assertTrue(announcements.isEmpty())
    }

    @Test
    fun theMentionsSwitchTurnsTheOverrideOffAndTheGroupSwitchWinsAgain() {
        val decider = settledDecider()

        val announcements = decider.decide(
            group(message("m2", mentionsMe = true)),
            at = now + 1.minutes,
            preferences = prefs(groupsEnabled = false, mentionsEnabled = false),
        )

        assertTrue(announcements.isEmpty())
    }

    @Test
    fun theConversationOnScreenNeverAnnouncesEvenAMention() {
        val decider = settledDecider()

        val announcements = decider.decide(
            group(message("m2", mentionsMe = true), mutedUntil = now + 1.hours),
            at = now + 1.minutes,
            activeConversationId = conversationId.value,
        )

        assertTrue(announcements.isEmpty())
    }

    @Test
    fun onesOwnMessageIsNeverAnnouncedEvenWhenItCarriesAMention() {
        val decider = settledDecider()

        val announcements = decider.decide(
            group(message("m2", mentionsMe = true, senderId = me)),
            at = now + 1.minutes,
        )

        assertTrue(announcements.isEmpty())
    }

    @Test
    fun aMessageFromBeforeTheUserWasAwayIsNotAnnounced() {
        val decider = settledDecider()

        val announcements = decider.decide(
            group(message("m2", mentionsMe = true, sentAt = now - 10.minutes)),
            at = now,
        )

        assertTrue(announcements.isEmpty())
    }

    @Test
    fun theFirstSnapshotAfterResetOnlySetsTheBaseline() {
        val decider = InAppNotificationDecider()
        decider.reset()

        val announcements = decider.decide(group(message("m1", mentionsMe = true)))

        assertTrue(announcements.isEmpty())
    }

    @Test
    fun aBurstAnnouncesItsNewestMessageOnce() {
        val decider = settledDecider()

        val first = decider.decide(group(message("m2")), at = now + 1.minutes)
        // The same snapshot again: the message was already announced.
        val second = decider.decide(group(message("m2")), at = now + 30.seconds)

        assertEquals(1, first.size)
        assertTrue(second.isEmpty())
    }

    @Test
    fun withPreviewsOnTheAnnouncementCarriesTheText() {
        val decider = settledDecider()

        val announcements = decider.decide(group(message("m2")), at = now + 1.minutes)

        assertEquals("Hello", announcements.single().text)
    }

    @Test
    fun withPreviewsOffTheMessageIsStillAnnouncedButCarriesNoText() {
        // The same switch the server honours for a push (ADR 0013 §6): the kind of message is all
        // anybody sees, in the banner and in the OS notification alike.
        val decider = settledDecider()

        val announcements = decider.decide(
            group(message("m2")),
            at = now + 1.minutes,
            preferences = prefs(previewEnabled = false),
        )

        assertEquals("", announcements.single().text)
        assertEquals(MessageKind.Text, announcements.single().kind)
    }

    @Test
    fun aMentionWithPreviewsOffAlsoCarriesNoText() {
        val decider = settledDecider()

        val announcements = decider.decide(
            group(message("m2", mentionsMe = true)),
            at = now + 1.minutes,
            preferences = prefs(previewEnabled = false),
        )

        assertEquals("", announcements.single().text)
        assertTrue(announcements.single().isMention)
    }

    /** A decider whose next snapshot is an ordinary change, not the first look at the chat list. */
    private fun settledDecider(): InAppNotificationDecider {
        val decider = InAppNotificationDecider()
        decider.reset()
        decider.decide(group(message("m1")))
        return decider
    }

    private fun InAppNotificationDecider.decide(
        conversation: ConversationPreview,
        at: Instant = now,
        preferences: NotificationPreferences = prefs(),
        activeConversationId: String? = null,
    ): List<InAppNotification> =
        decide(listOf(conversation), me.value, activeConversationId, preferences, at)

    private fun prefs(
        groupsEnabled: Boolean = true,
        mentionsEnabled: Boolean = true,
        previewEnabled: Boolean = true,
    ): NotificationPreferences = NotificationPreferences(
        groupsEnabled = groupsEnabled,
        mentionsEnabled = mentionsEnabled,
        previewEnabled = previewEnabled,
    )

    private fun message(
        id: String,
        mentionsMe: Boolean = false,
        senderId: UserId = ada,
        sentAt: Instant = now,
    ): LastMessagePreview = LastMessagePreview(
        id = MessageId(id),
        senderId = senderId,
        kind = MessageKind.Text,
        text = "Hello",
        sentAt = sentAt,
        mentionsMe = mentionsMe,
    )

    private fun group(lastMessage: LastMessagePreview, mutedUntil: Instant? = null): ConversationPreview =
        ConversationPreview(
            id = conversationId,
            peer = null,
            lastActivityAt = lastMessage.sentAt,
            lastMessage = lastMessage,
            kind = ConversationKind.Group,
            title = "Project crew",
            participants = listOf(
                ConversationParticipant(
                    profile = UserProfile(id = ada, username = "ada", displayName = "Ada Lovelace"),
                    role = ConversationRole.Member,
                ),
            ),
            mutedUntil = mutedUntil,
        )

    private companion object {
        val conversationId: ConversationId = ConversationId("conversation-1")
    }
}
