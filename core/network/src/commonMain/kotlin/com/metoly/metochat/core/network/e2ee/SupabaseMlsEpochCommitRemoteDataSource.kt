@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import com.metoly.metochat.core.network.SupabaseJson
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlin.time.Instant
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

/** RPC-only envelope transport; no parsing, signing or trust decision over OpenMLS wires. */
internal class SupabaseMlsEpochCommitRemoteDataSource(
    private val supabase: SupabaseClient,
) : MlsEpochCommitRemoteDataSource {
    override suspend fun claimPackage(
        senderDeviceId: String, conversationId: String, commitId: String, fromEpoch: Long,
        recipientUserId: String, recipientDeviceId: String, expectedRevision: Long,
        expectedSignatureKey: String,
    ): MlsClaimedKeyPackageDto =
        supabase.postgrest.rpc("claim_mls_epoch_key_package", buildJsonObject {
            put("p_sender_device_id", senderDeviceId)
            put("p_conversation_id", conversationId)
            put("p_commit_id", commitId)
            put("p_from_epoch", fromEpoch)
            put("p_recipient_user_id", recipientUserId)
            put("p_recipient_device_id", recipientDeviceId)
            put("p_expected_revision", expectedRevision)
            put("p_expected_signature_key", expectedSignatureKey)
        }).decodeList<MlsClaimedKeyPackageDto>().single()

    override suspend fun claimPackages(
        senderDeviceId: String, conversationId: String, commitId: String, fromEpoch: Long,
        targets: List<MlsWireRecipientDto>,
    ): List<MlsClaimedKeyPackageDto> =
        supabase.postgrest.rpc("claim_mls_epoch_key_packages", buildJsonObject {
            put("p_sender_device_id", senderDeviceId)
            put("p_conversation_id", conversationId)
            put("p_commit_id", commitId)
            put("p_from_epoch", fromEpoch)
            put("p_targets", SupabaseJson.encodeToJsonElement(
                ListSerializer(MlsWireRecipientDto.serializer()), targets,
            ))
        }).decodeList<MlsClaimedKeyPackageDto>()

    override suspend fun publish(prepared: MlsPreparedEpochCommitDto): MlsEpochCommitDto {
        val response = supabase.postgrest.rpc("publish_mls_epoch_commit", buildJsonObject {
            put("p_sender_device_id", prepared.senderDeviceId)
            put("p_conversation_id", prepared.conversationId)
            put("p_commit_id", prepared.commitId)
            put("p_from_epoch", prepared.fromEpoch)
            put("p_group_id", prepared.groupId)
            put("p_membership_revision", prepared.membershipRevision)
            put("p_roster", SupabaseJson.encodeToJsonElement(
                ListSerializer(MlsWireRecipientDto.serializer()), prepared.roster,
            ))
            put("p_commit_wire", prepared.commitWire)
            put("p_welcome_recipients", SupabaseJson.encodeToJsonElement(
                ListSerializer(MlsWelcomeRecipientDto.serializer()), prepared.welcomeRecipients,
            ))
            put("p_welcome_wire", prepared.welcomeWire)
            put("p_wire_version", prepared.wireVersion)
        }).decodeAs<JsonElement>()
        val row = (response as? JsonArray)?.singleOrNull() ?: response
        check(row !is JsonNull) { "publish_mls_epoch_commit returned no row" }
        return SupabaseJson.decodeFromJsonElement(MlsEpochCommitDto.serializer(), row)
    }

    override suspend fun confirm(conversationId: String, commitId: String, senderDeviceId: String): MlsEpochCommitDto? =
        supabase.postgrest.rpc("confirm_mls_epoch_commit", buildJsonObject {
            put("p_conversation_id", conversationId)
            put("p_commit_id", commitId)
            put("p_sender_device_id", senderDeviceId)
        }).decodeList<MlsEpochCommitDto>().singleOrNull()

    override suspend fun welcome(conversationId: String, commitId: String, recipientDeviceId: String): MlsEpochWelcomeDto? =
        supabase.postgrest.rpc("get_mls_epoch_welcome", buildJsonObject {
            put("p_conversation_id", conversationId)
            put("p_commit_id", commitId)
            put("p_recipient_device_id", recipientDeviceId)
        }).decodeList<MlsEpochWelcomeDto>().singleOrNull()

    override suspend fun welcomeInbox(
        recipientDeviceId: String, beforeCreatedAt: Instant?, beforeCommitId: String?, limit: Int,
    ): List<MlsEpochWelcomeDto> =
        supabase.postgrest.rpc("get_mls_epoch_welcome_inbox", buildJsonObject {
            put("p_recipient_device_id", recipientDeviceId)
            put("p_before_created_at", beforeCreatedAt?.toString())
            put("p_before_commit_id", beforeCommitId)
            put("p_limit", limit)
        }).decodeList<MlsEpochWelcomeDto>()

    override suspend fun acknowledgedTargetActivationInbox(
        recipientDeviceId: String, beforeCreatedAt: Instant?, beforeCommitId: String?, limit: Int,
    ): List<MlsAckedTargetActivationHintDto> {
        require(recipientDeviceId.isNotBlank() && limit in 1..100 &&
            (beforeCreatedAt == null) == (beforeCommitId == null))
        val rows = supabase.postgrest.rpc("get_mls_acknowledged_target_activation_inbox", buildJsonObject {
            put("p_recipient_device_id", recipientDeviceId)
            put("p_before_created_at", beforeCreatedAt?.toString())
            put("p_before_commit_id", beforeCommitId)
            put("p_limit", limit)
        }).decodeList<MlsAckedTargetActivationHintDto>()
        return validateMlsAckedTargetActivationPage(rows, beforeCreatedAt, beforeCommitId, limit)
    }

    override suspend fun rejoinExitBoundary(
        recipientDeviceId: String, conversationId: String, commitId: String, packageRef: String,
    ): MlsGroupExitBoundaryDto? =
        supabase.postgrest.rpc("get_mls_group_rejoin_exit_boundary", buildJsonObject {
            put("p_recipient_device_id", recipientDeviceId)
            put("p_conversation_id", conversationId)
            put("p_commit_id", commitId)
            put("p_package_ref", packageRef)
        }).decodeList<MlsGroupExitBoundaryDto>().singleOrNull()

    override suspend fun pendingCommitInbox(
        recipientDeviceId: String, beforeCreatedAt: Instant?, beforeCommitId: String?, limit: Int,
    ): List<MlsPendingCommitInboxDto> {
        require(recipientDeviceId.isNotBlank() && limit in 1..100 &&
            (beforeCreatedAt == null) == (beforeCommitId == null))
        val rows = supabase.postgrest.rpc("get_mls_pending_commit_inbox", buildJsonObject {
            put("p_recipient_device_id", recipientDeviceId)
            put("p_before_created_at", beforeCreatedAt?.toString())
            put("p_before_commit_id", beforeCommitId)
            put("p_limit", limit)
        }).decodeList<MlsPendingCommitInboxDto>()
        // This read-only hint NEVER supplies a signed wire or performs an ACK. A bad page
        // stops foreground catch-up without skipping a native MLS transition.
        return validateMlsPendingCommitPage(rows, beforeCreatedAt, beforeCommitId, limit)
    }

    override suspend fun acknowledgeCommit(conversationId: String, commitId: String, recipientDeviceId: String): Boolean =
        supabase.postgrest.rpc("ack_mls_epoch_commit", buildJsonObject {
            put("p_conversation_id", conversationId)
            put("p_commit_id", commitId)
            put("p_recipient_device_id", recipientDeviceId)
        }).decodeAs<Boolean>()

    override suspend fun acknowledgeWelcome(conversationId: String, commitId: String, recipientDeviceId: String): Boolean =
        supabase.postgrest.rpc("ack_mls_epoch_welcome", buildJsonObject {
            put("p_conversation_id", conversationId)
            put("p_commit_id", commitId)
            put("p_recipient_device_id", recipientDeviceId)
        }).decodeAs<Boolean>()

    override suspend fun activate(conversationId: String, commitId: String, senderDeviceId: String): Boolean =
        supabase.postgrest.rpc("activate_mls_epoch_commit", buildJsonObject {
            put("p_conversation_id", conversationId)
            put("p_commit_id", commitId)
            put("p_sender_device_id", senderDeviceId)
        }).decodeAs<Boolean>()

    override suspend fun eventsAfter(
        conversationId: String, recipientDeviceId: String, afterDeliveryOrder: Long?, limit: Int,
    ): List<MlsEpochEventDto> {
        require(conversationId.isNotBlank() && recipientDeviceId.isNotBlank() &&
            (afterDeliveryOrder == null || afterDeliveryOrder > 0) && limit in 1..100)
        val rows = supabase.postgrest.rpc("get_mls_epoch_events_after", buildJsonObject {
            put("p_conversation_id", conversationId)
            put("p_recipient_device_id", recipientDeviceId)
            put("p_after_delivery_order", afterDeliveryOrder)
            put("p_limit", limit)
        }).decodeList<MlsEpochEventDto>()
        // A structurally malformed, reordered or mixed event is a hard stop. Native validation
        // of the actual signed MLS bytes and its SQLCipher transaction is still required.
        return validateMlsEpochEventPage(rows, conversationId, afterDeliveryOrder, limit)
    }
}

