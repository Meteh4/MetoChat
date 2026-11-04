@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.push

import android.annotation.SuppressLint
import co.touchlab.kermit.Logger
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.metoly.metochat.R
import com.metoly.metochat.core.data.notification.AndroidPushSession
import com.metoly.metochat.core.data.notification.AndroidPushTargets
import com.metoly.metochat.core.domain.notification.MlsPushPreview
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Receives what the `send-push` Edge Function sends to this installation.
 *
 * Android messages are **data only** (no `notification` block), so the SDK never shows anything by
 * itself and this service is always in control:
 *
 * - the app is on screen → nothing is posted; the in-app banner announces the message (ADR 0013);
 * - the app is in the background → the notification of the chat, drawn by [AppNotifications]
 *   (ADR 0023), whose tap opens the chat through the same deep link a push carries;
 * - a *silent* push says the account read a chat on another device → its notification goes, on
 *   screen or not.
 *
 * FCM targets this installation by its **Firebase Installation ID**, delivered to [onRegistered].
 *
 * Everything that happens here is logged, because "the notification did not arrive" has two very
 * different causes: FCM never delivered anything (the device is not registered, the project or the
 * key is wrong), or it arrived and was not shown (the app looked like it was on screen, or the user
 * hides notifications). The log tells the two apart (`adb logcat -s PushService`); no identifier is
 * ever logged, only that one was received.
 */
// FCM 26+ delivers installation changes via onRegistered/onUnregistered instead of onNewToken.
@SuppressLint("MissingFirebaseInstanceTokenRefresh")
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
        val payload = PushPayload(message.data)
        val type = payload.type
        if (type == null) {
            log.w { "FCM delivered a message without a type; nothing can be shown." }
            return
        }
        // First-release chat alerts are MLS-only. A missing/unknown protocol must never cause a
        // sealed chat event from an older worker to enter the legacy provider-text/image route.
        if (!payload.mayShowInFirstRelease()) {
            log.w { "Dropped a chat push without an MLS protocol marker." }
            return
        }
        // A device token may still receive an old account's queued push after sign-out or account
        // switch. The service-role recipient marker and the published local owner must both match;
        // an older MLS push without the marker is deliberately dropped, not assigned to this owner.
        val mlsOwnerId = if (payload.isMls) {
            payload.mlsRecipientId?.takeIf { recipient ->
                // Wait briefly for cold restoration. A usable access token is required for a
                // private preview, NOT for an owner-matching generic alert: an expired token
                // must not erase the only notification while WorkManager can retry later.
                runBlocking { AndroidPushSession.awaitOwner(3.seconds) }
                AndroidPushSession.currentOwnerIdOrNull() == recipient
            }
        } else null
        if (payload.isMls && mlsOwnerId == null) {
            log.w { "Dropped an MLS push without the current account's recipient binding." }
            return
        }
        if (type == PushPayload.TYPE_CONVERSATION_READ) {
            if (payload.protocol == null || payload.isMls) {
                payload.conversationId?.let {
                    AppNotifications.conversationRead(this, it, payload.isMls, payload.readDeliveryOrder, mlsOwnerId)
                }
                log.i { "A chat read/clear event was handled using its delivery boundary." }
            }
            return
        }
        // The banner of the running app has already shown it (and the message is in the chat list).
        if (AndroidPushTargets.isAppInForeground()) {
            log.i { "FCM delivered a $type while the app is on screen; the banner announces it." }
            return
        }
        // Between pushes the chat may still be "on screen" in a paused app (it comes back to it).
        val onScreen = payload.conversationId?.let(AndroidPushSession::isConversationOnScreen) == true
        if ((type == PushPayload.TYPE_MESSAGE || type == PushPayload.TYPE_MENTION) && onScreen) {
            log.i { "FCM delivered a message of the chat that is open; nothing to show." }
            return
        }

        // This runs on FCM's own background thread, which waits for the work to finish (the
        // pictures are fetched with short timeouts); a coroutine that outlives it could be killed.
        // A sealed message is opened here, before the first post, so the quick post and the silent
        // rich re-post carry the same line (ADR 0050). A miss costs at most a few seconds.
        val (shown, deferred) = runBlocking {
            val safe = payload.genericMls(
                getString(R.string.app_name), getString(R.string.notification_mls_generic),
            )
            val locallyOpened = if (safe.isMls && mlsOwnerId != null) {
                PushPreviewEnricher.openMls(safe, mlsOwnerId)
            } else null
            val enriched = if (safe.isMls) safe else PushPreviewEnricher.enrich(payload)
            val posted = AppNotifications.show(this@MetoFirebaseMessagingService, enriched,
                mlsOwnerId, locallyOpenedMlsPreview = locallyOpened)
            // The first alert is already visible. Try an authenticated photo/sticker briefly
            // while FCM still owns this thread; a slow network must never delay that first alert.
            val image = locallyOpened as? MlsPushPreview.Preview.Media
            val hasImage = image?.picture != null || image?.bundledStickerId != null
            val pictured = if (posted && image != null && hasImage && mlsOwnerId != null) {
                withTimeoutOrNull(2.seconds) {
                    AppNotifications.enrichPostedMls(this@MetoFirebaseMessagingService,
                        safe, mlsOwnerId, image)
                } == true
            } else false
            // Never queue plaintext or a native media key. A durable ID-only follow-up can
            // update this SAME active alert if native catch-up or image decoding took too long.
            val retry = if (posted && safe.isMls && safe.type == PushPayload.TYPE_MESSAGE &&
                (locallyOpened == null || hasImage && !pictured ||
                    safe.isGroup && locallyOpened?.groupTitle == null)
            ) safe else null
            posted to retry
        }
        deferred?.let { MlsPushEnrichmentWorker.enqueue(this, it) }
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
    }
}
