@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.push

import android.annotation.SuppressLint
import android.app.Notification
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.metoly.metochat.R

/**
 * The one entry that stands for all conversation notifications once there are two or more of
 * them (ADR 0023): "3 new messages", one line per chat, carrying the unread count of the account
 * for the launcher badge. The system expands it into the individual threads.
 */
internal class NotificationSummary(private val context: Context) {

    private val manager = NotificationManagerCompat.from(context)

    /** Draws the summary from the panel; [ownerId] excludes stale/unowned threads during MLS
     * account reconciliation even if Android has not yet removed an old notification. */
    @SuppressLint("MissingPermission") // An OS permission change between active query and notify is caught below.
    fun update(badge: Int? = null, ownerId: String? = null) {
        val threads = runCatching { manager.activeNotifications }.getOrDefault(emptyList())
            .filter { it.id == ConversationNotifications.ID_CONVERSATION && it.tag != null }
            .filter { posted -> ownerId == null || ConversationThread.from(posted.notification)?.let {
                it.isMls && it.mlsOwnerId == ownerId
            } == true }
            .sortedByDescending { it.postTime }
        if (threads.size < 2) {
            manager.cancel(ID_SUMMARY)
            return
        }
        val count = badge?.takeIf { it > 0 } ?: threads.size
        val text = context.resources.getQuantityString(R.plurals.notification_summary_messages, count, count)
        val style = NotificationCompat.InboxStyle().setSummaryText(text)
        threads.take(MAX_LINES).forEach { posted ->
            val extras = posted.notification.extras
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            val line = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
            style.addLine(if (title.isEmpty()) line else "$title: $line")
        }
        val notification = NotificationCompat.Builder(context, NotificationChannels.MESSAGES)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(context, R.color.notification_accent))
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(text)
            .setStyle(style)
            .setNumber(count)
            .setContentIntent(NotificationIntents.open(context, deepLink = null, requestKey = "summary"))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setGroup(GROUP_KEY)
            .setGroupSummary(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .build()
        runCatching { manager.notify(ID_SUMMARY, notification) }
    }

    companion object {
        const val GROUP_KEY: String = "com.metoly.metochat.MESSAGES"
        const val ID_SUMMARY: Int = 100
        private const val MAX_LINES = 6
    }
}
