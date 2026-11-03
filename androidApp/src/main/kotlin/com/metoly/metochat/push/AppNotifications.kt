@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.push

import android.content.Context
import com.metoly.metochat.R

/**
 * The system notifications of this app (ADR 0013, ADR 0023).
 *
 * They are posted by [MetoFirebaseMessagingService] from the data of an FCM message, never by the
 * Firebase SDK itself: the app decides what a notification says and shows, opens the right chat,
 * answers from the panel and stays quiet while the chat is on screen (the in-app banner takes over
 * then). One class per kind: [ConversationNotifications] for messages, [SocialNotifications] for
 * friend requests and group invitations; this is the door the service knocks on.
 */
internal object AppNotifications {

    /** Creates the channels; Android 8+ needs them to show anything, and they are refreshed on every start. */
    fun createChannels(context: Context) = NotificationChannels.create(context)

    /**
     * Shows the notification a push stands for; `false` when there was nothing to show or the user
     * hides notifications of this kind. The caller logs it, which is what makes a push that arrived
     * but stayed invisible distinguishable from one that never arrived.
     */
    suspend fun show(
        context: Context, received: PushPayload, mlsOwnerId: String? = null,
        locallyOpenedMlsPreview: String? = null,
    ): Boolean {
        // Only exact native text or a locally authenticated media-kind resource may replace MLS
        // generic wording. Sanitize first; a second genericMls call would erase the local preview.
        val payload = received.forNotification(
            context.getString(R.string.app_name), context.getString(R.string.notification_mls_generic),
            mlsOwnerId, locallyOpenedMlsPreview,
        )
        return when (payload.type) {
            PushPayload.TYPE_MESSAGE, PushPayload.TYPE_MENTION -> ConversationNotifications(context).show(payload, mlsOwnerId)
            PushPayload.TYPE_FRIEND_REQUEST -> SocialNotifications(context).showFriendRequest(payload)
            PushPayload.TYPE_GROUP_MEMBER_ADDED -> SocialNotifications(context).showGroupMemberAdded(payload)
            else -> SocialNotifications(context).showGeneric(payload)
        }
    }

    /** A remote read/clear dismisses only a thread of the same protocol at or before its cursor. */
    fun conversationRead(context: Context, conversationId: String, isMls: Boolean, readOrder: Long?, mlsOwnerId: String? = null) {
        ConversationNotifications(context).dismissIfUnanswered(conversationId, isMls, readOrder, mlsOwnerId)
    }
}
