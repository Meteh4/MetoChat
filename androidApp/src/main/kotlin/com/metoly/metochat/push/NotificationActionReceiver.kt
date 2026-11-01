@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.push

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.core.app.RemoteInput
import co.touchlab.kermit.Logger
import com.metoly.metochat.R
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.data.notification.AndroidPushSession
import com.metoly.metochat.core.domain.conversation.usecase.MarkConversationReadUseCase
import com.metoly.metochat.core.domain.friend.usecase.RespondToFriendRequestUseCase
import com.metoly.metochat.core.domain.message.usecase.SendMessageUseCase
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.friend.FriendRequestId
import com.metoly.metochat.core.model.message.MessageId
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.mp.KoinPlatform

/**
 * The buttons of the app's notifications (ADR 0023), done without opening a screen: a reply typed
 * in the panel is sent, "Mark as read" sends the read receipt, a friend request is accepted or
 * declined. The work goes through the same use cases the screens use, so it follows the same rules
 * (the outbox keeps a reply that could not be sent at once; a read receipt is retried).
 *
 * A receiver gets a few seconds; [goAsync] keeps the process alive for them. The session may still
 * be restoring in a process that a notification button started, so every job first waits for the
 * signed-in account, briefly.
 */
class NotificationActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val app = context.applicationContext
        val result = goAsync()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            try {
                withTimeoutOrNull(WORK_TIMEOUT) { handle(app, action, intent) }
            } catch (error: Exception) {
                log.w(error) { "A notification action failed" }
            } finally {
                result.finish()
                scope.cancel()
            }
        }
    }

    private suspend fun handle(context: Context, action: String, intent: Intent) {
        when (action) {
            NotificationIntents.ACTION_REPLY -> reply(context, intent)
            NotificationIntents.ACTION_MARK_READ -> markRead(context, intent)
            NotificationIntents.ACTION_ACCEPT_FRIEND -> answerFriendRequest(context, intent, accept = true)
            NotificationIntents.ACTION_DECLINE_FRIEND -> answerFriendRequest(context, intent, accept = false)
            else -> log.w { "Unknown notification action: $action" }
        }
    }

    private suspend fun reply(context: Context, intent: Intent) {
        val conversationId = intent.getStringExtra(NotificationIntents.EXTRA_CONVERSATION_ID) ?: return
        val notifications = ConversationNotifications(context)
        // A stale PendingIntent can outlive the notification that created it. Never feed an MLS
        // message to the legacy reply path, even if an older build left a Reply action in the panel.
        if (notifications.thread(conversationId)?.isMls == true) return
        val text = RemoteInput.getResultsFromIntent(intent)
            ?.getCharSequence(NotificationIntents.KEY_REPLY_TEXT)
            ?.toString()
            ?.trim()
            .orEmpty()
        if (text.isEmpty()) {
            notifications.refresh(conversationId)
            return
        }
        if (!AndroidPushSession.awaitOwner(OWNER_TIMEOUT)) {
            log.w { "A reply from the notification panel was dropped: the signed-in account was not ready." }
            notifications.refresh(conversationId)
            toast(context, R.string.notification_reply_failed)
            return
        }
        val send = KoinPlatform.getKoin().get<SendMessageUseCase>()
        when (val sent = send(ConversationId(conversationId), text)) {
            is AppResult.Success -> {
                log.i { "Sent a reply from the notification panel" }
                notifications.appendOwnReply(conversationId, text)
                // Replying is reading: the chat's badge goes, here and on the other devices.
                notifications.thread(conversationId)?.lastMessageId?.let { sendReadReceipt(conversationId, it) }
                // The message leaves through the outbox in the background; give it a moment.
                delay(DELIVERY_GRACE)
            }
            is AppResult.Failure -> {
                log.w { "A reply from the notification panel was refused: ${sent.error}" }
                notifications.refresh(conversationId)
                toast(context, R.string.notification_reply_failed)
            }
        }
    }

    private suspend fun markRead(context: Context, intent: Intent) {
        val conversationId = intent.getStringExtra(NotificationIntents.EXTRA_CONVERSATION_ID) ?: return
        val notifications = ConversationNotifications(context)
        val thread = notifications.thread(conversationId)
        // An MLS wire ID is not proof that this device authenticated or opened that message.
        if (thread?.isMls == true) return
        val lastMessageId = thread?.lastMessageId
        notifications.dismiss(conversationId)
        if (lastMessageId == null) return
        if (!AndroidPushSession.awaitOwner(OWNER_TIMEOUT)) {
            log.w { "A read receipt from the notification panel was dropped: the signed-in account was not ready." }
            return
        }
        if (sendReadReceipt(conversationId, lastMessageId)) {
            log.i { "Marked a conversation as read from the notification panel" }
            // The receipt is stored and sent in the background; give it a moment.
            delay(DELIVERY_GRACE)
        }
    }

    /** Stores the read receipt; `true` when it was accepted (it is sent in the background). */
    private suspend fun sendReadReceipt(conversationId: String, lastMessageId: String): Boolean {
        val markRead = KoinPlatform.getKoin().get<MarkConversationReadUseCase>()
        repeat(READ_ATTEMPTS) { attempt ->
            when (val result = markRead(ConversationId(conversationId), MessageId(lastMessageId))) {
                is AppResult.Success -> return true
                is AppResult.Failure -> {
                    // The session may still be settling in a fresh process.
                    if (result.error != ConversationError.SessionExpired || attempt == READ_ATTEMPTS - 1) {
                        log.w { "A read receipt from the notification panel failed: ${result.error}" }
                        return false
                    }
                    delay(READ_RETRY_DELAY)
                }
            }
        }
        return false
    }

    private suspend fun answerFriendRequest(context: Context, intent: Intent, accept: Boolean) {
        val friendshipId = intent.getStringExtra(NotificationIntents.EXTRA_FRIENDSHIP_ID) ?: return
        val senderName = intent.getStringExtra(NotificationIntents.EXTRA_SENDER_NAME).orEmpty()
        val notifications = SocialNotifications(context)
        if (!AndroidPushSession.awaitOwner(OWNER_TIMEOUT)) {
            log.w { "A friend request answer from the notification panel was dropped: the account was not ready." }
            toast(context, R.string.notification_friend_request_failed)
            return
        }
        val respond = KoinPlatform.getKoin().get<RespondToFriendRequestUseCase>()
        when (val result = respond(FriendRequestId(friendshipId), accept)) {
            is AppResult.Success -> {
                notifications.dismissFriendRequest(friendshipId)
                if (accept) toast(context, context.getString(R.string.notification_friend_accepted, senderName))
            }
            is AppResult.Failure -> when (result.error) {
                // Already answered elsewhere (or withdrawn): nothing left to answer.
                FriendError.RequestNotFound -> notifications.dismissFriendRequest(friendshipId)
                else -> toast(context, R.string.notification_friend_request_failed)
            }
        }
    }

    private suspend fun toast(context: Context, @StringRes text: Int): Unit = toast(context, context.getString(text))

    private suspend fun toast(context: Context, text: String): Unit = withContext(Dispatchers.Main) {
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    }

    private companion object {
        val log = Logger.withTag("PushActions")
        val WORK_TIMEOUT = 9.seconds
        val OWNER_TIMEOUT = 5.seconds
        val DELIVERY_GRACE = 3.seconds
        val READ_RETRY_DELAY = 500.milliseconds
        const val READ_ATTEMPTS = 3
    }
}
