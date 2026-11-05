@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import com.metoly.metochat.core.network.SupabaseJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.time.Instant
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class MlsEpochCommitDtoTest {
    private val conversation = "11111111-1111-1111-1111-111111111111"
    private val sender = "22222222-2222-2222-2222-222222222222"
    private val instant = Instant.parse("2026-12-18T12:00:00Z")
    private val member = MlsWireRecipientDto(sender, 1, "alice-phone-01", "signature", "credential")

    @Test
    fun preparedCommitUsesExactPostgrestParameterNamesAndKeepsWelcomeTargetSpecific() {
        val prepared = MlsPreparedEpochCommitDto(
            conversationId = conversation,
            commitId = "33333333-3333-3333-3333-333333333333",
            senderDeviceId = "alice-phone-01",
            fromEpoch = 1,
            groupId = "group",
            membershipRevision = 2,
            roster = listOf(member),
            commitWire = "opaque-commit",
            welcomeRecipients = listOf(MlsWelcomeRecipientDto(sender, "alice-tablet-02", "reference")),
            welcomeWire = "opaque-welcome",
        )
        val row = SupabaseJson.encodeToJsonElement(MlsPreparedEpochCommitDto.serializer(), prepared).jsonObject
        assertEquals("opaque-commit", row.getValue("commit_wire").jsonPrimitive.content)
        assertEquals("opaque-welcome", row.getValue("welcome_wire").jsonPrimitive.content)
        assertEquals("reference", row.getValue("welcome_recipients").jsonArray.single()
            .jsonObject.getValue("package_ref").jsonPrimitive.content)
        assertEquals("1", row.getValue("from_epoch").jsonPrimitive.content)
    }

    @Test
    fun decodesTargetOnlyWelcomeAndOrderedApplicationCommitFeed() {
        val welcome = SupabaseJson.decodeFromString<MlsEpochWelcomeDto>("""
            {"conversation_id":"$conversation","commit_id":"33333333-3333-3333-3333-333333333333",
             "sender_id":"$sender","sender_device_id":"alice-phone-01","group_id":"group",
             "from_epoch":1,"to_epoch":2,"from_membership_revision":1,"to_membership_revision":2,
             "from_roster":[],"to_roster":[],"welcome_wire":"sealed","wire_version":1,
             "package_ref":"own-package","delivery_order":55,
             "created_at":"2026-12-18T12:00:00Z","acknowledged_at":null}
        """.trimIndent())
        assertEquals("own-package", welcome.packageRef)
        assertEquals(55L, welcome.deliveryOrder)
        assertNull(welcome.acknowledgedAt)

        val feed = SupabaseJson.decodeFromString<List<MlsEpochEventDto>>("""
            [{"event_type":"commit","delivery_order":55,"application_message":null,
              "epoch_commit":{"conversation_id":"$conversation",
                "commit_id":"33333333-3333-3333-3333-333333333333",
                "sender_id":"$sender","sender_device_id":"alice-phone-01",
                "group_id":"group","from_epoch":1,"to_epoch":2,
                "from_membership_revision":1,"to_membership_revision":2,
                "from_roster":[{"user_id":"$sender","revision":1,"device_id":"alice-phone-01",
                  "signature_key":"signature","credential_identity":"credential"}],
                "to_roster":[{"user_id":"$sender","revision":1,"device_id":"alice-phone-01",
                  "signature_key":"signature","credential_identity":"credential"}],
                "commit_wire":"opaque-commit","wire_version":1,"delivery_order":55,
                "created_at":"2026-12-18T12:00:00Z"}}]
        """.trimIndent())
        assertEquals(2L, validateMlsEpochEventPage(feed, conversation, 54, 50).single().epochCommit?.toEpoch)
        assertEquals(instant, feed.single().epochCommit?.createdAt)
        assertNull(feed.single().applicationMessage)
    }

    @Test
    fun pendingInboxIsRoutingOnlyAndRejectsNonDecreasingOrOversizedPages() {
        val rows = SupabaseJson.decodeFromString<List<MlsPendingCommitInboxDto>>("""
            [{"conversation_id":"$conversation","commit_id":"33333333-3333-3333-3333-333333333333",
              "created_at":"2026-12-18T12:00:00Z","delivery_order":55},
             {"conversation_id":"$conversation","commit_id":"22222222-2222-2222-2222-222222222222",
              "created_at":"2026-12-18T12:00:00Z","delivery_order":56}]
        """.trimIndent())
        assertEquals(listOf(55L, 56L), rows.map { it.deliveryOrder })
        assertEquals(listOf("conversation_id", "commit_id", "created_at", "delivery_order"),
            SupabaseJson.encodeToJsonElement(MlsPendingCommitInboxDto.serializer(), rows[0])
                .jsonObject.keys.toList())
        assertEquals(rows, validateMlsPendingCommitPage(rows, null, null, 2))
        for (bad in listOf(
            rows.reversed(), listOf(rows[0], rows[0]),
            listOf(rows[0].copy(deliveryOrder = 0)),
            listOf(rows[0].copy(conversationId = "")),
        )) assertFailsWith<IllegalArgumentException> {
            validateMlsPendingCommitPage(bad, null, null, 2)
        }
        assertFailsWith<IllegalArgumentException> {
            validateMlsPendingCommitPage(rows, null, null, 1)
        }
        assertFailsWith<IllegalArgumentException> {
            validateMlsPendingCommitPage(rows.take(1), instant, rows[0].commitId, 2)
        }
        assertFailsWith<IllegalArgumentException> {
            validateMlsPendingCommitPage(rows.take(1), instant, null, 2)
        }
    }

    @Test
    fun acknowledgedTargetActivationInboxIsMetadataOnlyAndStrictlyKeysetOrdered() {
        val rows = SupabaseJson.decodeFromString<List<MlsAckedTargetActivationHintDto>>("""
            [{"conversation_id":"$conversation","commit_id":"33333333-3333-3333-3333-333333333333",
              "created_at":"2026-12-18T12:00:00Z"},
             {"conversation_id":"$conversation","commit_id":"22222222-2222-2222-2222-222222222222",
              "created_at":"2026-12-18T12:00:00Z"}]
        """.trimIndent())
        assertEquals(listOf("conversation_id", "commit_id", "created_at"),
            SupabaseJson.encodeToJsonElement(MlsAckedTargetActivationHintDto.serializer(), rows[0])
                .jsonObject.keys.toList())
        assertEquals(rows, validateMlsAckedTargetActivationPage(rows, null, null, 2))
        for (bad in listOf(rows.reversed(), listOf(rows[0], rows[0]),
            listOf(rows[0].copy(conversationId = "")), listOf(rows[0].copy(commitId = ""))
        )) assertFailsWith<IllegalArgumentException> {
            validateMlsAckedTargetActivationPage(bad, null, null, 2)
        }
        assertFailsWith<IllegalArgumentException> {
            validateMlsAckedTargetActivationPage(rows, null, null, 1)
        }
        assertFailsWith<IllegalArgumentException> {
            validateMlsAckedTargetActivationPage(rows.take(1), instant, rows[0].commitId, 2)
        }
    }

    @Test
    fun rejectsForgedMixedRepeatedSkippedAndCrossConversationTuplesBeforeNativeProcessing() {
        val commit = MlsEpochCommitEventDto(
            conversationId = conversation, commitId = "33333333-3333-3333-3333-333333333333",
            senderId = sender, senderDeviceId = "alice-phone-01", groupId = "group",
            fromEpoch = 1, toEpoch = 2, fromMembershipRevision = 1, toMembershipRevision = 2,
            fromRoster = listOf(member), toRoster = listOf(member), commitWire = "wire",
            wireVersion = 1, deliveryOrder = 55, createdAt = instant,
        )
        val item = MlsEpochEventDto("commit", 55, epochCommit = commit)
        assertEquals(listOf(item), validateMlsEpochEventPage(listOf(item), conversation, 54, 50))
        for (bad in listOf(
            item.copy(deliveryOrder = 54),
            item.copy(deliveryOrder = 56),
            item.copy(eventType = "unknown"),
            item.copy(epochCommit = null),
            item.copy(epochCommit = commit.copy(toEpoch = 3)),
            item.copy(epochCommit = commit.copy(fromEpoch = Long.MAX_VALUE, toEpoch = Long.MIN_VALUE)),
            item.copy(epochCommit = commit.copy(wireVersion = 2)),
            item.copy(epochCommit = commit.copy(conversationId = sender)),
        )) {
            assertFailsWith<IllegalArgumentException> {
                validateMlsEpochEventPage(listOf(bad), conversation, 54, 50)
            }
        }
        assertFailsWith<IllegalArgumentException> {
            validateMlsEpochEventPage(listOf(item, item), conversation, 54, 50)
        }
        assertFailsWith<IllegalArgumentException> {
            validateMlsEpochEventPage(listOf(item), conversation, 54, 0)
        }
        // Sequence gaps are normal; only the strict > relation and inner/outer order equality
        // matter. A missing intervening event is detected by the native state, NOT by +1.
        assertEquals(listOf(item), validateMlsEpochEventPage(listOf(item), conversation, 1, 50))
    }
}
