@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.data.e2ee.InMemoryMlsForkSuspicionStore
import com.metoly.metochat.core.data.e2ee.MlsForkSuspicion
import com.metoly.metochat.core.data.e2ee.MlsForkSuspicionRead
import com.metoly.metochat.core.data.e2ee.MlsForkSuspicionStore
import com.metoly.metochat.core.data.e2ee.MlsRemoteRejection
import com.metoly.metochat.core.data.e2ee.MlsRpcAttempt
import com.metoly.metochat.core.data.e2ee.MlsSelfUpdateRequest
import com.metoly.metochat.core.domain.device.DeviceRevokeOutcome
import com.metoly.metochat.core.domain.device.DeviceSecurityCenter
import com.metoly.metochat.core.domain.device.DeviceSecuritySnapshot
import com.metoly.metochat.core.domain.device.MlsCommitRecoverySummary
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The snapshot a security screen renders: one list, one set of notices, and no disagreement between them.
 */
class DefaultDeviceSecurityCenterTest {

    private val account = "0b9c1a2d-3e4f-4a5b-8c6d-7e8f90a1b2c3"
    private val mine = "3f2b9c1e-4d5a-4f6b-8c7d-90e1f2a3b4c5"
    private val other = "9a8b7c6d-5e4f-4a3b-8c1d-2e3f4a5b6c7d"
    private val replaced = "4d3c2b1a-9f8e-4d7c-8b6a-5f4e3d2c1b0a"
    private val awaiting = "1a2b3c4d-5e6f-4a1b-9c8d-7e6f5a4b3c2d"

    private class FakeSource(var result: AppResult<List<DeviceDirectoryEntry>, String>) : MlsDeviceDirectorySource {
        var loadDirectoryCalls: Int = 0
        var lastRequestedAccountId: String? = null
        var revokeAttempt: MlsRpcAttempt = MlsRpcAttempt.Accepted
        val revokeCalls = mutableListOf<Pair<String, Int>>()
        override suspend fun loadDirectory(accountId: String): AppResult<List<DeviceDirectoryEntry>, String> {
            loadDirectoryCalls++
            lastRequestedAccountId = accountId
            return result
        }
        override suspend fun revokeDeviceAttempt(deviceId: String, keyVersion: Int): MlsRpcAttempt {
            revokeCalls += deviceId to keyVersion
            return revokeAttempt
        }
        override suspend fun loadHistory(deviceId: String): AppResult<List<DeviceKeyHistoryEntry>, String> =
            AppResult.Success(emptyList())
    }

    private class MemoryStorage(var text: String? = null) : KeyHistoryStorage {
        override fun read(): String? = text
        override fun write(text: String) { this.text = text }
    }

    private fun entry(deviceId: String, fingerprint: String, lifecycle: DeviceLifecycle = DeviceLifecycle.Active, version: Int = 1) =
        DeviceDirectoryEntry(DeviceBinding(deviceId, fingerprint), lifecycle, version)

    private fun center(
        source: FakeSource,
        accountId: String? = account,
        currentDeviceId: String? = null,
        repository: KeyHistoryRepository = KeyHistoryRepository(MemoryStorage()),
        selfUpdateRequest: MlsSelfUpdateRequest? = null,
        forkSuspicions: MlsForkSuspicionStore? = null,
    ): DeviceSecurityCenter = DefaultDeviceSecurityCenter(
        source = source,
        repository = repository,
        accountId = { accountId },
        currentDeviceId = { currentDeviceId },
        selfUpdateRequest = selfUpdateRequest,
        forkSuspicions = forkSuspicions,
    )

    @Test
    fun recordedForkSuspicionsForThisDeviceAreCountedEvenWhenTheDirectoryFails() = runTest {
        val store = InMemoryMlsForkSuspicionStore()
        store.record(mine, MlsForkSuspicion("conversation-a", 6, setOf(account to other)))
        store.record(mine, MlsForkSuspicion("conversation-b", 2, setOf(account to other)))
        store.record(other, MlsForkSuspicion("conversation-c", 2, setOf(account to mine)))

        val fresh = center(
            source = FakeSource(AppResult.Success(listOf(entry(mine, "SHA256:MINE")))),
            currentDeviceId = mine,
            forkSuspicions = store,
        ).load()
        val failed = center(
            source = FakeSource(AppResult.Failure("offline")),
            currentDeviceId = mine,
            forkSuspicions = store,
        ).load()

        assertEquals(2, fresh.forkSuspectedConversations)
        assertFalse(fresh.forkStatusUnavailable)
        assertEquals(2, failed.forkSuspectedConversations)
    }

