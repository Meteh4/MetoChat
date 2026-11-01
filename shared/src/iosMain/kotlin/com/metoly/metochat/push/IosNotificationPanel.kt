@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.push

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.di.APPLICATION_SCOPE
import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.domain.notification.NotificationReadOrder
import com.metoly.metochat.core.domain.notification.repository.InAppNotificationCenter
import com.metoly.metochat.core.model.auth.AuthState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import org.koin.core.qualifier.named
import org.koin.mp.KoinPlatform
import platform.UserNotifications.UNNotification
import platform.UserNotifications.UNUserNotificationCenter

/**
 * Keeps iOS's Notification Center in step with the app (ADR 0023). The system shows the alerts
 * itself (ADR 0013), so all the app does is take them down again:
 *
 * - opening a chat removes its delivered notifications (the user is reading it);
 * - a silent push says the account read a chat on another device ([conversationRead]);
 * - signing out removes everything.
 *
 * A chat's notifications are found by their thread (`thread-id`) or their collapse id, both
 * `conversation:<id>` as `send-push` sets them.
 */
internal object IosNotificationPanel {

    private val log = Logger.withTag("IosNotificationPanel")
    private var started = false

    /** Starts following the app; once per process, after Koin is up. */
    fun start() {
        if (started) return
        started = true
        val koin = KoinPlatform.getKoin()
        val scope = koin.get<CoroutineScope>(named(APPLICATION_SCOPE))
        scope.launch {
            koin.get<InAppNotificationCenter>().activeConversation.filterNotNull().collectLatest { conversation ->
                conversationRead(conversation.value)
            }
        }
        scope.launch {
            koin.get<SessionRepository>().authState.collectLatest { state ->
                if (state is AuthState.SignedOut) {
                    UNUserNotificationCenter.currentNotificationCenter().removeAllDeliveredNotifications()
                }
            }
        }
    }

    /**
     * Opening the chat locally removes all its alerts. A remote MLS read/clear, however, may be
     * delayed past a newer delivery: dismiss only MLS alerts whose stored delivery order is at or
     * below that cursor. Legacy timestamp reads must not remove a newer MLS thread either.
     */
    fun conversationRead(conversationId: String, remoteReadOrder: Long? = null, remoteLegacy: Boolean = false, remoteRecipientId: String? = null) {
        val key = "conversation:$conversationId"
        val center = UNUserNotificationCenter.currentNotificationCenter()
        center.getDeliveredNotificationsWithCompletionHandler { delivered ->
            // The notification-centre query is asynchronous. A sign-out/account switch while it
            // ran must not apply the previous owner's remote or local MLS read to this session.
            val currentId = runCatching {
                (KoinPlatform.getKoinOrNull()?.get<SessionRepository>()?.authState?.value as? AuthState.SignedIn)?.user?.id
            }.getOrNull()
            if (remoteRecipientId != null && currentId != remoteRecipientId) {
                return@getDeliveredNotificationsWithCompletionHandler
            }
            val identifiers = delivered.orEmpty()
                .filterIsInstance<UNNotification>()
                .filter { notification ->
                    if (notification.request.identifier != key && notification.request.content.threadIdentifier != key) {
                        return@filter false
                    }
                    if (remoteReadOrder == null && !remoteLegacy) return@filter true
                    val data = notification.request.content.userInfo
                    // getDeliveredNotifications is asynchronous. A different owner may have signed
                    // in while the result was pending; only the addressed account's alert can go.
                    if (remoteRecipientId != null && (data["recipient_id"] as? String) != remoteRecipientId) {
                        return@filter false
                    }
                    NotificationReadOrder.mayDismiss(
                        postedProtocol = data["protocol"] as? String,
                        postedOrder = (data["delivery_order"] as? String)?.toLongOrNull(),
                        readProtocol = if (remoteLegacy) null else "mls",
                        readOrder = remoteReadOrder,
                    )
                }
                .map { it.request.identifier }
            if (identifiers.isEmpty()) return@getDeliveredNotificationsWithCompletionHandler
            center.removeDeliveredNotificationsWithIdentifiers(identifiers)
            log.d { "Removed ${identifiers.size} delivered notification(s) of a chat that was read." }
        }
    }
}

internal val MLS_UUID = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")

/**
 * Entry point for a silent push (`content-available`), called by Swift
 * (`PushBridge.didReceiveRemoteNotification`) with the payload's `type` and `conversation_id`.
 * Only `conversation_read` means anything to this version; `true` when it was handled.
 */
fun handleOrderedSilentPush(type: String?, conversationId: String?, messageProtocol: String?, readDeliveryOrder: String?, recipientId: String?): Boolean {
    if (type != "conversation_read" || conversationId.isNullOrBlank()) return false
    when (messageProtocol) {
        "mls" -> {
            // Queued APNs events may outlive a sign-out/account switch. Never apply another
            // account's read cursor to a thread of this installation's new signed-in owner.
            if (recipientId == null || !MLS_UUID.matches(recipientId) || !MLS_UUID.matches(conversationId)) return false
            val session = KoinPlatform.getKoinOrNull()?.get<SessionRepository>()?.authState?.value
            if ((session as? AuthState.SignedIn)?.user?.id != recipientId) return false
            val order = readDeliveryOrder?.toLongOrNull()?.takeIf { it > 0 } ?: return false
            IosNotificationPanel.conversationRead(conversationId, remoteReadOrder = order, remoteRecipientId = recipientId)
        }
        null -> IosNotificationPanel.conversationRead(conversationId, remoteLegacy = true)
        else -> return false
    }
    return true
}
