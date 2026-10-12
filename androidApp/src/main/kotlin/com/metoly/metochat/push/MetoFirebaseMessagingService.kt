package com.metoly.metochat.push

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
 */
class MetoFirebaseMessagingService : FirebaseMessagingService() {

    override fun onRegistered(installationId: String) {
        AndroidPushTargets.onTargetRegistered(this, installationId)
    }

    override fun onUnregistered(installationId: String) {
        AndroidPushTargets.onTargetUnregistered(this)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        if (data[KEY_TYPE] == null) return
        // The banner of the running app has already shown it (and the message is in the chat list).
        if (AndroidPushTargets.isAppInForeground()) return

        AppNotifications.show(
            context = this,
            // One conversation, one notification: a newer message of the same chat replaces it.
            tag = data[KEY_CONVERSATION_ID] ?: data[KEY_TYPE].orEmpty(),
            title = data[KEY_TITLE].orEmpty(),
            body = data[KEY_BODY].orEmpty(),
            deepLink = data[KEY_DEEP_LINK],
        )
    }

    private companion object {
        /** Keys of the payload the `send-push` function builds (`supabase/functions/_shared/fcm.ts`). */
        const val KEY_TYPE: String = "type"
        const val KEY_TITLE: String = "title"
        const val KEY_BODY: String = "body"
        const val KEY_CONVERSATION_ID: String = "conversation_id"
        const val KEY_DEEP_LINK: String = "deep_link"
    }
}
