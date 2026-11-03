@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.local.instantOfEpochMicros
import com.metoly.metochat.core.data.local.toEpochMicros
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.ComposerDraft
import com.metoly.metochat.core.network.e2ee.MlsApplicationMessageDto
import com.metoly.metochat.core.network.e2ee.MlsClaimedKeyPackageDto
import com.metoly.metochat.core.network.e2ee.MlsConversationStateDto
import com.metoly.metochat.core.network.e2ee.MlsEpochCommitEventDto
import com.metoly.metochat.core.network.e2ee.MlsEpochWelcomeDto
import com.metoly.metochat.core.network.e2ee.MlsGroupExitBoundaryDto
import com.metoly.metochat.core.network.e2ee.MlsPreparedEpochCommitDto
import com.metoly.metochat.core.network.e2ee.MlsReceivedWelcomeDto
import com.metoly.metochat.core.network.e2ee.MlsWireRecipientDto
import kotlin.coroutines.cancellation.CancellationException
import kotlin.io.encoding.Base64
import kotlin.time.Instant
import kotlin.uuid.Uuid
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Platform-owned, serialized and owner-bound C ABI handle. Implementations MUST open with an
 * OS-vault-protected key; never recreate on missing/wrong key, changed owner or sign-out failure.
 * `execute` calls metochat_mls_v2_execute, copies its output, releases it with the v2 PRIVATE
 * free function, and throws on a non-OK status without logging any JSON or key material.
 * The v1 methods MUST use the very same native handle and refuse revoked installations.
 *
 * Android registers Keystore/JNI, iOS registers Keychain/C interop, and Desktop registers an
 * OS-credential/JNI bridge for post-registration enrollment. Existing-group membership changes,
 * native release audit and independent identity verification require product-device testing.
 * A locally matched, owner-bound native receipt is only one of the send policy's checks; the
 * coordinator also requires the exact live roster/epoch and repeats that check at delivery.
 */
internal interface NativeMlsSessionBridge {
    suspend fun signatureKey(ownerId: String, deviceId: String): ByteArray?
    suspend fun observeDirectory(
        ownerId: String, userId: String, revision: Long, devices: List<MlsPinnedDevice>,
    ): MlsDirectoryObservation
    suspend fun unpublishedPackages(ownerId: String, deviceId: String, now: Instant): List<MlsLocallyPreparedPackage>
    suspend fun generatePackages(
        ownerId: String, deviceId: String, count: Int, now: Instant, expiresAt: Instant,
    )
    suspend fun markPublished(ownerId: String, deviceId: String, references: List<ByteArray>): Boolean
    suspend fun execute(ownerId: String, request: ByteArray): ByteArray
}

@Serializable
internal data class MlsPinnedDevice(val deviceId: String, val signatureKey: ByteArray)
internal enum class MlsDirectoryObservation { FirstObservedUnverified, UnchangedUnverified, Changed, Rollback }

@Serializable
private data class NativeOpened(
    @kotlinx.serialization.SerialName("message_id") val messageId: String,
    @kotlinx.serialization.SerialName("conversation_id") val conversationId: String,
    @kotlinx.serialization.SerialName("client_id") val clientId: String,
    @kotlinx.serialization.SerialName("sender_id") val senderId: String,
    @kotlinx.serialization.SerialName("sender_device_id") val senderDeviceId: String,
    @kotlinx.serialization.SerialName("group_id") val groupId: String,
    val epoch: Long,
    @kotlinx.serialization.SerialName("created_at_us") val createdAtMicros: Long,
    @kotlinx.serialization.SerialName("delivery_order") val deliveryOrder: Long? = null,
    val content: String,
    @kotlinx.serialization.SerialName("is_starred") val isStarred: Boolean = false,
    @kotlinx.serialization.SerialName("is_hidden") val isHidden: Boolean = false,
    @kotlinx.serialization.SerialName("sender_was_group_admin") val senderWasGroupAdmin: Boolean = false,
) {
    fun toApplication(): MlsOpenedApplicationMessage = MlsOpenedApplicationMessage(
        messageId = messageId, conversationId = conversationId, clientId = clientId,
        senderId = senderId, senderDeviceId = senderDeviceId, groupId = groupId, epoch = epoch,
        createdAt = instantOfEpochMicros(createdAtMicros), content = Base64.Default.decode(content),
        deliveryOrder = deliveryOrder, isStarred = isStarred, isHidden = isHidden,
        senderWasGroupAdmin = senderWasGroupAdmin,
    )
}

@Serializable
private data class NativeDeviceVerification(
    @kotlinx.serialization.SerialName("user_id") val userId: String,
    @kotlinx.serialization.SerialName("device_id") val deviceId: String,
    @kotlinx.serialization.SerialName("comparison_code") val comparisonCode: String,
    @kotlinx.serialization.SerialName("independently_checked") val independentlyChecked: Boolean,
    @kotlinx.serialization.SerialName("is_current_installation") val isCurrentInstallation: Boolean,
) {
    fun toCode(): MlsNativeIdentityCode = MlsNativeIdentityCode(
        userId, deviceId, comparisonCode, independentlyChecked, isCurrentInstallation,
    )
}

@Serializable
private data class NativeComparisonSnapshot(
    @kotlinx.serialization.SerialName("group_id") val groupId: String,
    val epoch: Long,
    @kotlinx.serialization.SerialName("membership_revision") val membershipRevision: Int,
    @kotlinx.serialization.SerialName("own_device_id") val ownDeviceId: String,
    val roster: List<MlsWireRecipientDto>,
    val checked: List<Boolean>,
) {
    fun toSnapshot(): MlsNativeComparisonSnapshot = MlsNativeComparisonSnapshot(
        groupId, epoch, membershipRevision, ownDeviceId, roster, checked,
    )
}

@Serializable
private data class NativeCursor(
    @kotlinx.serialization.SerialName("delivery_order") val deliveryOrder: Long,
    @kotlinx.serialization.SerialName("message_id") val messageId: String,
)