internal fun validateMlsEpochEventPage(
    rows: List<MlsEpochEventDto>, conversationId: String, afterDeliveryOrder: Long?, limit: Int,
): List<MlsEpochEventDto> {
    require(rows.size <= limit && limit in 1..100)
    var last = afterDeliveryOrder ?: 0L
    for (row in rows) {
        require(row.deliveryOrder > last)
        when (row.eventType) {
            "application" -> {
                val app = requireNotNull(row.applicationMessage)
                require(row.epochCommit == null && app.conversationId == conversationId &&
                    app.deliveryOrder == row.deliveryOrder && app.epoch > 0 && app.wireVersion == 1 &&
                    app.roster.isNotEmpty() && app.wire.isNotBlank())
            }
            "commit" -> {
                val commit = requireNotNull(row.epochCommit)
                require(row.applicationMessage == null && commit.conversationId == conversationId &&
                    commit.deliveryOrder == row.deliveryOrder && commit.fromEpoch > 0 &&
                    commit.fromEpoch < Long.MAX_VALUE && commit.toEpoch == commit.fromEpoch + 1 &&
                    commit.wireVersion == 1 &&
                    commit.fromRoster.isNotEmpty() && commit.toRoster.isNotEmpty() &&
                    commit.commitWire.isNotBlank())
            }
            else -> throw IllegalArgumentException("Unsupported MLS event type")
        }
        last = row.deliveryOrder
    }
    return rows
}

