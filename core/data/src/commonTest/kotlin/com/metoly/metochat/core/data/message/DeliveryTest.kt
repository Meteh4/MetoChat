@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.data.local.LocalJson
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageDraft
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.decodeFromString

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
    fun exactMlsMessageAndEpochSurviveTheOutboxJsonRoundTrip() {
        val groupId = byteArrayOf(1, 2, 3)
        val serializedMessage = byteArrayOf(4, 5, 6)
        val authenticatedData = byteArrayOf(7, 8)
        val serializedGroupState = byteArrayOf(9, 10, 11)
        val delivery = Delivery(
            draft = MessageDraft.Text("opaque MLS payload"),
            mlsEnvelope = MlsOutboxEnvelope(
                groupId,
                12L,
                serializedMessage,
                authenticatedData,
                "opaque-transport",
                "client-delivery",
                ByteArray(32) { 7 },
                serializedGroupState,
            ),
        )
        groupId[0] = 99
        serializedMessage[0] = 99
        authenticatedData[0] = 99
        serializedGroupState[0] = 99

        val encoded = LocalJson.encodeToString(Delivery.serializer(), delivery)
        assertTrue(encoded.contains("groupId"))
        assertTrue(encoded.contains("serializedMessage"))
        val restored = LocalJson.decodeFromString<Delivery>(encoded)
        val envelope = restored.mlsEnvelope
        assertEquals(12L, envelope?.epoch)
        assertEquals("opaque-transport", envelope?.transport)
        assertTrue(
            envelope?.matches(
                byteArrayOf(1, 2, 3),
                12L,
                byteArrayOf(4, 5, 6),
                byteArrayOf(7, 8),
                expectedTransport = "opaque-transport",
                expectedSerializedGroupState = byteArrayOf(9, 10, 11),
            ) == true,
        )
    }

    @Test
    fun olderOutboxRowsWithoutTheNewFieldRemainReadable() {
        val delivery = Delivery(draft = MessageDraft.Text("old outbox record"))
        val oldJson = LocalJson.encodeToString(Delivery.serializer(), delivery)
        assertFalse(oldJson.contains("sealedGroupIntent"))
        assertFalse(oldJson.contains("mlsEnvelope"))
        val restored = LocalJson.decodeFromString(Delivery.serializer(), oldJson)

        assertNull(restored.sealedContent)
        assertNull(restored.mlsEnvelope)
        assertEquals(false, restored.sealedGroupIntent)
        assertEquals(delivery.draft, restored.draft)
    }
}
