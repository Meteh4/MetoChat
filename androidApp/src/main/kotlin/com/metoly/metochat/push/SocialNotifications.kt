@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.push

import android.annotation.SuppressLint
import android.app.Notification
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.metoly.metochat.R
import com.metoly.metochat.core.data.notification.AndroidPushSession
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The notifications that are not a conversation (ADR 0023): a friend request, answered right in
 * the panel with "Accept" and "Decline"; being added to a group, which opens the group; and — for
 * a push this version does not know — whatever title and body it carries.
 */
internal class SocialNotifications(private val context: Context) {

    private val manager = NotificationManagerCompat.from(context)
    private val media = NotificationMedia(context)

    /** A friend request, with the sender's avatar and the two answers. */
    suspend fun showFriendRequest(payload: PushPayload): Boolean {
        if (!NotificationChannels.canNotify(context, NotificationChannels.FRIEND_REQUESTS)) return false
        val friendshipId = payload.friendshipId ?: return false
        val senderName = payload.senderName.ifBlank { payload.title }
        val avatar = withTimeoutOrNull(AVATAR_TIMEOUT) { media.avatar(senderName, payload.senderAvatarUrl) }
        val notification = base(NotificationChannels.FRIEND_REQUESTS, payload)
            .setLargeIcon(avatar)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setContentIntent(NotificationIntents.open(context, payload.deepLink, tagOfFriend(friendshipId)))
            .addAction(NotificationIntents.acceptFriendAction(context, friendshipId, senderName))
            .addAction(NotificationIntents.declineFriendAction(context, friendshipId))
            .build()
        return notify(tagOfFriend(friendshipId), ID_FRIEND_REQUEST, notification)
    }

    /** The friend request [friendshipId] was answered (here or elsewhere); its entry goes. */
    fun dismissFriendRequest(friendshipId: String) {
        manager.cancel(tagOfFriend(friendshipId), ID_FRIEND_REQUEST)
    }

    /** "You were added to <group>", opening the group; the group's photo when it has one. */
    suspend fun showGroupMemberAdded(payload: PushPayload): Boolean {
        if (!NotificationChannels.canNotify(context, NotificationChannels.GROUPS)) return false
        val conversationId = payload.conversationId ?: return false
        val photo = withTimeoutOrNull(AVATAR_TIMEOUT) {
            // The group photo is in the private bucket: it needs the user's session.
            val signedIn = AndroidPushSession.awaitSession(AVATAR_TIMEOUT)
            if (signedIn) media.groupPhoto(payload.conversationPhotoPath) else null
        }
        val notification = base(NotificationChannels.GROUPS, payload)
            .setLargeIcon(photo)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setContentIntent(NotificationIntents.open(context, payload.deepLink, "invite:$conversationId"))
            .build()
        return notify("invite:$conversationId", ID_GROUP_MEMBER_ADDED, notification)
    }

    /** A push of a kind this version does not know, shown as the plain text it carries. */
    fun showGeneric(payload: PushPayload): Boolean {
        if (payload.title.isEmpty() && payload.body.isEmpty()) return false
        if (!NotificationChannels.canNotify(context, NotificationChannels.MESSAGES)) return false
        val tag = payload.conversationId ?: payload.type ?: "generic"
        val notification = base(NotificationChannels.MESSAGES, payload)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setContentIntent(NotificationIntents.open(context, payload.deepLink, tag))
            .build()
        return notify(tag, ID_GENERIC, notification)
    }

    private fun base(channelId: String, payload: PushPayload): NotificationCompat.Builder =
        NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(context, R.color.notification_accent))
            .setContentTitle(payload.title)
            .setContentText(payload.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(payload.body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)

    @SuppressLint("MissingPermission") // Guarded by canNotify: the user may hide notifications any moment.
    private fun notify(tag: String, id: Int, notification: Notification): Boolean =
        runCatching { manager.notify(tag, id, notification) }.isSuccess

    private fun tagOfFriend(friendshipId: String): String = "friend:$friendshipId"

    private companion object {
        const val ID_FRIEND_REQUEST = 2
        const val ID_GROUP_MEMBER_ADDED = 3
        const val ID_GENERIC = 4
        val AVATAR_TIMEOUT = 4.seconds
    }
}