/** A stale/reordered target hint page cannot trigger partial native joins or activation. The
 * full Welcome and owner-bound native group are checked separately before any side effect. */
internal fun validateMlsAckedTargetActivationPage(
    rows: List<MlsAckedTargetActivationHintDto>, beforeCreatedAt: Instant?,
    beforeCommitId: String?, limit: Int,
): List<MlsAckedTargetActivationHintDto> {
    require(limit in 1..100 && rows.size <= limit &&
        (beforeCreatedAt == null) == (beforeCommitId == null))
    var time = beforeCreatedAt
    var id = beforeCommitId
    for (row in rows) {
        require(row.conversationId.isNotBlank() && row.commitId.isNotBlank() &&
            (time == null || row.createdAt < time || row.createdAt == time && row.commitId < id.orEmpty()))
        time = row.createdAt
        id = row.commitId
    }
    return rows
}

/** Guard cursor monotonicity even when a caller bypasses the foreground receiver. A relay page
 * is only a hint; the native ordered feed independently validates the real Commit. */
internal fun validateMlsPendingCommitPage(
    rows: List<MlsPendingCommitInboxDto>, beforeCreatedAt: Instant?,
    beforeCommitId: String?, limit: Int,
): List<MlsPendingCommitInboxDto> {
    require(limit in 1..100 && rows.size <= limit &&
        (beforeCreatedAt == null) == (beforeCommitId == null))
    var time = beforeCreatedAt
    var id = beforeCommitId
    for (row in rows) {
        require(row.conversationId.isNotBlank() && row.commitId.isNotBlank() && row.deliveryOrder > 0 &&
            (time == null || row.createdAt < time || row.createdAt == time && row.commitId < id.orEmpty()))
        time = row.createdAt
        id = row.commitId
    }
    return rows
}
