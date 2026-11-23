@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.device.DeviceKeyRecord
import com.metoly.metochat.core.data.device.DeviceLifecycle
import com.metoly.metochat.core.data.device.KeyHistoryRepository
import com.metoly.metochat.core.data.device.MlsConversationDeviceEntry
import com.metoly.metochat.core.data.device.MlsGroupStateEchoEntry
import kotlin.io.encoding.Base64

/**
 * Untrusted state statement decoded from the signed echo frame. It must pass the configured
 * signature verifier against an independently pinned device key before it can become comparison
 * input; the frame alone is never proof of identity.
 *
 * Group ids use the canonical base64 text used by the MLS directory. Hashes are uppercase or
 * lowercase hexadecimal SHA-256 strings, normalized before comparison.
 */
internal data class MlsGroupStateEchoCandidate(
    val accountId: String,
    val deviceId: String,
    val groupIdBase64: String,
    val epoch: Long,
    val commitSequence: Long,
    val commitHashHex: String,
    val epochAuthenticatorFingerprintHex: String,
    val serializedEcho: ByteArray,
)

internal fun interface MlsGroupStateEchoSignatureVerifier {
    /** Must verify the signature and every candidate field against [trustedFingerprint]. */
    suspend fun verify(candidate: MlsGroupStateEchoCandidate, trustedFingerprint: String): Boolean
}

/** Only produced after the configured verifier accepts the statement; production must use native verification. */
internal class MlsAuthenticatedGroupStateEcho private constructor(
    val accountId: String,
    val deviceId: String,
    val groupId: String,
    val epoch: Long,
    val commitSequence: Long,
    val commitHashHex: String,
    val epochAuthenticatorFingerprintHex: String,
) {
    companion object {
        suspend fun authenticate(
            candidate: MlsGroupStateEchoCandidate,
            trustedSigningKeyFingerprint: String,
            verifier: MlsGroupStateEchoSignatureVerifier,
        ): MlsAuthenticatedGroupStateEcho? {
            if (!candidate.isWellFormed() || !trustedSigningKeyFingerprint.isTrustedFingerprint()) return null
            if (!verifier.verify(candidate, trustedSigningKeyFingerprint)) return null
            return MlsAuthenticatedGroupStateEcho(
                accountId = candidate.accountId,
                deviceId = candidate.deviceId,
                groupId = candidate.groupIdBase64,
                epoch = candidate.epoch,
                commitSequence = candidate.commitSequence,
                commitHashHex = candidate.commitHashHex.uppercase(),
                epochAuthenticatorFingerprintHex = candidate.epochAuthenticatorFingerprintHex.uppercase(),
            )
        }

        /**
         * Wraps this device's own durable native state as the comparison reference. Callers must pass
         * only values read back from native OpenMLS after the exact DS-accepted event was applied; this
         * is never a path for network-supplied statements.
         */
        fun fromLocalDurableState(
            accountId: String,
            deviceId: String,
            groupIdBase64: String,
            epoch: Long,
            commitSequence: Long,
            commitHashHex: String,
            epochAuthenticatorFingerprintHex: String,
        ): MlsAuthenticatedGroupStateEcho? {
            val groupId = runCatching { Base64.Default.decode(groupIdBase64) }.getOrNull() ?: return null
            val groupIdValid = groupId.isNotEmpty() && groupId.size <= 255
            groupId.fill(0)
            if (
                !groupIdValid || accountId.isBlank() || deviceId.isBlank() ||
                epoch < 1 || commitSequence < 1 ||
                !commitHashHex.isSha256Hex() || !epochAuthenticatorFingerprintHex.isSha256Hex()
            ) return null
            return MlsAuthenticatedGroupStateEcho(
                accountId = accountId,
                deviceId = deviceId,
                groupId = groupIdBase64,
                epoch = epoch,
                commitSequence = commitSequence,
                commitHashHex = commitHashHex.uppercase(),
                epochAuthenticatorFingerprintHex = epochAuthenticatorFingerprintHex.uppercase(),
            )
        }
    }
}

