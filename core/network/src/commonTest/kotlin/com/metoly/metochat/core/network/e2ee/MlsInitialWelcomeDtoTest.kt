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

class MlsInitialWelcomeDtoTest {
    private val conversation = "11111111-1111-1111-1111-111111111111"
    private val bootstrap = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"
    private val alice = "33333333-3333-3333-3333-333333333333"
    private val bob = "44444444-4444-4444-4444-444444444444"
    private val groupId = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
    private val ref = "BQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQU="

    @Test
    fun publishedAndReceivedRowsDecodeDistinctRecipientFieldsAndTimestamp() {
        val row = """
            {"conversation_id":"$conversation","bootstrap_id":"$bootstrap","sender_id":"$alice",
             "sender_device_id":"alice-phone-01","group_id":"$groupId","epoch":1,
             "membership_revision":5,"wire_version":1,"welcome_wire":"AQIDBA==",
             "roster":[{"user_id":"$alice","revision":2,"device_id":"alice-phone-01",
                        "signature_key":"key-1","credential_identity":"metochat:mls:v1:$alice:alice-phone-01"},
                       {"user_id":"$bob","revision":1,"device_id":"bob-phone-01",
                        "signature_key":"key-2","credential_identity":"metochat:mls:v1:$bob:bob-phone-01"}],
             "recipients":[{"user_id":"$bob","device_id":"bob-phone-01","package_ref":"$ref"}],
             "created_at":"2026-12-04T12:00:00.123456+00:00"}
        """.trimIndent()
        val published = SupabaseJson.decodeFromString<MlsInitialWelcomeDto>(row)
        val received = SupabaseJson.decodeFromString<MlsReceivedWelcomeDto>(
            row.dropLast(1) + ",\"package_ref\":\"$ref\",\"acknowledged_at\":null}",
        )
        assertEquals(Instant.parse("2026-12-04T12:00:00.123456Z"), published.createdAt)
        assertEquals(published.createdAt, received.createdAt)
        assertEquals(groupId, received.groupId)
        assertEquals(ref, received.packageRef)
        assertEquals(ref, published.recipients.single().packageRef)
        assertNull(received.acknowledgedAt)
        assertEquals("alice-phone-01", received.roster.first().deviceId)
        assertEquals(2L, received.roster.first().revision)
        assertEquals(Instant.parse("2026-12-04T12:01:00Z"), SupabaseJson.decodeFromString<MlsReceivedWelcomeDto>(
            row.dropLast(1) + ",\"package_ref\":\"$ref\",\"acknowledged_at\":\"2026-12-04T12:01:00+00:00\"}",
        ).acknowledgedAt)
    }

    @Test
    fun preparedWelcomeSerializesExactRpcFieldNamesWithoutContent() {
        val prepared = MlsPreparedWelcomeDto(
            conversationId = conversation,
            bootstrapId = bootstrap,
            senderDeviceId = "alice-phone-01",
            groupId = groupId,
            membershipRevision = 5,
            roster = listOf(MlsWireRecipientDto(alice, 2, "alice-phone-01", "key-1", "credential")),
            recipients = listOf(MlsWelcomeRecipientDto(bob, "bob-phone-01", ref)),
            welcomeWire = "AQIDBA==",
        )
        val encoded = SupabaseJson.encodeToJsonElement(MlsPreparedWelcomeDto.serializer(), prepared).jsonObject
        assertEquals(bootstrap, encoded.getValue("bootstrap_id").jsonPrimitive.content)
        assertEquals("AQIDBA==", encoded.getValue("welcome_wire").jsonPrimitive.content)
        assertEquals("bob-phone-01", encoded.getValue("recipients").toString().let {
            SupabaseJson.decodeFromString<List<MlsWelcomeRecipientDto>>(it).single().deviceId
        })
        assertEquals(false, encoded.containsKey("content"))
        assertEquals(prepared, SupabaseJson.decodeFromString<MlsPreparedWelcomeDto>(encoded.toString()))
    }
}
