@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import kotlin.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A server envelope; its owner, timestamp and contents are NOT authenticated until AEAD opens. */
@Serializable
public data class MlsHistoryBackupRecordDto(
    @SerialName("message_id") val messageId: String,
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("sent_at") val sentAt: Instant,
    val nonce: String,
    val ciphertext: String,
)

/** Committed AEAD inventory; an uncommitted page of records is not recoverable history. */
@Serializable
public data class MlsHistoryBackupManifestDto(
    @SerialName("manifest_id") val manifestId: String,
    @SerialName("record_count") val recordCount: Int,
    val nonce: String,
    val ciphertext: String,
    @Serializable(with = InstantIso8601Serializer::class)
    @SerialName("invalidated_at") val invalidatedAt: Instant? = null,
)

/** Opaque, account-bound transport only. Never returns an MLS group or a native ratchet. */
public interface MlsHistoryBackupRemoteDataSource {
    /** Null means no backup set, NOT that an existing set has no records. Throws on auth failure. */
    public suspend fun keyId(deviceId: String): String?

    /** A lost reply can be resolved only by reading the EXACT existing sealed record back. */
    public suspend fun put(
        deviceId: String, conversationId: String, row: MlsHistoryBackupRecordDto, keyId: String,
    )

    /** Strict descending (sent_at,message_id) keyset; owner and device are server-derived. */
    public suspend fun page(
        deviceId: String, conversationId: String, beforeSentAt: Instant? = null,
        beforeId: String? = null, limit: Int = 100,
    ): List<MlsHistoryBackupRecordDto>

    /** Null until a complete, AEAD-authenticated per-chat inventory has been committed. */
    public suspend fun manifest(deviceId: String, conversationId: String): MlsHistoryBackupManifestDto?

    /** Compare-and-swap an inventory after every listed row has been uploaded. */
    public suspend fun putManifest(
        deviceId: String, conversationId: String, previousId: String?,
        manifest: MlsHistoryBackupManifestDto,
    )

    /** Bounded exact readback for lost writes and per-record native-history comparisons. */
    public suspend fun forIds(
        deviceId: String, conversationId: String, messageIds: List<String>,
    ): List<MlsHistoryBackupRecordDto>

    /** Bounded owner-only tombstone readback for uncertain replies and manifest reconciliation. */
    public suspend fun deletedIds(
        deviceId: String, conversationId: String, messageIds: List<String>,
    ): Set<String>

    /** Atomically tombstones IDs and removes ciphertext; replaces the entire manifest if the
     * client has the archive key, otherwise invalidates it (recovery fails closed). The previous
     * manifest ID is a mandatory CAS input, including null before the first manifest. */
    public suspend fun delete(
        deviceId: String, conversationId: String, messageIds: List<String>,
        previousId: String?, nextManifest: MlsHistoryBackupManifestDto? = null,
    ): Int
}
