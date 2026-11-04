@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.push

import androidx.work.Data
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MlsPushEnrichmentWorkerTest {
    private val owner = "11111111-1111-1111-1111-111111111111"
    private val chat = "22222222-2222-2222-2222-222222222222"
    private val message = "33333333-3333-3333-3333-333333333333"
    private val receivedAt = 1_700_000_000_000L

    @Test
    fun groupFollowUpPersistsOnlyIdentifiersAndRestoresASanitizedExactRoute() {
        val forged = PushPayload(mapOf(
            "type" to "mention", "protocol" to "mls", "recipient_id" to owner,
            "conversation_id" to chat, "message_id" to message,
            "delivery_order" to "28", "conversation_kind" to "group",
            "sent_at" to "1699999999000", "badge" to "5",
            "preview" to "do not persist this plaintext", "body" to "provider forgery",
            "title" to "private group title", "sender_name" to "private sender",
            "attachment_path" to "private-media-key", "sticker_id" to "private sticker",
        ))
        val data = requireNotNull(MlsPushEnrichmentWorker.routingData(
            forged.genericMls("MetoChat", "New message"), receivedAt,
        ))
        assertEquals(setOf("owner", "chat", "message", "order", "group", "sent_at",
            "received_at", "badge"), data.keyValueMap.keys)
        val stored = data.keyValueMap.values.joinToString(" ")
        for (privateValue in listOf("do not persist", "provider forgery", "private", "key")) {
            assertFalse(stored.contains(privateValue))
        }
        val restored = requireNotNull(MlsPushEnrichmentWorker.restoredPayload(
            data, receivedAt + 5000, "MetoChat", "New message",
        ))
        assertTrue(restored.isGroup)
        assertEquals(owner, restored.mlsRecipientId)
        assertEquals(chat, restored.conversationId)
        assertEquals(message, restored.messageId)
        assertEquals(28L, restored.deliveryOrder)
        assertEquals(5, restored.badge)
        assertEquals("New message", restored.preview)
        assertNull(restored.attachmentPath)
        assertNull(restored.senderAvatarUrl)
        assertNull(restored.conversationTitle)
    }

    @Test
    fun staleOrMalformedDeferredJobsCannotUseTheNativeOpener() {
        val raw = PushPayload(mapOf(
            "type" to "message", "protocol" to "mls", "recipient_id" to owner,
            "conversation_id" to chat, "message_id" to message, "delivery_order" to "28",
        )).genericMls("MetoChat", "New message")
        val data = requireNotNull(MlsPushEnrichmentWorker.routingData(raw, receivedAt))
        fun restore(value: Data, now: Long = receivedAt + 1000) =
            MlsPushEnrichmentWorker.restoredPayload(value, now, "MetoChat", "New message")
        assertNull(restore(data, receivedAt + 10 * 60 * 1000L + 1))
        assertNull(restore(data, receivedAt - 1))
        assertNull(restore(Data.Builder().build()))
        assertNull(restore(Data.Builder().putAll(data).putString("owner", "another-account").build()))
        assertNull(restore(Data.Builder().putAll(data).putString("chat", "bad/chat").build()))
        assertNull(restore(Data.Builder().putAll(data).putLong("order", 0).build()))
        assertNull(MlsPushEnrichmentWorker.routingData(
            PushPayload(mapOf("type" to "message", "protocol" to "legacy")), receivedAt,
        ))
    }
}
