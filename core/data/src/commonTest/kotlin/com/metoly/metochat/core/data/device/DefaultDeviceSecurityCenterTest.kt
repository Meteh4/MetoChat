@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.device.DeviceSecurityCenter
import com.metoly.metochat.core.domain.device.DeviceSecuritySnapshot
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The snapshot a security screen renders: one list, one set of notices, and no disagreement between them.
 */
class DefaultDeviceSecurityCenterTest {

    private val account = "0b9c1a2d-3e4f-4a5b-8c6d-7e8f90a1b2c3"
    private val mine = "3f2b9c1e-4d5a-4f6b-8c7d-90e1f2a3b4c5"
    private val other = "9a8b7c6d-5e4f-4a3b-8c1d-2e3f4a5b6c7d"

    private class FakeSource(var result: AppResult<List<DeviceDirectoryEntry>, String>) : MlsDeviceDirectorySource {
        override suspend fun loadDirectory(): AppResult<List<DeviceDirectoryEntry>, String> = result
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
        current: String? = mine,
        accountId: String? = account,
        repository: KeyHistoryRepository = KeyHistoryRepository(MemoryStorage()),
    ): DeviceSecurityCenter = DefaultDeviceSecurityCenter(
        source = source,
        repository = repository,
        currentDeviceId = { current },
        accountId = { accountId },
    )

    @Test
    fun theCurrentDeviceIsFirstAndARevokedOneCannotReceive() = runTest {
        val center = center(
            FakeSource(
                AppResult.Success(
                    listOf(
                        entry(other, "SHA256:OTHER", DeviceLifecycle.Revoked),
                        entry(mine, "SHA256:MINE"),
                    ),
                ),
            ),
        )

        val snapshot = center.load()

        assertEquals(mine, snapshot.rows.first().deviceId)
        assertTrue(snapshot.rows.first().isCurrentDevice)
        val revoked = snapshot.rows.first { it.deviceId == other }
        assertFalse(revoked.canReceive)
        assertEquals("SHA256:OTHER", revoked.signingKeyFingerprint)
    }

    @Test
    fun aFailedReadReportsItselfAndKeepsNoStaleRows() = runTest {
        val snapshot = center(FakeSource(AppResult.Failure("offline"))).load()

        assertTrue(snapshot.rows.isEmpty())
        assertEquals("offline", snapshot.failureMessage)
    }

    @Test
    fun aFreshRowIsUnverifiedAndSaysFirstContact() = runTest {
        val snapshot = center(FakeSource(AppResult.Success(listOf(entry(mine, "SHA256:MINE"))))).load()

        assertFalse(snapshot.rows.single().isVerified)
        assertEquals(ChatSecurityPresenter.firstContactBanner().labelKey, snapshot.rows.single().assuranceLabelKey)
        assertTrue(snapshot.notices.isEmpty())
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
    fun withoutAnAccountTheListIsShownButNothingIsPinned() = runTest {
        val repository = KeyHistoryRepository(MemoryStorage())
        val snapshot = center(
            FakeSource(AppResult.Success(listOf(entry(mine, "SHA256:MINE")))),
            accountId = null,
            repository = repository,
        ).load()

        assertEquals(1, snapshot.rows.size)
        assertNull(repository.checkpointFor(account, mine), "no account means no checkpoint, not a checkpoint under an empty id")
        assertTrue(snapshot.rows.single().isCurrentDevice)
    }
}