    @Test
    fun anUnreadableForkRecordIsReportedRatherThanShownAsZero() = runTest {
        val unreadable = object : MlsForkSuspicionStore {
            override suspend fun read(deviceId: String, conversationId: String) = MlsForkSuspicionRead.Unavailable
            override suspend fun suspicions(deviceId: String): List<MlsForkSuspicion>? = null
            override suspend fun record(deviceId: String, suspicion: MlsForkSuspicion) = false
        }

        val snapshot = center(
            source = FakeSource(AppResult.Success(listOf(entry(mine, "SHA256:MINE")))),
            currentDeviceId = mine,
            forkSuspicions = unreadable,
        ).load()

        assertEquals(0, snapshot.forkSuspectedConversations)
        assertTrue(snapshot.forkStatusUnavailable)
    }

    @Test
    fun explicitCompromiseResponseDelegatesToTheJoinedGroupSelfUpdateRequest() = runTest {
        var requests = 0
        val request = object : MlsSelfUpdateRequest {
            override suspend fun requestImmediate(conversationId: String): Boolean = false
            override suspend fun requestImmediateForJoinedGroups(): Boolean {
                requests++
                return true
            }
        }
        val center = center(
            source = FakeSource(AppResult.Success(listOf(entry(mine, "SHA256:MINE")))),
            selfUpdateRequest = request,
        )

        assertTrue(center.requestImmediateMlsSelfUpdateForJoinedGroups())
        assertEquals(1, requests)
    }

    @Test
    fun explicitRecoveryDelegatesAndPreservesItsMeasuredOutcome() = runTest {
        val expected = MlsCommitRecoverySummary(eligibleGroups = 3, recovered = 1, noRejectedCommit = 1, refused = 1)
        var requests = 0
        val request = object : MlsSelfUpdateRequest {
            override suspend fun requestImmediate(conversationId: String): Boolean = false
            override suspend fun requestImmediateForJoinedGroups(): Boolean = false
            override suspend fun recoverRejectedForJoinedGroups(): MlsCommitRecoverySummary {
                requests++
                return expected
            }
        }
        val center = center(
            source = FakeSource(AppResult.Success(listOf(entry(mine, "SHA256:MINE")))),
            selfUpdateRequest = request,
        )

        assertEquals(expected, center.recoverRejectedMlsCommitsForJoinedGroups())
        assertEquals(1, requests)
    }

    @Test
    fun theCurrentDeviceIsFirstAndARevokedOneCannotReceive() = runTest {
        val center = center(
            source = FakeSource(
                AppResult.Success(
                    listOf(
                        entry(other, "SHA256:OTHER", DeviceLifecycle.Revoked),
                        entry(mine, "SHA256:MINE"),
                    ),
                ),
            ),
            currentDeviceId = mine,
        )

        val snapshot = center.load()

        assertEquals(mine, snapshot.rows.first().deviceId)
        assertTrue(snapshot.rows.first().isCurrentDevice)
        val revoked = snapshot.rows.first { it.deviceId == other }
        assertFalse(revoked.canReceive)
        assertEquals("SHA256:OTHER", revoked.signingKeyFingerprint)
    }

    @Test
    fun onlyAnAcceptedRpcMayBeReportedAsRetired() = runTest {
        // The mapping is the whole safety of the feature: `Retired` is the one outcome the UI is allowed to
        // phrase as a change, so it must be reachable only from `Accepted`.
        val source = FakeSource(AppResult.Success(listOf(entry(other, "SHA256:OTHER"))))
        val center = center(source = source)

        assertEquals(DeviceRevokeOutcome.Retired, center.revoke(other, 1))
        assertEquals(listOf(other to 1), source.revokeCalls)
    }

    @Test
    fun aDeviceNotFoundRefusalIsNeverReportedAsRetired() = runTest {
        // EE022 means "nothing in service matched that device and version", which covers an already-revoked
        // row, a superseded key version, and a row this account cannot claim. The center must not pick one.
        val source = FakeSource(AppResult.Success(emptyList()))
            .apply { revokeAttempt = MlsRpcAttempt.Rejection(MlsRemoteRejection.RevokeDeviceNotFound) }

        assertEquals(DeviceRevokeOutcome.NotEligible, center(source = source).revoke(other, 1))
    }

