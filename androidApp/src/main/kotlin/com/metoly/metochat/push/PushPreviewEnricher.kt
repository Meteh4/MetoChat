@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.push

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.data.notification.AndroidPushSession
import com.metoly.metochat.core.domain.notification.RichPushPreview
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.MessageId
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.mp.KoinPlatform

/**
 * The last metre of a direct, group or mention E2EE push on Android (ADR 0050).
 *
 * `send-push` has no plaintext to put in a notification, so a sealed message arrives with a generic
 * "New message" line. FCM delivers it as **data**, which means this app — not Firebase — builds the
 * notification. Before [AppNotifications] posts anything, the device tries to open the ciphertext
 * it already holds and replaces only that line.
 *
 * This runs on FCM's background thread, so the whole attempt has a hard budget. Every miss — app
 * not signed in, Koin not up yet, offline, previews off, old app data, a key that was replaced —
 * returns the payload untouched and the generic notification is posted as before. A plaintext push
 * is never touched: its preview is already the real text.
 */
internal object PushPreviewEnricher {

    private val log = Logger.withTag("PushPreview")

    /** [payload] with its preview opened on this device, or the very same [payload] on any miss. */
    suspend fun enrich(payload: PushPayload): PushPayload = try {
        enrichOrKeep(payload)
    } catch (cancellation: CancellationException) {
        // Structured concurrency is not a failure: never turn it into a generic notification.
        throw cancellation
    } catch (error: Exception) {
        // A push must survive a missing Koin definition or a failed database read. The generic
        // wording is always the honest fallback; the exception carries no message text.
        log.w { "Opening a pushed sealed message failed (${error::class.simpleName}); the generic wording stays." }
        payload
    }

    private suspend fun enrichOrKeep(payload: PushPayload): PushPayload {
        // All three message routes can carry sealed text. The same resolver checks the stored
        // conversation/message binding, trusted direct peer key or group signature + epoch, and a
        // fresh server-confirmed preview preference. Never infer trust from the FCM data itself.
        if (payload.type != PushPayload.TYPE_MESSAGE && payload.type != PushPayload.TYPE_MENTION) return payload
        val conversationId = payload.conversationId ?: return payload
        val messageId = payload.messageId ?: return payload

        val opened = withTimeoutOrNull(RESOLVE_TIMEOUT) {
            // Room and the identity key belong to the signed-in account. In a process a push started,
            // the session is still being restored; wait briefly rather than posting a wrong line.
            if (!AndroidPushSession.awaitOwner(OWNER_TIMEOUT)) return@withTimeoutOrNull null
            val resolver = KoinPlatform.getKoinOrNull()?.getOrNull<RichPushPreview>()
                ?: return@withTimeoutOrNull null
            resolver.open(ConversationId(conversationId), MessageId(messageId))
        }
        if (opened.isNullOrBlank()) return payload
        // Only that a message was opened: never its text, its id or the conversation id.
        log.i { "A sealed push was opened on the device; its notification shows the message." }
        return payload.withPreview(opened)
    }

    /** Allows a cold session and one ordinary sync without exceeding FCM's short work window. */
    private val RESOLVE_TIMEOUT = 8.seconds
    private val OWNER_TIMEOUT = 3.seconds
}