private fun MlsGroupStateEchoCandidate.isWellFormed(): Boolean {
    val groupId = runCatching { Base64.Default.decode(groupIdBase64) }.getOrNull() ?: return false
    val shapeValid = accountId.isNotBlank() && accountId.encodeToByteArray().size <= 128 &&
        deviceId.isNotBlank() && deviceId.encodeToByteArray().size <= 128 &&
        groupId.isNotEmpty() && groupId.size <= 255 &&
        epoch > 0 && commitSequence > 0 &&
        commitHashHex.isSha256Hex() && epochAuthenticatorFingerprintHex.isSha256Hex() &&
        serializedEcho.isNotEmpty() && serializedEcho.size <= 4096
    groupId.fill(0)
    return shapeValid
}

private fun String.isTrustedFingerprint(): Boolean =
    startsWith("SHA256:") && drop(7).isSha256Hex()

private fun String.isSha256Hex(): Boolean =
    length == 64 && all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }

internal object MlsGroupStateEchoCodec {
    private const val Version = 1
    private const val FieldCount = 9
    private const val MaxEchoBytes = 4096

    /** Extracts signed fields only; callers still must run native signature and pin verification. */
    fun decode(serializedEcho: ByteArray): MlsGroupStateEchoCandidate? {
        if (serializedEcho.size !in 1..MaxEchoBytes || (serializedEcho[0].toInt() and 0xff) != Version) return null
        val fields = ArrayList<ByteArray>(FieldCount)
        var offset = 1
        repeat(FieldCount) {
            val lengthEnd = offset + 4
            if (lengthEnd > serializedEcho.size) return null
            val length = ((serializedEcho[offset].toLong() and 0xff) shl 24) or
                ((serializedEcho[offset + 1].toLong() and 0xff) shl 16) or
                ((serializedEcho[offset + 2].toLong() and 0xff) shl 8) or
                (serializedEcho[offset + 3].toLong() and 0xff)
            if (length > Int.MAX_VALUE || length > (serializedEcho.size - lengthEnd).toLong()) return null
            offset = lengthEnd
            val end = offset + length.toInt()
            fields += serializedEcho.copyOfRange(offset, end)
            offset = end
        }
        if (offset != serializedEcho.size || fields[0].isEmpty() || fields[0].size > 255 ||
            fields[3].size != 8 || fields[4].size != 8 || fields[5].size != 32 || fields[6].size != 32 ||
            fields[7].isEmpty() || fields[7].size > 256 || fields[8].isEmpty() || fields[8].size > 512
        ) return null
        val accountId = fields[1].decodeUtf8OrNull() ?: return null
        val deviceId = fields[2].decodeUtf8OrNull() ?: return null
        val epoch = fields[3].toPositiveLongOrNull() ?: return null
        val sequence = fields[4].toPositiveLongOrNull() ?: return null
        val candidate = MlsGroupStateEchoCandidate(
            accountId = accountId,
            deviceId = deviceId,
            groupIdBase64 = Base64.Default.encode(fields[0]),
            epoch = epoch,
            commitSequence = sequence,
            commitHashHex = fields[5].toHex(),
            epochAuthenticatorFingerprintHex = fields[6].toHex(),
            serializedEcho = serializedEcho.copyOf(),
        )
        return candidate.takeIf { it.isWellFormed() }
    }

    private fun ByteArray.decodeUtf8OrNull(): String? =
        runCatching { decodeToString(throwOnInvalidSequence = true) }.getOrNull()
            ?.takeIf { it.isNotBlank() && it.encodeToByteArray().size <= 128 }

    private fun ByteArray.toPositiveLongOrNull(): Long? {
        if (size != 8 || (this[0].toInt() and 0x80) != 0) return null
        var value = 0L
        for (byte in this) value = (value shl 8) or (byte.toLong() and 0xff)
        return value.takeIf { it > 0 }
    }

    private fun ByteArray.toHex(): String = buildString(size * 2) {
        for (byte in this@toHex) append((byte.toInt() and 0xff).toString(16).padStart(2, '0'))
    }
}

