@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.device.DeviceLifecycle
import com.metoly.metochat.core.data.device.MlsConversationDeviceEntry

/**
 * One public directory identity represented by the native OpenMLS tree.
 *
 * No private key, plaintext, serialized group state, or provider record crosses this boundary. The
 * values are only the BasicCredential identity projection needed to compare a native tree with the
 * server's currently approved device directory.
 */
internal data class MlsCommittedLeaf(
    val accountId: String,
    val deviceId: String,
    val keyVersion: Int,
    val signingKeyFingerprint: String,
)

/** Native's pre-encryption projection of the durable committed tree. */
internal class MlsNativeCommittedLeafSet(
    val epoch: Long,
    leaves: List<MlsCommittedLeaf>,
) {
    val leaves: List<MlsCommittedLeaf> = leaves
        .sortedWith(compareBy<MlsCommittedLeaf> { it.accountId }.thenBy { it.deviceId })
        .map { it.copy() }

    fun clear() = Unit
}

/** The directory/native checkpoint that authorizes one application-message preparation. */
internal class MlsCommittedLeafSetCheckpoint(
    val epoch: Long,
    leaves: List<MlsCommittedLeaf>,
    credentialReviewDeviceIds: Set<String> = emptySet(),
) {
    val leaves: List<MlsCommittedLeaf> = leaves
        .sortedWith(compareBy<MlsCommittedLeaf> { it.accountId }.thenBy { it.deviceId })
        .map { it.copy() }
    val credentialReviewDeviceIds: Set<String> = credentialReviewDeviceIds.toSet()

    fun sameMembership(other: MlsCommittedLeafSetCheckpoint): Boolean =
        epoch == other.epoch && leaves == other.leaves

    fun matchesNative(native: MlsNativeCommittedLeafSet): Boolean =
        epoch == native.epoch && leaves == native.leaves

    fun hasCredentialReview(): Boolean = credentialReviewDeviceIds.isNotEmpty()
}

/** Exact group route plus the public checkpoint that authorized preparation. */
internal class MlsOutgoingConversation(
    groupId: ByteArray,
    val checkpoint: MlsCommittedLeafSetCheckpoint,
) {
    private val storedGroupId = groupId.copyOf()

    fun copyGroupId(): ByteArray = storedGroupId.copyOf()

    fun clear() {
        storedGroupId.fill(0)
    }
}

/**
 * Resolves the directory projection against the native committed tree.
 *
 * Only active rows are expected in the set. Pending, revoked, replaced, and legacy-only rows are
 * retained by the RPC so they cannot be silently filtered into a new tree; if any such row remains
 * in native membership, or if an active row's credential/key generation differs, this returns null.
 */
internal fun directoryLeafSet(
    directory: List<MlsConversationDeviceEntry>,
    epoch: Long,
    credentialReviewDeviceIds: Set<String> = emptySet(),
): MlsCommittedLeafSetCheckpoint? {
    if (epoch < 0L) return null

    val rowsByIdentity = directory.groupBy { it.accountId to it.deviceId }
    if (rowsByIdentity.keys.any { it.first.isBlank() || it.second.isBlank() }) return null
    // A valid directory has one current row per account/device. Multiple active rows are an
    // ambiguity, not a reason to choose max(key_version) and continue.
    if (rowsByIdentity.values.any { rows -> rows.count { it.lifecycle == DeviceLifecycle.Active } > 1 }) return null

    val current = rowsByIdentity.mapValues { (_, rows) ->
        rows.maxByOrNull { it.keyVersion } ?: return null
    }
    val active = current.values.filter { it.lifecycle == DeviceLifecycle.Active }
    if (active.isEmpty()) return null

    val expected = active.map {
        MlsCommittedLeaf(
            accountId = it.accountId,
            deviceId = it.deviceId,
            keyVersion = it.keyVersion,
            signingKeyFingerprint = it.signingKeyFingerprint,
        )
    }
    return MlsCommittedLeafSetCheckpoint(
        epoch = epoch,
        leaves = expected,
        credentialReviewDeviceIds = credentialReviewDeviceIds,
    )
}

