@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.push

import android.app.Notification
import android.os.Bundle

/**
 * What a conversation notification needs to know about its chat beyond the messages: enough to
 * build the notification again — when a reply typed in the panel joins the thread — without the
 * push that first created it. It travels in the notification's own extras.
 */
internal class ConversationThread(
    val conversationId: String,
    val isGroup: Boolean,
    /** The group's name; `null` in a direct chat, whose thread is headed by the sender. */
    val title: String?,
    val deepLink: String,
    /** The newest message the thread shows; what "Mark as read" reports as read. */
    val lastMessageId: String?,
    val isMention: Boolean = false,
    /** MLS alerts remain generic unless this device authenticates the exact native message. */
    val isMls: Boolean = false,
    /** Ordered MLS delivery; never infer it from the transaction-start timestamp. */
    val deliveryOrder: Long? = null,
    /** Owner attached by the service-role routing hint and checked against the current session. */
    val mlsOwnerId: String? = null,
) {

    /** A mention has its own channel; every other message follows the chat's kind. */
    val channelId: String get() = if (isMention) NotificationChannels.MENTIONS else NotificationChannels.forConversation(isGroup)

    fun toBundle(): Bundle = Bundle().apply {
        putString(EXTRA_CONVERSATION_ID, conversationId)
        putBoolean(EXTRA_IS_GROUP, isGroup)
        // MLS titles belong in the consented OS notification display, not in our own extras:
        // an inline action / restored shortcut never needs to persist the private group name.
        putString(EXTRA_TITLE, title.takeUnless { isMls })
        putString(EXTRA_DEEP_LINK, deepLink)
        putString(EXTRA_LAST_MESSAGE_ID, lastMessageId)
        putBoolean(EXTRA_IS_MENTION, isMention)
        putBoolean(EXTRA_IS_MLS, isMls)
        if (isMls) {
            putString(EXTRA_MLS_OWNER_ID, mlsOwnerId)
        }
        deliveryOrder?.let { putLong(EXTRA_DELIVERY_ORDER, it) }
    }

    companion object {
        private const val EXTRA_CONVERSATION_ID = "com.metoly.metochat.push.thread.conversation_id"
        private const val EXTRA_IS_GROUP = "com.metoly.metochat.push.thread.is_group"
        private const val EXTRA_TITLE = "com.metoly.metochat.push.thread.title"
        private const val EXTRA_DEEP_LINK = "com.metoly.metochat.push.thread.deep_link"
        private const val EXTRA_LAST_MESSAGE_ID = "com.metoly.metochat.push.thread.last_message_id"
        private const val EXTRA_IS_MENTION = "com.metoly.metochat.push.thread.is_mention"
        private const val EXTRA_IS_MLS = "com.metoly.metochat.push.thread.is_mls"
        private const val EXTRA_DELIVERY_ORDER = "com.metoly.metochat.push.thread.delivery_order"
        private const val EXTRA_MLS_OWNER_ID = "com.metoly.metochat.push.thread.mls_owner_id"

        /** The thread of a pushed message; `null` when the push names no conversation. */
        fun of(payload: PushPayload): ConversationThread? {
            val conversationId = payload.conversationId ?: return null
            // An older function has no `conversation_title`; its `title` is the group's name then.
            val title = if (payload.isGroup) payload.conversationTitle ?: payload.title.ifBlank { null } else null
            return ConversationThread(
                conversationId = conversationId,
                isGroup = payload.isGroup,
                title = title,
                deepLink = payload.deepLink ?: "metochat://chat/$conversationId",
                lastMessageId = payload.messageId,
                isMention = payload.isMention,
                isMls = payload.isMls,
                deliveryOrder = payload.deliveryOrder.takeIf { payload.isMls },
                mlsOwnerId = payload.mlsRecipientId.takeIf { payload.isMls },
            )
        }

        /** The thread a posted notification was built for; `null` for a notification of another kind. */
        fun from(notification: Notification): ConversationThread? {
            val extras = notification.extras ?: return null
            val conversationId = extras.getString(EXTRA_CONVERSATION_ID) ?: return null
            return ConversationThread(
                conversationId = conversationId,
                isGroup = extras.getBoolean(EXTRA_IS_GROUP),
                title = extras.getString(EXTRA_TITLE).takeUnless { extras.getBoolean(EXTRA_IS_MLS) },
                deepLink = extras.getString(EXTRA_DEEP_LINK) ?: "metochat://chat/$conversationId",
                lastMessageId = extras.getString(EXTRA_LAST_MESSAGE_ID),
                isMention = extras.getBoolean(EXTRA_IS_MENTION),
                isMls = extras.getBoolean(EXTRA_IS_MLS),
                deliveryOrder = extras.getLong(EXTRA_DELIVERY_ORDER).takeIf { it > 0 },
                mlsOwnerId = extras.getString(EXTRA_MLS_OWNER_ID),
            )
        }
    }
}
