@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.database.dao.MetadataDao
import com.metoly.metochat.core.database.entity.MetadataEntity
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * The non-secret, durable receipt needed to finish a Welcome after native state is committed.
 *
 * The receipt contains no MLS key, ciphertext, or group state. It is nevertheless owner-bound and
 * exact: an acknowledgement retry may only use the same DS receipt, opaque GroupId, epoch, commit
 * hash, and local device that were accepted after native join. This prevents a failed network RPC
 * from forcing the caller to replay a Welcome or guess whether the server recorded the ack.
 */
internal data class MlsWelcomeAcknowledgement(
    val conversationId: String,
    val receiptId: String,
    val groupId: String,
    val epoch: Long,
    val commitHash: String,
    val deviceId: String,
    /** False until native has flushed the exact joined group state. */
    val joined: Boolean = false,
) {
    fun sameReceipt(other: MlsWelcomeAcknowledgement): Boolean =
        (conversationId.isEmpty() || other.conversationId.isEmpty() || conversationId == other.conversationId) &&
        receiptId == other.receiptId &&
            groupId == other.groupId &&
            epoch == other.epoch &&
            commitHash.equals(other.commitHash, ignoreCase = true) &&
            deviceId == other.deviceId
}

internal sealed interface MlsWelcomeAcknowledgementMutation {
    data object Applied : MlsWelcomeAcknowledgementMutation
    data object AlreadyExists : MlsWelcomeAcknowledgementMutation
    data object Conflict : MlsWelcomeAcknowledgementMutation
    data object InvalidInput : MlsWelcomeAcknowledgementMutation
    data object Unavailable : MlsWelcomeAcknowledgementMutation
}

internal sealed interface MlsWelcomeAcknowledgementPending {
    data class Available(val entries: List<MlsWelcomeAcknowledgement>) : MlsWelcomeAcknowledgementPending
    data object Unavailable : MlsWelcomeAcknowledgementPending
}

/** Durable local queue for DS Welcome acknowledgements. */
internal interface MlsWelcomeAcknowledgementStore {
    /** Records the receipt before native join; the row is not ack-eligible until [markJoined]. */
    suspend fun enqueue(entry: MlsWelcomeAcknowledgement): MlsWelcomeAcknowledgementMutation

    /** Promotes a staged receipt only after native has durably flushed the joined group. */
    suspend fun markJoined(entry: MlsWelcomeAcknowledgement): MlsWelcomeAcknowledgementMutation

    suspend fun pending(): MlsWelcomeAcknowledgementPending

    /** Idempotent removal after the server accepted the exact acknowledgement. */
    suspend fun delete(entry: MlsWelcomeAcknowledgement): MlsWelcomeAcknowledgementMutation
}

/**
 * Stores each pending ack in the existing owner-scoped metadata table. A separate metadata row per
 * receipt avoids read-modify-write races between two conversations and requires no plaintext MLS
 * table or migration. The owner id is duplicated inside the value so a stale row cannot cross an
 * owner transition even if database erasure is interrupted.
 */
