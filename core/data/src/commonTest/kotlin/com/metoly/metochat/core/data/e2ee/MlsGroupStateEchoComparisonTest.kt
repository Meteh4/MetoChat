@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

class MlsGroupStateEchoComparisonTest {
    private val verifyingSignature = MlsGroupStateEchoSignatureVerifier { _, _ -> true }
    private val rejectingSignature = MlsGroupStateEchoSignatureVerifier { _, _ -> false }

    @Test
    fun matchingAuthenticatedStatementsConfirmOnlyTheSameEventAndState() = runTest {
        val local = authenticatedEcho(device = "device-a")
        val peer = authenticatedEcho(device = "device-b")

        assertEquals(
            MlsGroupStateEchoComparison.Consistent(setOf("account-a" to "device-b")),
            MlsGroupStateEchoComparator.compare(local, listOf(peer)),
        )
    }

    @Test
    fun differentCommitAtTheSameEpochIsDivergenceEvenWithMatchingFingerprint() = runTest {
        val local = authenticatedEcho(device = "device-a")
        val peer = authenticatedEcho(device = "device-b", sequence = 12, commitHash = "b".repeat(64))

        assertEquals(
            MlsGroupStateEchoComparison.Divergent(setOf("account-a" to "device-b"), epoch = 9),
            MlsGroupStateEchoComparator.compare(local, listOf(peer)),
        )
    }

    @Test
    fun differentAuthenticatorAtTheSameEpochIsDivergence() = runTest {
        val local = authenticatedEcho(device = "device-a")
        val peer = authenticatedEcho(device = "device-b", authenticator = "c".repeat(64))

        assertEquals(
            MlsGroupStateEchoComparison.Divergent(setOf("account-a" to "device-b"), epoch = 9),
            MlsGroupStateEchoComparator.compare(local, listOf(peer)),
        )
    }

    @Test
    fun staleOrAheadPeerEpochIsInconclusiveNotConsistent() = runTest {
        val local = authenticatedEcho(device = "device-a")
        val peer = authenticatedEcho(device = "device-b", epoch = 8)

        assertEquals(
            MlsGroupStateEchoComparison.EpochNotComparable,
            MlsGroupStateEchoComparator.compare(local, listOf(peer)),
        )
    }

    @Test
    fun noPeerEvidenceDoesNotClaimConsistency() = runTest {
        val local = authenticatedEcho(device = "device-a")

        assertEquals(
            MlsGroupStateEchoComparison.NoPeerEvidence,
            MlsGroupStateEchoComparator.compare(local, emptyList()),
        )
    }

    @Test
    fun duplicateOrForeignDeviceEvidenceIsRejectedButOtherAccountsAreSupported() = runTest {
        val local = authenticatedEcho(device = "device-a")
        val peer = authenticatedEcho(device = "device-b")
        assertEquals(
            MlsGroupStateEchoComparison.InvalidEvidence,
            MlsGroupStateEchoComparator.compare(local, listOf(peer, peer)),
        )
        val differentAccount = authenticatedEcho(
            device = "device-b",
            account = "another-group-member-account",
        )
        assertEquals(
            MlsGroupStateEchoComparison.Consistent(
                setOf("another-group-member-account" to "device-b"),
            ),
            MlsGroupStateEchoComparator.compare(local, listOf(differentAccount)),
        )
        val foreignGroup = authenticatedEcho(device = "device-b", group = "b3RoZXItZ3JvdXA=")
        assertEquals(
            MlsGroupStateEchoComparison.InvalidEvidence,
            MlsGroupStateEchoComparator.compare(local, listOf(foreignGroup)),
        )
    }

    @Test
    fun codecExtractsSignedFieldsButDoesNotAuthenticateThem() {
        val encoded = encodeEchoFrame()

        val candidate = MlsGroupStateEchoCodec.decode(encoded)

        requireNotNull(candidate)
        assertEquals("account-a", candidate.accountId)
        assertEquals("device-a", candidate.deviceId)
        assertEquals("Z3JvdXAtYQ==", candidate.groupIdBase64)
        assertEquals(9L, candidate.epoch)
        assertEquals(17L, candidate.commitSequence)
        assertEquals("AA".repeat(32), candidate.commitHashHex.uppercase())
        assertEquals("BB".repeat(32), candidate.epochAuthenticatorFingerprintHex.uppercase())
        assertEquals(encoded.toList(), candidate.serializedEcho.toList())
    }

