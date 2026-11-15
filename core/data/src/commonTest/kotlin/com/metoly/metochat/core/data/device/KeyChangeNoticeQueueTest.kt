@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * P02-023: the notice survives every refresh that does not resolve it, and is resolved only by a decision naming the fingerprint that was shown.
 */
class KeyChangeNoticeQueueTest {

    private val account = "0b9c1a2d-3e4f-4a5b-8c6d-7e8f90a1b2c3"
    private val device = "3f2b9c1e-4d5a-4f6b-8c7d-90e1f2a3b4c5"

    private fun record(version: Int, fingerprint: String) = DeviceKeyRecord(account, device, version, fingerprint)

    private fun queueAfterFirstContact(): KeyChangeNoticeQueue {
        val ledger = KeyHistoryLedger()
        val queue = KeyChangeNoticeQueue(ledger)
        queue.observe(record(1, "SHA256:A"))
        return queue
    }

    @Test
    fun firstContactIsNotANotice() {
        val queue = queueAfterFirstContact()

        assertTrue(queue.pending().isEmpty())
    }

    @Test
    fun aKeyNobodyApprovedBecomesANoticeNamingWhatWasShown() {
        val queue = queueAfterFirstContact()

        val notice = assertNotNull(queue.observe(record(2, "SHA256:B")))

        assertIs<KeyChangeClass.Unexplained>(notice.classification)
        assertEquals("SHA256:B", notice.presentedFingerprint)
        assertEquals(2, notice.presentedVersion)
        assertFalse(notice.isAlarm)
    }

    @Test
    fun aBackgroundRefreshCannotClearTheNotice() {
        val queue = queueAfterFirstContact()
        queue.observe(record(2, "SHA256:B"))

        repeat(3) { queue.observe(record(2, "SHA256:B")) }

        assertEquals(1, queue.pending().size, "repetition is not a decision")
        assertEquals("SHA256:B", queue.pending().single().presentedFingerprint)
    }

    @Test
    fun approvingSomethingOtherThanWhatWasShownIsRefused() {
        val queue = queueAfterFirstContact()
        queue.observe(record(2, "SHA256:B"))

        assertFalse(queue.approve(account, device, 2, "SHA256:SOMETHING_ELSE"))
        assertFalse(queue.approve(account, device, 1, "SHA256:B"), "a version mismatch is not the reviewed key")
        assertEquals(1, queue.pending().size)
    }

    @Test
    fun approvingTheShownFingerprintResolvesItAndVerifiesTheDevice() {
        val queue = queueAfterFirstContact()
        queue.observe(record(2, "SHA256:B"))

        assertTrue(queue.approve(account, device, 2, "SHA256:B"))

        assertTrue(queue.pending().isEmpty())
        assertTrue(queue.observe(record(2, "SHA256:B")) == null, "the accepted key is not news")
    }

    @Test
    fun refusingResolvesItWithoutApprovingTheKey() {
        val queue = queueAfterFirstContact()
        queue.observe(record(2, "SHA256:B"))

        assertTrue(queue.refuse(account, device))

        assertTrue(queue.pending().isEmpty())
    }

    @Test
    fun aRollbackIsANoticeThatIsAnAlarm() {
        val ledger = KeyHistoryLedger()
        val queue = KeyChangeNoticeQueue(ledger)
        queue.observe(record(3, "SHA256:C"))

        val notice = assertNotNull(queue.observe(record(1, "SHA256:A")))

        assertIs<KeyChangeClass.Rollback>(notice.classification)
        assertTrue(notice.isAlarm)
    }

    @Test
    fun returningToTheAcceptedKeyResolvesTheNotice() {
        val queue = queueAfterFirstContact()
        queue.observe(record(2, "SHA256:B"))

        // The directory goes back to what the checkpoint already accepted: there is nothing left to review.
        assertNull(queue.observe(record(1, "SHA256:A")))
        assertTrue(queue.pending().isEmpty())
    }
}
