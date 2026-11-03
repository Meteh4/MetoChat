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
 * The same excluded preferences carry an owner marker so a cold FCM process can distinguish an
 * older account's unowned social/legacy notifications from a fresh owner's MLS alert.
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

    /** The last signed-in owner observed by notification housekeeping, not an auth credential. */
    fun observedOwner(): String? = runCatching {
        preferences.getString(OWNER_KEY, null)?.takeIf(::valid)
    }.getOrNull()

    /** Forget prior owners without erasing an order already confirmed for this new account.
     * Commit the marker alongside the pruning, under the notification lock. */
    fun retainOwner(ownerId: String): Boolean {
        if (!valid(ownerId)) return false
        val retained = runCatching {
            val foreign = preferences.all.keys.filterNot {
                it == OWNER_KEY || it.startsWith("$ownerId/")
            }
            if (foreign.isEmpty() && observedOwner() == ownerId) true else preferences.edit().apply {
                foreign.forEach { remove(it) }
                putString(OWNER_KEY, ownerId)
            }.commit()
        }.getOrDefault(false)
        if (!retained) log.w { "Could not persist MLS notification owner/read boundaries" }
        return retained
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
        private const val OWNER_KEY = "notification_owner"
        private val UUID = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
    }
}
