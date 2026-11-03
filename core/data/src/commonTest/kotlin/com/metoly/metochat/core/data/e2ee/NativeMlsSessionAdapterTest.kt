@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.model.message.ComposerDraft
import com.metoly.metochat.core.network.e2ee.MlsApplicationMessageDto
import com.metoly.metochat.core.network.e2ee.MlsConversationStateDto
import com.metoly.metochat.core.network.e2ee.MlsEpochCommitEventDto
import com.metoly.metochat.core.network.e2ee.MlsWireRecipientDto
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

internal class NativeMlsSessionAdapterTest {
    private val alice = "33333333-3333-3333-3333-333333333333"
    private val bob = "44444444-4444-4444-4444-444444444444"
    private val conversation = "11111111-1111-1111-1111-111111111111"
    private val client = "22222222-2222-2222-2222-222222222222"
    private val message = "55555555-5555-5555-5555-555555555555"
    private val groupId = Base64.Default.encode(ByteArray(32) { 7 })
    private val roster = listOf(
        recipient(alice, "alice-phone-01", 3, 1),
        recipient(bob, "bob-phone-01", 4, 2),
        recipient(bob, "bob-tablet-02", 4, 3),
    )
    private val owner = object : LocalDataOwner {
        override val userId = MutableStateFlow<String?>(alice)
    }

    private fun recipient(userId: String, deviceId: String, revision: Long, key: Byte): MlsWireRecipientDto =
        MlsWireRecipientDto(userId, revision, deviceId,
            Base64.Default.encode(ByteArray(32) { key }), "metochat:mls:v1:$userId:$deviceId")