    @Test
    fun codecRejectsTruncationTrailingBytesAndUnsupportedVersion() {
        val encoded = encodeEchoFrame()

        assertEquals(null, MlsGroupStateEchoCodec.decode(encoded.copyOf(encoded.size - 1)))
        assertEquals(null, MlsGroupStateEchoCodec.decode(encoded + byteArrayOf(0)))
        val wrongVersion = encoded.copyOf().also { it[0] = 2 }
        assertEquals(null, MlsGroupStateEchoCodec.decode(wrongVersion))
    }

    @Test
    fun signatureRefusalCannotProduceAnAuthenticatedComparisonValue() = runTest {
        val candidate = candidate(device = "device-a")

        val authenticated = MlsAuthenticatedGroupStateEcho.authenticate(
            candidate,
            "SHA256:" + "A".repeat(64),
            rejectingSignature,
        )

        assertEquals(null, authenticated)
    }

    @Test
    fun malformedFingerprintOrPinIsRejectedBeforeSignatureVerification() = runTest {
        val candidate = candidate(device = "device-a", authenticator = "not-a-hash")
        val trusted = MlsAuthenticatedGroupStateEcho.authenticate(
            candidate,
            "SHA256:" + "A".repeat(64),
            verifyingSignature,
        )
        val untrusted = MlsAuthenticatedGroupStateEcho.authenticate(
            candidate(device = "device-a"),
            "unvalidated-key",
            verifyingSignature,
        )

        assertEquals(null, trusted)
        assertEquals(null, untrusted)
    }

    @Test
    fun malformedCandidatesAreRejected() = runTest {
        val authenticated = MlsAuthenticatedGroupStateEcho.authenticate(
            candidate(device = "device-a", hash = "not-a-hash"),
            "SHA256:" + "A".repeat(64),
            verifyingSignature,
        )

        assertEquals(null, authenticated)
    }

    private suspend fun authenticatedEcho(
        device: String,
        account: String = "account-a",
        group: String = "Z3JvdXAtYQ==",
        epoch: Long = 9,
        sequence: Long = 17,
        commitHash: String = "a".repeat(64),
        authenticator: String = "b".repeat(64),
    ): MlsAuthenticatedGroupStateEcho =
        requireNotNull(
            MlsAuthenticatedGroupStateEcho.authenticate(
                candidate(
                    device = device,
                    account = account,
                    group = group,
                    epoch = epoch,
                    sequence = sequence,
                    hash = commitHash,
                    authenticator = authenticator,
                ),
                "SHA256:" + "A".repeat(64),
                verifyingSignature,
            ),
        )

    private fun encodeEchoFrame(): ByteArray {
        val fields = listOf(
            "group-a".encodeToByteArray(),
            "account-a".encodeToByteArray(),
            "device-a".encodeToByteArray(),
            9L.toU64(),
            17L.toU64(),
            ByteArray(32) { 0xaa.toByte() },
            ByteArray(32) { 0xbb.toByte() },
            ByteArray(32) { 0xcc.toByte() },
            ByteArray(64) { 0xdd.toByte() },
        )
        return byteArrayOf(1) + fields.fold(ByteArray(0)) { out, field -> out + frame(field) }
    }

    private fun frame(field: ByteArray): ByteArray {
        val size = field.size
        return byteArrayOf(
            (size ushr 24).toByte(),
            (size ushr 16).toByte(),
            (size ushr 8).toByte(),
            size.toByte(),
        ) + field
    }

    private fun Long.toU64(): ByteArray = ByteArray(8) { index ->
        (this ushr (56 - index * 8)).toByte()
    }

    private fun candidate(
        device: String,
        account: String = "account-a",
        group: String = "Z3JvdXAtYQ==",
        epoch: Long = 9,
        sequence: Long = 17,
        hash: String = "a".repeat(64),
        authenticator: String = "b".repeat(64),
    ) = MlsGroupStateEchoCandidate(
        accountId = account,
        deviceId = device,
        groupIdBase64 = group,
        epoch = epoch,
        commitSequence = sequence,
        commitHashHex = hash,
        epochAuthenticatorFingerprintHex = authenticator,
        serializedEcho = byteArrayOf(1, 2, 3),
    )
}
