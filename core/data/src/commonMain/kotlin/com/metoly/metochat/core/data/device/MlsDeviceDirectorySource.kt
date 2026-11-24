@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

import com.metoly.metochat.core.data.e2ee.MlsRpcAttempt
import com.metoly.metochat.core.data.e2ee.MlsRemoteRejection
import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.e2ee.MlsFailureCode
import com.metoly.metochat.core.data.e2ee.mlsFailureCode
import com.metoly.metochat.core.data.e2ee.accepted
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.io.encoding.Base64
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

private val log = Logger.withTag("MlsDeviceDirectory")

/** One row of `public.mls_devices` as PostgREST returns it. */
@Serializable
internal data class MlsDeviceRowDto(
    @SerialName("device_id") val deviceId: String,
    @SerialName("key_version") val keyVersion: Int = 1,
    @SerialName("ciphersuite") val ciphersuite: String,
    @SerialName("signing_key_fingerprint") val signingKeyFingerprint: String,
    @SerialName("lifecycle") val lifecycle: String,
    @SerialName("user_id") val userId: String,
)

/** One row of `public.mls_device_key_history` as PostgREST returns it. */
@Serializable
internal data class MlsDeviceHistoryRowDto(
    @SerialName("device_id") val deviceId: String,
    @SerialName("key_version") val keyVersion: Int,
    @SerialName("signing_key_fingerprint") val signingKeyFingerprint: String,
    @SerialName("lifecycle") val lifecycle: String,
    @SerialName("change_kind") val changeKind: String,
    @SerialName("recorded_at") val recordedAt: String,
)

@Serializable
internal data class MlsKeyPackageRowDto(
    @SerialName("user_id") val userId: String,
    @SerialName("device_id") val deviceId: String,
    @SerialName("key_version") val keyVersion: Int,
    @SerialName("ciphersuite") val ciphersuite: String,
    @SerialName("key_package") val keyPackage: String,
)

@Serializable
internal data class MlsConversationDeviceRowDto(
    @SerialName("user_id") val userId: String,
    @SerialName("device_id") val deviceId: String,
    @SerialName("key_version") val keyVersion: Int,
    @SerialName("ciphersuite") val ciphersuite: String,
    @SerialName("signing_key_fingerprint") val signingKeyFingerprint: String,
    @SerialName("lifecycle") val lifecycle: String,
)

internal data class MlsKeyPackageEntry(
    val accountId: String,
    val deviceId: String,
    val keyVersion: Int,
    val ciphersuite: String,
    val keyPackage: String,
)

/** All registered device identities in one MLS-enabled conversation, including non-active rows. */
internal data class MlsConversationDeviceEntry(
    val accountId: String,
    val deviceId: String,
    val keyVersion: Int,
    val ciphersuite: String,
    val signingKeyFingerprint: String,
    val lifecycle: DeviceLifecycle,
)

@Serializable
internal data class MlsGroupStateEchoRowDto(
    @SerialName("user_id") val userId: String,
    @SerialName("device_id") val deviceId: String,
    @SerialName("key_version") val keyVersion: Int,
    @SerialName("signing_key_fingerprint") val signingKeyFingerprint: String,
    @SerialName("epoch") val epoch: Long,
    @SerialName("commit_seq") val commitSequence: Long,
    @SerialName("commit_hash") val commitHash: String,
    @SerialName("serialized_echo") val serializedEcho: String,
    @SerialName("updated_at") val updatedAt: String,
)

/** An opaque server echo row. Metadata is only a lookup hint until native verifies the signed frame. */
internal data class MlsGroupStateEchoEntry(
    val accountId: String,
    val deviceId: String,
    val keyVersion: Int,
    val signingKeyFingerprint: String,
    val epoch: Long,
    val commitSequence: Long,
    val commitHash: String,
    val serializedEcho: String,
    val updatedAt: String,
)

@Serializable
internal data class MlsGroupCommitReceiptDto(
    @SerialName("receipt_id") val receiptId: String,
    @SerialName("group_id") val groupId: String,
    @SerialName("epoch") val epoch: Long,
    @SerialName("commit_seq") val commitSeq: Long,
    @SerialName("claimed_prior_epoch") val claimedPriorEpoch: Long,
    @SerialName("supersedes_seq") val supersedesSeq: Long? = null,
    @SerialName("commit_hash") val commitHash: String,
    @SerialName("accepted_at") val acceptedAt: String,
)

internal data class MlsGroupCommitReceipt(
    val receiptId: String,
    val groupId: String,
    val epoch: Long,
    val commitSeq: Long,
    val claimedPriorEpoch: Long,
    val supersedesSeq: Long?,
    val commitHash: String,
    val acceptedAt: String,
)

