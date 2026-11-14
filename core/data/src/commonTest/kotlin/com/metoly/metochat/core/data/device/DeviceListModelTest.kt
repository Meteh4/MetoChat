@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * P02-019's model: the device list says three separate things — which row is mine, what state that device is in, and whether anybody ever compared its key.
 *
 * A list that shows "active" and lets the reader infer "verified" is the failure this test class exists to prevent.
 */
class DeviceListModelTest {

    private val account = "0b9c1a2d-3e4f-4a5b-8c6d-7e8f90a1b2c3"
    private val mine = "3f2b9c1e-4d5a-4f6b-8c7d-90e1f2a3b4c5"
    private val other = "9a8b7c6d-5e4f-4a3b-8c1d-2e3f4a5b6c7d"
    private val retired = "2b3c4d5e-6f7a-4b8c-9d0e-1f2a3b4c5d6e"

    private fun entry(deviceId: String, key: String, lifecycle: DeviceLifecycle, version: Int = 1) =
        DeviceDirectoryEntry(DeviceBinding(deviceId, key), lifecycle, version)

    private fun ledgerWith(vararg records: DeviceKeyRecord): KeyHistoryLedger =
        KeyHistoryLedger().also { ledger -> records.forEach { record -> ledger.observe(record) } }

    @Test
    fun theCurrentDeviceIsFirstAndSaysSo() {
        val rows = DeviceListModel.build(
            entries = listOf(entry(other, "SHA256:OTHER", DeviceLifecycle.Active), entry(mine, "SHA256:MINE", DeviceLifecycle.Active)),
            currentDevice = DeviceBinding(mine, "SHA256:MINE"),
            ledger = ledgerWith(),
            accountId = account,
        )

        assertTrue(rows.first().isCurrentDevice)
        assertEquals(mine, rows.first().deviceId)
        assertFalse(rows.last().isCurrentDevice)
    }

    @Test
    fun aDeviceThatCanReceiveComesBeforeOneThatCannot() {
        val rows = DeviceListModel.build(
            entries = listOf(
                entry(retired, "SHA256:RETIRED", DeviceLifecycle.Revoked),
                entry(other, "SHA256:OTHER", DeviceLifecycle.Active),
            ),
            currentDevice = null,
            ledger = ledgerWith(),
            accountId = account,
        )

        assertEquals(listOf(other, retired), rows.map { it.deviceId })
        assertIs<DeviceStanding.Blocked>(rows.last().standing)
    }

    @Test
    fun anActiveDeviceNobodyComparedIsNotVerified() {
        val rows = DeviceListModel.build(
            entries = listOf(entry(other, "SHA256:OTHER", DeviceLifecycle.Active)),
            currentDevice = null,
            ledger = ledgerWith(DeviceKeyRecord(account, other, 1, "SHA256:OTHER")),
            accountId = account,
        )

        assertEquals(DeviceStanding.Active, rows.single().standing)
        assertFalse(rows.single().isVerified, "active is a directory state; verified is a person's decision")
        assertNull(rows.single().pendingChange)
    }

    @Test
    fun aComparedFingerprintShowsAsVerified() {
        val ledger = ledgerWith(DeviceKeyRecord(account, other, 1, "SHA256:OTHER"))
        ledger.approve(account, other, 1, "SHA256:OTHER")

        val rows = DeviceListModel.build(
            entries = listOf(entry(other, "SHA256:OTHER", DeviceLifecycle.Active)),
            currentDevice = null,
            ledger = ledger,
            accountId = account,
        )

        assertTrue(rows.single().isVerified)
    }