    private class Bridge : NativeMlsSessionBridge {
        val observations = mutableListOf<Pair<String, List<MlsPinnedDevice>>>()
        val requests = mutableListOf<JsonElement>()
        var nextObservation = MlsDirectoryObservation.FirstObservedUnverified
        var stagedSender: String? = null
        var overrideStagedAdmin: Boolean? = null
        var draft: String? = null
        var prepared: JsonElement = JsonNull
        var starred = false
        var hidden = false
        var hasCompleteOrder = true
        var snapshotOverride: JsonElement? = null
        val groupTitleIntents = mutableListOf<JsonElement>()
        var indexedTitle: JsonElement = JsonNull
        var titleAcknowledged = false
        val checkedDevices = mutableSetOf<String>()
        val bobCode = "54321 ".repeat(8).trim()
        val tabletCode = "67890 ".repeat(8).trim()
        private fun device(user: String, id: String, code: String, isCurrent: Boolean) = buildJsonObject {
            put("user_id", user)
            put("device_id", id)
            put("comparison_code", code)
            put("independently_checked", !isCurrent && id in checkedDevices)
            put("is_current_installation", isCurrent)
        }
        fun opened(): JsonElement = buildJsonObject {
            put("message_id", "55555555-5555-5555-5555-555555555555")
            put("conversation_id", "11111111-1111-1111-1111-111111111111")
            put("client_id", "22222222-2222-2222-2222-222222222222")
            put("sender_id", "44444444-4444-4444-4444-444444444444")
            put("sender_device_id", "bob-phone-01")
            put("group_id", Base64.Default.encode(ByteArray(32) { 7 }))
            put("epoch", 1)
            put("created_at_us", 1_700_000_000_000_000L)
            put("delivery_order", 7)
            put("content", Base64.Default.encode(byteArrayOf(2, 123, 125)))
            put("is_starred", starred)
            put("is_hidden", hidden)
        }
        override suspend fun signatureKey(ownerId: String, deviceId: String): ByteArray = ByteArray(32) { 1 }
        override suspend fun observeDirectory(
            ownerId: String, userId: String, revision: Long, devices: List<MlsPinnedDevice>,
        ): MlsDirectoryObservation {
            observations += userId to devices
            return nextObservation
        }
        override suspend fun unpublishedPackages(
            ownerId: String, deviceId: String, now: Instant,
        ): List<MlsLocallyPreparedPackage> = emptyList()
        override suspend fun generatePackages(
            ownerId: String, deviceId: String, count: Int, now: Instant, expiresAt: Instant,
        ) = Unit
        override suspend fun markPublished(
            ownerId: String, deviceId: String, references: List<ByteArray>,
        ): Boolean = true
        override suspend fun execute(ownerId: String, request: ByteArray): ByteArray {
            val command = Json.parseToJsonElement(request.decodeToString()).jsonObject
            requests += command
            val result = when (command["operation"]?.jsonPrimitive?.content) {
                "verify_directory" -> buildJsonObject {
                    put("matches_first_observed", true)
                    put("independently_verified", false)
                }
                "own_device_code" -> device(ownerId, "alice-phone-01", "12345 ".repeat(8).trim(), true)
                "group_device_codes" -> buildJsonArray {
                    add(device(ownerId, "alice-phone-01", "12345 ".repeat(8).trim(), true))
                    add(device("44444444-4444-4444-4444-444444444444", "bob-phone-01", bobCode, false))
                    add(device("44444444-4444-4444-4444-444444444444", "bob-tablet-02", tabletCode, false))
                }
                "local_comparison_snapshot" -> snapshotOverride ?: buildJsonObject {
                    val bob = "44444444-4444-4444-4444-444444444444"
                    fun entry(user: String, device: String, revision: Int, key: Byte) = buildJsonObject {
                        put("user_id", user)
                        put("device_id", device)
                        put("revision", revision)
                        put("signature_key", Base64.Default.encode(ByteArray(32) { key }))
                        put("credential_identity", "metochat:mls:v1:$user:$device")
                    }
                    put("group_id", Base64.Default.encode(ByteArray(32) { 7 }))
                    put("epoch", 1)
                    put("membership_revision", 1)
                    put("own_device_id", "alice-phone-01")
                    put("roster", buildJsonArray {
                        add(entry(ownerId, "alice-phone-01", 3, 1))
                        add(entry(bob, "bob-phone-01", 4, 2))
                        add(entry(bob, "bob-tablet-02", 4, 3))
                    })
                    put("checked", buildJsonArray {
                        add(JsonPrimitive(false))
                        add(JsonPrimitive("bob-phone-01" in checkedDevices))
                        add(JsonPrimitive("bob-tablet-02" in checkedDevices))
                    })
                }
                "compare_group_device_code" -> buildJsonObject {
                    val id = command.getValue("device_id").jsonPrimitive.content
                    val expected = if (id == "bob-phone-01") bobCode else tabletCode
                    val matched = command.getValue("code").jsonPrimitive.content.filter(Char::isDigit) ==
                        expected.filter(Char::isDigit)
                    if (matched) checkedDevices += id else checkedDevices -= id
                    put("matched", matched)
                }
                "revoke_group_device_code" -> JsonPrimitive(true).also {
                    checkedDevices -= command.getValue("device_id").jsonPrimitive.content
                }
                "has_group" -> JsonPrimitive(true)
                "reserve_group_title" -> groupTitleIntents.firstOrNull { existing ->
                    val saved = existing.jsonObject
                    saved.getValue("title") == command.getValue("title") &&
                        saved.getValue("member_ids") == command.getValue("member_ids")
                } ?: buildJsonObject {
                    put("conversation_id", command.getValue("conversation_id"))
                    put("client_id", command.getValue("client_id"))
                    put("title", command.getValue("title"))
                    put("member_ids", command.getValue("member_ids"))
                }.also { groupTitleIntents += it }
                "pending_group_title" -> groupTitleIntents.firstOrNull() ?: JsonNull
                "pending_group_titles" -> buildJsonArray { groupTitleIntents.forEach { add(it) } }
                "renew_rejected_group_title" -> {
                    val index = groupTitleIntents.indexOfFirst {
                        it.jsonObject.getValue("conversation_id") == command.getValue("conversation_id")
                    }
                    val old = groupTitleIntents[index].jsonObject
                    check(old.getValue("client_id") == command.getValue("rejected_client_id"))
                    buildJsonObject {
                        old.forEach { (name, value) -> put(name, value) }
                        put("client_id", command.getValue("new_client_id"))
                    }.also { groupTitleIntents[index] = it }
                }
                "complete_group_title" -> {
                    val index = groupTitleIntents.indexOfFirst {
                        it.jsonObject.getValue("conversation_id") == command.getValue("conversation_id")
                    }
                    JsonPrimitive(titleAcknowledged && index >= 0).also {
                        if (titleAcknowledged && index >= 0) groupTitleIntents.removeAt(index)
                    }
                }
                "prepare_rotation" -> buildJsonObject {
                    put("ownerId", ownerId)
                    put("prepared", buildJsonObject {
                        put("conversation_id", command.getValue("conversation_id"))
                        put("commit_id", command.getValue("commit_id"))
                        put("sender_device_id", "alice-phone-01")
                        put("group_id", command.getValue("group_id"))
                        put("from_epoch", command.getValue("from_epoch"))
                        put("membership_revision", command.getValue("membership_revision"))
                        put("roster", buildJsonArray { })
                        put("commit_wire", Base64.Default.encode(ByteArray(32) { 8 }))
                        put("welcome_recipients", buildJsonArray { })
                        put("welcome_wire", JsonNull)
                        put("wire_version", 1)
                    })
                }
                "apply_rotation" -> buildJsonObject { put("applied", true) }
                "unacked_rotations", "pending_rotations" -> buildJsonArray { }
                "mark_rotation_acknowledged", "mark_rotation_activated" -> JsonPrimitive(true)
                "set_starred" -> JsonPrimitive(true).also {
                    starred = command.getValue("starred").jsonPrimitive.content == "true"
                }
                "starred", "starred_page" -> buildJsonArray {
                    val cursorTime = command["before_created_at_us"]?.let { if (it == JsonNull) null else it.jsonPrimitive.content.toLong() }
                    val cursorId = command["before_message_id"]?.let { if (it == JsonNull) null else it.jsonPrimitive.content }
                    if (starred && !hidden && (cursorTime == null ||
                            cursorTime > 1_700_000_000_000_000L ||
                            cursorTime == 1_700_000_000_000_000L &&
                                (cursorId == null || "55555555-5555-5555-5555-555555555555" < cursorId)
                        )) add(opened())
                }
                "history" -> buildJsonArray { if (!hidden) add(opened()) }
                "has_complete_order" -> JsonPrimitive(hasCompleteOrder)
                "history_by_order" -> buildJsonArray {
                    val before = command["before_order"]?.let {
                        if (it == JsonNull) null else it.jsonPrimitive.content.toLong()
                    }
                    if (!hidden && (before == null || before > 7)) add(opened())
                }
                "acknowledge" -> JsonPrimitive(true)
                "history_record" -> opened()
                "indexed_group_title" -> indexedTitle
                "hide_for_me" -> JsonPrimitive(true).also {
                    hidden = true
                    starred = false
                }
                "read_draft" -> draft?.let(::JsonPrimitive) ?: JsonNull
                "save_draft" -> JsonPrimitive(true).also { draft = command["content"]?.jsonPrimitive?.content }
                "clear_draft" -> JsonPrimitive(true).also { draft = null }
                "prepare_content" -> buildJsonObject {
                    put("ownerId", ownerId)
                    put("prepared", buildJsonObject {
                        put("conversation_id", command.getValue("conversation_id"))
                        put("client_id", command.getValue("client_id"))
                        put("sender_device_id", "alice-phone-01")
                        put("group_id", command.getValue("group_id"))
                        put("epoch", command.getValue("epoch"))
                        put("membership_revision", command.getValue("membership_revision"))
                        put("wire_version", 1)
                        put("roster", command.getValue("roster"))
                        put("wire", Base64.Default.encode(byteArrayOf(4, 5, 6)))
                    })
                }
                "prepared_for_content", "load_content" -> prepared
                "stage", "complete" -> {
                    val row = command.getValue("row").jsonObject
                    buildJsonObject {
                        put("message_id", row.getValue("id"))
                        put("conversation_id", row.getValue("conversation_id"))
                        put("client_id", row.getValue("client_id"))
                        put("sender_id", stagedSender?.let(::JsonPrimitive) ?: row.getValue("sender_id"))
                        put("sender_device_id", row.getValue("sender_device_id"))
                        put("group_id", row.getValue("group_id"))
                        put("epoch", row.getValue("epoch"))
                        put("created_at_us", row.getValue("created_at_us"))
                        put("delivery_order", row.getValue("delivery_order"))
                        put("sender_was_group_admin", overrideStagedAdmin?.let { JsonPrimitive(it) }
                            ?: row.getValue("sender_was_group_admin"))
                        put("content", Base64.Default.encode(byteArrayOf(2, 123, 125)))
                    }
                }
                else -> error("Unexpected fake operation")
            }
            return result.toString().encodeToByteArray()
        }
    }