@Serializable
internal data class MlsGroupCommitEventDto(
    @SerialName("receipt_id") val receiptId: String,
    @SerialName("group_id") val groupId: String,
    @SerialName("epoch") val epoch: Long,
    @SerialName("commit_seq") val commitSeq: Long,
    @SerialName("claimed_prior_epoch") val claimedPriorEpoch: Long,
    @SerialName("supersedes_seq") val supersedesSeq: Long? = null,
    @SerialName("superseded_by_seq") val supersededBySeq: Long? = null,
    @SerialName("commit") val commit: String,
    @SerialName("commit_hash") val commitHash: String,
    /** Null when the server redacted it: the event is not addressed to this caller (P03-096). */
    @SerialName("welcome") val welcome: String? = null,
    @SerialName("sender_user_id") val senderUserId: String,
    @SerialName("sender_device_id") val senderDeviceId: String,
    @SerialName("recipient_device_ids") val recipientDeviceIds: List<String> = emptyList(),
    @SerialName("accepted_at") val acceptedAt: String,
)

internal data class MlsGroupCommitEvent(
    val receiptId: String,
    val groupId: String,
    /** Sender-claimed target MLS epoch; never a server ordering cursor. */
    val epoch: Long,
    /** Authoritative DS order assigned under the per-group row lock. */
    val commitSeq: Long,
    /** Untrusted sender claim for the MLS state from which this Commit was built. */
    val claimedPriorEpoch: Long,
    /** Explicit protocol link to the earlier rejected candidate, not proof of cryptographic validity. */
    val supersedesSeq: Long?,
    /** DS-derived marker: a later event explicitly supersedes this row; checked before any decoding. */
    val supersededBySeq: Long? = null,
    val commit: String,
    val commitHash: String,
    val welcome: String,
    val senderAccountId: String,
    val senderDeviceId: String,
    val recipientDeviceIds: List<String> = emptyList(),
    val acceptedAt: String,
)

/** What the history row says happened, in the vocabulary the server uses. */
internal enum class KeyChangeKind { Registered, Approved, Revoked, Rotated, Updated }

/**
 * One entry of a device's published history (P02-015), as the client reads it.
 *
 * [fingerprint] is the key the device had **at that point**, not the key it has now — the whole reason the server keeps the table.
 */
internal data class DeviceKeyHistoryEntry(
    val deviceId: String,
    val keyVersion: Int,
    val fingerprint: String,
    val lifecycle: DeviceLifecycle,
    val kind: KeyChangeKind,
    val recordedAt: String,
)

/**
 * Events per call for [MlsDeviceDirectorySource.loadGroupCommitEventPage]. Deliberately the server's own default
 * (P03-049) rather than a client-chosen number: the RPC caps a response at `max_page` rows and ~8 MiB of base64,
 * so a smaller client request only adds round-trips and a larger one is refused with `EE029`.
 */
internal const val MlsGroupCommitEventPageSize: Int = 32

/** One extra result lets the caller detect and refuse a truncated/oversized echo roster. */
internal const val MlsGroupStateEchoReadLimit: Int = 256

private fun MlsGroupStateEchoRowDto.toGroupStateEchoEntry(): MlsGroupStateEchoEntry? {
    if (
        userId.isBlank() || userId.encodeToByteArray().size > 128 ||
        deviceId.isBlank() || deviceId.encodeToByteArray().size > 128 ||
        keyVersion < 1 || !signingKeyFingerprint.isSha256Fingerprint() ||
        epoch < 1 || commitSequence < 1 || !commitHash.isSha256Hex() || updatedAt.isBlank() ||
        serializedEcho.isBlank() || serializedEcho.length > 8192
    ) return null
    val frame = runCatching { Base64.Default.decode(serializedEcho) }.getOrNull() ?: return null
    val frameValid = frame.size in 1..4096 && Base64.Default.encode(frame) == serializedEcho
    frame.fill(0)
    if (!frameValid) return null
    return MlsGroupStateEchoEntry(
        accountId = userId,
        deviceId = deviceId,
        keyVersion = keyVersion,
        signingKeyFingerprint = signingKeyFingerprint,
        epoch = epoch,
        commitSequence = commitSequence,
        commitHash = commitHash.lowercase(),
        serializedEcho = serializedEcho,
        updatedAt = updatedAt,
    )
}

private fun String.isSha256Fingerprint(): Boolean =
    startsWith("SHA256:") && drop(7).isSha256Hex()

private fun String.isSha256Hex(): Boolean =
    length == 64 && all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }

/**
 * Reads the MLS directory and its history from the server.
 *
 * Both reads are **best-effort and non-fatal**: an installation that cannot reach the directory still has a ledger and a session, and crashing a settings screen over a
 * read it can retry would be worse than showing the last known state. What must never happen is a *wrong* answer, so an unparseable lifecycle is not guessed — the row is
 * dropped and reported, because a made-up state would become a made-up recipient.
 */
internal interface MlsDeviceDirectorySource {
    suspend fun loadDirectory(accountId: String): AppResult<List<DeviceDirectoryEntry>, String>
    suspend fun loadHistory(deviceId: String): AppResult<List<DeviceKeyHistoryEntry>, String>

    /** Public, unclaimed KeyPackages for active devices in one conversation. */
    suspend fun loadKeyPackages(conversationId: String): AppResult<List<MlsKeyPackageEntry>, String> =
        AppResult.Success(emptyList())

