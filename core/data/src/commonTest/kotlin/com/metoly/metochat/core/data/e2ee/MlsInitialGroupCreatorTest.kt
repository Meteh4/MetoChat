@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.network.e2ee.MlsDeviceDirectoryRowDto
import com.metoly.metochat.core.network.e2ee.MlsKeyPackageRemoteDataSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

internal class MlsInitialGroupCreatorTest {
    private val fixture = MlsWelcomeTestFixture
    private val directory = FakeMlsDirectory()
    private val remote = FakeMlsWelcomeRemote()
    private val native = FakeMlsNativeStore()
    private val owner = FakeLocalDataOwner(fixture.alice)
    private val intents = FakeMlsBootstrapIntentStore()
    private val creator = MlsInitialGroupCreator(directory, remote, native, intents, owner)

    @Test
    fun completeDirectoryClaimsEveryOtherInstallationAndPublishesOnlyNativeWelcome() = runTest {
        assertEquals(MlsInitialGroupOutcome.Published(fixture.bootstrap),
            creator.start(fixture.conversation, fixture.aliceDevice, setOf(fixture.bob)))
        assertEquals(listOf(fixture.tablet, fixture.bobDevice), remote.claims)
        assertEquals(listOf(listOf(fixture.tablet, fixture.bobDevice)),
            remote.claimBatches.map { batch -> batch.map { it.deviceId } })
        assertEquals(listOf(fixture.bootstrap), remote.claimBatchBootstrapIds)
        assertEquals(1, native.verifyCalls)
        assertEquals(1, native.prepareCalls)
        val prepared = remote.published.single()
        assertEquals(3, prepared.roster.size)
        assertEquals(2, prepared.recipients.size)
        assertEquals("ref-${fixture.tablet}", prepared.recipients.first().packageRef)
        assertEquals("ref-${fixture.bobDevice}", prepared.recipients.last().packageRef)
        assertEquals(1, directory.fetches)
        // A restart/retry loads the native outbox. No new package claim or MLS group is created.
        assertEquals(MlsInitialGroupOutcome.Published(fixture.bootstrap),
            creator.start(fixture.conversation, fixture.aliceDevice, setOf(fixture.bob)))
        assertEquals(2, remote.claims.size)
        assertEquals(1, native.prepareCalls)
        assertEquals(2, remote.published.size)
    }

    @Test
    fun lostPublicationResponseConfirmsExactWireAndNeverReencrypts() = runTest {
        remote.failPublish = true
        assertEquals(MlsInitialGroupOutcome.RetryExactWire,
            creator.start(fixture.conversation, fixture.aliceDevice, setOf(fixture.bob)))
        val original = remote.published.single()
        remote.confirmed = remote.row(original)
        assertEquals(MlsInitialGroupOutcome.Published(fixture.bootstrap),
            creator.start(fixture.conversation, fixture.aliceDevice, setOf(fixture.bob)))
        assertEquals(listOf(original, original), remote.published)
        assertEquals(1, native.prepareCalls)
        assertEquals(2, remote.claims.size)
        remote.confirmed = remote.row(original).copy(welcomeWire = "different")
        assertEquals(MlsInitialGroupOutcome.PublicationConflict,
            creator.start(fixture.conversation, fixture.aliceDevice, setOf(fixture.bob)))
    }

    @Test
    fun missingInstallationOrUntrustedPinsCannotConsumePackages() = runTest {
        directory.rows = fixture.rows.map { if (it.deviceId == fixture.tablet) it.copy(signatureKey = null) else it }
        assertEquals(MlsInitialGroupOutcome.IncompleteRoster,
            creator.start(fixture.conversation, fixture.aliceDevice, setOf(fixture.bob)))
        assertEquals(0, native.verifyCalls)
        directory.rows = fixture.rows
        native.trusted = false
        assertEquals(MlsInitialGroupOutcome.UntrustedDirectory,
            creator.start(fixture.conversation, fixture.aliceDevice, setOf(fixture.bob)))
        assertEquals(emptyList(), remote.claims)
        assertEquals(emptyList(), remote.published)
    }

    @Test
    fun failedDirectoryRpcIsNotMistakenForAnUnenrolledPeer() = runTest {
        val failingDirectory = object : MlsKeyPackageRemoteDataSource by directory {
            override suspend fun fetchDirectory(conversationId: String): List<MlsDeviceDirectoryRowDto> =
                error("the directory service failed")
        }
        val failingCreator = MlsInitialGroupCreator(failingDirectory, remote, native, intents, owner)

        assertEquals(MlsInitialGroupOutcome.RemoteUnavailable,
            failingCreator.start(fixture.conversation, fixture.aliceDevice, setOf(fixture.bob)))
        assertEquals(emptyList(), remote.claims)
        assertEquals(0, native.prepareCalls)
    }

