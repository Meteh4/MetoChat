@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.message

import com.metoly.metochat.core.network.SupabaseJson
import com.metoly.metochat.core.network.message.dto.MessageDto
import com.metoly.metochat.core.network.message.dto.SendGroupEncryptedMessageRequestDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class SendGroupEncryptedMessageRequestDtoTest {
    @Test
    fun requestFieldsMatchTheRpcAndMessageRowsCarryTheAuthentication() {
        val row = SupabaseJson.encodeToJsonElement(
            SendGroupEncryptedMessageRequestDto(
                ciphertext = "cipher",
                nonce = "nonce",
                senderKeyId = "key",
                signature = "signature",
                epoch = 9,
            ),
        ).jsonObject
        assertEquals("signature", row.getValue("signature").jsonPrimitive.content)
        assertEquals("9", row.getValue("epoch").jsonPrimitive.content)
        assertEquals("text", row.getValue("kind").jsonPrimitive.content)

        val message = SupabaseJson.decodeFromString(
            MessageDto.serializer(),
            """{"id":"m","conversation_id":"c","sender_id":"s","client_id":"cl","created_at":"2026-10-30T10:00:00Z",""" +
                """"ciphertext":"cipher","nonce":"nonce","sender_key_id":"key","is_encrypted":true,""" +
                """"signature":"signature","group_epoch":9}""",
        )
        assertEquals("signature", message.signature)
        assertEquals(9, message.groupEpoch)

        val plaintext = SupabaseJson.decodeFromString(
            MessageDto.serializer(),
            """{"id":"m","conversation_id":"c","sender_id":"s","client_id":"cl","created_at":"2026-10-30T10:00:00Z","body":"hi"}""",
        )
        assertNull(plaintext.signature)
        assertNull(plaintext.groupEpoch)
    }
}
