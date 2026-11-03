@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.push

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import androidx.core.net.toUri
import com.metoly.metochat.MainActivity
import com.metoly.metochat.R

/**
 * What a notification does when touched (ADR 0023): its body opens the app on the right screen
 * through the same deep link a push carries (R-NAV-13); its buttons go to
 * [NotificationActionReceiver], which does the work without opening a screen.
 *
 * Request codes are derived from the thing acted on, so the pending intents of two conversations
 * never collide (Android reuses a pending intent whose request code and intent match).
 */
internal object NotificationIntents {

    const val ACTION_REPLY: String = "com.metoly.metochat.push.REPLY"
    const val ACTION_MARK_READ: String = "com.metoly.metochat.push.MARK_READ"
    const val ACTION_ACCEPT_FRIEND: String = "com.metoly.metochat.push.ACCEPT_FRIEND"
    const val ACTION_DECLINE_FRIEND: String = "com.metoly.metochat.push.DECLINE_FRIEND"

    const val EXTRA_CONVERSATION_ID: String = "conversation_id"
    const val EXTRA_IS_MLS_ACTION: String = "mls_action"
    const val EXTRA_MLS_OWNER_ID: String = "mls_owner_id"
    const val EXTRA_MESSAGE_ID: String = "mls_message_id"
    const val EXTRA_DELIVERY_ORDER: String = "mls_delivery_order"
    const val EXTRA_FRIENDSHIP_ID: String = "friendship_id"
    const val EXTRA_SENDER_NAME: String = "sender_name"

    /** The key of the typed reply in the [RemoteInput] results. */
    const val KEY_REPLY_TEXT: String = "reply_text"

    private const val REQUEST_STRIDE = 8
    private const val REQUEST_OPEN = 0
    private const val REQUEST_REPLY = 1
    private const val REQUEST_MARK_READ = 2
    private const val REQUEST_ACCEPT = 3
    private const val REQUEST_DECLINE = 4

    /** Opens [deepLink] (or just the app) in [MainActivity], as a link from outside would. */
    fun open(context: Context, deepLink: String?, requestKey: String): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            if (deepLink != null) data = deepLink.toUri()
            // The activity is singleTask: an existing task comes forward instead of a second one.
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(context, requestCode(requestKey, REQUEST_OPEN), intent, immutableFlags())
    }

    /** The inline "Reply" of a conversation, with its text field. */
    fun replyAction(context: Context, thread: ConversationThread): NotificationCompat.Action {
        val remoteInput = RemoteInput.Builder(KEY_REPLY_TEXT)
            .setLabel(context.getString(R.string.notification_reply_hint))
            .build()
        val intent = conversationAction(context, ACTION_REPLY, thread)
        val pending = PendingIntent.getBroadcast(
            context,
            requestCode(actionKey(thread), REQUEST_REPLY),
            intent,
            mutableFlags(), // The system writes the typed text into the intent.
        )
        return NotificationCompat.Action.Builder(
            R.drawable.ic_notification_reply,
            context.getString(R.string.notification_action_reply),
            pending,
        )
            .addRemoteInput(remoteInput)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .setAllowGeneratedReplies(!thread.isMls) // no smart reply to a generic/locked MLS alert
            .setShowsUserInterface(false)
            .build()
    }

    /** "Mark as read" of a conversation. */
    fun markReadAction(context: Context, thread: ConversationThread): NotificationCompat.Action {
        val intent = conversationAction(context, ACTION_MARK_READ, thread)
        val pending = PendingIntent.getBroadcast(
            context,
            requestCode(actionKey(thread), REQUEST_MARK_READ),
            intent,
            immutableFlags(),
        )
        return NotificationCompat.Action.Builder(
            R.drawable.ic_notification_done,
            context.getString(R.string.notification_action_mark_read),
            pending,
        )
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
            .setShowsUserInterface(false)
            .build()
    }

    /** "Accept" of a friend request; [senderName] names the new friend in the confirmation. */
    fun acceptFriendAction(context: Context, friendshipId: String, senderName: String): NotificationCompat.Action {
        val intent = receiverIntent(context, ACTION_ACCEPT_FRIEND)
            .putExtra(EXTRA_FRIENDSHIP_ID, friendshipId)
            .putExtra(EXTRA_SENDER_NAME, senderName)
        val pending = PendingIntent.getBroadcast(
            context,
            requestCode(friendshipId, REQUEST_ACCEPT),
            intent,
            immutableFlags(),
        )
        return NotificationCompat.Action.Builder(
            R.drawable.ic_notification_done,
            context.getString(R.string.notification_action_accept),
            pending,
        ).setShowsUserInterface(false).build()
    }

    /** "Decline" of a friend request. */
    fun declineFriendAction(context: Context, friendshipId: String): NotificationCompat.Action {
        val intent = receiverIntent(context, ACTION_DECLINE_FRIEND).putExtra(EXTRA_FRIENDSHIP_ID, friendshipId)
        val pending = PendingIntent.getBroadcast(
            context,
            requestCode(friendshipId, REQUEST_DECLINE),
            intent,
            immutableFlags(),
        )
        return NotificationCompat.Action.Builder(
            R.drawable.ic_notification_close,
            context.getString(R.string.notification_action_decline),
            pending,
        ).setShowsUserInterface(false).build()
    }

    /** MLS action extras are routing hints only. The receiver compares them against the active
     * notification, signed-in owner and native history before any reply/read can be accepted. */
    private fun conversationAction(context: Context, action: String, thread: ConversationThread): Intent =
        receiverIntent(context, action).putExtra(EXTRA_CONVERSATION_ID, thread.conversationId)
            .putExtra(EXTRA_IS_MLS_ACTION, thread.isMls)
            .apply {
                if (thread.isMls) {
                    // Intent extras are ignored by PendingIntent equality. Use only routing IDs
                    // (never text/media/key) to distinguish messages even if request codes collide.
                    data = Uri.Builder().scheme("metochat-notification-action")
                        .authority(context.packageName)
                        .appendPath(thread.mlsOwnerId.orEmpty())
                        .appendPath(thread.conversationId)
                        .appendPath(thread.lastMessageId.orEmpty())
                        .appendPath(thread.deliveryOrder.toString())
                        .build()
                    putExtra(EXTRA_MLS_OWNER_ID, thread.mlsOwnerId)
                    putExtra(EXTRA_MESSAGE_ID, thread.lastMessageId)
                    putExtra(EXTRA_DELIVERY_ORDER, thread.deliveryOrder ?: 0L)
                }
            }

    // A new MLS message needs a NEW PendingIntent, not FLAG_UPDATE_CURRENT replacing the old
    // action's extras. A tap on an earlier notification must not mark a later unseen wire read.
    private fun actionKey(thread: ConversationThread): String =
        if (thread.isMls) {
            "${thread.mlsOwnerId}/${thread.conversationId}/${thread.lastMessageId}/${thread.deliveryOrder}"
        } else thread.conversationId

    private fun receiverIntent(context: Context, action: String): Intent =
        Intent(context, NotificationActionReceiver::class.java).setAction(action)

    private fun requestCode(key: String, action: Int): Int = key.hashCode() * REQUEST_STRIDE + action

    private fun immutableFlags(): Int = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    private fun mutableFlags(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
}