    @Test
    fun namedGroupTitleAbiKeepsTheSameIdsAndNeverClearsAnUnacknowledgedDraft() = runBlocking {
        val bridge = Bridge()
        val adapter = NativeMlsSessionAdapter(bridge, owner)
        val title = "Family 💬"
        val first = adapter.reserveGroupTitle(alice, conversation, client, listOf(bob), title)
        assertEquals(MlsGroupTitleIntent(conversation, client, listOf(bob), title), first)
        assertEquals(first, adapter.reserveGroupTitle(alice,
            "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa", "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb",
            listOf(bob), title))
        val request = bridge.requests.first().jsonObject
        assertEquals("reserve_group_title", request.getValue("operation").jsonPrimitive.content)
        assertEquals(Base64.Default.encode(title.encodeToByteArray()), request.getValue("title").jsonPrimitive.content)
        assertFalse(request.toString().contains(title), "The ABI request must not expose a raw name")
        assertEquals(first, adapter.pendingGroupTitle(alice))
        assertFalse(adapter.completeGroupTitle(alice, conversation))
        assertEquals(first, adapter.pendingGroupTitle(alice))
        bridge.titleAcknowledged = true
        assertTrue(adapter.completeGroupTitle(alice, conversation))
        assertEquals(null, adapter.pendingGroupTitle(alice))
        owner.userId.value = bob
        val calls = bridge.requests.size
        assertFailsWith<IllegalStateException> {
            adapter.reserveGroupTitle(alice, conversation, client, listOf(bob), title)
        }
        assertEquals(calls, bridge.requests.size)
    }