internal fun MlsNativeOutgoingAdapter.groupStateEchoSignatureVerifier(): MlsGroupStateEchoSignatureVerifier =
    MlsGroupStateEchoSignatureVerifier { candidate, trustedFingerprint ->
        val groupId = runCatching { Base64.Default.decode(candidate.groupIdBase64) }.getOrNull()
        val commitHash = candidate.commitHashHex.decodeHexOrNull()
        val authenticatorFingerprint = candidate.epochAuthenticatorFingerprintHex.decodeHexOrNull()
        if (
            groupId == null || groupId.isEmpty() || groupId.size > 255 ||
            commitHash == null || authenticatorFingerprint == null
        ) {
            groupId?.fill(0)
            commitHash?.fill(0)
            authenticatorFingerprint?.fill(0)
            false
        } else {
            val serializedEcho = candidate.serializedEcho.copyOf()
            try {
                verifyGroupStateEcho(
                    groupId = groupId,
                    accountId = candidate.accountId,
                    deviceId = candidate.deviceId,
                    epoch = candidate.epoch,
                    commitSequence = candidate.commitSequence,
                    commitHash = commitHash,
                    epochAuthenticatorFingerprint = authenticatorFingerprint,
                    trustedSigningKeyFingerprint = trustedFingerprint,
                    serializedEcho = serializedEcho,
                )
            } finally {
                groupId.fill(0)
                commitHash.fill(0)
                authenticatorFingerprint.fill(0)
                serializedEcho.fill(0)
            }
        }
    }

private fun String.decodeHexOrNull(): ByteArray? {
    if (!isSha256Hex()) return null
    return ByteArray(32) { index -> substring(index * 2, index * 2 + 2).toInt(16).toByte() }
}

/** Authenticated rows plus gaps the caller must keep inconclusive, never silently discard. */
internal data class MlsGroupStateEchoPeerEvidence(
    val authenticatedPeers: List<MlsAuthenticatedGroupStateEcho>,
    val missingPeerDevices: Set<Pair<String, String>>,
    val rejectedPeerDevices: Set<Pair<String, String>>,
)

/**
 * Decodes server rows as untrusted input and authenticates only against the locally approved key
 * history. The directory response describes the expected active roster, but neither the directory
 * nor the echo RPC proves that the server returned every device; callers must not treat an empty
 * gap set as cryptographic proof of completeness.
 */
