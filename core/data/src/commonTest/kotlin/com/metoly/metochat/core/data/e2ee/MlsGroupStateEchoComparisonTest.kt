@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.device.DeviceKeyRecord
import com.metoly.metochat.core.data.device.DeviceLifecycle
import com.metoly.metochat.core.data.device.KeyHistoryRepository
import com.metoly.metochat.core.data.device.KeyHistoryStorage
import com.metoly.metochat.core.data.device.MlsConversationDeviceEntry
import com.metoly.metochat.core.data.device.MlsGroupStateEchoEntry
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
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

    @Test
    fun peerEchoMustMatchActiveDirectoryAndAnExplicitlyApprovedLocalPin() = runTest {
        val trustedFingerprint = "SHA256:" + "A".repeat(64)
        val peerRecord = DeviceKeyRecord("account-a", "device-b", 1, trustedFingerprint)
        val history = KeyHistoryRepository(MemoryKeyHistoryStorage())
        history.observe(peerRecord)
        history.approve(peerRecord.accountId, peerRecord.deviceId, peerRecord.keyVersion, peerRecord.signingKeyFingerprint)
        val row = MlsGroupStateEchoEntry(
            accountId = peerRecord.accountId,
            deviceId = peerRecord.deviceId,
            keyVersion = peerRecord.keyVersion,
            signingKeyFingerprint = peerRecord.signingKeyFingerprint,
            epoch = 9,
            commitSequence = 17,
            commitHash = "aa".repeat(32),
            serializedEcho = Base64.Default.encode(encodeEchoFrame("account-a", "device-b")),
            updatedAt = "2026-11-17T00:00:00Z",
        )
        val evidence = MlsGroupStateEchoPeerAuthenticator.authenticate(
            localAccountId = "account-a",
            localDeviceId = "device-a",
            groupIdBase64 = "Z3JvdXAtYQ==",
            rows = listOf(row),
            directory = listOf(
                directoryEntry("account-a", "device-a", trustedFingerprint),
                directoryEntry("account-a", "device-b", trustedFingerprint),
            ),
            keyHistory = history,
            verifier = verifyingSignature,
        )

        assertEquals(1, evidence.authenticatedPeers.size)
        assertEquals(emptySet(), evidence.missingPeerDevices)
        assertEquals(emptySet(), evidence.rejectedPeerDevices)
    }

    @Test
    fun firstSeenOrDirectoryMismatchedPeerEchoIsRejectedAndReportedAsIncomplete() = runTest {
        val fingerprint = "SHA256:" + "A".repeat(64)
        val row = MlsGroupStateEchoEntry(
            accountId = "account-a",
            deviceId = "device-b",
            keyVersion = 1,
            signingKeyFingerprint = fingerprint,
            epoch = 9,
            commitSequence = 17,
            commitHash = "aa".repeat(32),
            serializedEcho = Base64.Default.encode(encodeEchoFrame("account-a", "device-b")),
            updatedAt = "2026-11-17T00:00:00Z",
        )
        val evidence = MlsGroupStateEchoPeerAuthenticator.authenticate(
            localAccountId = "account-a",
            localDeviceId = "device-a",
            groupIdBase64 = "Z3JvdXAtYQ==",
            rows = listOf(row),
            directory = listOf(
                directoryEntry("account-a", "device-a", fingerprint),
                directoryEntry("account-a", "device-b", "SHA256:" + "B".repeat(64)),
            ),
            keyHistory = KeyHistoryRepository(MemoryKeyHistoryStorage()),
            verifier = verifyingSignature,
        )

        assertEquals(emptyList(), evidence.authenticatedPeers)
        assertEquals(setOf("account-a" to "device-b"), evidence.rejectedPeerDevices)
    }

    @Test
    fun firstContactIsNotTreatedAsAnApprovedSigningKey() = runTest {
        val fingerprint = "SHA256:" + "A".repeat(64)
        val row = MlsGroupStateEchoEntry(
            accountId = "account-a",
            deviceId = "device-b",
            keyVersion = 1,
            signingKeyFingerprint = fingerprint,
            epoch = 9,
            commitSequence = 17,
            commitHash = "aa".repeat(32),
            serializedEcho = Base64.Default.encode(encodeEchoFrame("account-a", "device-b")),
            updatedAt = "2026-11-17T00:00:00Z",
        )
        val evidence = MlsGroupStateEchoPeerAuthenticator.authenticate(
            localAccountId = "account-a",
            localDeviceId = "device-a",
            groupIdBase64 = "Z3JvdXAtYQ==",
            rows = listOf(row),
            directory = listOf(
                directoryEntry("account-a", "device-a", fingerprint),
                directoryEntry("account-a", "device-b", fingerprint),
            ),
            keyHistory = KeyHistoryRepository(MemoryKeyHistoryStorage()),
            verifier = verifyingSignature,
        )

        assertEquals(emptyList(), evidence.authenticatedPeers)
        assertEquals(setOf("account-a" to "device-b"), evidence.rejectedPeerDevices)
    }

    @Test
    fun missingActivePeerEchoRemainsExplicitlyMissing() = runTest {
        val fingerprint = "SHA256:" + "A".repeat(64)
        val evidence = MlsGroupStateEchoPeerAuthenticator.authenticate(
            localAccountId = "account-a",
            localDeviceId = "device-a",
            groupIdBase64 = "Z3JvdXAtYQ==",
            rows = emptyList(),
            directory = listOf(
                directoryEntry("account-a", "device-a", fingerprint),
                directoryEntry("account-a", "device-b", fingerprint),
            ),
            keyHistory = KeyHistoryRepository(MemoryKeyHistoryStorage()),
            verifier = verifyingSignature,
        )

        assertEquals(setOf("account-a" to "device-b"), evidence.missingPeerDevices)
        assertEquals(emptyList(), evidence.authenticatedPeers)
    }

    @Test
    fun everyExpectedPeerAgreeingIsTheOnlyConsistentAssessment() = runTest {
        val local = authenticatedEcho(device = "device-a")
        val evidence = MlsGroupStateEchoPeerEvidence(
            authenticatedPeers = listOf(authenticatedEcho(device = "device-b")),
            missingPeerDevices = emptySet(),
            rejectedPeerDevices = emptySet(),
        )

        assertEquals(
            MlsGroupStateForkCheck.Consistent(setOf("account-a" to "device-b")),
            MlsGroupStateForkAssessor.assess(local, evidence),
        )
    }

    @Test
    fun missingOrRejectedPeerEvidenceIsIncompleteEvenWhenOthersAgree() = runTest {
        val local = authenticatedEcho(device = "device-a")
        val agreeing = authenticatedEcho(device = "device-b")
        val missing = MlsGroupStateEchoPeerEvidence(
            authenticatedPeers = listOf(agreeing),
            missingPeerDevices = setOf("account-a" to "device-c"),
            rejectedPeerDevices = emptySet(),
        )
        val rejected = MlsGroupStateEchoPeerEvidence(
            authenticatedPeers = listOf(agreeing),
            missingPeerDevices = emptySet(),
            rejectedPeerDevices = setOf("account-a" to "device-d"),
        )

        val missingCheck = MlsGroupStateForkAssessor.assess(local, missing)
        val rejectedCheck = MlsGroupStateForkAssessor.assess(local, rejected)

        assertIs<MlsGroupStateForkCheck.IncompleteEvidence>(missingCheck)
        assertEquals(setOf("account-a" to "device-c"), missingCheck.missingPeerDevices)
        assertIs<MlsGroupStateForkCheck.IncompleteEvidence>(rejectedCheck)
        assertEquals(setOf("account-a" to "device-d"), rejectedCheck.rejectedPeerDevices)
    }

    @Test
    fun noPeersOrOnlyOtherEpochsAreIncompleteRatherThanConsistent() = runTest {
        val local = authenticatedEcho(device = "device-a")
        val none = MlsGroupStateEchoPeerEvidence(emptyList(), emptySet(), emptySet())
        val laterEpoch = MlsGroupStateEchoPeerEvidence(
            authenticatedPeers = listOf(authenticatedEcho(device = "device-b", epoch = 10)),
            missingPeerDevices = emptySet(),
            rejectedPeerDevices = emptySet(),
        )

        assertEquals(
            MlsGroupStateForkCheck.IncompleteEvidence(comparison = MlsGroupStateEchoComparison.NoPeerEvidence),
            MlsGroupStateForkAssessor.assess(local, none),
        )
        assertEquals(
            MlsGroupStateForkCheck.IncompleteEvidence(comparison = MlsGroupStateEchoComparison.EpochNotComparable),
            MlsGroupStateForkAssessor.assess(local, laterEpoch),
        )
    }

    @Test
    fun authenticatedSameEpochDivergenceTakesPrecedenceOverMissingEvidence() = runTest {
        val local = authenticatedEcho(device = "device-a")
        val evidence = MlsGroupStateEchoPeerEvidence(
            authenticatedPeers = listOf(
                authenticatedEcho(device = "device-b"),
                authenticatedEcho(device = "device-c", authenticator = "c".repeat(64)),
            ),
            missingPeerDevices = setOf("account-a" to "device-d"),
            rejectedPeerDevices = setOf("account-a" to "device-e"),
        )

        assertEquals(
            MlsGroupStateForkCheck.ForkSuspected(setOf("account-a" to "device-c"), epoch = 9),
            MlsGroupStateForkAssessor.assess(local, evidence),
        )
    }

    @Test
    fun localDurableStateRejectsMalformedReferenceValues() {
        val valid = MlsAuthenticatedGroupStateEcho.fromLocalDurableState(
            accountId = "account-a",
            deviceId = "device-a",
            groupIdBase64 = "Z3JvdXAtYQ==",
            epoch = 9,
            commitSequence = 17,
            commitHashHex = "a".repeat(64),
            epochAuthenticatorFingerprintHex = "b".repeat(64),
        )
        val malformed = MlsAuthenticatedGroupStateEcho.fromLocalDurableState(
            accountId = "account-a",
            deviceId = "device-a",
            groupIdBase64 = "Z3JvdXAtYQ==",
            epoch = 9,
            commitSequence = 17,
            commitHashHex = "a".repeat(64),
            epochAuthenticatorFingerprintHex = "short",
        )

        assertEquals("B".repeat(64), valid?.epochAuthenticatorFingerprintHex)
        assertEquals(null, malformed)
    }

    private fun directoryEntry(account: String, device: String, fingerprint: String) =
        MlsConversationDeviceEntry(
            accountId = account,
            deviceId = device,
            keyVersion = 1,
            ciphersuite = "MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519",
            signingKeyFingerprint = fingerprint,
            lifecycle = DeviceLifecycle.Active,
        )

    private class MemoryKeyHistoryStorage : KeyHistoryStorage {
        private var value: String? = null
        override fun read(): String? = value
        override fun write(text: String) {
            value = text
        }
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

    private fun encodeEchoFrame(account: String = "account-a", device: String = "device-a"): ByteArray {
        val fields = listOf(
            "group-a".encodeToByteArray(),
            account.encodeToByteArray(),
            device.encodeToByteArray(),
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