    /**
     * How many of this device's own packages the mailbox would currently offer: unclaimed, inside their
     * lifetime, on an active device row (ADR 0078 §1's refill input). Conversation-free by design, because
     * the ADR's foreground trigger has no conversation to ask about.
     */
    suspend fun loadKeyPackageStock(deviceId: String): AppResult<Int, String> =
        AppResult.Failure("MLS KeyPackage stock unavailable")

    /**
     * All directory identities participating in one MLS-enabled conversation, in one request. The result includes
     * non-active rows so a committed group leaf cannot be silently treated as active after revoke,
     * replacement, or a pending approval.
     *
     * The list is complete or the read fails: a row this build cannot interpret is reported as
     * [MlsFailureCode.DirectoryRowUnrecognized] rather than filtered out, because the commit path derives the
     * recipient set from exactly this list and a dropped row would read as a device that does not exist
     * (P03-021a).
     */
    suspend fun loadConversationDevices(conversationId: String): AppResult<List<MlsConversationDeviceEntry>, String> =
        AppResult.Failure("MLS conversation directory unavailable")

    suspend fun loadOrCreateGroupId(conversationId: String): AppResult<String, String> =
        AppResult.Failure("MLS group directory unavailable")

    suspend fun acceptGroupCommit(
        conversationId: String,
        groupId: String,
        epoch: Long,
        commit: String,
        commitHash: String,
        welcome: String,
        senderDeviceId: String,
        keyPackages: List<String>,
        claimedPriorEpoch: Long = epoch - 1,
        supersedesSeq: Long? = null,
    ): AppResult<MlsGroupCommitReceipt, String> = AppResult.Failure("MLS commit acceptance unavailable")

    /**
     * One bounded page of the conversation's group Commit events whose sender-claimed prior epoch
     * is at least [afterEpoch], ordered by authoritative DS sequence. [afterSequence] advances the
     * page within one unchanged local epoch after a rejected candidate; it never advances MLS state.
     *
     * The sequence cursor advances through ordered events independently from the local MLS epoch. An empty page
     * means no more rows match the supplied epoch/sequence filters; the coordinator may report caught up only when
     * no rejected candidate remains unresolved. A page must never be read as a complete history, because the server
     * caps a response by rows *and* by bytes and returns a lone oversized row to keep the cursor moving — so a
     * short page can mean "the cap was reached", not "there is nothing more" (P03-049).
     *
     * A row this build cannot interpret fails the read as [MlsFailureCode.GroupCommitRowUnrecognized] rather than
     * being skipped: skipping is how a member ends up trusting a group state that never saw an intermediate
     * Commit, which is the P03-021a rule applied to epochs.
     */
    suspend fun loadGroupCommitEventPage(
        conversationId: String,
        afterEpoch: Long,
        afterSequence: Long = 0,
    ): AppResult<List<MlsGroupCommitEvent>, String> = AppResult.Failure("MLS group commit events unavailable")

    /** Records recipient acknowledgement only after native OpenMLS has joined the exact event. */
    suspend fun acknowledgeGroupCommit(
        receiptId: String,
        groupId: String,
        epoch: Long,
        commitHash: String,
        deviceId: String,
    ): AppResult<Unit, String> = AppResult.Failure("MLS Welcome acknowledgement unavailable")

    /** Publishes an opaque signature only when its claimed tuple matches an accepted DS Commit. */
    suspend fun publishGroupStateEcho(
        conversationId: String,
        groupId: String,
        deviceId: String,
        epoch: Long,
        commitSequence: Long,
        commitHash: String,
        serializedEcho: String,
    ): AppResult<Unit, String> = AppResult.Failure("MLS group-state echo publication unavailable")

    /** Opaque active-device echo rows for one conversation/group; response is not complete-trust evidence. */
    suspend fun loadGroupStateEchoes(
        conversationId: String,
        groupId: String,
    ): AppResult<List<MlsGroupStateEchoEntry>, String> = AppResult.Failure("MLS group-state echo read unavailable")

    /** The registration RPCs are optional for non-Android targets and fail closed by default. */
    suspend fun requestChallenge(deviceId: String): AppResult<String, String> =
        AppResult.Failure("MLS device registration unavailable")

    suspend fun registerDevice(
        deviceId: String,
        keyVersion: Int,
        ciphersuite: String,
        signingKeyFingerprint: String,
        leafPublicKey: String,
        bindingSignature: String,
        proofSignature: String,
        challenge: String,
    ): AppResult<Unit, String> = AppResult.Failure("MLS device registration unavailable")

    /** [registerDevice] with the refusal typed; see [publishKeyPackageAttempt] for why the two exist side by side. */
    suspend fun registerDeviceAttempt(
        deviceId: String,
        keyVersion: Int,
        ciphersuite: String,
        signingKeyFingerprint: String,
        leafPublicKey: String,
        bindingSignature: String,
        proofSignature: String,
        challenge: String,
    ): MlsRpcAttempt = MlsRpcAttempt.Rejection(MlsRemoteRejection.Unclassified)

    suspend fun publishKeyPackage(
        deviceId: String,
        keyVersion: Int,
        ciphersuite: String,
        keyPackage: String,
    ): AppResult<Unit, String> = AppResult.Failure("MLS KeyPackage publication unavailable")