    @Test
    fun multipleEncryptedTitlesAreListedAndCompletedOnlyByExactConversation() = runBlocking {
        val bridge = Bridge()
        val adapter = NativeMlsSessionAdapter(bridge, owner)
        val first = adapter.reserveGroupTitle(alice, conversation, client, listOf(bob), "Family")
        val nextConversation = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
        val nextClient = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb"
        val second = adapter.reserveGroupTitle(alice, nextConversation, nextClient, listOf(bob), "Work")
        assertEquals(listOf(first, second), adapter.pendingGroupTitles(alice))
        assertEquals(first, adapter.pendingGroupTitle(alice)) // Old ABI remains first-only.
        assertEquals(first, adapter.reserveGroupTitle(alice,
            "cccccccc-cccc-4ccc-8ccc-cccccccccccc", "dddddddd-dddd-4ddd-8ddd-dddddddddddd",
            listOf(bob), "Family"))
        assertEquals(2, adapter.pendingGroupTitles(alice).size)
        bridge.titleAcknowledged = true
        assertTrue(adapter.completeGroupTitle(alice, second.conversationId))
        assertEquals(listOf(first), adapter.pendingGroupTitles(alice))
        bridge.groupTitleIntents += bridge.groupTitleIntents.first()
        assertFailsWith<IllegalArgumentException> { adapter.pendingGroupTitles(alice) }
        owner.userId.value = bob
        val calls = bridge.requests.size
        assertFailsWith<IllegalStateException> { adapter.pendingGroupTitles(alice) }
        assertEquals(calls, bridge.requests.size)
    }

    @Test
    fun rejectedTitleRenewalUsesOnlyTheOwnerBoundNativeAbiAndNewClientId() = runBlocking {
        val bridge = Bridge()
        val adapter = NativeMlsSessionAdapter(bridge, owner)
        val reserved = adapter.reserveGroupTitle(alice, conversation, client, listOf(bob), "Family")
        val nextId = "66666666-6666-4666-8666-666666666666"
        val renewed = adapter.renewRejectedGroupTitle(alice, conversation, client, nextId)
        assertEquals(reserved.copy(clientId = nextId), renewed)
        assertEquals(renewed, adapter.pendingGroupTitle(alice))
        val request = bridge.requests.first { it.jsonObject["operation"]?.jsonPrimitive?.content ==
            "renew_rejected_group_title" }.jsonObject
        assertEquals(alice, request.getValue("owner_id").jsonPrimitive.content)
        assertEquals(client, request.getValue("rejected_client_id").jsonPrimitive.content)
        assertEquals(nextId, request.getValue("new_client_id").jsonPrimitive.content)
        assertFalse(request.containsKey("title"))
        assertFailsWith<IllegalArgumentException> {
            adapter.renewRejectedGroupTitle(alice, conversation, nextId, nextId)
        }
        owner.userId.value = bob
        val calls = bridge.requests.size
        assertFailsWith<IllegalStateException> {
            adapter.renewRejectedGroupTitle(alice, conversation, client,
                "77777777-7777-4777-8777-777777777777")
        }
        assertEquals(calls, bridge.requests.size)
    }