    @Test
    fun changedPackageIdentityAndLocalAccountSwitchStopBeforePublication() = runTest {
        remote.changedPackage = true
        assertEquals(MlsInitialGroupOutcome.PackageUnavailable,
            creator.start(fixture.conversation, fixture.aliceDevice, setOf(fixture.bob)))
        assertEquals(0, native.prepareCalls)
        assertEquals(emptyList(), remote.published)
        remote.changedPackage = false
        remote.onPublish = { owner.userId.value = fixture.bob }
        assertEquals(MlsInitialGroupOutcome.SessionChanged,
            creator.start(fixture.conversation, fixture.aliceDevice, setOf(fixture.bob)))
        assertEquals(1, native.prepareCalls)
        assertEquals(1, remote.published.size)
    }

    @Test
    fun depletedLastDeviceRollsBackBatchAndRetriesWithSameDurableBootstrapId() = runTest {
        remote.failClaimDevice = fixture.bobDevice
        assertEquals(MlsInitialGroupOutcome.PackageUnavailable,
            creator.start(fixture.conversation, fixture.aliceDevice, setOf(fixture.bob)))
        assertEquals(0, native.prepareCalls)
        assertEquals(emptyList(), remote.claims, "a failed batch cannot consume the tablet package")
        assertEquals(fixture.bootstrap, intents.saved?.bootstrapId)
        remote.failClaimDevice = null
        assertEquals(MlsInitialGroupOutcome.Published(fixture.bootstrap),
            creator.start(fixture.conversation, fixture.aliceDevice, setOf(fixture.bob)))
        assertEquals(listOf(fixture.bootstrap, fixture.bootstrap), remote.claimBatchBootstrapIds)
        assertEquals(listOf(fixture.tablet, fixture.bobDevice), remote.claims)
        assertEquals(1, native.prepareCalls)
    }

    @Test
    fun reorderedBatchResponseCannotStageANativeWelcome() = runTest {
        remote.reorderBatchResponse = true
        assertEquals(MlsInitialGroupOutcome.PackageUnavailable,
            creator.start(fixture.conversation, fixture.aliceDevice, setOf(fixture.bob)))
        assertEquals(0, native.prepareCalls)
        assertEquals(emptyList(), remote.published)
        remote.reorderBatchResponse = false
        assertEquals(MlsInitialGroupOutcome.Published(fixture.bootstrap),
            creator.start(fixture.conversation, fixture.aliceDevice, setOf(fixture.bob)))
        assertEquals(listOf(fixture.bootstrap, fixture.bootstrap), remote.claimBatchBootstrapIds)
        assertEquals(1, native.prepareCalls)
    }

    @Test
    fun oneTargetStillUsesTheExistingSingleClaimRpc() = runTest {
        directory.rows = fixture.rows.filterNot { it.deviceId == fixture.tablet }
        assertEquals(MlsInitialGroupOutcome.Published(fixture.bootstrap),
            creator.start(fixture.conversation, fixture.aliceDevice, setOf(fixture.bob)))
        assertEquals(emptyList(), remote.claimBatches)
        assertEquals(listOf(fixture.bobDevice), remote.claims)
        assertEquals(1, native.prepareCalls)
    }

    @Test
    fun unavailableOrChangedIntentNeverConsumesAKeyPackage() = runTest {
        intents.unavailable = true
        assertEquals(MlsInitialGroupOutcome.NativeStoreUnavailable,
            creator.start(fixture.conversation, fixture.aliceDevice, setOf(fixture.bob)))
        intents.unavailable = false
        intents.saved = MlsBootstrapIntent(fixture.alice, fixture.tablet, fixture.bootstrap)
        assertEquals(MlsInitialGroupOutcome.PublicationConflict,
            creator.start(fixture.conversation, fixture.aliceDevice, setOf(fixture.bob)))
        assertEquals(emptyList(), remote.claims)
        assertEquals(0, directory.fetches)
    }

    @Test
    fun differentBootstrapIdCannotReplaceAnAlreadyPreparedNativeGroup() = runTest {
        creator.start(fixture.conversation, fixture.aliceDevice, setOf(fixture.bob))
        intents.saved = intents.saved?.copy(bootstrapId = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb")
        assertEquals(MlsInitialGroupOutcome.PublicationConflict,
            creator.start(fixture.conversation, fixture.aliceDevice, setOf(fixture.bob)))
        assertEquals(1, native.prepareCalls)
        assertEquals(2, remote.claims.size)
        assertEquals(1, remote.published.size)
    }
}