    /**
     * The same publication as [publishKeyPackage], typed (P03-011). Prefer it wherever the caller has to
     * decide *what to do next*, because the `String` error of [publishKeyPackage] says only that it failed.
     * The default refuses as unclassified — a fake or absent source never reports a permanent reason, which
     * is the safe direction: uncertainty stays retryable.
     */
    suspend fun publishKeyPackageAttempt(
        deviceId: String,
        keyVersion: Int,
        ciphersuite: String,
        keyPackage: String,
    ): MlsRpcAttempt = MlsRpcAttempt.Rejection(MlsRemoteRejection.Unclassified)

    suspend fun claimKeyPackage(
        deviceId: String,
        keyVersion: Int,
        keyPackage: String,
    ): AppResult<String, String> = AppResult.Failure("MLS KeyPackage claim unavailable")

    /**
     * Retires one of the caller's own device rows, for the exact key version that was on screen (P02-012,
     * P03-098). Typed like [registerDeviceAttempt], for the same reason: the flat [AppResult] cannot tell a
     * refusal that repeats to a caller who needs to know that the answer is already final.
     *
     * WHAT IT CHANGES, AND WHAT IT CANNOT. The server's `revoke_mls_device` sets `lifecycle = 'revoked'` and
     * `retired_at = now()`, and the `mls_devices_key_history` trigger records the transition — so after this
     * the device is no longer a recipient and no KeyPackage will be claimed for it. It does not touch any MLS
     * group: a leaf stays in a group until a commit removes it, which no function on this project performs
     * today (P03-102). Any wording that promises more than this would be describing an action that did not
     * happen, which is the failure mode P03-098 exists to prevent.
     *
     * The default refuses as unclassified, exactly as [publishKeyPackageAttempt] does: a fake or absent source
     * must not report a permanent reason, because retrying a permanent refusal is how a device list starts
     * lying about itself in the other direction.
     */
    suspend fun revokeDeviceAttempt(deviceId: String, keyVersion: Int): MlsRpcAttempt =
        MlsRpcAttempt.Rejection(MlsRemoteRejection.Unclassified)
}