    @Test
    fun independentMlsCodesAreOwnerBoundPerInstallationAndStillDoNotPermitSending() = runBlocking {
        val bridge = Bridge()
        val adapter = NativeMlsSessionAdapter(bridge, owner)
        val own = adapter.ownDeviceCode(alice)
        assertEquals(alice, own.userId)
        assertTrue(own.isCurrentInstallation)
        assertFalse(own.independentlyChecked)
        val first = adapter.groupDeviceCodes(alice, conversation)
        assertEquals(3, first.size)
        assertTrue(first.none { it.independentlyChecked })
        val snapshot = adapter.localComparisonSnapshot(alice, conversation)
        assertEquals(groupId, snapshot.groupId)
        assertEquals(1, snapshot.epoch)
        assertEquals(1, snapshot.membershipRevision)
        assertEquals(roster, snapshot.roster)
        assertEquals(listOf(false, false, false), snapshot.checked)
        assertFalse(adapter.compareGroupDeviceCode(alice, conversation, bob, "bob-phone-01",
            "12345 ".repeat(8).trim()))
        assertTrue(adapter.compareGroupDeviceCode(alice, conversation, bob, "bob-phone-01", bridge.bobCode))
        val after = adapter.groupDeviceCodes(alice, conversation)
        assertTrue(after.single { it.deviceId == "bob-phone-01" }.independentlyChecked)
        assertFalse(after.single { it.deviceId == "bob-tablet-02" }.independentlyChecked)
        assertFalse(adapter.isVerifiedForSend(alice, conversation),
            "comparing one phone never approves its sibling tablet")
        assertEquals(listOf(false, true, false), adapter.localComparisonSnapshot(alice, conversation).checked)
        assertTrue(adapter.compareGroupDeviceCode(alice, conversation, bob, "bob-tablet-02", bridge.tabletCode))
        assertEquals(listOf(false, true, true), adapter.localComparisonSnapshot(alice, conversation).checked)
        assertTrue(adapter.isVerifiedForSend(alice, conversation),
            "both independent native receipts satisfy the local gate, but not the live relay policy")
        adapter.revokeGroupDeviceCode(alice, conversation, bob, "bob-phone-01")
        assertEquals(listOf(false, false, true), adapter.localComparisonSnapshot(alice, conversation).checked)
        assertFalse(adapter.isVerifiedForSend(alice, conversation), "revocation must close the local gate")
        adapter.revokeGroupDeviceCode(alice, conversation, bob, "bob-tablet-02")
        assertTrue(adapter.groupDeviceCodes(alice, conversation).none { it.independentlyChecked })
        owner.userId.value = bob
        try {
            assertFailsWith<IllegalStateException> { adapter.groupDeviceCodes(alice, conversation) }
        assertFailsWith<IllegalStateException> { adapter.localComparisonSnapshot(alice, conversation) }
        } finally {
            owner.userId.value = alice
        }
    }

    @Test
    fun noCodeIsRequiredButExactLiveTreeAndOwnerMustAgreeBeforeTheSendPolicyOpens() = runBlocking {
        val bridge = Bridge()
        val adapter = NativeMlsSessionAdapter(bridge, owner)
        val remote = FakeMlsApplicationRemote(alice, groupId).apply {
            current = MlsConversationStateDto(true, groupId, 1, 1, roster)
        }
        val policy = MlsSendPolicy(adapter, remote, owner)
        assertTrue(policy.canSend(alice, conversation), "no peer device has been manually compared")
        assertEquals(listOf(false, false, false), adapter.localComparisonSnapshot(alice, conversation).checked)
        remote.current = remote.current?.copy(roster = roster.reversed())
        assertFalse(policy.canSend(alice, conversation), "a server-only order change cannot authorize a wire")
        remote.current = remote.current?.copy(roster = roster, transitionPending = true)
        assertFalse(policy.canSend(alice, conversation), "a pending Commit revokes send permission")
        remote.current = remote.current?.copy(transitionPending = false)
        owner.userId.value = bob
        try {
            assertFalse(policy.canSend(alice, conversation), "a switched account cannot reuse the store")
        } finally {
            owner.userId.value = alice
        }
    }

    @Test
    fun nativeAdapterForwardsCodeFreePreparationOnlyForTheExactSignedRoster() = runBlocking {
        val bridge = Bridge()
        val adapter = NativeMlsSessionAdapter(bridge, owner)
        val live = MlsConversationStateDto(true, groupId, 1, 1, roster)
        val content = byteArrayOf(2, 123, 125)
        val prepared = adapter.prepareContent(alice, conversation, client, content, live)
        assertEquals(roster, prepared.prepared.roster)
        assertEquals(listOf(false, false, false), adapter.localComparisonSnapshot(alice, conversation).checked)
        assertEquals("prepare_content", bridge.requests.last { it.jsonObject["operation"]?.jsonPrimitive?.content ==
            "prepare_content" }.jsonObject.getValue("operation").jsonPrimitive.content)
        val before = bridge.requests.size
        assertFailsWith<IllegalStateException> {
            adapter.prepareContent(alice, conversation, client, content,
                live.copy(roster = roster.dropLast(1)))
        }
        assertEquals(before + 1, bridge.requests.size, "only the native snapshot was re-read")
        assertFailsWith<IllegalStateException> {
            adapter.prepareContent(alice, conversation, client, content,
                live.copy(transitionPending = true))
        }
    }

