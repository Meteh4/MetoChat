@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import com.metoly.metochat.core.network.SupabaseJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

class GroupKeyDeliveryDtoTest {
    @Test
    fun rpcFieldsMatchTheMigrationAndMissingKeysRemainVisible() {
        val item = GroupKeyDeliveryWriteDto("recipient", "cipher", "nonce", "sender-key")
        val json = SupabaseJson.encodeToJsonElement(ListSerializer(GroupKeyDeliveryWriteDto.serializer()), listOf(item))
        val row = json.jsonArray.single().jsonObject
        assertEquals("recipient", row.getValue("recipient_id").jsonPrimitive.content)
        assertEquals("sender-key", row.getValue("sender_key_id").jsonPrimitive.content)
        val snapshot = SupabaseJson.decodeFromString(GroupKeySnapshotMemberDto.serializer(), """{"epoch":3,"member_id":"recipient","public_key":null}""")
        assertEquals(GroupKeySnapshotMemberDto(3, "recipient", null), snapshot)
    }
}
