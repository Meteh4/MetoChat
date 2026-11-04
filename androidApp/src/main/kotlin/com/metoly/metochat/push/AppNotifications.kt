@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.push

import android.content.Context
import com.metoly.metochat.R
import com.metoly.metochat.core.data.notification.AndroidPushSession
import com.metoly.metochat.core.domain.notification.MlsPushPreview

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
        locallyOpenedMlsPreview: MlsPushPreview.Preview? = null,
    ): Boolean {
        // The device's native opener is the only source of this in-memory result. An account
        // switch or missing push boundary cannot smuggle a photo/key into a notification.
        val opened = locallyOpenedMlsPreview?.takeIf {
            received.isMls && mlsOwnerId != null && received.mlsRecipientId == mlsOwnerId &&
                received.conversationId != null && received.messageId != null &&
                received.deliveryOrder != null && AndroidPushSession.currentOwnerIdOrNull() == mlsOwnerId
        }
        val line = opened?.notificationLine(context)
        // Provider fields are removed BEFORE a native caption or media-kind resource is used.
        // The source/key is passed only to the local image decoder, never to PushPayload extras.
        val safe = received.forNotification(
            context.getString(R.string.app_name), context.getString(R.string.notification_mls_generic),
            mlsOwnerId, line,
        )
        val payload = opened?.groupTitle?.let(safe::withLocalGroupTitle) ?: safe
        return when (payload.type) {
            PushPayload.TYPE_MESSAGE, PushPayload.TYPE_MENTION -> ConversationNotifications(context).show(
                payload, mlsOwnerId,
            )
            PushPayload.TYPE_FRIEND_REQUEST -> SocialNotifications(context).showFriendRequest(payload)
            PushPayload.TYPE_GROUP_MEMBER_ADDED -> SocialNotifications(context).showGroupMemberAdded(payload)
            else -> SocialNotifications(context).showGeneric(payload)
        }
    }

    /** A native result from FCM's short post-alert pass or the worker updates ONLY a still-active
     * exact MLS notification. No new alert or plaintext WorkManager data is ever constructed. */
    suspend fun enrichPostedMls(
        context: Context, received: PushPayload, ownerId: String,
        opened: MlsPushPreview.Preview,
    ): Boolean {
        if (!received.isMls || received.type != PushPayload.TYPE_MESSAGE ||
            received.mlsRecipientId != ownerId || received.conversationId == null ||
            received.messageId == null || received.deliveryOrder == null ||
            AndroidPushSession.currentOwnerIdOrNull() != ownerId
        ) return false
        val safe = received.forNotification(
            context.getString(R.string.app_name), context.getString(R.string.notification_mls_generic),
            ownerId, opened.notificationLine(context),
        )
        val payload = opened.groupTitle?.let { safe.withLocalGroupTitle(it) } ?: safe
        return ConversationNotifications(context).enrichPostedMls(
            payload, ownerId, opened as? MlsPushPreview.Preview.Media,
        )
    }

    /** Authenticated captions accompany their pictures; kind words are only a local fallback. */
    private fun MlsPushPreview.Preview.notificationLine(context: Context): String = when (this) {
        is MlsPushPreview.Preview.Text -> value
        is MlsPushPreview.Preview.Media -> {
            val text = caption?.takeIf(String::isNotBlank)
            when (kind) {
                MlsPushPreview.MediaKind.Location -> text?.let {
                    context.getString(R.string.notification_mls_location_label, it)
                } ?: context.getString(R.string.notification_mls_location)
                MlsPushPreview.MediaKind.Poll -> text?.let {
                    context.getString(R.string.notification_mls_poll_question, it)
                } ?: context.getString(R.string.notification_mls_poll)
                MlsPushPreview.MediaKind.Audio -> text?.let {
                    context.getString(R.string.notification_mls_audio_file, it)
                } ?: context.getString(R.string.notification_mls_audio)
                MlsPushPreview.MediaKind.Document -> text?.let {
                    context.getString(R.string.notification_mls_document_file, it)
                } ?: context.getString(R.string.notification_mls_document)
                else -> text ?: context.getString(when (kind) {
                    MlsPushPreview.MediaKind.Photo -> R.string.notification_mls_photo
                    MlsPushPreview.MediaKind.Photos -> R.string.notification_mls_photos
                    MlsPushPreview.MediaKind.Video -> R.string.notification_mls_video
                    MlsPushPreview.MediaKind.Voice -> R.string.notification_mls_voice
                    MlsPushPreview.MediaKind.Sticker -> R.string.notification_mls_sticker
                    // Already handled above; these cannot reach the default resource route.
                    else -> R.string.notification_mls_generic
                })
            }
        }
    }

    /** A remote read/clear dismisses only a thread of the same protocol at or before its cursor. */
    fun conversationRead(context: Context, conversationId: String, isMls: Boolean, readOrder: Long?, mlsOwnerId: String? = null) {
        ConversationNotifications(context).dismissIfUnanswered(conversationId, isMls, readOrder, mlsOwnerId)
    }
}