    @Test
    fun malformedNativeSnapshotCannotClaimCompleteOrComparedRoster() = runBlocking {
        val bridge = Bridge()
        val adapter = NativeMlsSessionAdapter(bridge, owner)
        val original = Json.parseToJsonElement(bridge.execute(alice, buildJsonObject {
            put("owner_id", alice)
            put("operation", "local_comparison_snapshot")
            put("conversation_id", conversation)
        }.toString().encodeToByteArray())).jsonObject
        fun replace(key: String, value: JsonElement): JsonElement = buildJsonObject {
            original.forEach { (name, field) -> put(name, field) }
            put(key, value)
        }
        bridge.snapshotOverride = replace("checked", buildJsonArray {
            add(JsonPrimitive(true))
            add(JsonPrimitive(false))
            add(JsonPrimitive(false))
        })
        assertFailsWith<IllegalArgumentException> { adapter.localComparisonSnapshot(alice, conversation) }
        bridge.snapshotOverride = replace("checked", buildJsonArray { add(JsonPrimitive(false)) })
        assertFailsWith<IllegalArgumentException> { adapter.localComparisonSnapshot(alice, conversation) }
        val members = original.getValue("roster").jsonArray
        bridge.snapshotOverride = replace("roster", buildJsonArray {
            add(members[0])
            add(members[1])
            add(buildJsonObject {
                members[2].jsonObject.forEach { (name, field) -> put(name, field) }
                put("signature_key", members[1].jsonObject.getValue("signature_key"))
            })
        })
        assertFailsWith<IllegalArgumentException> { adapter.localComparisonSnapshot(alice, conversation) }
        bridge.snapshotOverride = replace("roster", buildJsonArray {
            add(buildJsonObject {
                members[0].jsonObject.forEach { (name, field) -> put(name, field) }
                put("signature_key", Base64.Default.encode(ByteArray(32) { 9 }))
            })
            add(members[1])
            add(members[2])
        })
        assertFailsWith<IllegalArgumentException> { adapter.localComparisonSnapshot(alice, conversation) }
        assertFalse(adapter.isVerifiedForSend(alice, conversation))
    }

    @Test
    fun directoryPinsAllInstallationsButCannotAssertIndependentVerification() = runBlocking {
        val bridge = Bridge()
        val adapter = NativeMlsSessionAdapter(bridge, owner)
        assertTrue(adapter.verifyDirectory(alice, conversation, "alice-phone-01", roster))
        assertEquals(listOf(alice, bob), bridge.observations.map { it.first })
        assertEquals(2, bridge.observations.single { it.first == bob }.second.size)
        assertFalse(adapter.isVerifiedForSend(alice, conversation))
        assertEquals("verify_directory", bridge.requests.first().jsonObject["operation"]?.jsonPrimitive?.content)
    }

    @Test
    fun missingOrChangedDevicePinStopsBeforeNativePreparation() = runBlocking {
        val bridge = Bridge()
        val adapter = NativeMlsSessionAdapter(bridge, owner)
        assertFalse(adapter.verifyDirectory(alice, conversation, "alice-phone-01",
            roster.map { if (it.userId == bob) it.copy(signatureKey = null) else it }))
        assertTrue(bridge.requests.isEmpty())
        assertTrue(bridge.observations.isEmpty())
        bridge.nextObservation = MlsDirectoryObservation.Changed
        assertFalse(adapter.verifyDirectory(alice, conversation, "alice-phone-01", roster))
        assertTrue(bridge.requests.isEmpty())
    }

    @Test
    fun mismatchedNativeSenderOrOwnerNeverDisplaysOpenedContent() = runBlocking {
        val bridge = Bridge()
        val adapter = NativeMlsSessionAdapter(bridge, owner)
        val row = MlsApplicationMessageDto(
            id = message, conversationId = conversation, senderId = alice,
            senderDeviceId = "alice-phone-01", clientId = client, groupId = groupId,
            epoch = 1, membershipRevision = 5, wireVersion = 1,
            wire = Base64.Default.encode(ByteArray(80) { 5 }), roster = roster,
            createdAt = Instant.fromEpochSeconds(1_700_000_000L, 123_456_000),
            deliveryOrder = 19,
        )
        bridge.stagedSender = bob
        assertFailsWith<IllegalArgumentException> { adapter.stage(alice, row) }
        assertEquals("1700000000123456", bridge.requests.last().jsonObject.getValue("row")
            .jsonObject.getValue("created_at_us").jsonPrimitive.content)
        assertFalse(bridge.requests.last().jsonObject.getValue("row").jsonObject.containsKey("created_at"))
        bridge.stagedSender = null
        val authorizedRow = row.copy(senderWasGroupAdmin = true)
        assertTrue(adapter.stage(alice, authorizedRow).senderWasGroupAdmin)
        assertEquals("true", bridge.requests.last().jsonObject.getValue("row")
            .jsonObject.getValue("sender_was_group_admin").jsonPrimitive.content)
        bridge.overrideStagedAdmin = false
        assertFailsWith<IllegalArgumentException> { adapter.stage(alice, authorizedRow) }
        owner.userId.value = bob
        val calls = bridge.requests.size
        assertFailsWith<IllegalStateException> { adapter.stage(alice, row) }
        assertEquals(calls, bridge.requests.size)
    }

