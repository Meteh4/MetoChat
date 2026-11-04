@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.notification

import com.metoly.metochat.core.network.SupabaseJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNull
import kotlin.time.Instant

class MlsPushConversationPolicyTest {
    private val owner = "11111111-1111-1111-1111-111111111111"
    private val conversation = "22222222-2222-2222-2222-222222222222"

    @Test
    fun groupUsesCurrentMembershipMuteWithoutLoadingAChatListOrItsLegacyPreview() {
        val group = SupabaseJson.decodeFromString<MlsPushConversationRow>(
            """{"id":"$conversation","kind":"group","mls_from_creation":true}""",
        )
        val member = SupabaseJson.decodeFromString<MlsPushMembershipRow>(
            """{"conversation_id":"$conversation","user_id":"$owner","muted_until":"2100-01-01T00:00:00Z"}""",
        )
        assertEquals(MlsPushPolicyDto(true, Instant.parse("2100-01-01T00:00:00Z")),
            resolveMlsPushPolicy(conversation, owner, group, member))
        val direct = group.copy(kind = "direct")
        assertEquals(MlsPushPolicyDto(false, null),
            resolveMlsPushPolicy(conversation, owner, direct, member.copy(mutedUntil = null)))
    }

    @Test
    fun missingOrMismatchedRowsAndLegacyBirthNeverAuthorizeAGroupPreview() {
        val group = MlsPushConversationRow(conversation, "group", true)
        val member = MlsPushMembershipRow(conversation, owner, null)
        assertNull(resolveMlsPushPolicy(conversation, owner, null, member))
        assertNull(resolveMlsPushPolicy(conversation, owner, group, null))
        assertNull(resolveMlsPushPolicy(conversation, owner, group.copy(id = "other"), member))
        assertNull(resolveMlsPushPolicy(conversation, owner, group.copy(mlsFromCreation = false), member))
        assertNull(resolveMlsPushPolicy(conversation, owner, group.copy(kind = "unknown"), member))
        assertNull(resolveMlsPushPolicy(conversation, owner, group, member.copy(userId = "another-owner")))
        assertNull(resolveMlsPushPolicy(conversation, owner, group, member.copy(conversationId = "other")))
        // The server must supply a *current* mute; omitted fields cannot decode as "not muted".
        assertFails {
            SupabaseJson.decodeFromString<MlsPushMembershipRow>(
                """{"conversation_id":"$conversation","user_id":"$owner"}""",
            )
        }
    }
}
