@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.notification

import kotlinx.serialization.Serializable

/**
 * The user's push switches. Direct messages and group messages are separate, like the switches in
 * the app's notification settings; a conversation can be silenced on top of them
 * ([com.metoly.metochat.core.model.conversation.ConversationPreview.mutedUntil]).
 *
 * @property previewEnabled off: a notification says what kind of message arrived, never its text.
 * @property mentionsEnabled off: a group mention is treated like any other group message — it no
 *   longer overrides the group switch or the chat's mute (ADR 0040).
 */
@Serializable
public data class NotificationPreferences(
    val messagesEnabled: Boolean = true,
    val groupsEnabled: Boolean = true,
    val friendRequestsEnabled: Boolean = true,
    val previewEnabled: Boolean = true,
    val mentionsEnabled: Boolean = true,
) {

    /**
     * `true` while at least one kind of notification is switched on. A mention is a kind of its
     * own: it reaches a member even when groups (and the chat's mute) would not, so it keeps the
     * app from claiming that nothing will ever arrive.
     */
    val isAnyEnabled: Boolean
        get() = messagesEnabled || groupsEnabled || friendRequestsEnabled || mentionsEnabled

    public companion object {
        /** What a fresh account starts with: everything on. */
        public val Default: NotificationPreferences = NotificationPreferences()
    }
}
