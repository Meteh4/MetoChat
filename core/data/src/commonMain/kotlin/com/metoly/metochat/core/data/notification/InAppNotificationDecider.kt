@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import com.metoly.metochat.core.data.common.LruCache
import com.metoly.metochat.core.model.conversation.ConversationKind
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.conversation.LastMessagePreview
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.model.notification.InAppNotification
import com.metoly.metochat.core.model.notification.NotificationPreferences
import com.metoly.metochat.core.model.user.UserProfile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * Decides which of the chat-list rows the app just fetched announce themselves inside the app.
 *
 * A row announces itself when its newest message is **not the one the app last saw in that
 * conversation**, which is what "a message just arrived" means for a chat list that is refetched
 * whenever the realtime signal says so. Everything else about a row — the same message as before, a
 * message of the user, a silenced conversation, a switch turned off, the conversation on screen — is
 * not an announcement.
 *
 * The same switch the server honours for a push is honoured here (ADR 0013 §6): with message
 * previews off, the announcement carries **no text**, only the kind of message, so the wording of the
 * in-app banner and of the native desktop notification can never reveal what the user asked to keep
 * off a screen somebody else may be looking at.
 *
 * One exception, and it is the same one the push makes (ADR 0040): a message that **calls the reader
 * by name** overrides the conversation's mute and the group switch, because being called is not
 * chatter. Only the reader's own *mentions* switch can stop it, so the two channels cannot disagree
 * about who is reached while the app is in the background and while it is on screen.
 *
 * Two rules keep the banner from becoming noise.
 *
 * * [reset] marks the next snapshot as a new baseline, so opening the app (or coming back to it)
 *   does not announce the messages the OS already pushed while the app was away.
 * * A message must be younger than [freshness]: an old conversation that scrolls into the fetched
 *   page later is not announced as if it had just arrived.
 *
 * One announcement per conversation and snapshot: a burst of messages reads as one banner showing
 * the newest message, like every chat app does it.
 *
 * The decision is a pure function of the snapshot and the memory kept here, so it is unit tested
 * without a database, a network or a realtime channel.
 */
internal class InAppNotificationDecider(
    private val freshness: Duration = FRESHNESS,
    maxTrackedConversations: Int = MAX_TRACKED_CONVERSATIONS,
) {

    private val lastSeenMessageIds = LruCache<String, String>(maxTrackedConversations)
    private val announcedMessageIds = LruCache<String, String>(maxTrackedConversations)

    private var isSettling = true

    /** Server activity is only a workload hint: a native-authenticated message must still pass
     * the freshness test below before it can be announced. Do not catch up decades of old chats
     * on every read/signal when only a new message could produce a banner. */
    internal fun mayHaveFreshMessage(lastActivityAt: Instant, now: Instant): Boolean =
        now - lastActivityAt <= freshness

    /**
     * Forgets everything and makes the next [decide] call record a baseline instead of announcing
     * anything: called whenever the app comes forward or another account signs in, because what
     * happened meanwhile was pushed by the OS.
     */
    fun reset() {
        lastSeenMessageIds.clear()
        announcedMessageIds.clear()
        isSettling = true
    }

    fun decide(
        snapshot: List<ConversationPreview>,
        userId: String,
        activeConversationId: String?,
        preferences: NotificationPreferences,
        now: Instant,
    ): List<InAppNotification> {
        val announcements = mutableListOf<InAppNotification>()
        for (conversation in snapshot) {
            val message = conversation.lastMessage
            if (message == null) {
                lastSeenMessageIds.put(conversation.id.value, NO_MESSAGE)
                continue
            }

            val previousMessageId = lastSeenMessageIds.getOrMiss(conversation.id.value)?.value
            lastSeenMessageIds.put(conversation.id.value, message.id.value)
            if (previousMessageId == message.id.value) continue

            val isFirstLook = previousMessageId == null || previousMessageId == NO_MESSAGE
            // A new conversation announces the message it appeared with, as long as it is fresh.
            if (isFirstLook && isSettling) continue
            if (message.senderId.value == userId) continue
            if (message.kind == MessageKind.System || message.kind == MessageKind.Deleted) continue
            if (now - message.sentAt > freshness) continue
            if (announcedMessageIds.getOrMiss(message.id.value) != null) continue
            if (conversation.id.value == activeConversationId) continue
            val isMention = message.mentionsMe && preferences.mentionsEnabled
            if (!isMention) {
                if (isMuted(conversation.mutedUntil, now)) continue
                if (!isEnabled(conversation, preferences)) continue
            }

            announcedMessageIds.put(message.id.value, conversation.id.value)
            announcements += conversation.toAnnouncement(message, now, isMention, preferences)
        }

        isSettling = false
        return announcements
    }

    private fun isEnabled(conversation: ConversationPreview, preferences: NotificationPreferences): Boolean =
        if (conversation.kind == ConversationKind.Group) preferences.groupsEnabled else preferences.messagesEnabled

    private fun isMuted(mutedUntil: Instant?, now: Instant): Boolean = mutedUntil != null && mutedUntil > now

    private fun ConversationPreview.toAnnouncement(
        message: LastMessagePreview,
        now: Instant,
        isMention: Boolean,
        preferences: NotificationPreferences,
    ): InAppNotification {
        val isGroup = kind == ConversationKind.Group
        return InAppNotification(
            id = message.id.value,
            conversationId = id,
            sender = senderOf(isGroup),
            isGroup = isGroup,
            groupTitle = title.takeIf { isGroup },
            kind = message.kind,
            // Previews off: the kind of message is all anybody sees, here and in the OS notification.
            text = message.text.takeIf { preferences.previewEnabled }.orEmpty(),
            attachmentCount = message.attachmentCount,
            receivedAt = now,
            isMention = isMention,
        )
    }

    /** In a group the sender is a participant, in a direct chat the peer (their profile is shared). */
    private fun ConversationPreview.senderOf(isGroup: Boolean): UserProfile? {
        val senderId = lastMessage?.senderId ?: return peer
        if (!isGroup) return peer?.takeIf { it.id == senderId }
        return participants.firstOrNull { it.profile.id == senderId }?.profile
    }

    private companion object {
        /** Marks a conversation that was empty when it was last looked at. */
        const val NO_MESSAGE: String = ""

        /** A message older than this arrived while the user was elsewhere. */
        val FRESHNESS: Duration = 2.minutes

        const val MAX_TRACKED_CONVERSATIONS: Int = 200
    }
}
