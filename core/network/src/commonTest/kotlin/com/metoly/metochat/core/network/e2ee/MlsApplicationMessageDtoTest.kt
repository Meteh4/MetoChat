@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import com.metoly.metochat.core.network.SupabaseJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class MlsApplicationMessageDtoTest {
    @Test
    fun postgrestMessagesKeepAllWireAndRosterFieldsWithTypedTimestamp() {
        val payload = """
            [{"id":"bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb",
              "conversation_id":"11111111-1111-1111-1111-111111111111",
              "sender_id":"33333333-3333-3333-3333-333333333333",
              "sender_device_id":"alice-phone-01",
              "client_id":"aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
              "group_id":"BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ=",
              "epoch":2,"membership_revision":5,"wire_version":1,"wire":"AQIDBA==",
              "sender_was_group_admin":true,
              "roster":[
                {"user_id":"33333333-3333-3333-3333-333333333333","revision":3,
                 "device_id":"alice-phone-01","signature_key":"key-1",
                 "credential_identity":"metochat:mls:v1:33333333-3333-3333-3333-333333333333:alice-phone-01"},
                {"user_id":"44444444-4444-4444-4444-444444444444","revision":4,
                 "device_id":null,"signature_key":null,"credential_identity":null}
              ],"created_at":"2026-12-03T12:00:00.123456+00:00","delivery_order":42}]
        """.trimIndent()
        val message = SupabaseJson.decodeFromString<List<MlsApplicationMessageDto>>(payload).single()

        assertEquals(Instant.parse("2026-12-03T12:00:00.123456Z"), message.createdAt)
        assertEquals(42L, message.deliveryOrder)
        assertEquals(true, message.senderWasGroupAdmin)
        assertEquals(false, SupabaseJson.decodeFromString<List<MlsApplicationMessageDto>>(
            payload.replace("\"sender_was_group_admin\":true,", ""),
        ).single().senderWasGroupAdmin, "an old or incomplete relay row cannot grant admin authority")
        assertEquals("AQIDBA==", message.wire)
        assertEquals(2, message.roster.size)
        assertNull(message.roster[1].signatureKey)
        assertNull(message.roster[1].deviceId)
        assertEquals(4L, message.roster[1].revision)
        assertEquals(5, message.membershipRevision)
    }

    @Test
    fun outboundRosterUsesExactServerFieldNamesAndStateDoesNotImplyTrust() {
        val prepared = MlsPreparedWireDto(
            conversationId = "11111111-1111-1111-1111-111111111111",
            clientId = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
            senderDeviceId = "alice-phone-01",
            groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ=",
            epoch = 2,
            membershipRevision = 5,
            wireVersion = 1,
            roster = listOf(MlsWireRecipientDto(
                userId = "33333333-3333-3333-3333-333333333333",
                revision = 3,
                deviceId = "alice-phone-01",
                signatureKey = "key-1",
                credentialIdentity = "metochat:mls:v1:33333333-3333-3333-3333-333333333333:alice-phone-01",
            )),
            wire = "AQIDBA==",
        )
        val encoded = SupabaseJson.encodeToJsonElement(MlsPreparedWireDto.serializer(), prepared).jsonObject
        assertEquals(prepared.conversationId, encoded.getValue("conversation_id").jsonPrimitive.content)
        assertEquals(prepared.clientId, encoded.getValue("client_id").jsonPrimitive.content)
        assertEquals(1, encoded.getValue("wire_version").jsonPrimitive.content.toInt())
        val decoded = SupabaseJson.decodeFromString<MlsPreparedWireDto>(encoded.toString())
        assertEquals(prepared, decoded)
        val state = SupabaseJson.decodeFromString<MlsConversationStateDto>(
            """{"enabled":false,"group_id":"group","epoch":2,"membership_revision":5}""",
        )
        assertEquals(false, state.enabled)
    }
}
