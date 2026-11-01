@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.push

import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.domain.notification.MlsReadCommitListener
import com.metoly.metochat.core.model.auth.AuthState
import org.koin.mp.KoinPlatform

/** The server has accepted this installation's native-authenticated MLS read boundary. Remove
 * only delivered alerts of this exact account/chat at or below the accepted order. Unlike
 * Android's app-controlled FCM post, iOS may still present a later, already-read APNs alert
 * while the app is suspended: this callback is not a durable notification-service extension. */
internal class IosMlsReadCommitListener : MlsReadCommitListener {
    override fun onReadCommitted(ownerId: String, conversationId: String, deliveryOrder: Long) {
        if (deliveryOrder <= 0 || !MLS_UUID.matches(ownerId) || !MLS_UUID.matches(conversationId)) return
        val current = runCatching {
            (KoinPlatform.getKoinOrNull()?.get<SessionRepository>()?.authState?.value as? AuthState.SignedIn)?.user?.id
        }.getOrNull()
        if (current != ownerId) return
        IosNotificationPanel.conversationRead(conversationId,
            remoteReadOrder = deliveryOrder, remoteRecipientId = ownerId)
    }
}
