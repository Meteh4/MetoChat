@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.data.local.LocalJson
import com.metoly.metochat.core.model.message.MessageDraft
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.serialization.decodeFromString

class DeliveryTest {

    @Test
    fun deliverySurvivesTheOutboxJsonRoundTrip() {
        val delivery = Delivery(
            draft = MessageDraft.Text("not persisted as an RPC body"),
            committing = true,
        )

        val stored = LocalJson.encodeToString(Delivery.serializer(), delivery)
        val restored = LocalJson.decodeFromString(Delivery.serializer(), stored)

        assertEquals(true, restored.committing)
        assertEquals(delivery.draft, restored.draft)
    }

    @Test
    fun olderOutboxRowsWithoutTheNewFieldRemainReadable() {
        val delivery = Delivery(draft = MessageDraft.Text("old outbox record"))
        val oldJson = LocalJson.encodeToString(Delivery.serializer(), delivery)
        assertFalse(oldJson.contains("replyTo"))
        val restored = LocalJson.decodeFromString(Delivery.serializer(), oldJson)

        assertEquals(delivery.draft, restored.draft)
    }
}