    @Test
    fun indexedTitleAbiRefusesWrongOwnerHiddenOrHistoricallyUnauthorizedRows() = runBlocking {
        val bridge = Bridge()
        val adapter = NativeMlsSessionAdapter(bridge, owner)
        assertEquals(null, adapter.indexedGroupTitle(alice, conversation))
        val titleRow = buildJsonObject {
            bridge.opened().jsonObject.forEach { (name, field) -> put(name, field) }
            put("sender_was_group_admin", true)
        }
        bridge.indexedTitle = titleRow
        assertEquals(message, adapter.indexedGroupTitle(alice, conversation)?.messageId)
        assertEquals("indexed_group_title", bridge.requests.last().jsonObject.getValue("operation")
            .jsonPrimitive.content)
        bridge.indexedTitle = buildJsonObject {
            titleRow.forEach { (name, field) -> put(name, field) }
            put("sender_was_group_admin", false)
        }
        assertFailsWith<IllegalArgumentException> { adapter.indexedGroupTitle(alice, conversation) }
        bridge.indexedTitle = buildJsonObject {
            titleRow.forEach { (name, field) -> put(name, field) }
            put("is_hidden", true)
        }
        assertFailsWith<IllegalArgumentException> { adapter.indexedGroupTitle(alice, conversation) }
        bridge.indexedTitle = buildJsonObject {
            titleRow.forEach { (name, field) -> put(name, field) }
            put("conversation_id", bob)
        }
        assertFailsWith<IllegalArgumentException> { adapter.indexedGroupTitle(alice, conversation) }
        owner.userId.value = bob
        val calls = bridge.requests.size
        assertFailsWith<IllegalStateException> { adapter.indexedGroupTitle(alice, conversation) }
        assertEquals(calls, bridge.requests.size)
    }

    @Test
    fun protectedDraftIsPassedOnlyToTheBoundNativeHandle(): Unit = runBlocking {
        val bridge = Bridge()
        val adapter = NativeMlsSessionAdapter(bridge, owner)
        val draft = ComposerDraft("only in encrypted native storage")
        adapter.saveDraft(alice, conversation, draft)
        assertEquals(draft, adapter.readDraft(alice, conversation))
        adapter.clearDraft(alice, conversation)
        assertEquals(null, adapter.readDraft(alice, conversation))
        owner.userId.value = bob
        assertFailsWith<IllegalStateException> { adapter.saveDraft(alice, conversation, draft) }
        assertEquals(null, bridge.draft, "A changed owner must not write a protected draft")
    }

    @Test
    fun personalStarsUseOnlyOwnerBoundPrivateAbiAndRejectAnOwnerSwitch() = runBlocking {
        val bridge = Bridge()
        val adapter = NativeMlsSessionAdapter(bridge, owner)
        adapter.setStarred(alice, conversation, message, true)
        val updated = bridge.requests.last().jsonObject
        assertEquals("set_starred", updated.getValue("operation").jsonPrimitive.content)
        assertEquals(alice, updated.getValue("owner_id").jsonPrimitive.content)
        assertEquals(message, updated.getValue("message_id").jsonPrimitive.content)
        assertEquals(true, adapter.starred(alice, null, 30).single().isStarred)
        assertEquals("starred_page", bridge.requests.last().jsonObject.getValue("operation").jsonPrimitive.content)
        adapter.setStarred(alice, conversation, message, false)
        assertTrue(adapter.starred(alice, null, 30).isEmpty())
        owner.userId.value = bob
        val calls = bridge.requests.size
        assertFailsWith<IllegalStateException> { adapter.setStarred(alice, conversation, message, true) }
        assertEquals(calls, bridge.requests.size)
    }

    @Test
    fun nativeSenderAckAndMutationPagesUseExactRelayOrderUnderTheOwner() = runBlocking {
        val bridge = Bridge()
        val adapter = NativeMlsSessionAdapter(bridge, owner)
        adapter.acknowledge(client, message, Instant.fromEpochSeconds(1_700_000_000L), 7, false)
        val ack = bridge.requests.last().jsonObject
        assertEquals("acknowledge", ack.getValue("operation").jsonPrimitive.content)
        assertEquals("7", ack.getValue("delivery_order").jsonPrimitive.content)
        assertTrue(adapter.hasCompleteDeliveryOrder(alice, conversation))
        assertEquals(7L, adapter.historyByDeliveryOrder(alice, conversation, null, 30)
            .single().deliveryOrder)
        assertEquals("history_by_order", bridge.requests.last().jsonObject.getValue("operation")
            .jsonPrimitive.content)
        assertTrue(adapter.historyByDeliveryOrder(alice, conversation, 7, 30).isEmpty())
        bridge.hasCompleteOrder = false
        assertFalse(adapter.hasCompleteDeliveryOrder(alice, conversation))
        owner.userId.value = bob
        val calls = bridge.requests.size
        assertFailsWith<IllegalStateException> {
            adapter.historyByDeliveryOrder(alice, conversation, null, 30)
        }
        assertEquals(calls, bridge.requests.size)
    }

