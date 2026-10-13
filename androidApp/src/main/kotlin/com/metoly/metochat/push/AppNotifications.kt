package com.metoly.metochat.push

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.metoly.metochat.MainActivity
import com.metoly.metochat.R

/**
 * The system notifications of this app.
 *
 * They are posted by [MetoFirebaseMessagingService] from the data of an FCM message (ADR 0013),
 * never by the Firebase SDK itself: the app decides what a notification says, opens the right chat
 * and stays quiet while it is on screen (the in-app banner takes over then).
 */
internal object AppNotifications {

    /** One channel for everything that arrives from somebody else. */
    private const val CHANNEL_ID: String = "messages"

    private const val NOTIFICATION_ID: Int = 0

    /** Creates the channel; only Android 8 and newer need one, and it is created again on every start. */
    fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.notification_channel_messages),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = context.getString(R.string.notification_channel_messages_description)
        }
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    /**
     * Shows (or replaces) the notification of one conversation: [tag] is the conversation, so a
     * second message of the same chat replaces the first instead of stacking up. A tap opens
     * [deepLink] through [MainActivity], exactly like a link from outside the app (R-NAV-13).
     *
     * @return `true` when the notification reached the panel; `false` when there was nothing to say
     *   or the user hides notifications of this app. The caller logs it, which is what makes a push
     *   that arrived but stayed invisible distinguishable from one that never arrived.
     */
    @SuppressLint("MissingPermission") // Guarded by canNotify: the user may hide notifications any moment.
    fun show(context: Context, tag: String, title: String, body: String, deepLink: String?): Boolean {
        if (title.isEmpty() && body.isEmpty()) return false
        if (!canNotify(context)) return false

        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            if (deepLink != null) data = deepLink.toUri()
            // The activity is singleTask: an existing task comes forward instead of a second one.
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            tag.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()

        return runCatching {
            NotificationManagerCompat.from(context).notify(tag, NOTIFICATION_ID, notification)
        }.isSuccess
    }

    /**
     * The app-wide switch, the runtime permission (Android 13+) and this channel's own switch all
     * have to allow it: `areNotificationsEnabled` only knows the app-wide one, so a channel the user
     * silenced on its own would otherwise look like a shown notification.
     */
    private fun canNotify(context: Context): Boolean {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = context.getSystemService(NotificationManager::class.java)
                ?.getNotificationChannel(CHANNEL_ID)
            if (channel != null && channel.importance == NotificationManager.IMPORTANCE_NONE) return false
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }
}