@Serializable
private data class NativeRetainedMedia(
    val path: String,
    @kotlinx.serialization.SerialName("conversation_id") val conversationId: String,
    @kotlinx.serialization.SerialName("message_id") val messageId: String,
    @kotlinx.serialization.SerialName("downloaded_at_us") val downloadedAtMicros: Long,
    @kotlinx.serialization.SerialName("saved_to_device") val savedToDevice: Boolean,
) {
    fun toRow(): MlsRetainedMediaRow = MlsRetainedMediaRow(
        path, conversationId, messageId, downloadedAtMicros, savedToDevice,
    )
}

@Serializable
private data class NativeGroupTitleIntent(
    @kotlinx.serialization.SerialName("conversation_id") val conversationId: String,
    @kotlinx.serialization.SerialName("client_id") val clientId: String,
    @kotlinx.serialization.SerialName("member_ids") val memberIds: List<String>,
    val title: String,
) {
    override fun toString(): String = "NativeGroupTitleIntent(conversationId=$conversationId, pending=true)"

    fun toIntent(): MlsGroupTitleIntent {
        val name = Base64.Default.decode(title).decodeToString(throwOnInvalidSequence = true)
        require(Base64.Default.encode(name.encodeToByteArray()) == title &&
            normalizedMlsGroupTitle(name) == name)
        return MlsGroupTitleIntent(conversationId, clientId, memberIds, name)
    }
}

/**
 * Product data-layer mapping to the v1 enrollment + v2 session ABI. It never parses MLS itself,
 * writes native content to Room, treats a server directory as independently verified, or falls
 * back to a legacy sender. It maps same-roster and changed-roster Commits plus a fresh-device
 * successor Welcome. Desktop artifact packaging, multi-platform builds/device acceptance and
 * independent first-contact identity assurance remain incomplete.
 */