    @Test
    fun aRefusalThisClientCannotReadStaysRetryable() = runTest {
        // Unclassified must map to Unavailable, not to NotEligible: "the server said no" and "the server did
        // not answer" are different sentences on screen, and collapsing them is how a stale toast becomes a
        // false reassurance.
        for (rejection in listOf(MlsRemoteRejection.Unclassified, MlsRemoteRejection.RevokeUnauthenticated)) {
            val expected = if (rejection == MlsRemoteRejection.RevokeUnauthenticated) {
                DeviceRevokeOutcome.NotAuthenticated
            } else {
                DeviceRevokeOutcome.Unavailable
            }
            val source = FakeSource(AppResult.Success(emptyList()))
                .apply { revokeAttempt = MlsRpcAttempt.Rejection(rejection) }
            assertEquals(expected, center(source = source).revoke(other, 1), rejection.name)
        }
    }

    @Test
    fun theCurrentDeviceAndAnOutOfServiceRowOfferNoRevoke() = runTest {
        val rows = center(
            source = FakeSource(
                AppResult.Success(
                    listOf(
                        entry(mine, "SHA256:MINE"),
                        entry(other, "SHA256:OTHER", DeviceLifecycle.Revoked),
                        entry(replaced, "SHA256:REPLACED", DeviceLifecycle.Replaced),
                        entry(awaiting, "SHA256:AWAITING", DeviceLifecycle.PendingApproval),
                    ),
                ),
            ),
            currentDeviceId = mine,
        ).load().rows

        assertFalse(rows.first { it.deviceId == mine }.canBeRevoked, "this installation must not be revoked from the list")
        assertFalse(rows.first { it.deviceId == other }.canBeRevoked, "a revoked row has nothing left to retire")
        assertFalse(rows.first { it.deviceId == replaced }.canBeRevoked, "a replaced row is not this action's business")
        assertTrue(rows.first { it.deviceId == awaiting }.canBeRevoked, "the server accepts pending_approval, so the list must offer it")
    }

    @Test
    fun aFailedReadReportsItselfAndKeepsNoStaleRowsOrActions() = runTest {
        val source = FakeSource(AppResult.Success(listOf(entry(other, "SHA256:OLD"))))
        val center = center(source)
        center.load()
        source.result = AppResult.Success(listOf(entry(other, "SHA256:NEW", version = 2)))
        assertEquals(1, center.load().notices.size)

        source.result = AppResult.Failure("offline")
        val snapshot = center.load()

        assertTrue(snapshot.rows.isEmpty())
        assertTrue(snapshot.notices.isEmpty(), "stale notices must not leave an approval action available offline")
        assertEquals("offline", snapshot.failureMessage)
    }

    @Test
    fun aFreshRowIsUnverifiedAndSaysFirstContact() = runTest {
        val source = FakeSource(AppResult.Success(listOf(entry(mine, "SHA256:MINE"))))
        val snapshot = center(source).load()

        assertFalse(snapshot.rows.single().isVerified)
        assertEquals(ChatSecurityPresenter.firstContactBanner().labelKey, snapshot.rows.single().assuranceLabelKey)
        assertTrue(snapshot.notices.isEmpty())
        assertEquals(1, source.loadDirectoryCalls)
        assertEquals(account, source.lastRequestedAccountId)
    }

    @Test
    fun aPendingFirstContactIsNotPresentedAsSendableOrARecipient() = runTest {
        val snapshot = center(
            source = FakeSource(AppResult.Success(listOf(entry(other, "SHA256:PENDING", DeviceLifecycle.PendingApproval)))),
        ).load()

        val row = snapshot.rows.single()
        assertFalse(row.canReceive)
        assertFalse(row.maySendSensitive)
        assertEquals("PendingApproval", row.lifecycleLabel)
        assertEquals(ChatSecurityPresenter.firstContactBanner().labelKey, row.assuranceLabelKey)
    }

    @Test
    fun firstSeenPinSurvivesARepositoryRestart() = runTest {
        val storage = MemoryStorage()
        val repository = KeyHistoryRepository(storage)
        center(
            source = FakeSource(AppResult.Success(listOf(entry(other, "SHA256:PINNED")))),
            repository = repository,
        ).load()
        assertNotNull(storage.text, "the initial pin is checkpoint state and must survive this process")

        val restored = KeyHistoryRepository(storage)
        restored.load()
        assertEquals("SHA256:PINNED", restored.checkpointFor(account, other)?.signingKeyFingerprint)
    }

