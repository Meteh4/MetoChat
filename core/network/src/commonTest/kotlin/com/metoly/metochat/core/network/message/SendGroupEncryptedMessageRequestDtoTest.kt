@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.message

import com.metoly.metochat.core.network.SupabaseJson
import com.metoly.metochat.core.network.message.dto.MessageDto
import com.metoly.metochat.core.network.message.dto.SendGroupEncryptedMessageRequestDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SendGroupEncryptedMessageRequestDtoTest {
    @Test
    fun requestFieldsMatchTheRpcAndMessageRowsCarryTheAuthentication() {
        // The request DTO is a carrier, not the wire. `SupabaseMessageRemoteDataSource` builds the RPC body by
        // hand — `put("p_kind", request.kind)`, `put("p_signature", request.signature)` — so the DTO's own
        // serializer is never encoded on this path, and asserting `encodeToJsonElement(dto).getValue("kind")`
        // tested an encoder property instead of a contract: `SupabaseJson` omits a property left at its Kotlin
        // default, which is why the row had no `kind` key and `:core:network:allTests` came back red on jvm, the
        // Android host target and iosSimulatorArm64 alike (2026-11-16). The defaults stay, because they are what
        // makes *decoding* a server row tolerant — `coerceInputValues` and the `MessageDto` defaults below.
        //
        // The claim that request keys match the RPC is real and it is checked, just not here:
        // `tools/verify-rpc-parameter-contract.py` compares every `put("p_…")` in `core/network` against the
        // parameters the winning migration declares for that function, in both directions, for every call site.
        //
        // What this file does keep is the half that only Kotlin can state: a sealed row must carry the
        // authentication fields the client signed with, and a plaintext row must not invent them.
        // The carrier's own defaults are what the hand-built body forwards, so the value a caller that omits
        // `kind` ends up sending is asserted here — and `p_kind public.message_kind default 'text'` in
        // `send_group_encrypted_message` is the other half of that agreement, which the gate keeps pinned.
        val request = SendGroupEncryptedMessageRequestDto(
            ciphertext = "cipher",
            nonce = "nonce",
            senderKeyId = "key",
            signature = "signature",
            epoch = 9,
        )
        assertEquals("signature", request.signature)
        assertEquals(9L, request.epoch)
        assertEquals("text", request.kind)
        assertNull(request.replyToId)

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