internal class SupabaseMlsDeviceDirectorySource(
    private val supabase: SupabaseClient,
) : MlsDeviceDirectorySource {

    override suspend fun loadDirectory(accountId: String): AppResult<List<DeviceDirectoryEntry>, String> =
        suspendRunCatching {
            supabase.postgrest
                .from("mls_devices")
                .select(
                    Columns.list(
                        "device_id",
                        "key_version",
                        "ciphersuite",
                        "signing_key_fingerprint",
                        "lifecycle",
                        "user_id",
                    ),
                ) {
                    filter { eq("user_id", accountId) }
                }
                .decodeList<MlsDeviceRowDto>()
                .mapNotNull(::toDirectoryEntry)
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { failure ->
                log.w { "mls_devices read failed code=${failure.mlsFailureCode().value}" }
                AppResult.Failure("mls_devices read failed")
            },
        )

    override suspend fun loadHistory(deviceId: String): AppResult<List<DeviceKeyHistoryEntry>, String> =
        suspendRunCatching {
            supabase.postgrest
                .from("mls_device_key_history")
                .select(
                    Columns.list(
                        "device_id",
                        "key_version",
                        "signing_key_fingerprint",
                        "lifecycle",
                        "change_kind",
                        "recorded_at",
                    ),
                ) {
                    filter { eq("device_id", deviceId) }
                    // Ascending: the history reads forwards, and the first entry is what the device looked like when it arrived.
                    order("id", Order.ASCENDING)
                }
                .decodeList<MlsDeviceHistoryRowDto>()
                .mapNotNull(::toHistoryEntry)
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { failure ->
                log.w { "mls_device_key_history read failed code=${failure.mlsFailureCode().value}" }
                AppResult.Failure("mls_device_key_history read failed")
            },
        )

    override suspend fun loadKeyPackages(conversationId: String): AppResult<List<MlsKeyPackageEntry>, String> =
        suspendRunCatching {
            supabase.postgrest
                .rpc(
                    "get_mls_key_packages",
                    buildJsonObject { put("p_conversation_id", conversationId) },
                )
                .decodeList<MlsKeyPackageRowDto>()
                .mapNotNull { row ->
                    if (
                        row.userId.isBlank() || row.deviceId.isBlank() || row.keyPackage.isBlank() ||
                        row.ciphersuite !in DeviceBindingFormat.SUPPORTED_CIPHERSUITES
                    ) {
                        log.w { "invalid MLS KeyPackage row skipped code=${MlsFailureCode.InvalidInput.value}" }
                        null
                    } else {
                        MlsKeyPackageEntry(
                            accountId = row.userId,
                            deviceId = row.deviceId,
                            keyVersion = row.keyVersion,
                            ciphersuite = row.ciphersuite,
                            keyPackage = row.keyPackage,
                        )
                    }
                }
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { failure ->
                log.w { "mls KeyPackage read failed code=${failure.mlsFailureCode().value}" }
                AppResult.Failure("mls KeyPackage read failed")
            },
        )

    override suspend fun loadConversationDevices(conversationId: String): AppResult<List<MlsConversationDeviceEntry>, String> =
        suspendRunCatching {
            supabase.postgrest
                .rpc(
                    "get_mls_conversation_devices",
                    buildJsonObject { put("p_conversation_id", conversationId) },
                )
                .decodeList<MlsConversationDeviceRowDto>()
                .let { rows ->
                    // A row this build cannot interpret is a failed read, not a dropped device. The commit path
                    // decides who joins an MLS group from exactly this list, and a filtered row is indistinguishable
                    // from a device the directory never had — which is how a live device gets silently left out of an
                    // Add (P03-021a). Refusing keeps the omission loud and retryable instead.
                    val entries = ArrayList<MlsConversationDeviceEntry>(rows.size)
                    for (index in rows.indices) {
                        val entry = toConversationDeviceEntry(rows[index])
                        if (entry == null) {
                            return@let AppResult.Failure(
                                "MLS conversation device directory row $index unrecognized code=" +
                                    MlsFailureCode.DirectoryRowUnrecognized.value,
                            )
                        }
                        entries += entry
                    }
                    AppResult.Success(entries)
                }
        }.fold(
            onSuccess = { it },
            onFailure = { failure ->
                log.w { "MLS conversation device directory read failed code=${failure.mlsFailureCode().value}" }
                AppResult.Failure("MLS conversation device directory read failed")
            },
        )

    override suspend fun loadOrCreateGroupId(conversationId: String): AppResult<String, String> =
        rpcText(
            "get_or_create_mls_group",
            buildJsonObject { put("p_conversation_id", conversationId) },
        )

    override suspend fun acceptGroupCommit(
        conversationId: String,
        groupId: String,
        epoch: Long,
        commit: String,
        commitHash: String,
        welcome: String,
        senderDeviceId: String,
        keyPackages: List<String>,
        claimedPriorEpoch: Long,
        supersedesSeq: Long?,
    ): AppResult<MlsGroupCommitReceipt, String> =
        suspendRunCatching {
            val rows = supabase.postgrest.rpc(
                "accept_mls_group_commit",
                buildJsonObject {
                    put("p_conversation_id", conversationId)
                    put("p_group_id", groupId)
                    put("p_epoch", epoch)
                    put("p_commit", commit)
                    put("p_commit_hash", commitHash)
                    put("p_welcome", welcome)
                    put("p_sender_device_id", senderDeviceId)
                    put("p_key_packages", buildJsonArray { keyPackages.forEach { add(JsonPrimitive(it)) } })
                    put("p_claimed_prior_epoch", claimedPriorEpoch)
                    supersedesSeq?.let { put("p_supersedes_seq", it) }
                },
            ).decodeList<MlsGroupCommitReceiptDto>()
            rows.singleOrNull()?.let { row ->
                MlsGroupCommitReceipt(
                    receiptId = row.receiptId,
                    groupId = row.groupId,
                    epoch = row.epoch,
                    commitSeq = row.commitSeq,
                    claimedPriorEpoch = row.claimedPriorEpoch,
                    supersedesSeq = row.supersedesSeq,
                    commitHash = row.commitHash,
                    acceptedAt = row.acceptedAt,
                )
            } ?: error("accept_mls_group_commit returned no receipt")
        }.fold(
            onSuccess = { AppResult.Success(it) },
            onFailure = { failure ->
                log.w { "MLS commit acceptance failed code=${failure.mlsFailureCode().value}" }
                AppResult.Failure("MLS commit acceptance failed")
            },
        )

    override suspend fun loadGroupCommitEventPage(
        conversationId: String,
        afterEpoch: Long,
        afterSequence: Long,
    ): AppResult<List<MlsGroupCommitEvent>, String> =
        suspendRunCatching {
            supabase.postgrest
                .rpc(
                    "get_mls_group_commit_events",
                    buildJsonObject {
                        put("p_conversation_id", conversationId)
                        put("p_after_epoch", afterEpoch)
                        put("p_after_sequence", afterSequence)
                        put("p_limit", MlsGroupCommitEventPageSize)
                    },
                ).decodeList<MlsGroupCommitEventDto>()
                .let { rows ->
                    // An unreadable event used to be `mapNotNull`-ed away and the shortened list returned as
                    // Success, so a sync round could report a group as caught up while an epoch in the middle of
                    // it was never joined. Refusing puts the hole where it can be acted on (P03-049).
                    val events = ArrayList<MlsGroupCommitEvent>(rows.size)
                    for (index in rows.indices) {
                        val event = toGroupCommitEvent(rows[index])
                        if (
                            event == null ||
                            event.commitSeq <= afterSequence ||
                            event.claimedPriorEpoch < afterEpoch.coerceAtLeast(0) ||
                            events.lastOrNull()?.commitSeq?.let { event.commitSeq <= it } == true
                        ) {
                            return@let AppResult.Failure(
                                "MLS group commit event row $index unrecognized code=" +
                                    MlsFailureCode.GroupCommitRowUnrecognized.value,
                            )
                        }
                        events += event
                    }
                    AppResult.Success(events)
                }
        }.fold(
            onSuccess = { it },
            onFailure = { failure ->
                log.w { "MLS group commit event page read failed code=${failure.mlsFailureCode().value}" }
                AppResult.Failure("MLS group commit event page read failed")
            },
        )

    private fun toGroupCommitEvent(row: MlsGroupCommitEventDto): MlsGroupCommitEvent? {
        // NULL Welcome is the server's deliberate recipient redaction (P03-096); an empty Welcome is also
        // valid for a Commit that has no invitation. A missing Welcome only becomes an error if an unjoined
        // target device actually needs those bytes. Neither shape may make the event row disappear.
        if (
            row.groupId.isBlank() || row.commit.isBlank() || row.commitHash.length != 64 ||
            row.commitHash.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' } ||
            row.senderDeviceId.isBlank() || row.senderUserId.isBlank() || row.receiptId.isBlank() ||
            row.epoch < 1 || row.commitSeq < 1 || row.claimedPriorEpoch < 0 ||
            row.claimedPriorEpoch == Long.MAX_VALUE || row.epoch != row.claimedPriorEpoch + 1 ||
            row.supersedesSeq?.let { it < 1 || it >= row.commitSeq } == true ||
            row.supersededBySeq?.let { it <= row.commitSeq } == true ||
            row.acceptedAt.isBlank()
        ) {
            return null
        }
        return MlsGroupCommitEvent(
            receiptId = row.receiptId,
            groupId = row.groupId,
            epoch = row.epoch,
            commitSeq = row.commitSeq,
            claimedPriorEpoch = row.claimedPriorEpoch,
            supersedesSeq = row.supersedesSeq,
            supersededBySeq = row.supersededBySeq,
            commit = row.commit,
            commitHash = row.commitHash,
            welcome = row.welcome.orEmpty(),
            senderAccountId = row.senderUserId,
            senderDeviceId = row.senderDeviceId,
            recipientDeviceIds = row.recipientDeviceIds
                .filter { it.isNotBlank() }
                .distinct(),
            acceptedAt = row.acceptedAt,
        )
    }

    override suspend fun acknowledgeGroupCommit(
        receiptId: String,
        groupId: String,
        epoch: Long,
        commitHash: String,
        deviceId: String,
    ): AppResult<Unit, String> =
        suspendRunCatching {
            supabase.postgrest.rpc(
                "acknowledge_mls_group_commit",
                buildJsonObject {
                    put("p_receipt_id", receiptId)
                    put("p_group_id", groupId)
                    put("p_epoch", epoch)
                    put("p_commit_hash", commitHash)
                    put("p_device_id", deviceId)
                },
            )
        }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { failure ->
                log.w { "MLS Welcome acknowledgement failed code=${failure.mlsFailureCode().value}" }
                AppResult.Failure("MLS Welcome acknowledgement failed")
            },
        )

    override suspend fun publishGroupStateEcho(
        conversationId: String,
        groupId: String,
        deviceId: String,
        epoch: Long,
        commitSequence: Long,
        commitHash: String,
        serializedEcho: String,
    ): AppResult<Unit, String> =
        suspendRunCatching {
            supabase.postgrest.rpc(
                "publish_mls_group_state_echo",
                buildJsonObject {
                    put("p_conversation_id", conversationId)
                    put("p_group_id", groupId)
                    put("p_device_id", deviceId)
                    put("p_epoch", epoch)
                    put("p_commit_seq", commitSequence)
                    put("p_commit_hash", commitHash)
                    put("p_serialized_echo", serializedEcho)
                },
            )
        }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { failure ->
                log.w { "MLS group-state echo publication failed code=${failure.mlsFailureCode().value}" }
                AppResult.Failure("MLS group-state echo publication failed")
            },
        )

    override suspend fun loadGroupStateEchoes(
        conversationId: String,
        groupId: String,
    ): AppResult<List<MlsGroupStateEchoEntry>, String> =
        suspendRunCatching {
            supabase.postgrest.rpc(
                "get_mls_group_state_echoes",
                buildJsonObject {
                    put("p_conversation_id", conversationId)
                    put("p_group_id", groupId)
                },
            ).decodeList<MlsGroupStateEchoRowDto>()
        }.fold(
            onSuccess = { rows ->
                if (rows.size > MlsGroupStateEchoReadLimit) {
                    log.w { "MLS group-state echo response exceeded bound code=${MlsFailureCode.InvalidInput.value}" }
                    return@fold AppResult.Failure("MLS group-state echo response exceeded bound")
                }
                val entries = ArrayList<MlsGroupStateEchoEntry>(rows.size)
                val seen = mutableSetOf<Pair<String, String>>()
                for ((index, row) in rows.withIndex()) {
                    val entry = row.toGroupStateEchoEntry()
                    if (entry == null || !seen.add(entry.accountId to entry.deviceId)) {
                        log.w { "MLS group-state echo row $index unrecognized code=${MlsFailureCode.InvalidInput.value}" }
                        return@fold AppResult.Failure("MLS group-state echo row unrecognized")
                    }
                    entries += entry
                }
                AppResult.Success(entries)
            },
            onFailure = { failure ->
                log.w { "MLS group-state echo read failed code=${failure.mlsFailureCode().value}" }
                AppResult.Failure("MLS group-state echo read failed")
            },
        )

    override suspend fun requestChallenge(deviceId: String): AppResult<String, String> =
        rpcText("request_mls_device_challenge", buildJsonObject { put("p_device_id", deviceId) })

    override suspend fun registerDevice(
        deviceId: String,
        keyVersion: Int,
        ciphersuite: String,
        signingKeyFingerprint: String,
        leafPublicKey: String,
        bindingSignature: String,
        proofSignature: String,
        challenge: String,
    ): AppResult<Unit, String> {
        val attempt = registerDeviceAttempt(
            deviceId = deviceId,
            keyVersion = keyVersion,
            ciphersuite = ciphersuite,
            signingKeyFingerprint = signingKeyFingerprint,
            leafPublicKey = leafPublicKey,
            bindingSignature = bindingSignature,
            proofSignature = proofSignature,
            challenge = challenge,
        )
        return if (attempt.accepted) {
            AppResult.Success(Unit)
        } else {
            AppResult.Failure("MLS device registration failed")
        }
    }

    override suspend fun registerDeviceAttempt(
        deviceId: String,
        keyVersion: Int,
        ciphersuite: String,
        signingKeyFingerprint: String,
        leafPublicKey: String,
        bindingSignature: String,
        proofSignature: String,
        challenge: String,
    ): MlsRpcAttempt =
        suspendRunCatching {
            supabase.postgrest.rpc(
                "register_mls_device",
                buildJsonObject {
                    put("p_device_id", deviceId)
                    put("p_key_version", keyVersion)
                    put("p_ciphersuite", ciphersuite)
                    put("p_signing_key_fingerprint", signingKeyFingerprint)
                    put("p_leaf_public_key", leafPublicKey)
                    put("p_binding_signature", bindingSignature)
                    put("p_proof_signature", proofSignature)
                    put("p_challenge", challenge)
                },
            )
        }.fold(
            onSuccess = { MlsRpcAttempt.Accepted },
            onFailure = {
                MlsRpcAttempt.Rejection(
                    MlsRemoteRejection.fromThrowable(rpc = "register_mls_device", throwable = it),
                )
            },
        )

    override suspend fun loadKeyPackageStock(deviceId: String): AppResult<Int, String> =
        suspendRunCatching {
            supabase.postgrest
                .rpc(
                    "get_mls_key_package_stock",
                    buildJsonObject { put("p_device_id", deviceId) },
                )
                .decodeAs<JsonElement>()
        }.fold(
            // A missing count stays a failure. Guessing 0 would fire a publish burst on every resume and
            // guessing "stocked" would let a device run dry, so neither default is allowed; 0 itself is a
            // legitimate answer and is returned unchanged.
            onSuccess = { value ->
                val count = (value as? JsonPrimitive)?.contentOrNull?.trim()?.toIntOrNull()
                if (count == null || count < 0) {
                    AppResult.Failure("get_mls_key_package_stock returned no count")
                } else {
                    AppResult.Success(count)
                }
            },
            onFailure = { AppResult.Failure("MLS KeyPackage stock unavailable") },
        )

    override suspend fun publishKeyPackage(
        deviceId: String,
        keyVersion: Int,
        ciphersuite: String,
        keyPackage: String,
    ): AppResult<Unit, String> {
        val attempt = publishKeyPackageAttempt(
            deviceId = deviceId,
            keyVersion = keyVersion,
            ciphersuite = ciphersuite,
            keyPackage = keyPackage,
        )
        // The prose is unchanged on purpose: some caller compares it. Only the typed path gained detail.
        return if (attempt.accepted) {
            AppResult.Success(Unit)
        } else {
            AppResult.Failure("MLS KeyPackage publication failed")
        }
    }

    /**
     * The single place this RPC's exception is seen, and therefore the only place its SQLSTATE can be read —
     * the reason the typed path lives here rather than being reconstructed downstream. Classification adds no
     * server text to a log; it turns the code into one of this module's own [MlsFailureCode]s.
     */
    override suspend fun publishKeyPackageAttempt(
        deviceId: String,
        keyVersion: Int,
        ciphersuite: String,
        keyPackage: String,
    ): MlsRpcAttempt =
        suspendRunCatching {
            supabase.postgrest.rpc(
                "publish_mls_key_package",
                buildJsonObject {
                    put("p_device_id", deviceId)
                    put("p_key_version", keyVersion)
                    put("p_ciphersuite", ciphersuite)
                    put("p_key_package", keyPackage)
                },
            )
        }.fold(
            onSuccess = { MlsRpcAttempt.Accepted },
            onFailure = {
                MlsRpcAttempt.Rejection(
                    MlsRemoteRejection.fromThrowable(rpc = "publish_mls_key_package", throwable = it),
                )
            },
        )

    override suspend fun claimKeyPackage(
        deviceId: String,
        keyVersion: Int,
        keyPackage: String,
    ): AppResult<String, String> =
        rpcText(
            "claim_mls_key_package",
            buildJsonObject {
                put("p_device_id", deviceId)
                put("p_key_version", keyVersion)
                put("p_key_package", keyPackage)
            },
        )

    // `revoke_mls_device` returns void, so there is nothing to decode and no `decodeAs` to reach for: `rpc` is
    // a suspend call that has already executed by the time it hands back a PostgrestResult. A raised exception
    // (EE401, EE022) arrives as a refusal and is classified, which is the whole reason this call site exists
    // rather than a bare `rpcText`.
    override suspend fun revokeDeviceAttempt(deviceId: String, keyVersion: Int): MlsRpcAttempt =
        suspendRunCatching {
            supabase.postgrest.rpc(
                "revoke_mls_device",
                buildJsonObject {
                    put("p_device_id", deviceId)
                    put("p_key_version", keyVersion)
                },
            )
        }.fold(
            onSuccess = { MlsRpcAttempt.Accepted },
            onFailure = {
                MlsRpcAttempt.Rejection(
                    MlsRemoteRejection.fromThrowable(rpc = "revoke_mls_device", throwable = it),
                )
            },
        )

    private suspend fun rpcText(function: String, parameters: JsonObject): AppResult<String, String> =
        suspendRunCatching {
            supabase.postgrest.rpc(function, parameters).decodeAs<JsonElement>()
        }.fold(
            onSuccess = { value ->
                val text = (value as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                if (text == null) AppResult.Failure("$function returned no text") else AppResult.Success(text)
            },
            onFailure = { AppResult.Failure("$function failed") },
        )
}

