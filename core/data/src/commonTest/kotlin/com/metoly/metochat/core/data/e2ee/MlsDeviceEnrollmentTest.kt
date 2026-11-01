@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.network.e2ee.MlsClaimedKeyPackageDto
import com.metoly.metochat.core.network.e2ee.MlsDeviceDirectoryRowDto
import com.metoly.metochat.core.network.e2ee.MlsKeyPackageRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsKeyPackageWriteDto
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest

internal class MlsDeviceEnrollmentTest {
    private val owner = FakeLocalDataOwner(OWNER)
    private val native = FakeEnrollmentNative()
    private val remote = FakeEnrollmentRemote()
    private val coordinator = MlsDeviceEnrollment(native, remote, owner)
    private val now = Instant.parse("2026-11-01T12:00:00Z")
    private val expiry = Instant.parse("2026-11-02T12:00:00Z")

    @Test
    fun registersExistingSignerAndReplenishesOnlyBelowThreshold() = runTest {
        assertEquals(MlsEnrollmentOutcome.Available(25), coordinator.ensurePackages(DEVICE, now, expiry))
        assertEquals(1, native.generations)
        assertEquals(25, remote.published.size)
        assertEquals(25, remote.availableCount)
        assertEquals(1, native.acknowledgements)
        assertEquals(Base64.Default.encode(native.key!!), remote.registeredKeys.single())
        assertTrue(native.pending.isEmpty())
        assertEquals(MlsEnrollmentOutcome.Available(25), coordinator.ensurePackages(DEVICE, now, expiry))
        assertEquals(1, native.generations, "a healthy supply cannot generate more packages")
        remote.availableCount = 9 // Claimed/expired remotely; local outbox was already acked.
        assertEquals(MlsEnrollmentOutcome.Available(25), coordinator.ensurePackages(DEVICE, now, expiry))
        assertEquals(2, native.generations)
        assertEquals(16, native.lastGenerationCount)
        assertEquals(41, remote.published.size)
    }

    @Test
    fun unknownPublicationResultRetriesExactNativeWireWithoutGeneratingAgain() = runTest {
        remote.failAfterAcceptOnce = true
        assertEquals(MlsEnrollmentOutcome.RetryExactPackages, coordinator.ensurePackages(DEVICE, now, expiry))
        assertEquals(1, native.generations)
        val firstWire = remote.published.toList()
        assertEquals(25, native.pending.size)
        remote.claimedAll = true // The server has already consumed the packages for a Welcome.
        remote.availableCount = 0
        assertEquals(MlsEnrollmentOutcome.Available(25), coordinator.ensurePackages(DEVICE, now, expiry))
        assertEquals(firstWire, remote.published.take(25), "claimed public wire is confirmed, never republished")
        assertEquals(50, remote.published.size, "new supply is generated only after confirmation")
        assertEquals(2, native.generations)
        assertTrue(native.pending.isEmpty())
    }

    @Test
    fun partiallyAcknowledgedBatchResumesFromItsUnpublishedSuffix() = runTest {
        native.createPackages(OWNER, DEVICE, 25, now, expiry)
        native.createPackages(OWNER, DEVICE, 5, now, expiry)
        remote.failSecondBatchOnce = true
        assertEquals(MlsEnrollmentOutcome.RetryExactPackages, coordinator.ensurePackages(DEVICE, now, expiry))
        assertEquals(5, native.pending.size)
        assertEquals(25, native.acknowledgedReferences.size)
        val suffix = native.pending.map { Base64.Default.encode(it.reference) }
        assertEquals(MlsEnrollmentOutcome.Available(30), coordinator.ensurePackages(DEVICE, now, expiry))
        assertEquals(suffix, remote.published.takeLast(5).map { it.packageRef })
        assertEquals(2, native.generations, "no new package was made by a publication retry")
    }

    @Test
    fun interruptedNativeGenerationLoadsCommittedPackagesInsteadOfCreatingNewOnRetry() = runTest {
        native.failAfterGenerateOnce = true
        assertEquals(MlsEnrollmentOutcome.NativeUnavailable, coordinator.ensurePackages(DEVICE, now, expiry))
        assertEquals(25, native.pending.size)
        assertTrue(remote.published.isEmpty())
        assertEquals(MlsEnrollmentOutcome.Available(25), coordinator.ensurePackages(DEVICE, now, expiry))
        assertEquals(1, native.generations)
        assertEquals(25, remote.published.size)
    }

    @Test
    fun failedNativeAckKeepsCommittedPackageForAnExactRetry() = runTest {
        native.rejectNextAck = true
        assertEquals(MlsEnrollmentOutcome.RetryExactPackages, coordinator.ensurePackages(DEVICE, now, expiry))
        assertEquals(25, native.pending.size)
        assertEquals(MlsEnrollmentOutcome.Available(25), coordinator.ensurePackages(DEVICE, now, expiry))
        assertEquals(1, native.generations)
        assertEquals(25, remote.published.size, "confirmation must not duplicate accepted packages")
    }

    @Test
    fun unrecognizedServerConfirmationCannotAcknowledgeOrHideNativePackages() = runTest {
        native.createPackages(OWNER, DEVICE, 1, now, expiry)
        remote.injectUnknownConfirmation = true
        assertEquals(MlsEnrollmentOutcome.RemoteUnavailable, coordinator.ensurePackages(DEVICE, now, expiry))
        assertEquals(1, native.pending.size)
        assertEquals(0, native.acknowledgements)
        assertTrue(remote.published.isEmpty())
    }

