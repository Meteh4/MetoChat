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
 * The last metre of a direct, group or mention push on Android (ADR 0050).
 *
 * FCM delivers the push as **data**, which means this app — not Firebase — builds the notification.
 * Before [AppNotifications] posts anything, the device tries to read the stored message it already
 * holds and replaces only the generic line with its real preview.
 *
 * This runs on FCM's background thread, so the whole attempt has a hard budget. Every miss — app
 * not signed in, Koin not up yet, offline, previews off, no stored row yet — returns the payload
 * untouched and the generic notification is posted as before.
 */
internal object PushPreviewEnricher {

    private val log = Logger.withTag("PushPreview")

    /** [payload] with its preview read on this device, or the very same [payload] on any miss. */
    suspend fun enrich(payload: PushPayload): PushPayload = try {
        enrichOrKeep(payload)
    } catch (cancellation: CancellationException) {
        // Structured concurrency is not a failure: never turn it into a generic notification.
        throw cancellation
    } catch (error: Exception) {
        // A push must survive a missing Koin definition or a failed database read. The generic
        // wording is always the honest fallback; the exception carries no message text.
        log.w { "Reading a pushed message failed (${error::class.simpleName}); the generic wording stays." }
        payload
    }

    private suspend fun enrichOrKeep(payload: PushPayload): PushPayload {
        // All three message routes carry message text. The same resolver checks the stored
        // conversation/message binding and a fresh server-confirmed preview preference. Never
        // infer the conversation from the FCM data itself.
        if (payload.type != PushPayload.TYPE_MESSAGE && payload.type != PushPayload.TYPE_MENTION) return payload
        val conversationId = payload.conversationId ?: return payload
        val messageId = payload.messageId ?: return payload

        val opened = withTimeoutOrNull(RESOLVE_TIMEOUT) {
            // Room belongs to the signed-in account. In a process a push started, the session is
            // still being restored; wait briefly rather than posting a wrong line.
            if (!AndroidPushSession.awaitOwner(OWNER_TIMEOUT)) return@withTimeoutOrNull null
            val resolver = KoinPlatform.getKoinOrNull()?.getOrNull<RichPushPreview>()
                ?: return@withTimeoutOrNull null
            resolver.openRich(ConversationId(conversationId), MessageId(messageId))
        } ?: return payload
        // Only that a message was read: never its text, id or conversation id.
        log.i { "A pushed message was read on the device; its notification shows the message." }
        return payload.withLocalContent(opened)
    }

    /** Allows a cold session and one ordinary sync without exceeding FCM's short work window. */
    private val RESOLVE_TIMEOUT = 8.seconds
    private val OWNER_TIMEOUT = 3.seconds
}
