@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.data.local.LocalJson
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageDraft
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class DeliveryTest {

    @Test
    fun groupCiphertextAndEpochSurviveTheOutboxJsonRoundTrip() {
        val sealed = MessageContent.Encrypted(
            ciphertext = "opaque-ciphertext",
            nonce = "random-nonce",
            senderKeyId = "sender-key",
            signature = "group-signature",
            groupEpoch = 7L,
        )
        val delivery = Delivery(
            draft = MessageDraft.Text("not persisted as an RPC body"),
            committing = true,
            sealedContent = sealed,
            sealedGroupIntent = true,
        )

        val stored = LocalJson.encodeToString(Delivery.serializer(), delivery)
        val restored = LocalJson.decodeFromString(Delivery.serializer(), stored)
        assertEquals(sealed, restored.sealedContent)
        assertEquals(true, restored.sealedGroupIntent)
    }

    @Test
    fun olderOutboxRowsWithoutTheNewFieldRemainReadable() {
        val delivery = Delivery(draft = MessageDraft.Text("old outbox record"))
        val oldJson = LocalJson.encodeToString(Delivery.serializer(), delivery)
        assertFalse(oldJson.contains("sealedGroupIntent"))
        val restored = LocalJson.decodeFromString(Delivery.serializer(), oldJson)

        assertNull(restored.sealedContent)
        assertEquals(false, restored.sealedGroupIntent)
        assertEquals(delivery.draft, restored.draft)
    }
}