    @Test
    fun anUnreviewedKeyChangeIsSurfacedOnItsRow() {
        val ledger = ledgerWith(DeviceKeyRecord(account, other, 1, "SHA256:OLD"))
        ledger.observe(DeviceKeyRecord(account, other, 2, "SHA256:NEW"))

        val rows = DeviceListModel.build(
            entries = listOf(entry(other, "SHA256:NEW", DeviceLifecycle.Active, version = 2)),
            currentDevice = null,
            ledger = ledger,
            accountId = account,
        )

        assertIs<KeyChangeClass.Unexplained>(rows.single().pendingChange)
        assertFalse(rows.single().isVerified, "a pending review is not a verified device")
    }

    @Test
    fun historyMovingBackwardsIsSurfacedAsARollback() {
        val ledger = ledgerWith(DeviceKeyRecord(account, other, 3, "SHA256:THREE"))

        val rows = DeviceListModel.build(
            entries = listOf(entry(other, "SHA256:ONE", DeviceLifecycle.Active, version = 1)),
            currentDevice = null,
            ledger = ledger,
            accountId = account,
        )

        assertIs<KeyChangeClass.Rollback>(rows.single().pendingChange)
    }

    @Test
    fun aRowWithoutACheckpointSaysFirstContact() {
        val rows = DeviceListModel.build(
            entries = listOf(entry(other, "SHA256:OTHER", DeviceLifecycle.Active)),
            currentDevice = null,
            ledger = ledgerWith(),
            accountId = account,
        )

        assertEquals(IdentityAssurance.FirstContact, rows.single().banner.assurance)
        assertTrue(rows.single().banner.maySendSensitive)
    }

    @Test
    fun aRowWhoseKeyIsBeingReplacedUsesTheSameWordsAsTheChat() {
        val ledger = ledgerWith(DeviceKeyRecord(account, other, 1, "SHA256:OLD"))
        ledger.approve(account, other, 1, "SHA256:OLD")

        val rows = DeviceListModel.build(
            entries = listOf(entry(other, "SHA256:NEW", DeviceLifecycle.Active, version = 2)),
            currentDevice = null,
            ledger = ledger,
            accountId = account,
        )

        // The list and the conversation must not disagree about the same key.
        assertEquals(ChatSecurityPresenter.banner(verified = false, change = rows.single().pendingChange), rows.single().banner)
        assertEquals(IdentityAssurance.ChangeUnreviewed, rows.single().banner.assurance)
        assertFalse(rows.single().banner.maySendSensitive)
    }

    @Test
    fun aPendingDeviceIsListedButNotAsActive() {
        val rows = DeviceListModel.build(
            entries = listOf(entry(other, "SHA256:OTHER", DeviceLifecycle.PendingApproval)),
            currentDevice = null,
            ledger = ledgerWith(),
            accountId = account,
        )

        assertEquals(DeviceLifecycle.PendingApproval, rows.single().lifecycle)
        assertEquals(DeviceStanding.AwaitingApproval, rows.single().standing)
    }

    @Test
    fun everyDirectoryRowAppearsIncludingTheRetiredOnes() {
        // The list is an inventory, not a recipient set: hiding a revoked device would hide the one row a person might need to understand.
        val rows = DeviceListModel.build(
            entries = listOf(
                entry(mine, "SHA256:MINE", DeviceLifecycle.Active),
                entry(other, "SHA256:OTHER", DeviceLifecycle.Revoked),
                entry(retired, "SHA256:OLD", DeviceLifecycle.LegacyOnly),
            ),
            currentDevice = DeviceBinding(mine, "SHA256:MINE"),
            ledger = ledgerWith(),
            accountId = account,
        )

        assertEquals(3, rows.size)
        assertEquals(rows.map { it.deviceId }.toSet(), setOf(mine, other, retired))
        // ...while the recipient set remains the narrow one.
        assertEquals(1, DeviceDirectoryPolicy.recipientSet(
            listOf(
                entry(mine, "SHA256:MINE", DeviceLifecycle.Active),
                entry(other, "SHA256:OTHER", DeviceLifecycle.Revoked),
                entry(retired, "SHA256:OLD", DeviceLifecycle.LegacyOnly),
            ),
        ).size)
    }
}