/**
 * Directory row → the client's entry, or `null` when the state is one this build does not understand.
 *
 * Dropping is the safe direction: an unknown lifecycle treated as `PendingApproval` would quietly make a device *not* a recipient (fine), but treated as anything
 * sendable would make an unknown state a sender. Neither guess is worth making, so the row is reported and left out — the directory read is not the authority on whether
 * the device exists, only on what state it is in.
 */
internal fun toConversationDeviceEntry(row: MlsConversationDeviceRowDto): MlsConversationDeviceEntry? {
    val lifecycle = parseLifecycle(row.lifecycle)
    if (
        row.userId.isBlank() ||
        row.deviceId.isBlank() ||
        row.keyVersion < 1 ||
        row.signingKeyFingerprint.isBlank() ||
        row.ciphersuite !in DeviceBindingFormat.SUPPORTED_CIPHERSUITES ||
        lifecycle == null
    ) {
        log.w { "unrecognized MLS conversation device row code=${MlsFailureCode.DirectoryRowUnrecognized.value}" }
        return null
    }
    return MlsConversationDeviceEntry(
        accountId = row.userId,
        deviceId = row.deviceId,
        keyVersion = row.keyVersion,
        ciphersuite = row.ciphersuite,
        signingKeyFingerprint = row.signingKeyFingerprint,
        lifecycle = lifecycle,
    )
}