internal class RoomMlsWelcomeAcknowledgementStore(
    private val metadata: MetadataDao,
    private val ownerId: () -> String?,
) : MlsWelcomeAcknowledgementStore {

    override suspend fun enqueue(entry: MlsWelcomeAcknowledgement): MlsWelcomeAcknowledgementMutation {
        val owner = currentOwner() ?: return MlsWelcomeAcknowledgementMutation.Unavailable
        if (!entry.isValid()) return MlsWelcomeAcknowledgementMutation.InvalidInput
        val name = metadataName(entry)
        return try {
            val existing = metadata.get(name)
            if (existing == null) {
                metadata.put(
                    MetadataEntity(
                        name = name,
                        value = json.encodeToString(
                            PendingAcknowledgementDto(
                                ownerId = owner,
                                conversationId = entry.conversationId,
                                receiptId = entry.receiptId,
                                groupId = entry.groupId,
                                epoch = entry.epoch,
                                commitHash = entry.commitHash.lowercase(),
                                deviceId = entry.deviceId,
                                joined = false,
                            ),
                        ),
                    ),
                )
                MlsWelcomeAcknowledgementMutation.Applied
            } else {
                val decoded = decode(existing)
                when {
                    decoded == null || decoded.ownerId != owner -> MlsWelcomeAcknowledgementMutation.Conflict
                    decoded.toDomain().sameReceipt(entry) -> MlsWelcomeAcknowledgementMutation.AlreadyExists
                    else -> MlsWelcomeAcknowledgementMutation.Conflict
                }
            }
        } catch (_: Exception) {
            MlsWelcomeAcknowledgementMutation.Unavailable
        }
    }

    override suspend fun markJoined(entry: MlsWelcomeAcknowledgement): MlsWelcomeAcknowledgementMutation {
        val owner = currentOwner() ?: return MlsWelcomeAcknowledgementMutation.Unavailable
        if (!entry.isValid()) return MlsWelcomeAcknowledgementMutation.InvalidInput
        val name = metadataName(entry)
        return try {
            val existing = metadata.get(name)?.let(::decode)
                ?: return MlsWelcomeAcknowledgementMutation.Conflict
            val existingEntry = existing.toDomain()
            if (existing.ownerId != owner || !existingEntry.sameReceipt(entry)) {
                return MlsWelcomeAcknowledgementMutation.Conflict
            }
            if (existing.joined) return MlsWelcomeAcknowledgementMutation.AlreadyExists
            metadata.put(
                MetadataEntity(
                    name = name,
                    value = json.encodeToString(existing.copy(joined = true)),
                ),
            )
            MlsWelcomeAcknowledgementMutation.Applied
        } catch (_: Exception) {
            MlsWelcomeAcknowledgementMutation.Unavailable
        }
    }

    override suspend fun pending(): MlsWelcomeAcknowledgementPending {
        val owner = currentOwner() ?: return MlsWelcomeAcknowledgementPending.Unavailable
        return try {
            val rows = metadata.observeByPrefix(METADATA_PREFIX).first()
            if (rows.size > MAX_PENDING_ACKS) return MlsWelcomeAcknowledgementPending.Unavailable
            val entries = rows.map { row ->
                val decoded = decode(row.value)
                    ?: return MlsWelcomeAcknowledgementPending.Unavailable
                if (decoded.ownerId != owner) return MlsWelcomeAcknowledgementPending.Unavailable
                decoded.toDomain().also { entry ->
                    if (!entry.isValid() || metadataName(entry) != row.name) {
                        return MlsWelcomeAcknowledgementPending.Unavailable
                    }
                }
            }.sortedWith(compareBy<MlsWelcomeAcknowledgement> { it.epoch }.thenBy { it.receiptId })
            MlsWelcomeAcknowledgementPending.Available(entries)
        } catch (_: Exception) {
            MlsWelcomeAcknowledgementPending.Unavailable
        }
    }

    override suspend fun delete(entry: MlsWelcomeAcknowledgement): MlsWelcomeAcknowledgementMutation {
        if (currentOwner() == null) return MlsWelcomeAcknowledgementMutation.Unavailable
        if (!entry.isValid()) return MlsWelcomeAcknowledgementMutation.InvalidInput
        return try {
            val existing = metadata.get(metadataName(entry))?.let(::decode)
                ?: return MlsWelcomeAcknowledgementMutation.Conflict
            if (existing.ownerId != currentOwner() ||
                !existing.toDomain().sameReceipt(entry) ||
                existing.joined != entry.joined
            ) {
                return MlsWelcomeAcknowledgementMutation.Conflict
            }
            metadata.delete(metadataName(entry))
            MlsWelcomeAcknowledgementMutation.Applied
        } catch (_: Exception) {
            MlsWelcomeAcknowledgementMutation.Unavailable
        }
    }

    private fun currentOwner(): String? = ownerId()?.takeIf { it.isNotBlank() && it.length <= MAX_IDENTIFIER }

    private fun decode(value: String): PendingAcknowledgementDto? =
        runCatching { json.decodeFromString<PendingAcknowledgementDto>(value) }.getOrNull()

    private fun MlsWelcomeAcknowledgement.isValid(): Boolean =
        // Rows written before the staged-then-promoted format have no conversation id; they remain
        // retryable because receipt/group/epoch/hash/device still bind the DS acknowledgement.
        (conversationId.isEmpty() || conversationId.isSafeComponent()) &&
            receiptId.isSafeComponent() &&
            groupId.isNotEmpty() && groupId.length <= MAX_GROUP_ID_TEXT &&
            epoch >= 1 &&
            commitHash.length == COMMIT_HASH_HEX_LENGTH &&
            commitHash.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' } &&
            deviceId.isSafeComponent()

    private fun String.isSafeComponent(): Boolean =
        isNotEmpty() && length <= MAX_IDENTIFIER && !any { it == '/' || it == '\n' || it == '\r' }

    private fun metadataName(entry: MlsWelcomeAcknowledgement): String =
        METADATA_PREFIX + entry.receiptId + "/" + entry.deviceId

    @Serializable
    private data class PendingAcknowledgementDto(
        val ownerId: String,
        val conversationId: String = "",
        val receiptId: String,
        val groupId: String,
        val epoch: Long,
        val commitHash: String,
        val deviceId: String,
        /** Defaults to true for rows written by the earlier post-join-only queue format. */
        val joined: Boolean = true,
    ) {
        fun toDomain(): MlsWelcomeAcknowledgement = MlsWelcomeAcknowledgement(
            conversationId = conversationId,
            receiptId = receiptId,
            groupId = groupId,
            epoch = epoch,
            commitHash = commitHash,
            deviceId = deviceId,
            joined = joined,
        )
    }

    private companion object {
        const val METADATA_PREFIX = "mls_pending_welcome_ack/"
        const val MAX_PENDING_ACKS = 256
        const val MAX_IDENTIFIER = 128
        const val MAX_GROUP_ID_TEXT = 1024
        const val COMMIT_HASH_HEX_LENGTH = 64
        val json = Json { ignoreUnknownKeys = false }
    }
}
