@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.push

import android.content.Context
import co.touchlab.kermit.Logger
import com.metoly.metochat.core.domain.notification.NotificationReadOrder

/**
 * Delivery-order-only tombstones for MLS alerts dismissed on another device. Android can start a
 * fresh process after the silent read push and before an older alert arrives: active notifications
 * alone cannot tell that the older wire was already read. The server's per-conversation committed
 * cursor is monotonic, so keep the maximum in app-private preferences. No decrypted content, MLS
 * keys, filenames or server-readable preview are stored. The preferences file is excluded from
 * Android backup/transfer and cleared at sign-out; IDs are additionally scoped to the owner.
 *
 * All callers hold ConversationNotifications.threadLock. Use commit(), not apply(): the silent
 * push may be followed by process death before an out-of-order alert arrives.
 */
internal class MlsPushReadCursors(context: Context) {
    private val log = Logger.withTag("PushService")
    private val preferences = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun record(ownerId: String, conversationId: String, order: Long?): Boolean {
        if (!valid(ownerId) || !valid(conversationId) || order == null || order < 1) return false
        return runCatching {
            val key = key(ownerId, conversationId)
            val previous = preferences.getLong(key, 0L)
            if (previous >= order) true else preferences.edit().putLong(key, order).commit()
        }.onFailure { log.w { "Could not persist an MLS notification read boundary" } }
            .getOrDefault(false)
    }

    /** Unknown delivery order is safe only before there is a recorded read for this chat. */
    fun mayShow(ownerId: String, conversationId: String, order: Long?): Boolean {
        if (!valid(ownerId) || !valid(conversationId)) return false
        return runCatching {
            val previous = preferences.getLong(key(ownerId, conversationId), 0L).takeIf { it > 0 }
            NotificationReadOrder.mayShowAfterRead(previous, order)
        }.onFailure { log.w { "Could not read an MLS notification boundary; dropping the alert" } }
            .getOrDefault(false)
    }

    fun clear() {
        if (!preferences.edit().clear().commit()) {
            log.w { "Could not clear MLS notification read boundaries on sign-out" }
        }
    }

    private fun key(ownerId: String, conversationId: String): String = "$ownerId/$conversationId"

    private fun valid(id: String): Boolean = UUID.matches(id)

    companion object {
        private const val FILE = "metochat.mls.push_read"
        private val UUID = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
    }
}