    @Test
    fun nativeStarPageBindsBothTimestampAndIdAtAnEqualTimeBoundary() = runBlocking {
        val bridge = Bridge().apply { starred = true }
        val adapter = NativeMlsSessionAdapter(bridge, owner)
        val at = Instant.fromEpochSeconds(1_700_000_000L)
        assertEquals(1, adapter.starred(alice, MlsHistoryCursor(at,
            "66666666-6666-6666-6666-666666666666"), 30).size)
        val request = bridge.requests.last().jsonObject
        assertEquals("starred_page", request.getValue("operation").jsonPrimitive.content)
        assertEquals("1700000000000000", request.getValue("before_created_at_us").jsonPrimitive.content)
        assertEquals("66666666-6666-6666-6666-666666666666",
            request.getValue("before_message_id").jsonPrimitive.content)
        assertTrue(adapter.starred(alice, MlsHistoryCursor(at,
            "44444444-4444-4444-4444-444444444444"), 30).isEmpty())
    }

    @Test
    fun privateHideKeepsTheExactAuthenticatedReadRecordButNotAVisiblePage() = runBlocking {
        val bridge = Bridge()
        val adapter = NativeMlsSessionAdapter(bridge, owner)
        adapter.setStarred(alice, conversation, message, true)
        adapter.hideForMe(alice, conversation, listOf(message))
        val request = bridge.requests.last().jsonObject
        assertEquals("hide_for_me", request.getValue("operation").jsonPrimitive.content)
        assertEquals(alice, request.getValue("owner_id").jsonPrimitive.content)
        assertEquals("[\"$message\"]", request.getValue("message_ids").toString())
        assertTrue(adapter.history(alice, conversation, null, 30).isEmpty())
        assertTrue(adapter.starred(alice, null, 30).isEmpty())
        val record = adapter.authenticatedRecord(alice, conversation, message)
        assertTrue(record?.isHidden == true)
        assertFalse(record?.isStarred ?: true)
        owner.userId.value = bob
        val calls = bridge.requests.size
        assertFailsWith<IllegalStateException> { adapter.hideForMe(alice, conversation, listOf(message)) }
        assertEquals(calls, bridge.requests.size)
    }

    @Test
    fun epochBridgeBindsOwnerAndPreservesExactCommitEventFieldsWithoutGrantingSendTrust() = runBlocking {
        val bridge = Bridge()
        val adapter = NativeMlsSessionAdapter(bridge, owner)
        val state = MlsConversationStateDto(true, groupId, 1, 5)
        val attempt = adapter.prepareRotation(alice, conversation, client, state)
        assertEquals(client, attempt.prepared.commitId)
        assertEquals("prepare_rotation", bridge.requests.last().jsonObject.getValue("operation").jsonPrimitive.content)
        assertEquals(alice, bridge.requests.last().jsonObject.getValue("owner_id").jsonPrimitive.content)
        val event = MlsEpochCommitEventDto(
            conversation, client, bob, "bob-phone-01", groupId, 1, 2, 5, 5,
            roster, roster, attempt.prepared.commitWire, 1, 9,
            Instant.parse("2026-11-02T12:00:00Z"),
        )
        assertTrue(adapter.applyRotation(alice, event))
        val row = bridge.requests.last().jsonObject.getValue("row").jsonObject
        assertEquals(client, row.getValue("commit_id").jsonPrimitive.content)
        assertEquals("2", row.getValue("to_epoch").jsonPrimitive.content)
        assertTrue(row.containsKey("created_at"))
        assertFalse(row.containsKey("created_at_us"))
        assertTrue(adapter.unacknowledgedRotations(alice).isEmpty())
        adapter.markRotationAcknowledged(alice, MlsRotationReceipt(conversation, client))
        adapter.markRotationActivated(alice, MlsRotationReceipt(conversation, client))
        assertFalse(adapter.isVerifiedForSend(alice, conversation))
    }

    @Test
    fun disabledStateCannotProduceASecondCiphertext() = runBlocking {
        val bridge = Bridge()
        val adapter = NativeMlsSessionAdapter(bridge, owner)
        assertFailsWith<IllegalArgumentException> {
            adapter.prepareContent(alice, conversation, client, byteArrayOf(2, 123, 125),
                MlsConversationStateDto(false, groupId, 1, 5))
        }
        assertFailsWith<IllegalStateException> {
            adapter.prepareContent(alice, conversation, client, byteArrayOf(2, 123, 125),
                MlsConversationStateDto(true, groupId, 1, 5))
        }
        assertTrue(bridge.requests.isEmpty())
    }
}
