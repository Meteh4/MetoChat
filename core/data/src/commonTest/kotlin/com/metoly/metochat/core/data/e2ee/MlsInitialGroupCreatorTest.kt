@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

internal class MlsInitialGroupCreatorTest {
    private val fixture = MlsWelcomeTestFixture
    private val directory = FakeMlsDirectory()
    private val remote = FakeMlsWelcomeRemote()
    private val native = FakeMlsNativeStore()
    private val owner = FakeLocalDataOwner(fixture.alice)
    private val creator = MlsInitialGroupCreator(directory, remote, native, owner)

    @Test
    fun completeDirectoryClaimsEveryOtherInstallationAndPublishesOnlyNativeWelcome() = runTest {
        assertEquals(MlsInitialGroupOutcome.Published(fixture.bootstrap),
            creator.start(fixture.conversation, fixture.bootstrap, fixture.aliceDevice))
        assertEquals(listOf(fixture.tablet, fixture.bobDevice), remote.claims)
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
            creator.start(fixture.conversation, fixture.bootstrap, fixture.aliceDevice))
        assertEquals(2, remote.claims.size)
        assertEquals(1, native.prepareCalls)
        assertEquals(2, remote.published.size)
    }

    @Test
    fun lostPublicationResponseConfirmsExactWireAndNeverReencrypts() = runTest {
        remote.failPublish = true
        assertEquals(MlsInitialGroupOutcome.RetryExactWire,
            creator.start(fixture.conversation, fixture.bootstrap, fixture.aliceDevice))
        val original = remote.published.single()
        remote.confirmed = remote.row(original)
        assertEquals(MlsInitialGroupOutcome.Published(fixture.bootstrap),
            creator.start(fixture.conversation, fixture.bootstrap, fixture.aliceDevice))
        assertEquals(listOf(original, original), remote.published)
        assertEquals(1, native.prepareCalls)
        assertEquals(2, remote.claims.size)
        remote.confirmed = remote.row(original).copy(welcomeWire = "different")
        assertEquals(MlsInitialGroupOutcome.PublicationConflict,
            creator.start(fixture.conversation, fixture.bootstrap, fixture.aliceDevice))
    }

    @Test
    fun missingInstallationOrUntrustedPinsCannotConsumePackages() = runTest {
        directory.rows = fixture.rows.map { if (it.deviceId == fixture.tablet) it.copy(signatureKey = null) else it }
        assertEquals(MlsInitialGroupOutcome.IncompleteRoster,
            creator.start(fixture.conversation, fixture.bootstrap, fixture.aliceDevice))
        assertEquals(0, native.verifyCalls)
        directory.rows = fixture.rows
        native.trusted = false
        assertEquals(MlsInitialGroupOutcome.UntrustedDirectory,
            creator.start(fixture.conversation, fixture.bootstrap, fixture.aliceDevice))
        assertEquals(emptyList(), remote.claims)
        assertEquals(emptyList(), remote.published)
    }

    @Test
    fun changedPackageIdentityAndLocalAccountSwitchStopBeforePublication() = runTest {
        remote.changedPackage = true
        assertEquals(MlsInitialGroupOutcome.PackageUnavailable,
            creator.start(fixture.conversation, fixture.bootstrap, fixture.aliceDevice))
        assertEquals(0, native.prepareCalls)
        assertEquals(emptyList(), remote.published)
        remote.changedPackage = false
        remote.onPublish = { owner.userId.value = fixture.bob }
        assertEquals(MlsInitialGroupOutcome.SessionChanged,
            creator.start(fixture.conversation, fixture.bootstrap, fixture.aliceDevice))
        assertEquals(1, native.prepareCalls)
        assertEquals(1, remote.published.size)
    }

    @Test
    fun differentBootstrapIdCannotReplaceAnAlreadyPreparedNativeGroup() = runTest {
        creator.start(fixture.conversation, fixture.bootstrap, fixture.aliceDevice)
        assertEquals(MlsInitialGroupOutcome.PublicationConflict,
            creator.start(fixture.conversation, "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb", fixture.aliceDevice))
        assertEquals(1, native.prepareCalls)
        assertEquals(2, remote.claims.size)
        assertEquals(1, remote.published.size)
    }
}