internal fun toDirectoryEntry(row: MlsDeviceRowDto): DeviceDirectoryEntry? {
    val lifecycle = parseLifecycle(row.lifecycle)
    if (lifecycle == null) {
        log.w { "unknown device lifecycle row skipped code=${MlsFailureCode.InvalidInput.value}" }
        return null
    }
    if (row.ciphersuite !in DeviceBindingFormat.SUPPORTED_CIPHERSUITES) {
        log.w { "unsupported device ciphersuite row skipped code=${MlsFailureCode.InvalidInput.value}" }
        return null
    }
    if (row.signingKeyFingerprint.isBlank() || row.deviceId.isBlank()) {
        log.w { "incomplete directory row skipped code=${MlsFailureCode.InvalidInput.value}" }
        return null
    }
    return DeviceDirectoryEntry(
        binding = DeviceBinding(deviceId = row.deviceId, signingKeyFingerprint = row.signingKeyFingerprint),
        lifecycle = lifecycle,
        version = row.keyVersion,
        ciphersuite = row.ciphersuite,
    )
}

internal fun toHistoryEntry(row: MlsDeviceHistoryRowDto): DeviceKeyHistoryEntry? {
    val lifecycle = parseLifecycle(row.lifecycle) ?: return null
    val kind = when (row.changeKind) {
        "registered" -> KeyChangeKind.Registered
        "approved" -> KeyChangeKind.Approved
        "revoked" -> KeyChangeKind.Revoked
        "rotated" -> KeyChangeKind.Rotated
        "updated" -> KeyChangeKind.Updated
        else -> {
            log.w { "unknown change_kind row skipped code=${MlsFailureCode.InvalidInput.value}" }
            return null
        }
    }
    if (row.signingKeyFingerprint.isBlank()) return null
    return DeviceKeyHistoryEntry(
        deviceId = row.deviceId,
        keyVersion = row.keyVersion,
        fingerprint = row.signingKeyFingerprint,
        lifecycle = lifecycle,
        kind = kind,
        recordedAt = row.recordedAt,
    )
}

internal fun parseLifecycle(value: String): DeviceLifecycle? = when (value) {
    "pending_approval" -> DeviceLifecycle.PendingApproval
    "active" -> DeviceLifecycle.Active
    "revoked" -> DeviceLifecycle.Revoked
    "replaced" -> DeviceLifecycle.Replaced
    "legacy_only" -> DeviceLifecycle.LegacyOnly
    else -> null
}
