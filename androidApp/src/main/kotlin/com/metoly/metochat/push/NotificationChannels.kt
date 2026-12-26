@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.push

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.annotation.StringRes
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.metoly.metochat.R

/**
 * The notification channels of the app (Android 8+), one per thing the user may want to silence on
 * its own in the system settings: direct messages, group chats, mentions and friend requests
 * (ADR 0023, ADR 0040). `messages` is the id the app has used since ADR 0013, so existing choices
 * survive.
 *
 * Mentions have their own channel because being called by name is a different promise than "a
 * group had something to say": the user can keep group chatter quiet and still be reached by name.
 */
internal object NotificationChannels {

    const val MESSAGES: String = "messages"
    const val GROUPS: String = "groups"
    const val FRIEND_REQUESTS: String = "friend_requests"
    const val MENTIONS: String = "mentions"

    /** Creates (or refreshes the names of) the channels; called on every process start. */
    fun create(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannels(
            listOf(
                channel(
                    context,
                    id = MESSAGES,
                    name = R.string.notification_channel_messages,
                    description = R.string.notification_channel_messages_description,
                    importance = NotificationManager.IMPORTANCE_HIGH,
                ),
                channel(
                    context,
                    id = GROUPS,
                    name = R.string.notification_channel_groups,
                    description = R.string.notification_channel_groups_description,
                    importance = NotificationManager.IMPORTANCE_HIGH,
                ),
                channel(
                    context,
                    id = MENTIONS,
                    name = R.string.notification_channel_mentions,
                    description = R.string.notification_channel_mentions_description,
                    importance = NotificationManager.IMPORTANCE_HIGH,
                ),
                channel(
                    context,
                    id = FRIEND_REQUESTS,
                    name = R.string.notification_channel_friend_requests,
                    description = R.string.notification_channel_friend_requests_description,
                    importance = NotificationManager.IMPORTANCE_DEFAULT,
                ),
            ),
        )
    }

    /** The channel of a conversation: groups have their own switch. */
    fun forConversation(isGroup: Boolean): String = if (isGroup) GROUPS else MESSAGES

    /**
     * Whether a notification on [channelId] can reach the panel: the app-wide switch, the runtime
     * permission (Android 13+) and the channel's own switch all have to allow it.
     * `areNotificationsEnabled` only knows the app-wide one, so a channel the user silenced on its
     * own would otherwise look like a shown notification.
     */
    fun canNotify(context: Context, channelId: String): Boolean {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = context.getSystemService(NotificationManager::class.java)?.getNotificationChannel(channelId)
            if (channel != null && channel.importance == NotificationManager.IMPORTANCE_NONE) return false
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun channel(
        context: Context,
        id: String,
        @StringRes name: Int,
        @StringRes description: Int,
        importance: Int,
    ): NotificationChannel = NotificationChannel(id, context.getString(name), importance).apply {
        this.description = context.getString(description)
    }
}
