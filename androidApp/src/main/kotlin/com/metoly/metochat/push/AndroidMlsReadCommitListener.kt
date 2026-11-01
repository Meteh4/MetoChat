@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.push

import android.content.Context
import com.metoly.metochat.core.data.notification.AndroidPushSession
import com.metoly.metochat.core.domain.notification.MlsReadCommitListener

/** A local read acknowledged by Supabase has the same monotonic MLS boundary as a silent read
 * push from another device. Reuse its owner-scoped, no-backup tombstone and order-aware dismissal
 * so a delayed FCM delivery cannot resurrect this device's already-read alert after restart.
 * Never take an order from the notification or an unconfirmed Room pending receipt. */
internal class AndroidMlsReadCommitListener(context: Context) : MlsReadCommitListener {
    private val app = context.applicationContext

    override fun onReadCommitted(ownerId: String, conversationId: String, deliveryOrder: Long) {
        if (deliveryOrder <= 0 || AndroidPushSession.currentOwnerIdOrNull() != ownerId) return
        AppNotifications.conversationRead(app, conversationId, isMls = true,
            readOrder = deliveryOrder, mlsOwnerId = ownerId)
    }
}