    @Test
    fun aVerifiedDeviceWhoseKeyIsReplacedStopsBeingVerifiedAndGetsANotice() = runTest {
        val repository = KeyHistoryRepository(MemoryStorage())
        // Version 1 was compared by a person.
        repository.ledger.observe(DeviceKeyRecord(account, other, 1, "SHA256:OLD"))
        repository.ledger.approve(account, other, 1, "SHA256:OLD")
        val source = FakeSource(AppResult.Success(listOf(entry(other, "SHA256:OLD"))))
        val center = center(source, repository = repository)

        assertTrue(center.load().rows.single().isVerified)

        source.result = AppResult.Success(listOf(entry(other, "SHA256:NEW", version = 2)))
        val afterReplacement = center.load()

        assertFalse(afterReplacement.rows.single().isVerified, "the comparison was about the old fingerprint")
        assertEquals(1, afterReplacement.notices.size)
        assertEquals("SHA256:NEW", afterReplacement.notices.single().signingKeyFingerprint)
        // A repeat/background directory read is not a decision and must not clear the review.
        assertEquals("SHA256:NEW", center.load().notices.single().signingKeyFingerprint)
        assertFalse(afterReplacement.notices.single().isAlarm)
        assertEquals(
            ChatSecurityPresenter.banner(verified = false, change = KeyChangeClass.Unexplained(1, "SHA256:OLD")).labelKey,
            afterReplacement.rows.single().assuranceLabelKey,
        )
    }

    @Test
    fun firstContactIsAnEventAndUnverifiedIsTheStandingState() = runTest {
        val source = FakeSource(AppResult.Success(listOf(entry(other, "SHA256:OTHER"))))
        val center = center(source)

        val firstRead = center.load().rows.single()
        val secondRead = center.load().rows.single()

        assertEquals(
            ChatSecurityPresenter.firstContactBanner().labelKey,
            firstRead.assuranceLabelKey,
            "the read that discovers a device is the one that announces it",
        )
        assertEquals(
            ChatSecurityPresenter.banner(verified = false, change = null).labelKey,
            secondRead.assuranceLabelKey,
            "after that it is simply unverified",
        )
        assertFalse(firstRead.isVerified)
        assertFalse(secondRead.isVerified)
    }

    @Test
    fun approvingSomethingOtherThanWhatWasShownIsRefused() = runTest {
        val repository = KeyHistoryRepository(MemoryStorage())
        val source = FakeSource(AppResult.Success(listOf(entry(other, "SHA256:OLD"))))
        val center = center(source, repository = repository)
        center.load()
        source.result = AppResult.Success(listOf(entry(other, "SHA256:NEW", version = 2)))
        val shown = center.load().notices.single()

        assertFalse(center.approve(shown.deviceId, shown.keyVersion, "SHA256:SOMETHING_ELSE"))
        assertFalse(center.approve(shown.deviceId, 1, shown.signingKeyFingerprint), "a version mismatch is not the reviewed key")
        assertEquals(1, center.load().notices.size)
    }

    @Test
    fun approvingTheShownFingerprintClearsTheNoticeAndVerifiesTheRow() = runTest {
        val repository = KeyHistoryRepository(MemoryStorage())
        val source = FakeSource(AppResult.Success(listOf(entry(other, "SHA256:OLD"))))
        val center = center(source, repository = repository)
        center.load()
        source.result = AppResult.Success(listOf(entry(other, "SHA256:NEW", version = 2)))
        val shown = center.load().notices.single()

        assertTrue(center.approve(shown.deviceId, shown.keyVersion, shown.signingKeyFingerprint))
        val afterwards = center.load()

        assertTrue(afterwards.notices.isEmpty())
        assertTrue(afterwards.rows.single().isVerified)
    }

    @Test
    fun aRollbackIsAnAlarmAndNotSomethingToApprove() = runTest {
        val repository = KeyHistoryRepository(MemoryStorage())
        val source = FakeSource(AppResult.Success(listOf(entry(other, "SHA256:THREE", version = 3))))
        val center = center(source, repository = repository)
        center.load()
        source.result = AppResult.Success(listOf(entry(other, "SHA256:ONE", version = 1)))

        val snapshot = center.load()

        assertTrue(snapshot.notices.single().isAlarm)
        assertFalse(snapshot.rows.single().isVerified, "history moving backwards is not a verified state")
        // The row is still `active` in the directory, so it can still receive — what a rollback stops is *sending* under an unexpected key.
        assertTrue(snapshot.rows.single().canReceive)
        assertEquals(
            ChatSecurityPresenter.banner(verified = false, change = KeyChangeClass.Rollback(acceptedVersion = 3, answeredVersion = 1)).labelKey,
            snapshot.rows.single().assuranceLabelKey,
        )
    }

    @Test
    fun withoutAnAccountTheDirectoryIsNotRead() = runTest {
        val source = FakeSource(AppResult.Success(listOf(entry(mine, "SHA256:MINE"))))
        val snapshot = center(source, accountId = null).load()

        assertTrue(snapshot.rows.isEmpty())
        assertEquals("No signed-in account", snapshot.failureMessage)
        assertEquals(0, source.loadDirectoryCalls, "never query a cross-account directory without an owner")
    }
}