    @Test
    fun accountSwitchBeforePublicationAndUnavailableNativeStoreStopSafely() = runTest {
        remote.onRegister = { owner.userId.value = "44444444-4444-4444-4444-444444444444" }
        assertEquals(MlsEnrollmentOutcome.SessionChanged, coordinator.ensurePackages(DEVICE, now, expiry))
        assertTrue(remote.published.isEmpty())
        assertEquals(0, native.generations)
        owner.userId.value = OWNER
        native.key = null
        assertEquals(MlsEnrollmentOutcome.NativeUnavailable, coordinator.ensurePackages(DEVICE, now, expiry))
        assertEquals(1, remote.registeredKeys.size, "a missing vault identity must not register a new key")
    }

    @Test
    fun invalidNativeOutboxOrRemoteAvailabilityNeverPublishOrCreate() = runTest {
        native.pending += MlsLocallyPreparedPackage(ByteArray(31), ByteArray(96), expiry)
        assertEquals(MlsEnrollmentOutcome.NativeUnavailable, coordinator.ensurePackages(DEVICE, now, expiry))
        assertTrue(remote.published.isEmpty())
        native.pending.clear()
        remote.availableCount = 101
        assertEquals(MlsEnrollmentOutcome.RemoteUnavailable, coordinator.ensurePackages(DEVICE, now, expiry))
        assertEquals(0, native.generations)
        assertTrue(native.pending.isEmpty())
    }

    private companion object {
        const val OWNER = "33333333-3333-3333-3333-333333333333"
        const val DEVICE = "alice-phone-01"
    }
}

private class FakeEnrollmentNative : MlsNativeEnrollmentStore {
    var key: ByteArray? = ByteArray(32) { 0x33 }
    val pending = mutableListOf<MlsLocallyPreparedPackage>()
    val acknowledgedReferences = mutableSetOf<String>()
    var generations = 0
    var lastGenerationCount = 0
    var acknowledgements = 0
    var rejectNextAck = false
    var failAfterGenerateOnce = false

    override suspend fun signatureKey(ownerId: String, deviceId: String): ByteArray? = key

    override suspend fun unpublishedPackages(
        ownerId: String, deviceId: String, now: Instant,
    ): List<MlsLocallyPreparedPackage> = pending.toList()

    override suspend fun createPackages(ownerId: String, deviceId: String, count: Int, now: Instant, expiresAt: Instant) {
        generations++
        lastGenerationCount = count
        repeat(count) { index ->
            val next = generations * 40 + index
            pending += MlsLocallyPreparedPackage(ByteArray(32) { next.toByte() }, ByteArray(96) { next.toByte() }, expiresAt)
        }
        if (failAfterGenerateOnce) {
            failAfterGenerateOnce = false
            error("native committed but the caller lost its response")
        }
    }

    override suspend fun markPublished(ownerId: String, deviceId: String, references: List<ByteArray>): Boolean {
        if (rejectNextAck) {
            rejectNextAck = false
            return false
        }
        acknowledgements++
        val keys = references.map { Base64.Default.encode(it) }.toSet()
        acknowledgedReferences += keys
        pending.removeAll { Base64.Default.encode(it.reference) in keys }
        return true
    }
}

private class FakeEnrollmentRemote : MlsKeyPackageRemoteDataSource {
    val registeredKeys = mutableListOf<String>()
    val published = mutableListOf<MlsKeyPackageWriteDto>()
    var availableCount = 0
    var failAfterAcceptOnce = false
    var failSecondBatchOnce = false
    var claimedAll = false
    var injectUnknownConfirmation = false
    var onRegister: () -> Unit = {}
    private var batchCalls = 0

    override suspend fun registerDevice(deviceId: String, signatureKey: String): Long {
        registeredKeys += signatureKey
        onRegister()
        return 1
    }

    override suspend fun publishPackages(deviceId: String, packages: List<MlsKeyPackageWriteDto>) {
        batchCalls++
        if (failSecondBatchOnce && batchCalls == 2) {
            failSecondBatchOnce = false
            error("publication not confirmed")
        }
        if (claimedAll && packages.any { candidate -> published.any { it.packageRef == candidate.packageRef } }) {
            error("a previously accepted KeyPackage was already claimed")
        }
        for (packageEntry in packages) {
            if (published.none { it.packageRef == packageEntry.packageRef }) availableCount++
            published += packageEntry
        }
        if (failAfterAcceptOnce) {
            failAfterAcceptOnce = false
            error("server published but response was lost")
        }
    }

    override suspend fun availablePackageCount(deviceId: String): Int = availableCount
    override suspend fun confirmPublished(deviceId: String, packages: List<MlsKeyPackageWriteDto>): List<String> {
        if (injectUnknownConfirmation) return listOf("not-a-requested-reference")
        return packages.mapNotNull { candidate ->
            published.firstOrNull { it.packageRef == candidate.packageRef }?.let { saved ->
                check(saved == candidate) { "wire changed for the same package reference" }
                candidate.packageRef
            }
        }
    }
    override suspend fun fetchDirectory(conversationId: String): List<MlsDeviceDirectoryRowDto> = error("unused")
    override suspend fun claimPackage(
        senderDeviceId: String, conversationId: String, recipientUserId: String,
        recipientDeviceId: String, expectedRevision: Long, expectedSignatureKey: String,
    ): MlsClaimedKeyPackageDto = error("unused")
    override suspend fun revokeDevice(deviceId: String): Long = error("unused")
}
