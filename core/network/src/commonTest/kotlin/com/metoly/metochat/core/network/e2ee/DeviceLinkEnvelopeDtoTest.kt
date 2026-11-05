@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import com.metoly.metochat.core.network.SupabaseJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.decodeFromString

class DeviceLinkEnvelopeDtoTest {

    @Test
    fun decodesTheOneUseRelayPostgrestPayload() {
        val dto = SupabaseJson.decodeFromString<DeviceLinkEnvelopeDto>(
            """
            {
              "ciphertext": "AAECAwQFBgcICQoLDA0ODw",
              "nonce": "EBESExQVFhcYGRob",
              "sender_key_id": "0123456789ABCDEF0123456789ABCDEF"
            }
            """.trimIndent(),
        )

        assertEquals("AAECAwQFBgcICQoLDA0ODw", dto.ciphertext)
        assertEquals("EBESExQVFhcYGRob", dto.nonce)
        assertEquals("0123456789ABCDEF0123456789ABCDEF", dto.senderKeyId)
        assertEquals(dto.ciphertext, dto.toDomain().ciphertext)
        assertEquals(dto.nonce, dto.toDomain().nonce)
        assertEquals(dto.senderKeyId, dto.toDomain().senderKeyId)
    }
}
