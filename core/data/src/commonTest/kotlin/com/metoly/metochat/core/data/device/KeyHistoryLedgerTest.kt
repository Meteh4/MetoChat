@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * P02-016: the checkpoint never moves backwards, and an unreviewed change never advances it.
 *
 * The second rule is the one that is easy to get wrong: if an unexplained fingerprint were stored, the next identical answer would classify as "unchanged" and the
 * review would disappear without anyone dismissing it.
 */
class KeyHistoryLedgerTest {

    private val account = "0b9c1a2d-3e4f-4a5b-8c6d-7e8f90a1b2c3"
    private val device = "3f2b9c1e-4d5a-4f6b-8c7d-90e1f2a3b4c5"

    private fun record(version: Int, fingerprint: String) =
        DeviceKeyRecord(accountId = account, deviceId = device, keyVersion = version, signingKeyFingerprint = fingerprint)

    @Test
    fun theFirstAnswerIsPinnedAndRecorded() {
        val ledger = KeyHistoryLedger()

        val decision = ledger.observe(record(1, "SHA256:A"))

        assertEquals(SecurityOutcome.PinFirstContact, decision.outcome)
        assertEquals(1, decision.checkpoint.keyVersion)
        assertEquals("SHA256:A", ledger.checkpointFor(account, device)?.signingKeyFingerprint)
    }

    @Test
    fun anUnreviewedChangeIsReportedAndNotStored() {
        val ledger = KeyHistoryLedger()
        ledger.observe(record(1, "SHA256:A"))

        val decision = ledger.observe(record(2, "SHA256:B"))

        assertIs<KeyChangeClass.Unexplained>(decision.classification)
        assertEquals(SecurityOutcome.RequireReview, decision.outcome)
        // The checkpoint is still the old one: the change is pending a person, not accepted by repetition.
        assertEquals("SHA256:A", ledger.checkpointFor(account, device)?.signingKeyFingerprint)
        assertEquals(1, ledger.checkpointFor(account, device)?.keyVersion)
    }

    @Test
    fun repeatingTheSameUnreviewedChangeDoesNotTurnItIntoUnchanged() {
        val ledger = KeyHistoryLedger()
        ledger.observe(record(1, "SHA256:A"))
        ledger.observe(record(2, "SHA256:B"))

        val second = ledger.observe(record(2, "SHA256:B"))

        assertIs<KeyChangeClass.Unexplained>(second.classification)
        assertFalse(SensitiveSendGate.maySendSensitive(second.outcome))
    }

    @Test
    fun anOlderResponseCannotOverwriteANewerCheckpoint() {
        val ledger = KeyHistoryLedger()
        ledger.observe(record(3, "SHA256:C"))

        val stale = ledger.observe(record(1, "SHA256:A"))

        assertIs<KeyChangeClass.Rollback>(stale.classification)
        assertEquals(3, ledger.checkpointFor(account, device)?.keyVersion, "the checkpoint must not move backwards")
        assertEquals("SHA256:C", ledger.checkpointFor(account, device)?.signingKeyFingerprint)
        assertEquals(SecurityOutcome.Alarm, stale.outcome)
    }

    @Test
    fun anApprovedRotationAdvancesTheCheckpoint() {
        val ledger = KeyHistoryLedger()
        ledger.observe(record(1, "SHA256:A"))

        // The owner compared version 2's fingerprint before it arrived; that is what approval means here.
        ledger.approve(account, device, 2, "SHA256:B")
        val decision = ledger.observe(record(2, "SHA256:B"))

        assertEquals(KeyChangeClass.Approved, decision.classification)
        assertEquals(2, ledger.checkpointFor(account, device)?.keyVersion)
        assertTrue(SensitiveSendGate.maySendSensitive(decision.outcome))
    }

    @Test
    fun verificationIsBoundToTheExactFingerprintAndDiesWithTheVersion() {
        val ledger = KeyHistoryLedger()
        ledger.observe(record(1, "SHA256:A"))

        assertFalse(ledger.isVerified(account, device), "first contact is not verification")
        ledger.approve(account, device, 1, "SHA256:A")
        assertTrue(ledger.isVerified(account, device))

        // A replacement is a new decision: the old approval does not carry over.
        assertFalse(run {
            val replaced = ledger.observe(record(2, "SHA256:B"))
            assertEquals(SecurityOutcome.RequireReview, replaced.outcome)
            ledger.isVerified(account, device)
        })
    }

    @Test
    fun anApprovalForAnotherFingerprintDoesNotVerifyTheStoredOne() {
        val ledger = KeyHistoryLedger()
        ledger.observe(record(1, "SHA256:A"))
        ledger.approve(account, device, 1, "SHA256:OTHER")

        assertFalse(ledger.isVerified(account, device))
    }

    @Test
    fun unapprovedChangeCheckMatchesTheAcceptedCheckpointWithoutBlockingFirstContact() {
        val ledger = KeyHistoryLedger()
        ledger.observe(record(1, "SHA256:A"))

        assertFalse(ledger.hasUnapprovedChange(record(1, "SHA256:A")))
        assertTrue(ledger.hasUnapprovedChange(record(2, "SHA256:B")))

        ledger.approve(account, device, 2, "SHA256:B")
        assertFalse(ledger.hasUnapprovedChange(record(2, "SHA256:B")))
        ledger.observe(record(2, "SHA256:B"))

        // A previously approved older key is still stale after the checkpoint advanced.
        assertTrue(ledger.hasUnapprovedChange(record(1, "SHA256:A")))
    }

    @Test
    fun twoDevicesOfOneAccountKeepSeparateHistories() {
        val ledger = KeyHistoryLedger()
        val other = "9a8b7c6d-5e4f-4a3b-8c1d-2e3f4a5b6c7d"
        ledger.observe(record(1, "SHA256:A"))

        val decision = ledger.observe(DeviceKeyRecord(account, other, 1, "SHA256:D"))

        assertEquals(SecurityOutcome.PinFirstContact, decision.outcome)
        assertNull(ledger.checkpointFor(account, other)?.approved?.get(1))
        assertEquals("SHA256:A", ledger.checkpointFor(account, device)?.signingKeyFingerprint)
    }
}