internal object MlsGroupStateEchoPeerAuthenticator {
    suspend fun authenticate(
        localAccountId: String,
        localDeviceId: String,
        groupIdBase64: String,
        rows: List<MlsGroupStateEchoEntry>,
        directory: List<MlsConversationDeviceEntry>,
        keyHistory: KeyHistoryRepository,
        verifier: MlsGroupStateEchoSignatureVerifier,
    ): MlsGroupStateEchoPeerEvidence {
        val activeRows = directory.filter { it.lifecycle == DeviceLifecycle.Active }
        val directoryByIdentity = activeRows.groupBy { it.accountId to it.deviceId }
        val expectedPeers = activeRows
            .asSequence()
            .map { it.accountId to it.deviceId }
            .filterNot { it == (localAccountId to localDeviceId) }
            .toSet()
        val echoesByIdentity = rows.groupBy { it.accountId to it.deviceId }
        val missing = expectedPeers - echoesByIdentity.keys
        val rejected = echoesByIdentity
            .filterValues { it.size > 1 }
            .keys
            .toMutableSet()
        val authenticated = ArrayList<MlsAuthenticatedGroupStateEcho>()

        for (row in rows) {
            val identity = row.accountId to row.deviceId
            if (identity == (localAccountId to localDeviceId) || identity in rejected) continue
            val matchingDevices = directoryByIdentity[identity].orEmpty()
            val directoryEntry = matchingDevices.singleOrNull()
            if (
                directoryEntry == null || directoryEntry.keyVersion != row.keyVersion ||
                directoryEntry.signingKeyFingerprint != row.signingKeyFingerprint
            ) {
                rejected += identity
                continue
            }
            val record = DeviceKeyRecord(
                accountId = row.accountId,
                deviceId = row.deviceId,
                keyVersion = row.keyVersion,
                signingKeyFingerprint = row.signingKeyFingerprint,
            )
            keyHistory.observe(record)
            val checkpoint = keyHistory.checkpointFor(row.accountId, row.deviceId)
            if (
                checkpoint == null ||
                !keyHistory.isVerified(row.accountId, row.deviceId) ||
                checkpoint.keyVersion != row.keyVersion ||
                checkpoint.signingKeyFingerprint != row.signingKeyFingerprint ||
                checkpoint.approved[row.keyVersion] != row.signingKeyFingerprint
            ) {
                rejected += identity
                continue
            }
            val frame = runCatching { Base64.Default.decode(row.serializedEcho) }.getOrNull()
            if (frame == null) {
                rejected += identity
                continue
            }
            val candidate = try {
                MlsGroupStateEchoCodec.decode(frame)
            } finally {
                frame.fill(0)
            }
            if (candidate == null) {
                rejected += identity
                continue
            }
            val matchesDirectoryMetadata =
                candidate.accountId == row.accountId &&
                    candidate.deviceId == row.deviceId &&
                    candidate.groupIdBase64 == groupIdBase64 &&
                    candidate.epoch == row.epoch &&
                    candidate.commitSequence == row.commitSequence &&
                    candidate.commitHashHex.equals(row.commitHash, ignoreCase = true)
            val verified = try {
                if (!matchesDirectoryMetadata) {
                    null
                } else {
                    MlsAuthenticatedGroupStateEcho.authenticate(
                        candidate = candidate,
                        trustedSigningKeyFingerprint = row.signingKeyFingerprint,
                        verifier = verifier,
                    )
                }
            } finally {
                candidate.serializedEcho.fill(0)
            }
            if (verified == null) rejected += identity else authenticated += verified
        }
        return MlsGroupStateEchoPeerEvidence(
            authenticatedPeers = authenticated,
            missingPeerDevices = missing,
            rejectedPeerDevices = rejected,
        )
    }
}

internal sealed interface MlsGroupStateEchoComparison {
    /** No independently authenticated peer has supplied a statement for this group. */
    data object NoPeerEvidence : MlsGroupStateEchoComparison

    /** At least one peer confirms the exact same accepted event and post-commit state. */
    data class Consistent(val matchingPeerDevices: Set<Pair<String, String>>) : MlsGroupStateEchoComparison

    /** A peer signed a different commit identity or authenticator for the same MLS epoch. */
    data class Divergent(
        val divergentPeerDevices: Set<Pair<String, String>>,
        val epoch: Long,
    ) : MlsGroupStateEchoComparison

    /** Evidence was malformed, duplicated, or did not describe the same group. */
    data object InvalidEvidence : MlsGroupStateEchoComparison

    /** Peer evidence exists, but all statements are for other epochs; do not infer consistency. */
    data object EpochNotComparable : MlsGroupStateEchoComparison
}

/**
 * Compares only already-authenticated device statements. Same-epoch disagreement in either the
 * DS event identity (sequence/hash) or the MLS epoch-authenticator fingerprint is a fork signal.
 * A different epoch is inconclusive rather than consistent or divergent.
 *
 * The caller must authenticate every peer using a current, locally pinned device key before calling
 * this function. This pure comparator does not establish key trust, event freshness, or completeness
 * of the peer set; a successful result is not proof that the DS delivered every peer statement.
 */
