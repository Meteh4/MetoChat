package com.metoly.metochat.push

import co.touchlab.kermit.Logger
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.metoly.metochat.core.data.notification.AndroidPushTargets

/**
 * Receives what the `send-push` Edge Function sends to this installation.
 *
 * Android messages are **data only** (no `notification` block), so the SDK never shows anything by
 * itself and this service is always in control:
 *
 * - the app is on screen → nothing is posted; the in-app banner announces the message (ADR 0013);
 * - the app is in the background → the system notification below, whose tap opens the chat through
 *   the same deep link a push carries.
 *
 * FCM targets this installation by its **Firebase Installation ID**, delivered to [onRegistered].
 *
 * Everything that happens here is logged, because "the notification did not arrive" has two very
 * different causes: FCM never delivered anything (the device is not registered, the project or the
 * key is wrong), or it arrived and was not shown (the app looked like it was on screen, or the user
 * hides notifications). The log tells the two apart (`adb logcat -s PushService`); no identifier is
 * ever logged, only that one was received.
 */
class MetoFirebaseMessagingService : FirebaseMessagingService() {

    private val log = Logger.withTag(TAG)

    override fun onRegistered(installationId: String) {
        log.i { "FCM registered this installation; it can now receive notifications." }
        AndroidPushTargets.onTargetRegistered(this, installationId)
    }

    override fun onUnregistered(installationId: String) {
        log.i { "FCM unregistered this installation; it stops receiving notifications." }
        AndroidPushTargets.onTargetUnregistered(this)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        val type = data[KEY_TYPE]
        if (type == null) {
            log.w { "FCM delivered a message without a type; nothing can be shown." }
            return
        }
        // The banner of the running app has already shown it (and the message is in the chat list).
        if (AndroidPushTargets.isAppInForeground()) {
            log.i { "FCM delivered a $type while the app is on screen; the banner announces it." }
            return
        }

        val shown = AppNotifications.show(
            context = this,
            // One conversation, one notification: a newer message of the same chat replaces it.
            tag = data[KEY_CONVERSATION_ID] ?: type,
            title = data[KEY_TITLE].orEmpty(),
            body = data[KEY_BODY].orEmpty(),
            deepLink = data[KEY_DEEP_LINK],
        )
        if (shown) {
            log.i { "Showed the notification of a pushed $type." }
        } else {
            log.w {
                "The pushed $type was not shown: the user hides notifications of this app " +
                    "(system settings), or the payload had no text."
            }
        }
    }

    private companion object {
        const val TAG: String = "PushService"

        /** Keys of the payload the `send-push` function builds (`supabase/functions/_shared/fcm.ts`). */
        const val KEY_TYPE: String = "type"
        const val KEY_TITLE: String = "title"
        const val KEY_BODY: String = "body"
        const val KEY_CONVERSATION_ID: String = "conversation_id"
        const val KEY_DEEP_LINK: String = "deep_link"
    }
}