internal fun resolveCommittedLeafSet(
    directory: List<MlsConversationDeviceEntry>,
    native: MlsNativeCommittedLeafSet,
    credentialReviewDeviceIds: Set<String> = emptySet(),
): MlsCommittedLeafSetCheckpoint? {
    val expected = directoryLeafSet(directory, native.epoch, credentialReviewDeviceIds) ?: return null
    val committed = native.leaves
    return expected.takeIf { committed.size == committed.toSet().size && committed == it.leaves }
}

/**
 * Native leaf-set codec. It is a bounded public identity projection, not an MLS serialization.
 * Format: version byte, signed epoch, leaf count, then account/device/fingerprint frames and a
 * positive key version for every leaf. All fields are copied into strings and the input is cleared
 * by the platform adapter immediately after parsing.
 */
internal object MlsNativeCommittedLeafSetCodec {
    private const val VERSION = 1
    /** Matches the native group ceiling (`MAX_GROUP_LEAVES`); a lower cap would brick a grown group. */
    internal const val MAX_LEAVES = 150
    private const val MAX_FIELD_BYTES = 512
    private const val MAX_IDENTIFIER_BYTES = 128
    private const val MAX_FINGERPRINT_BYTES = 128

    fun parse(bytes: ByteArray): MlsNativeCommittedLeafSet? = runCatching {
        val reader = Reader(bytes)
        if (reader.byte() != VERSION) return null
        val epoch = reader.long()
        if (epoch < 0L) return null
        val count = reader.int()
        if (count !in 1..MAX_LEAVES) return null
        val leaves = mutableListOf<MlsCommittedLeaf>()
        repeat(count) {
            val accountId = reader.text(MAX_IDENTIFIER_BYTES) ?: error("invalid account")
            val deviceId = reader.text(MAX_IDENTIFIER_BYTES) ?: error("invalid device")
            val keyVersion = reader.int()
            val fingerprint = reader.text(MAX_FINGERPRINT_BYTES) ?: error("invalid fingerprint")
            if (keyVersion < 1 || accountId.isBlank() || deviceId.isBlank() || fingerprint.isBlank()) {
                error("invalid leaf")
            }
            leaves += MlsCommittedLeaf(accountId, deviceId, keyVersion, fingerprint)
        }
        if (!reader.exhausted()) return null
        val native = MlsNativeCommittedLeafSet(epoch, leaves)
        if (native.leaves.size != native.leaves.toSet().size) return null
        native
    }.getOrNull()

    private class Reader(private val bytes: ByteArray) {
        private var offset = 0

        fun exhausted(): Boolean = offset == bytes.size

        fun byte(): Int {
            if (offset >= bytes.size) error("truncated")
            return bytes[offset++].toInt() and 0xff
        }

        fun int(): Int {
            if (bytes.size - offset < 4) error("truncated")
            val value = ((bytes[offset].toInt() and 0xff) shl 24) or
                ((bytes[offset + 1].toInt() and 0xff) shl 16) or
                ((bytes[offset + 2].toInt() and 0xff) shl 8) or
                (bytes[offset + 3].toInt() and 0xff)
            offset += 4
            return value
        }

        fun long(): Long {
            if (bytes.size - offset < 8) error("truncated")
            var value = 0L
            repeat(8) { value = (value shl 8) or (bytes[offset++].toLong() and 0xff) }
            return value
        }

        fun text(maxBytes: Int): String? {
            val length = int()
            if (length <= 0 || length > maxBytes || length > MAX_FIELD_BYTES || length > bytes.size - offset) {
                return null
            }
            return bytes.copyOfRange(offset, offset + length).also { offset += length }
                .decodeToString(throwOnInvalidSequence = true)
        }
    }
}