internal object MlsGroupStateEchoComparator {
    fun compare(
        local: MlsAuthenticatedGroupStateEcho,
        peers: List<MlsAuthenticatedGroupStateEcho>,
    ): MlsGroupStateEchoComparison {
        if (!isWellFormed(local) || peers.any { !isWellFormed(it) }) {
            return MlsGroupStateEchoComparison.InvalidEvidence
        }
        if (peers.any {
                it.groupId != local.groupId ||
                    (it.accountId == local.accountId && it.deviceId == local.deviceId)
            }
        ) {
            return MlsGroupStateEchoComparison.InvalidEvidence
        }
        if (peers.map { it.accountId to it.deviceId }.toSet().size != peers.size) {
            return MlsGroupStateEchoComparison.InvalidEvidence
        }
        if (peers.isEmpty()) return MlsGroupStateEchoComparison.NoPeerEvidence

        val sameEpoch = peers.filter { it.epoch == local.epoch }
        if (sameEpoch.isEmpty()) return MlsGroupStateEchoComparison.EpochNotComparable

        val localCommitHash = local.commitHashHex.uppercase()
        val localAuthenticator = local.epochAuthenticatorFingerprintHex.uppercase()
        val divergent = sameEpoch.filter {
            it.commitSequence != local.commitSequence ||
                it.commitHashHex.uppercase() != localCommitHash ||
                it.epochAuthenticatorFingerprintHex.uppercase() != localAuthenticator
        }.mapTo(linkedSetOf()) { it.accountId to it.deviceId }
        if (divergent.isNotEmpty()) {
            return MlsGroupStateEchoComparison.Divergent(divergent, local.epoch)
        }
        return MlsGroupStateEchoComparison.Consistent(
            sameEpoch.mapTo(linkedSetOf()) { it.accountId to it.deviceId },
        )
    }

    private fun isWellFormed(echo: MlsAuthenticatedGroupStateEcho): Boolean =
        echo.accountId.isNotBlank() &&
            echo.deviceId.isNotBlank() &&
            echo.groupId.isNotBlank() &&
            echo.epoch > 0 &&
            echo.commitSequence > 0 &&
            echo.commitHashHex.isSha256Hex() &&
            echo.epochAuthenticatorFingerprintHex.isSha256Hex()

    private fun String.isSha256Hex(): Boolean =
        length == 64 && all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
}

/**
 * Internal fork assessment after an accepted commit. Only [ForkSuspected] is actionable today: it
 * makes catch-up fail closed. [IncompleteEvidence] is never consistency; it records that the peer set
 * was missing, rejected, unreadable, or not yet at the same epoch. Neither state is durable or
 * user-visible yet, and no recovery is attempted from here.
 */
internal sealed interface MlsGroupStateForkCheck {
    /** Every expected active peer authenticated and agreed on this exact epoch state. */
    data class Consistent(val matchingPeerDevices: Set<Pair<String, String>>) : MlsGroupStateForkCheck

    /** An authenticated peer signed different state for the same epoch; takes precedence over gaps. */
    data class ForkSuspected(
        val divergentPeerDevices: Set<Pair<String, String>>,
        val epoch: Long,
    ) : MlsGroupStateForkCheck

    /** Comparison could not establish agreement; this must not be read as consistency. */
    data class IncompleteEvidence(
        val missingPeerDevices: Set<Pair<String, String>> = emptySet(),
        val rejectedPeerDevices: Set<Pair<String, String>> = emptySet(),
        val comparison: MlsGroupStateEchoComparison? = null,
    ) : MlsGroupStateForkCheck
}

internal object MlsGroupStateForkAssessor {
    fun assess(
        local: MlsAuthenticatedGroupStateEcho,
        evidence: MlsGroupStateEchoPeerEvidence,
    ): MlsGroupStateForkCheck {
        val comparison = MlsGroupStateEchoComparator.compare(local, evidence.authenticatedPeers)
        if (comparison is MlsGroupStateEchoComparison.Divergent) {
            return MlsGroupStateForkCheck.ForkSuspected(comparison.divergentPeerDevices, comparison.epoch)
        }
        val incomplete = MlsGroupStateForkCheck.IncompleteEvidence(
            missingPeerDevices = evidence.missingPeerDevices,
            rejectedPeerDevices = evidence.rejectedPeerDevices,
            comparison = comparison,
        )
        if (evidence.missingPeerDevices.isNotEmpty() || evidence.rejectedPeerDevices.isNotEmpty()) return incomplete
        if (comparison !is MlsGroupStateEchoComparison.Consistent) return incomplete
        if (comparison.matchingPeerDevices.size != evidence.authenticatedPeers.size) return incomplete
        return MlsGroupStateForkCheck.Consistent(comparison.matchingPeerDevices)
    }
}
