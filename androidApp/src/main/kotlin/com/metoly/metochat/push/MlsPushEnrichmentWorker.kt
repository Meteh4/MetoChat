@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.push

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import co.touchlab.kermit.Logger
import com.metoly.metochat.R
import com.metoly.metochat.core.data.notification.AndroidPushSession
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/** FCM has a short process lifetime. A generic alert is posted there first; if native MLS catch-up
 * or encrypted image download did not fit, WorkManager may *silently update* that same alert.
 * The durable input contains ONLY routing IDs, order, timestamps, kind and badge. Never put a
 * preview, sender, title, ciphertext, attachment path, media key or decrypted raster into it.
 * Revocation, sign-out, a read, dismissal, a newer message or expired work stop the update. */
internal class MlsPushEnrichmentWorker(
    context: Context, params: WorkerParameters,
) : CoroutineWorker(context, params) {
    private val log = Logger.withTag("PushEnrichment")

    override suspend fun doWork(): Result {
        val safe = restoredPayload(
            inputData, System.currentTimeMillis(), applicationContext.getString(R.string.app_name),
            applicationContext.getString(R.string.notification_mls_generic),
        ) ?: return Result.success()
        val ownerId = safe.mlsRecipientId ?: return Result.success()
        val chatId = safe.conversationId ?: return Result.success()
        val thread = ConversationNotifications(applicationContext).thread(chatId)
        if (thread?.isMls != true || thread.mlsOwnerId != ownerId ||
            thread.lastMessageId != safe.messageId || thread.deliveryOrder != safe.deliveryOrder
        ) return Result.success()
        try {
            if (!AndroidPushSession.awaitOwner(5.seconds)) return retryWhileFresh()
            if (AndroidPushSession.currentOwnerIdOrNull() != ownerId) return Result.success()
            val updated = withTimeoutOrNull(35.seconds) {
                val opened = PushPreviewEnricher.openMls(safe, ownerId, 30.seconds)
                    ?: return@withTimeoutOrNull false
                AppNotifications.enrichPostedMls(applicationContext, safe, ownerId, opened)
            } ?: false
            return if (updated) Result.success() else retryWhileFresh()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Native/transport exceptions may contain sensitive data. Never print them.
            log.w { "A deferred MLS notification could not be enriched." }
            return retryWhileFresh()
        }
    }

    private fun retryWhileFresh(): Result = if (runAttemptCount < MAX_RETRIES &&
        isFresh(inputData.getLong(KEY_RECEIVED_AT, 0), System.currentTimeMillis())
    ) Result.retry() else Result.success()

    companion object {
        private const val KEY_OWNER = "owner"
        private const val KEY_CHAT = "chat"
        private const val KEY_MESSAGE = "message"
        private const val KEY_ORDER = "order"
        private const val KEY_GROUP = "group"
        private const val KEY_SENT_AT = "sent_at"
        private const val KEY_RECEIVED_AT = "received_at"
        private const val KEY_BADGE = "badge"
        private const val MAX_RETRIES = 2
        private const val MAX_AGE_MILLIS = 10 * 60 * 1000L

        fun enqueue(context: Context, safe: PushPayload) {
            val data = routingData(safe, System.currentTimeMillis()) ?: return
            // Duplicate FCM deliveries of this exact message share one job, not a network storm.
            // IDs are already server-visible routing metadata; there is no plaintext in the name.
            runCatching {
                val request = OneTimeWorkRequestBuilder<MlsPushEnrichmentWorker>()
                    .setInputData(data)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.SECONDS)
                    // API 24–30 requires a foreground-service notification for expedited work;
                    // that would create a second alert and a crash without getForegroundInfo().
                    .build()
                WorkManager.getInstance(context).enqueueUniqueWork(
                    "mls_enrich:${safe.mlsRecipientId}:${safe.messageId}", ExistingWorkPolicy.KEEP,
                    request,
                )
            }.onFailure { Logger.withTag("PushEnrichment").w { "Could not schedule MLS enrichment." } }
        }

        /** No provider text, native content or decrypted attachment can enter this durable row. */
        internal fun routingData(safe: PushPayload, receivedAt: Long): Data? {
            if (!safe.isMls || safe.type != PushPayload.TYPE_MESSAGE ||
                safe.conversationId == null || safe.messageId == null ||
                safe.mlsRecipientId == null || safe.deliveryOrder == null
            ) return null
            return Data.Builder()
                .putString(KEY_OWNER, safe.mlsRecipientId)
                .putString(KEY_CHAT, safe.conversationId)
                .putString(KEY_MESSAGE, safe.messageId)
                .putLong(KEY_ORDER, safe.deliveryOrder ?: return null)
                .putBoolean(KEY_GROUP, safe.isGroup)
                .putLong(KEY_SENT_AT, safe.sentAtMillis)
                .putLong(KEY_RECEIVED_AT, receivedAt)
                .apply { safe.badge?.takeIf { it in 0..10_000 }?.let { putInt(KEY_BADGE, it) } }
                .build()
        }

        /** Reject malformed/stale jobs after restart before touching Koin, Storage or a vault. */
        internal fun restoredPayload(data: Data, now: Long, title: String, genericBody: String): PushPayload? {
            val receivedAt = data.getLong(KEY_RECEIVED_AT, 0)
            if (!isFresh(receivedAt, now)) return null
            val owner = data.getString(KEY_OWNER) ?: return null
            val chat = data.getString(KEY_CHAT) ?: return null
            val message = data.getString(KEY_MESSAGE) ?: return null
            val order = data.getLong(KEY_ORDER, 0).takeIf { it > 0 } ?: return null
            val sentAt = data.getLong(KEY_SENT_AT, 0).takeIf { it > 0 } ?: return null
            val badge = data.getInt(KEY_BADGE, -1).takeIf { it in 0..10_000 }
            val raw = PushPayload(buildMap {
                put("type", PushPayload.TYPE_MESSAGE)
                put("protocol", "mls")
                put("conversation_id", chat)
                put("message_id", message)
                put("recipient_id", owner)
                put("delivery_order", order.toString())
                put("sent_at", sentAt.toString())
                put("conversation_kind", if (data.getBoolean(KEY_GROUP, false)) "group" else "direct")
                badge?.let { put("badge", it.toString()) }
            })
            val safe = raw.genericMls(title, genericBody)
            return safe.takeIf {
                it.mlsRecipientId == owner && it.conversationId == chat && it.messageId == message &&
                    it.deliveryOrder == order
            }
        }

        private fun isFresh(receivedAt: Long, now: Long): Boolean =
            receivedAt > 0 && now >= receivedAt && now - receivedAt <= MAX_AGE_MILLIS
    }
}
