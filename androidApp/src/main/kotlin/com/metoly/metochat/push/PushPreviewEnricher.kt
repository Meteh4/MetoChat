@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.push

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.data.notification.AndroidPushSession
import com.metoly.metochat.core.domain.notification.MlsPushPreview
import com.metoly.metochat.core.domain.notification.RichPushPreview
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.user.UserId
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.mp.KoinPlatform

/**
 * The final local step of an E2EE push on Android (ADR 0050). The MLS provider sends data-only,
 * generic wording, never plaintext. The app strips every display field, then resolves the exact
 * native MLS row under the published account and current preferences; only that in-memory result
 * can replace the generic line. The legacy sealed direct-chat resolver remains a separate route.
 *
 * FCM background work is bounded. A missing session/vault, stale message, switched owner, closed
 * preview preference or failed relay/policy read returns null and keeps generic wording.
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
        log.w(error) { "Opening a pushed sealed message failed; the generic wording stays." }
        payload
    }

    private suspend fun enrichOrKeep(payload: PushPayload): PushPayload {
        // Legacy mentions use the server's wording. The old sealed preview resolver uses a
        // different protocol and its Room cache; MLS must never enter it. Only a legacy direct
        // E2EE chat's already verified content is opened here.
        if (payload.type != PushPayload.TYPE_MESSAGE || payload.isMention || payload.isMls || payload.isGroup) return payload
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

    /** The caller first strips all provider-controlled MLS display fields with genericMls.
     * Only an exact native row and current owner/order may replace the generic line. */
    suspend fun openMls(
        safe: PushPayload, recipientId: String, resolveTimeout: Duration = MLS_RESOLVE_TIMEOUT,
    ): MlsPushPreview.Preview? {
        return try {
            if (!safe.isMls || safe.type != PushPayload.TYPE_MESSAGE ||
                safe.mlsRecipientId != recipientId
            ) return null
            val chat = safe.conversationId ?: return null
            val message = safe.messageId ?: return null
            val order = safe.deliveryOrder ?: return null
            withTimeoutOrNull(resolveTimeout) {
                if (!AndroidPushSession.awaitOwner(OWNER_TIMEOUT) ||
                    AndroidPushSession.currentOwnerIdOrNull() != recipientId
                ) return@withTimeoutOrNull null
                val resolver = KoinPlatform.getKoinOrNull()?.getOrNull<MlsPushPreview>()
                    ?: return@withTimeoutOrNull null
                resolver.open(ConversationId(chat), MessageId(message), UserId(recipientId), order)
                    ?.takeIf { AndroidPushSession.currentOwnerIdOrNull() == recipientId }
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            log.w { "Opening a native MLS push failed; the generic wording stays." }
            null
        }
    }

    /** Bound the receiver's FCM background work; a miss always posts the generic alert. */
    private val MLS_RESOLVE_TIMEOUT = 6.seconds
    private val RESOLVE_TIMEOUT = 3.seconds
    private val OWNER_TIMEOUT = 2.seconds
}