internal class NativeMlsSessionAdapter(
    private val bridge: NativeMlsSessionBridge,
    private val owner: LocalDataOwner,
) : MlsNativeSessionStore, MlsNativeGroupTitleStore, MlsNativeEpochStore,
    MlsNativeEpochWelcomeStore, MlsNativeMembershipStore, MlsProtectedMediaIndex {
    private val json = Json { ignoreUnknownKeys = false; encodeDefaults = true }

    override suspend fun isEnrolled(ownerId: String, deviceId: String): Boolean =
        owner.userId.value == ownerId && bridge.signatureKey(ownerId, deviceId)
            ?.let { it.size == 32 && it.any { byte -> byte != 0.toByte() } } == true &&
            owner.userId.value == ownerId

    override suspend fun reserveGroupTitle(
        ownerId: String, conversationId: String, clientId: String,
        memberIds: List<String>, title: String,
    ): MlsGroupTitleIntent {
        ensureOwner(ownerId)
        require(canonical(conversationId) && canonical(clientId) && conversationId != clientId &&
            memberIds.size in 1..99 && memberIds.all { canonical(it) && it != ownerId } &&
            memberIds.distinct().size == memberIds.size && normalizedMlsGroupTitle(title) == title)
        val result = request(ownerId, "reserve_group_title") {
            put("conversation_id", conversationId)
            put("client_id", clientId)
            put("title", Base64.Default.encode(title.encodeToByteArray()))
            put("member_ids", buildJsonArray { memberIds.forEach { add(JsonPrimitive(it)) } })
        }
        val intent = json.decodeFromJsonElement(NativeGroupTitleIntent.serializer(), result).toIntent()
        require(canonical(intent.conversationId) && canonical(intent.clientId) &&
            intent.memberIds == memberIds.sorted() && intent.title == title)
        ensureOwner(ownerId)
        return intent
    }

    override suspend fun pendingGroupTitle(ownerId: String): MlsGroupTitleIntent? {
        val result = request(ownerId, "pending_group_title") {}
        if (result == JsonNull) return null
        val intent = json.decodeFromJsonElement(NativeGroupTitleIntent.serializer(), result).toIntent()
        require(canonical(intent.conversationId) && canonical(intent.clientId) &&
            intent.memberIds.size in 1..99 && intent.memberIds == intent.memberIds.distinct().sorted() &&
            intent.memberIds.all { canonical(it) && it != ownerId })
        ensureOwner(ownerId)
        return intent
    }

    override suspend fun pendingGroupTitles(ownerId: String): List<MlsGroupTitleIntent> {
        val rows = request(ownerId, "pending_group_titles") {}
        val intents = json.decodeFromJsonElement(
            ListSerializer(NativeGroupTitleIntent.serializer()), rows).map { it.toIntent() }
        require(intents.size <= 100 && intents.all { intent ->
            canonical(intent.conversationId) && canonical(intent.clientId) &&
                intent.memberIds.size in 1..99 && intent.memberIds == intent.memberIds.distinct().sorted() &&
                intent.memberIds.all { canonical(it) && it != ownerId }
        } && intents.map { it.conversationId }.distinct().size == intents.size &&
            intents.map { it.clientId }.distinct().size == intents.size &&
            intents.map { it.title to it.memberIds }.distinct().size == intents.size)
        ensureOwner(ownerId)
        return intents
    }

    override suspend fun renewRejectedGroupTitle(
        ownerId: String, conversationId: String, rejectedClientId: String, newClientId: String,
    ): MlsGroupTitleIntent {
        ensureOwner(ownerId)
        require(canonical(conversationId) && canonical(rejectedClientId) && canonical(newClientId) &&
            newClientId != rejectedClientId && newClientId != conversationId)
        val result = request(ownerId, "renew_rejected_group_title") {
            put("conversation_id", conversationId)
            put("rejected_client_id", rejectedClientId)
            put("new_client_id", newClientId)
        }
        val intent = json.decodeFromJsonElement(NativeGroupTitleIntent.serializer(), result).toIntent()
        require(intent.conversationId == conversationId && intent.clientId == newClientId &&
            intent.memberIds.size in 1..99 && intent.memberIds == intent.memberIds.distinct().sorted() &&
            intent.memberIds.all { canonical(it) && it != ownerId })
        ensureOwner(ownerId)
        return intent
    }

    override suspend fun completeGroupTitle(ownerId: String, conversationId: String): Boolean {
        ensureOwner(ownerId)
        require(canonical(conversationId))
        val completed = request(ownerId, "complete_group_title") {
            put("conversation_id", conversationId)
        }.jsonPrimitive.content == "true"
        ensureOwner(ownerId)
        return completed
    }

    override suspend fun ownDeviceCode(ownerId: String): MlsNativeIdentityCode =
        json.decodeFromJsonElement(NativeDeviceVerification.serializer(),
            request(ownerId, "own_device_code") {}).toCode().also { code ->
            require(code.userId == ownerId && code.isCurrentInstallation && !code.independentlyChecked)
            validateCode(code)
            ensureOwner(ownerId)
        }

    override suspend fun groupDeviceCodes(ownerId: String, conversationId: String): List<MlsNativeIdentityCode> {
        check(canonical(conversationId))
        val codes = json.decodeFromJsonElement(
            ListSerializer(NativeDeviceVerification.serializer()),
            request(ownerId, "group_device_codes") { put("conversation_id", conversationId) },
        ).map(NativeDeviceVerification::toCode)
        require(codes.size in 1..256 && codes.count { it.isCurrentInstallation } == 1 &&
            codes.any { it.isCurrentInstallation && it.userId == ownerId } &&
            codes.map { it.userId to it.deviceId }.distinct().size == codes.size)
        codes.forEach(::validateCode)
        ensureOwner(ownerId)
        return codes
    }

    override suspend fun localComparisonSnapshot(
        ownerId: String, conversationId: String,
    ): MlsNativeComparisonSnapshot {
        check(canonical(conversationId))
        val snapshot = json.decodeFromJsonElement(NativeComparisonSnapshot.serializer(),
            request(ownerId, "local_comparison_snapshot") { put("conversation_id", conversationId) })
            .toSnapshot()
        val group = requireNotNull(runCatching { Base64.Default.decode(snapshot.groupId) }.getOrNull())
        val roster = snapshot.roster
        require(group.size == 32 && Base64.Default.encode(group) == snapshot.groupId &&
            snapshot.epoch > 0 && snapshot.membershipRevision > 0 &&
            roster.size in 1..256 && snapshot.checked.size == roster.size &&
            deviceId(snapshot.ownDeviceId))
        val ids = roster.map { member -> member.userId to member.deviceId }
        require(ids.distinct().size == ids.size &&
            ids.count { (userId, id) -> userId == ownerId && id == snapshot.ownDeviceId } == 1)
        val ownIndex = ids.indexOf(ownerId to snapshot.ownDeviceId)
        require(!snapshot.checked[ownIndex])
        val signers = roster.map { member ->
            val key = member.signatureKey.orEmpty()
            val bytes = requireNotNull(runCatching { Base64.Default.decode(key) }.getOrNull())
            require(canonical(member.userId) && member.revision > 0 &&
                deviceId(member.deviceId.orEmpty()) && bytes.size == 32 &&
                Base64.Default.encode(bytes) == key && bytes.any { it != 0.toByte() } &&
                member.credentialIdentity ==
                    "metochat:mls:v1:${member.userId}:${member.deviceId}")
            key
        }
        require(signers.distinct().size == signers.size &&
            roster.groupBy(MlsWireRecipientDto::userId).values.all { members ->
                members.all { it.revision == members.first().revision }
            })
        val ownSigner = requireNotNull(bridge.signatureKey(ownerId, snapshot.ownDeviceId))
        val signedOwnKey = Base64.Default.decode(roster[ownIndex].signatureKey!!)
        require(ownSigner.size == 32 && ownSigner.contentEquals(signedOwnKey))
        ensureOwner(ownerId)
        return snapshot
    }

    override suspend fun compareGroupDeviceCode(
        ownerId: String, conversationId: String, userId: String, deviceId: String, code: String,
    ): Boolean {
        check(canonical(conversationId) && canonical(userId) && this.deviceId(deviceId) &&
            code.length in 40..80 && code.all { it in '0'..'9' || it == ' ' })
        val matched = request(ownerId, "compare_group_device_code") {
            put("conversation_id", conversationId)
            put("user_id", userId)
            put("device_id", deviceId)
            put("code", code)
        }.jsonObject["matched"]?.jsonPrimitive?.content == "true"
        ensureOwner(ownerId)
        return matched
    }

    override suspend fun revokeGroupDeviceCode(
        ownerId: String, conversationId: String, userId: String, deviceId: String,
    ) {
        check(canonical(conversationId) && canonical(userId) && this.deviceId(deviceId))
        check(request(ownerId, "revoke_group_device_code") {
            put("conversation_id", conversationId)
            put("user_id", userId)
            put("device_id", deviceId)
        }.jsonPrimitive.content == "true")
        ensureOwner(ownerId)
    }

    private fun validateCode(code: MlsNativeIdentityCode) {
        val groups = code.comparisonCode.split(' ')
        require(canonical(code.userId) && deviceId(code.deviceId) && groups.size == 8 &&
            groups.all { group -> group.length == 5 && group.all { it in '0'..'9' } } &&
            (!code.isCurrentInstallation || !code.independentlyChecked))
    }

    override suspend fun isVerifiedForSend(ownerId: String, conversationId: String): Boolean {
        if (owner.userId.value != ownerId || !canonical(conversationId)) return false
        return try {
            // The native store derives each receipt from an OUT-OF-BAND comparison of the
            // signed tree's exact (user, installation, signer) code. First-observed pins, a
            // directory claim, or a comparison of only one of several recipients never suffice.
            val local = localComparisonSnapshot(ownerId, conversationId)
            val own = local.roster.indexOfFirst { it.userId == ownerId && it.deviceId == local.ownDeviceId }
            own >= 0 && local.checked.indices.all { it == own || local.checked[it] } &&
                owner.userId.value == ownerId
            // This is deliberately NOT a standalone send permit. MlsSendPolicy reconciles this
            // fresh signed snapshot with the live relay tree/epoch, then delivery repeats it.
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
    }

    override suspend fun signatureKey(ownerId: String, deviceId: String): ByteArray? =
        if (owner.userId.value == ownerId) bridge.signatureKey(ownerId, deviceId)
            ?.takeIf { owner.userId.value == ownerId } else null

    override suspend fun unpublishedPackages(
        ownerId: String, deviceId: String, now: Instant,
    ): List<MlsLocallyPreparedPackage> {
        ensureOwner(ownerId)
        val packages = bridge.unpublishedPackages(ownerId, deviceId, now)
        ensureOwner(ownerId)
        return packages
    }

    override suspend fun createPackages(
        ownerId: String, deviceId: String, count: Int, now: Instant, expiresAt: Instant,
    ) {
        ensureOwner(ownerId)
        bridge.generatePackages(ownerId, deviceId, count, now, expiresAt)
        ensureOwner(ownerId)
    }

    override suspend fun markPublished(
        ownerId: String, deviceId: String, references: List<ByteArray>,
    ): Boolean {
        ensureOwner(ownerId)
        val marked = bridge.markPublished(ownerId, deviceId, references)
        ensureOwner(ownerId)
        return marked
    }

    override suspend fun verifyDirectory(
        ownerId: String, conversationId: String, senderDeviceId: String,
        roster: List<MlsWireRecipientDto>,
    ): Boolean {
        if (owner.userId.value != ownerId || !canonical(conversationId) ||
            roster.size !in 1..256 || !deviceId(senderDeviceId) ||
            roster.count { it.userId == ownerId && it.deviceId == senderDeviceId } != 1
        ) return false
        // Validate EVERY user's signer and device set before writing ANY first-observed pins.
        // Otherwise a missing/invalid peer row could persist a partial directory for the owner.
        val validated = mutableListOf<Triple<String, Long, List<MlsPinnedDevice>>>()
        for ((userId, members) in roster.groupBy(MlsWireRecipientDto::userId)) {
            if (!canonical(userId) || members.any { it.revision <= 0 ||
                    it.revision != members.first().revision || !deviceId(it.deviceId.orEmpty()) ||
                    it.signatureKey.isNullOrBlank() ||
                    it.credentialIdentity != "metochat:mls:v1:$userId:${it.deviceId}"
                }
            ) return false
            val devices = members.map { member ->
                val signature = runCatching { Base64.Default.decode(member.signatureKey!!) }.getOrNull()
                    ?: return false
                if (signature.size != 32 || Base64.Default.encode(signature) != member.signatureKey) return false
                MlsPinnedDevice(member.deviceId!!, signature)
            }
            if (devices.map(MlsPinnedDevice::deviceId).distinct().size != devices.size) return false
            validated += Triple(userId, members.first().revision, devices)
        }
        for ((userId, revision, devices) in validated) {
            ensureOwner(ownerId)
            val observation = bridge.observeDirectory(ownerId, userId, revision, devices)
            ensureOwner(ownerId)
            if (observation !in listOf(MlsDirectoryObservation.FirstObservedUnverified,
                    MlsDirectoryObservation.UnchangedUnverified)) return false
        }
        return request(ownerId, "verify_directory") {
            put("roster", json.encodeToJsonElement(ListSerializer(MlsWireRecipientDto.serializer()), roster))
        }.jsonObject["matches_first_observed"]?.jsonPrimitive?.content == "true"
    }

    override suspend fun prepareInitial(
        ownerId: String, conversationId: String, bootstrapId: String,
        senderDeviceId: String, membershipRevision: Int, roster: List<MlsWireRecipientDto>,
        claimed: List<MlsClaimedKeyPackageDto>,
    ): MlsProtectedWelcome {
        ensureOwner(ownerId)
        require(senderDeviceId == roster.single { it.userId == ownerId && it.deviceId == senderDeviceId }.deviceId)
        val result = request(ownerId, "prepare_initial") {
            put("conversation_id", conversationId)
            put("bootstrap_id", bootstrapId)
            put("membership_revision", membershipRevision)
            put("roster", json.encodeToJsonElement(ListSerializer(MlsWireRecipientDto.serializer()), roster))
            put("claimed", json.encodeToJsonElement(ListSerializer(MlsClaimedKeyPackageDto.serializer()), claimed))
        }
        return json.decodeFromJsonElement(MlsProtectedWelcome.serializer(), result)
            .also { require(it.ownerId == ownerId && it.prepared.senderDeviceId == senderDeviceId) }
    }

    override suspend fun loadPrepared(ownerId: String, conversationId: String): MlsProtectedWelcome? {
        val result = request(ownerId, "load_initial") { put("conversation_id", conversationId) }
        return result.takeUnless { it == JsonNull }
            ?.let { json.decodeFromJsonElement(MlsProtectedWelcome.serializer(), it) }
            ?.also { require(it.ownerId == ownerId && it.prepared.conversationId == conversationId) }
    }

    override suspend fun acceptInitial(
        ownerId: String, recipientDeviceId: String, welcome: MlsReceivedWelcomeDto,
    ): Boolean {
        ensureOwner(ownerId)
        if (welcome.roster.count { it.userId == ownerId && it.deviceId == recipientDeviceId } != 1) return false
        val result = request(ownerId, "accept_initial") {
            put("welcome", json.encodeToJsonElement(MlsReceivedWelcomeDto.serializer(), welcome))
        }
        return result.jsonObject["joined"]?.jsonPrimitive?.content == "true"
    }

    override suspend fun acceptEpochWelcome(
        ownerId: String, recipientDeviceId: String, welcome: MlsEpochWelcomeDto,
    ): Boolean = acceptEpochWelcomeWithExit(ownerId, recipientDeviceId, welcome, null)

    override suspend fun acceptRejoinEpochWelcome(
        ownerId: String, recipientDeviceId: String, welcome: MlsEpochWelcomeDto,
        exit: MlsGroupExitBoundaryDto,
    ): Boolean = acceptEpochWelcomeWithExit(ownerId, recipientDeviceId, welcome, exit)

    private suspend fun acceptEpochWelcomeWithExit(
        ownerId: String, recipientDeviceId: String, welcome: MlsEpochWelcomeDto,
        exit: MlsGroupExitBoundaryDto?,
    ): Boolean {
        ensureOwner(ownerId)
        if (welcome.toRoster.count { it.userId == ownerId && it.deviceId == recipientDeviceId } != 1 ||
            welcome.fromRoster.any { it.userId == ownerId && it.deviceId == recipientDeviceId }
        ) return false
        val result = request(ownerId, "accept_epoch_welcome") {
            put("welcome", json.encodeToJsonElement(MlsEpochWelcomeDto.serializer(), welcome))
            if (exit != null) put("exit_boundary", json.encodeToJsonElement(
                MlsGroupExitBoundaryDto.serializer(), exit,
            ))
        }
        return result.jsonObject["joined"]?.jsonPrimitive?.content == "true"
    }

    override suspend fun unacknowledgedEpochWelcomes(ownerId: String): List<MlsRotationReceipt> =
        json.decodeFromJsonElement(ListSerializer(MlsRotationReceipt.serializer()),
            request(ownerId, "unacked_epoch_welcomes") {}).also { rows ->
            require(rows.all { canonical(it.conversationId) && canonical(it.commitId) })
        }

    override suspend fun markEpochWelcomeAcknowledged(ownerId: String, receipt: MlsRotationReceipt) {
        check(request(ownerId, "mark_epoch_welcome_acknowledged") {
            put("conversation_id", receipt.conversationId)
            put("commit_id", receipt.commitId)
        }.jsonPrimitive.content == "true")
    }

    override suspend fun hasLocalGroup(ownerId: String, conversationId: String): Boolean =
        request(ownerId, "has_group") { put("conversation_id", conversationId) }
            .jsonPrimitive.content == "true"

    override suspend fun prepareRotation(
        ownerId: String, conversationId: String, commitId: String, state: MlsConversationStateDto,
    ): MlsProtectedRotation {
        ensureOwner(ownerId)
        require(canonical(conversationId) && canonical(commitId) && state.enabled &&
            state.epoch > 0 && state.epoch < Long.MAX_VALUE && state.membershipRevision > 0)
        val result = request(ownerId, "prepare_rotation") {
            put("conversation_id", conversationId)
            put("commit_id", commitId)
            put("enabled", state.enabled)
            put("group_id", state.groupId)
            put("from_epoch", state.epoch)
            put("membership_revision", state.membershipRevision)
        }
        return json.decodeFromJsonElement(MlsProtectedRotation.serializer(), result).also {
            require(it.ownerId == ownerId && it.prepared.conversationId == conversationId &&
                it.prepared.commitId == commitId && it.prepared.groupId == state.groupId &&
                it.prepared.fromEpoch == state.epoch &&
                it.prepared.membershipRevision == state.membershipRevision &&
                it.prepared.welcomeWire == null && it.prepared.welcomeRecipients.isEmpty())
        }
    }

    override suspend fun pendingRotations(ownerId: String): List<MlsProtectedRotation> =
        json.decodeFromJsonElement(ListSerializer(MlsProtectedRotation.serializer()),
            request(ownerId, "pending_rotations") {}).also { rows ->
            require(rows.all { it.ownerId == ownerId && it.prepared.welcomeWire == null &&
                it.prepared.welcomeRecipients.isEmpty() })
        }

    override suspend fun applyRotation(ownerId: String, row: MlsEpochCommitEventDto): Boolean {
        ensureOwner(ownerId)
        val result = request(ownerId, "apply_rotation") {
            put("row", json.encodeToJsonElement(MlsEpochCommitEventDto.serializer(), row))
        }
        return result.jsonObject["applied"]?.jsonPrimitive?.content == "true"
    }

    override suspend fun unacknowledgedRotations(ownerId: String): List<MlsRotationReceipt> =
        json.decodeFromJsonElement(ListSerializer(MlsRotationReceipt.serializer()),
            request(ownerId, "unacked_rotations") {}).also { rows ->
            require(rows.all { canonical(it.conversationId) && canonical(it.commitId) })
        }

    override suspend fun markRotationAcknowledged(ownerId: String, receipt: MlsRotationReceipt) {
        check(request(ownerId, "mark_rotation_acknowledged") {
            put("conversation_id", receipt.conversationId)
            put("commit_id", receipt.commitId)
        }.jsonPrimitive.content == "true")
    }

    override suspend fun markRotationActivated(ownerId: String, receipt: MlsRotationReceipt) {
        check(request(ownerId, "mark_rotation_activated") {
            put("conversation_id", receipt.conversationId)
            put("commit_id", receipt.commitId)
        }.jsonPrimitive.content == "true")
    }

    override suspend fun reserveMembership(
        ownerId: String, conversationId: String, commitId: String,
        state: MlsConversationStateDto, toRevision: Int, toRoster: List<MlsWireRecipientDto>,
    ): MlsReservedMembership {
        ensureOwner(ownerId)
        require(canonical(conversationId) && canonical(commitId) && state.enabled &&
            state.epoch in 1 until Long.MAX_VALUE && state.membershipRevision > 0 &&
            toRevision >= state.membershipRevision && toRoster.size in 1..256 &&
            toRoster == toRoster.sortedWith(compareBy(MlsWireRecipientDto::userId,
                MlsWireRecipientDto::deviceId)))
        val result = request(ownerId, "reserve_membership") {
            put("conversation_id", conversationId)
            put("commit_id", commitId)
            put("enabled", state.enabled)
            put("group_id", state.groupId)
            put("from_epoch", state.epoch)
            put("from_membership_revision", state.membershipRevision)
            put("to_membership_revision", toRevision)
            put("to_roster", json.encodeToJsonElement(
                ListSerializer(MlsWireRecipientDto.serializer()), toRoster))
        }
        return json.decodeFromJsonElement(MlsReservedMembership.serializer(), result).also {
            require(it.ownerId == ownerId && it.intent.conversationId == conversationId &&
                it.intent.commitId == commitId && it.intent.groupId == state.groupId &&
                it.intent.fromEpoch == state.epoch &&
                it.intent.fromMembershipRevision == state.membershipRevision &&
                it.intent.toMembershipRevision == toRevision && it.intent.toRoster == toRoster)
        }
    }

    override suspend fun pendingMemberships(ownerId: String): List<MlsReservedMembership> =
        json.decodeFromJsonElement(ListSerializer(MlsReservedMembership.serializer()),
            request(ownerId, "pending_memberships") {}).also { rows ->
            require(rows.all { it.ownerId == ownerId && canonical(it.intent.conversationId) &&
                canonical(it.intent.commitId) })
        }

    override suspend fun prepareMembership(
        ownerId: String, conversationId: String, claimed: List<MlsClaimedKeyPackageDto>,
    ): MlsProtectedMembership {
        val result = request(ownerId, "prepare_membership") {
            put("conversation_id", conversationId)
            put("claimed", json.encodeToJsonElement(
                ListSerializer(MlsClaimedKeyPackageDto.serializer()), claimed))
        }
        return json.decodeFromJsonElement(MlsProtectedMembership.serializer(), result).also {
            require(it.ownerId == ownerId && it.prepared.conversationId == conversationId &&
                it.prepared.fromEpoch > 0 && it.prepared.fromRoster.isNotEmpty() &&
                it.prepared.roster.isNotEmpty() && it.prepared.wireVersion == 1)
        }
    }

    override suspend fun loadPreparedMembership(
        ownerId: String, conversationId: String,
    ): MlsProtectedMembership? = request(ownerId, "load_prepared_membership") {
        put("conversation_id", conversationId)
    }.takeUnless { it == JsonNull }
        ?.let { json.decodeFromJsonElement(MlsProtectedMembership.serializer(), it) }
        ?.also { require(it.ownerId == ownerId && it.prepared.conversationId == conversationId) }

    override suspend fun applyMembership(ownerId: String, row: MlsEpochCommitEventDto): Boolean {
        ensureOwner(ownerId)
        return request(ownerId, "apply_membership") {
            put("row", json.encodeToJsonElement(MlsEpochCommitEventDto.serializer(), row))
        }.jsonObject["applied"]?.jsonPrimitive?.content == "true"
    }

    override suspend fun unacknowledgedMemberships(ownerId: String): List<MlsRotationReceipt> =
        json.decodeFromJsonElement(ListSerializer(MlsRotationReceipt.serializer()),
            request(ownerId, "unacked_memberships") {}).also { rows ->
            require(rows.all { canonical(it.conversationId) && canonical(it.commitId) })
        }

    override suspend fun markMembershipAcknowledged(ownerId: String, receipt: MlsRotationReceipt) {
        check(request(ownerId, "mark_membership_acknowledged") {
            put("conversation_id", receipt.conversationId)
            put("commit_id", receipt.commitId)
        }.jsonPrimitive.content == "true")
    }

    override suspend fun markMembershipActivated(ownerId: String, receipt: MlsRotationReceipt) {
        check(request(ownerId, "mark_membership_activated") {
            put("conversation_id", receipt.conversationId)
            put("commit_id", receipt.commitId)
        }.jsonPrimitive.content == "true")
    }

    override suspend fun preparedForContent(
        ownerId: String, conversationId: String, clientId: String, content: ByteArray,
    ): MlsProtectedAttempt? {
        val result = request(ownerId, "prepared_for_content") {
            put("conversation_id", conversationId)
            put("client_id", clientId)
            put("content", Base64.Default.encode(content))
        }
        return result.takeUnless { it == JsonNull }
            ?.let { json.decodeFromJsonElement(MlsProtectedAttempt.serializer(), it) }
            ?.also { require(it.ownerId == ownerId && it.prepared.clientId == clientId &&
                it.prepared.conversationId == conversationId) }
    }

    override suspend fun prepareContent(
        ownerId: String, conversationId: String, clientId: String, content: ByteArray,
        state: MlsConversationStateDto,
    ): MlsProtectedAttempt {
        ensureOwner(ownerId)
        require(state.enabled)
        // The coordinator reads relay state again after the send policy. Reopen the owner-bound
        // signed tree and bind THIS exact state to it before the native ratchet; no comparison
        // ceremony or cached UI state is required to encrypt for a first-observed signer.
        val signed = localComparisonSnapshot(ownerId, conversationId)
        check(MlsDeviceRosterComparison.compare(ownerId, signed, state) != null &&
            signed.roster == state.roster && owner.userId.value == ownerId) {
            "MLS live roster or epoch changed"
        }
        val result = request(ownerId, "prepare_content") {
            put("conversation_id", conversationId)
            put("client_id", clientId)
            put("content", Base64.Default.encode(content))
            put("enabled", state.enabled)
            put("group_id", state.groupId)
            put("epoch", state.epoch)
            put("membership_revision", state.membershipRevision)
            put("roster", json.encodeToJsonElement(ListSerializer(MlsWireRecipientDto.serializer()),
                state.roster))
        }
        return json.decodeFromJsonElement(MlsProtectedAttempt.serializer(), result)
            .also { require(it.ownerId == ownerId && it.prepared.conversationId == conversationId &&
                it.prepared.clientId == clientId && it.prepared.groupId == state.groupId &&
                it.prepared.epoch == state.epoch &&
                it.prepared.membershipRevision == state.membershipRevision &&
                it.prepared.roster == state.roster && owner.userId.value == ownerId) }
    }

    override suspend fun load(clientId: String): MlsProtectedAttempt? {
        val ownerId = owner.userId.value ?: return null
        val result = request(ownerId, "load_content") { put("client_id", clientId) }
        return result.takeUnless { it == JsonNull }
            ?.let { json.decodeFromJsonElement(MlsProtectedAttempt.serializer(), it) }
            ?.also { require(it.ownerId == ownerId && it.prepared.clientId == clientId) }
    }

    override suspend fun pending(ownerId: String): List<MlsProtectedAttempt> =
        json.decodeFromJsonElement(ListSerializer(MlsProtectedAttempt.serializer()),
            request(ownerId, "pending") {})
            .also { require(it.all { attempt -> attempt.ownerId == ownerId }) }

    override suspend fun acknowledge(clientId: String, messageId: String, createdAt: Instant,
        deliveryOrder: Long, senderWasGroupAdmin: Boolean) {
        require(deliveryOrder > 0)
        val ownerId = owner.userId.value ?: error("No MLS owner")
        request(ownerId, "acknowledge") {
            put("client_id", clientId)
            put("message_id", messageId)
            put("created_at_us", createdAt.toEpochMicros())
            put("delivery_order", deliveryOrder)
            put("sender_was_group_admin", senderWasGroupAdmin)
        }
    }

    override suspend fun receiveCursor(ownerId: String, conversationId: String): MlsReceiveCursor? {
        val result = request(ownerId, "cursor") { put("conversation_id", conversationId) }
        return result.takeUnless { it == JsonNull }
            ?.let { json.decodeFromJsonElement(NativeCursor.serializer(), it) }
            ?.let { MlsReceiveCursor(it.deliveryOrder, it.messageId) }
    }

    override suspend fun stage(ownerId: String, row: MlsApplicationMessageDto): MlsOpenedApplicationMessage =
        openRow(ownerId, "stage", row)

    override suspend fun complete(ownerId: String, row: MlsApplicationMessageDto): MlsOpenedApplicationMessage =
        openRow(ownerId, "complete", row)

    private suspend fun openRow(
        ownerId: String, operation: String, row: MlsApplicationMessageDto,
    ): MlsOpenedApplicationMessage {
        ensureOwner(ownerId)
        val input = JsonObject(json.encodeToJsonElement(MlsApplicationMessageDto.serializer(), row)
            .jsonObject.toMutableMap().apply {
                remove("created_at")
                put("created_at_us", JsonPrimitive(row.createdAt.toEpochMicros()))
            })
        val opened = request(ownerId, operation) { put("row", input) }
        return json.decodeFromJsonElement(NativeOpened.serializer(), opened).toApplication()
            .also { require(it.messageId == row.id && it.conversationId == row.conversationId &&
                it.clientId == row.clientId && it.senderId == row.senderId &&
                it.senderDeviceId == row.senderDeviceId && it.groupId == row.groupId &&
                it.epoch == row.epoch && it.createdAt == row.createdAt &&
                it.deliveryOrder == row.deliveryOrder &&
                it.senderWasGroupAdmin == row.senderWasGroupAdmin) }
    }

    override suspend fun history(
        ownerId: String, conversationId: String, before: MlsHistoryCursor?, limit: Int,
    ): List<MlsOpenedApplicationMessage> {
        require(limit in 1..100)
        val rows = request(ownerId, "history") {
            put("conversation_id", conversationId)
            put("before_created_at_us", before?.createdAt?.let { JsonPrimitive(it.toEpochMicros()) } ?: JsonNull)
            put("before_message_id", before?.messageId?.let(::JsonPrimitive) ?: JsonNull)
            put("limit", limit)
        }
        return json.decodeFromJsonElement(ListSerializer(NativeOpened.serializer()), rows)
            .map { it.toApplication().also { message ->
                require(message.conversationId == conversationId && !message.isHidden)
            } }
    }

    override suspend fun hasCompleteDeliveryOrder(ownerId: String, conversationId: String): Boolean =
        request(ownerId, "has_complete_order") { put("conversation_id", conversationId) }
            .jsonPrimitive.boolean

    override suspend fun historyByDeliveryOrder(
        ownerId: String, conversationId: String, beforeOrder: Long?, limit: Int,
    ): List<MlsOpenedApplicationMessage> {
        require(limit in 1..100 && (beforeOrder == null || beforeOrder > 0))
        val rows = request(ownerId, "history_by_order") {
            put("conversation_id", conversationId)
            put("before_order", beforeOrder?.let(::JsonPrimitive) ?: JsonNull)
            put("limit", limit)
        }
        val opened = json.decodeFromJsonElement(ListSerializer(NativeOpened.serializer()), rows)
            .map(NativeOpened::toApplication)
        var previous = beforeOrder
        for (row in opened) {
            val order = row.deliveryOrder ?: error("Unordered native MLS history")
            require(row.conversationId == conversationId && !row.isHidden &&
                order > 0 && (previous == null || order < previous))
            previous = order
        }
        return opened
    }

    override suspend fun authenticatedRecord(
        ownerId: String, conversationId: String, messageId: String,
    ): MlsOpenedApplicationMessage? = request(ownerId, "history_record") {
        put("conversation_id", conversationId)
        put("message_id", messageId)
    }.takeUnless { it == JsonNull }?.let {
        json.decodeFromJsonElement(NativeOpened.serializer(), it).toApplication().also { opened ->
            require(opened.conversationId == conversationId && opened.messageId == messageId)
        }
    }

    override suspend fun indexedGroupTitle(
        ownerId: String, conversationId: String,
    ): MlsOpenedApplicationMessage? {
        ensureOwner(ownerId)
        require(canonical(conversationId))
        val result = request(ownerId, "indexed_group_title") { put("conversation_id", conversationId) }
        val opened = result.takeUnless { it == JsonNull }
            ?.let { json.decodeFromJsonElement(NativeOpened.serializer(), it).toApplication() }
        require(opened == null || opened.conversationId == conversationId &&
            opened.senderWasGroupAdmin && !opened.isHidden)
        ensureOwner(ownerId)
        return opened
    }

    override suspend fun mediaForClient(
        ownerId: String, conversationId: String, clientId: String,
    ): MlsOpenedApplicationMessage? = request(ownerId, "media_for_client") {
        put("conversation_id", conversationId)
        put("client_id", clientId)
    }.takeUnless { it == JsonNull }?.let {
        json.decodeFromJsonElement(NativeOpened.serializer(), it).toApplication().also { opened ->
            require(opened.conversationId == conversationId && opened.clientId == clientId)
        }
    }

    override suspend fun retain(
        ownerId: String, message: MlsOpenedApplicationMessage, source: MediaSource.Remote, timeMicros: Long,
    ) {
        require(timeMicros > 0 && MlsMediaReferences.forSource(message, source) != null)
        val result = request(ownerId, "retain_media") {
            put("conversation_id", message.conversationId)
            put("message_id", message.messageId)
            put("path", source.path)
            put("source", json.encodeToJsonElement(MediaSource.serializer(), source))
            put("downloaded_at_us", timeMicros)
        }
        check(result.jsonPrimitive.content == "true") { "Native MLS media retention was refused" }
    }

    override suspend fun page(ownerId: String, before: MlsRetainedMediaRow?, limit: Int): List<MlsRetainedMediaRow> {
        require(limit in 1..100)
        val result = request(ownerId, "retained_media_page") {
            put("before_downloaded_at_us", before?.downloadedAtMicros?.let(::JsonPrimitive) ?: JsonNull)
            put("before_path", before?.path?.let(::JsonPrimitive) ?: JsonNull)
            put("limit", limit)
        }
        return json.decodeFromJsonElement(ListSerializer(NativeRetainedMedia.serializer()), result)
            .map { it.toRow().also { row ->
                require(row.path.startsWith("mls/") && row.downloadedAtMicros > 0 &&
                    canonical(row.conversationId) && canonical(row.messageId))
            } }
    }

    override suspend fun forget(ownerId: String, path: String) {
        check(request(ownerId, "forget_retained_media") { put("path", path) }
            .jsonPrimitive.content == "true")
    }

    override suspend fun forgetAll(ownerId: String) {
        check(request(ownerId, "forget_all_retained_media") {}.jsonPrimitive.content == "true")
    }

    override suspend fun markSaved(ownerId: String, path: String) {
        check(request(ownerId, "mark_retained_media_saved") { put("path", path) }
            .jsonPrimitive.content == "true")
    }

    override suspend fun hideForMe(ownerId: String, conversationId: String, messageIds: List<String>) {
        require(messageIds.size in 1..100 && messageIds.distinct().size == messageIds.size)
        val result = request(ownerId, "hide_for_me") {
            put("conversation_id", conversationId)
            put("message_ids", buildJsonArray { messageIds.forEach { add(JsonPrimitive(it)) } })
        }
        check(result.jsonPrimitive.content == "true") { "Native MLS hide was refused" }
    }

    override suspend fun setStarred(ownerId: String, conversationId: String, messageId: String, starred: Boolean) {
        val result = request(ownerId, "set_starred") {
            put("conversation_id", conversationId)
            put("message_id", messageId)
            put("starred", starred)
        }
        check(result.jsonPrimitive.content == "true") { "Native MLS star update was refused" }
    }

    override suspend fun starred(ownerId: String, before: MlsHistoryCursor?, limit: Int): List<MlsOpenedApplicationMessage> {
        require(limit in 1..100)
        val rows = request(ownerId, "starred_page") {
            put("before_created_at_us", before?.createdAt?.let { JsonPrimitive(it.toEpochMicros()) } ?: JsonNull)
            put("before_message_id", before?.messageId?.let { JsonPrimitive(it) } ?: JsonNull)
            put("limit", limit)
        }
        return json.decodeFromJsonElement(ListSerializer(NativeOpened.serializer()), rows)
            .map { it.toApplication().also { message -> require(message.isStarred && !message.isHidden) } }
    }

    override suspend fun readDraft(ownerId: String, conversationId: String): ComposerDraft? {
        val result = request(ownerId, "read_draft") { put("conversation_id", conversationId) }
        return result.takeUnless { it == JsonNull }?.let {
            val bytes = Base64.Default.decode(it.jsonPrimitive.content)
            json.decodeFromString(ComposerDraft.serializer(), bytes.decodeToString())
        }
    }

    override suspend fun saveDraft(ownerId: String, conversationId: String, draft: ComposerDraft) {
        request(ownerId, "save_draft") {
            put("conversation_id", conversationId)
            put("content", Base64.Default.encode(
                json.encodeToString(ComposerDraft.serializer(), draft).encodeToByteArray()))
        }
    }

    override suspend fun clearDraft(ownerId: String, conversationId: String) {
        request(ownerId, "clear_draft") { put("conversation_id", conversationId) }
    }

    private suspend fun request(
        ownerId: String, operation: String, fields: JsonObjectBuilder.() -> Unit,
    ): JsonElement {
        ensureOwner(ownerId)
        val bytes = buildJsonObject {
            put("owner_id", ownerId)
            put("operation", operation)
            fields()
        }.toString().encodeToByteArray()
        val result = try {
            bridge.execute(ownerId, bytes)
        } finally {
            bytes.fill(0)
        }
        try {
            ensureOwner(ownerId)
            return json.parseToJsonElement(result.decodeToString())
        } finally {
            // JSON String/JsonElement copies are not zeroizable on the JVM; at least do not
            // retain the raw wire request/response buffers across the native call.
            result.fill(0)
        }
    }

    private fun ensureOwner(ownerId: String) {
        check(canonical(ownerId) && owner.userId.value == ownerId) { "MLS owner is unavailable" }
    }

    private fun canonical(value: String): Boolean =
        runCatching { Uuid.parse(value).toString() == value }.getOrDefault(false)

    private fun deviceId(value: String): Boolean =
        value.length in 8..128 && value.all { it.isLetterOrDigit() && it.code < 128 || it == '_' || it == '-' }
}
