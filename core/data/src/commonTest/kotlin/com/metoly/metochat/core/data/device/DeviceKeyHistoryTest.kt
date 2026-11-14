@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * P02-017 / P02-018: four classes of directory answer, four different security outcomes, and one gate.
 *
 * The cases are written so that a regression to "changed / not changed" fails loudly: every pair of classes below would collapse into the same boolean.
 */
class DeviceKeyHistoryTest {

    private val account = "0b9c1a2d-3e4f-4a5b-8c6d-7e8f90a1b2c3"
    private val device = "3f2b9c1e-4d5a-4f6b-8c7d-90e1f2a3b4c5"

    private fun record(version: Int, fingerprint: String) =
        DeviceKeyRecord(accountId = account, deviceId = device, keyVersion = version, signingKeyFingerprint = fingerprint)

    private fun checkpoint(version: Int, fingerprint: String, approved: Map<Int, String> = emptyMap()) =
        KeyHistoryCheckpoint(
            accountId = account,
            deviceId = device,
            keyVersion = version,
            signingKeyFingerprint = fingerprint,
            approved = approved,
        )

    @Test
    fun nothingSeenBeforeIsFirstContactAndNeverAuthentication() {
        val classification = KeyHistoryPolicy.classify(null, record(1, "SHA256:A"))

        assertEquals(KeyChangeClass.FirstSeen, classification)
        assertEquals(SecurityOutcome.PinFirstContact, KeyHistoryPolicy.outcome(classification))
        // TOFU may send, but the outcome exists precisely so the UI can say "unverified".
        assertTrue(SensitiveSendGate.maySendSensitive(SecurityOutcome.PinFirstContact))
    }

    @Test
    fun theSameVersionAndKeyIsUnchanged() {
        assertEquals(KeyChangeClass.Unchanged, KeyHistoryPolicy.classify(checkpoint(1, "SHA256:A"), record(1, "SHA256:A")))
    }

    @Test
    fun aSameVersionSubstitutionIsUnexplained() {
        val classification = KeyHistoryPolicy.classify(checkpoint(1, "SHA256:A"), record(1, "SHA256:EVIL"))

        assertIs<KeyChangeClass.Unexplained>(classification)
        assertEquals("SHA256:A", classification.previousFingerprint)
        assertEquals(SecurityOutcome.RequireReview, KeyHistoryPolicy.outcome(classification))
    }

    @Test
    fun aRotationNobodyApprovedIsUnexplained() {
        val classification = KeyHistoryPolicy.classify(checkpoint(1, "SHA256:A"), record(2, "SHA256:B"))

        assertEquals(KeyChangeClass.Unexplained(1, "SHA256:A"), classification)
    }

    @Test
    fun aRotationTheOwnerApprovedIsApprovedAndNotUnexplained() {
        val approved = checkpoint(1, "SHA256:A", approved = mapOf(2 to "SHA256:B"))

        assertEquals(KeyChangeClass.Approved, KeyHistoryPolicy.classify(approved, record(2, "SHA256:B")))
    }

    @Test
    fun anApprovalForOneVersionDoesNotCoverAnother() {
        // Approving version 2 says nothing about version 3: the map is keyed by version on purpose.
        val approved = checkpoint(1, "SHA256:A", approved = mapOf(2 to "SHA256:B"))

        assertEquals(
            KeyChangeClass.Unexplained(1, "SHA256:A"),
            KeyHistoryPolicy.classify(approved, record(3, "SHA256:B")),
        )
    }

    @Test
    fun historyMovingBackwardsIsARollbackEvenIfTheOldKeyWasKnown() {
        val classification = KeyHistoryPolicy.classify(checkpoint(3, "SHA256:C", approved = mapOf(1 to "SHA256:A")), record(1, "SHA256:A"))

        assertEquals(KeyChangeClass.Rollback(acceptedVersion = 3, answeredVersion = 1), classification)
        assertEquals(SecurityOutcome.Alarm, KeyHistoryPolicy.outcome(classification))
    }

    @Test
    fun everyClassHasItsOwnOutcomeAndNoTwoAreTheSame() {
        val outcomes = listOf<KeyChangeClass>(
            KeyChangeClass.FirstSeen,
            KeyChangeClass.Unchanged,
            KeyChangeClass.Approved,
            KeyChangeClass.Unexplained(1, "SHA256:A"),
            KeyChangeClass.Rollback(3, 1),
        ).map(KeyHistoryPolicy::outcome)

        assertEquals(outcomes.size, outcomes.toSet().size, "two classes must not collapse into one outcome")
    }

    @Test
    fun anUnreviewedChangeStopsSensitiveSendsButAlarmsDifferFromReview() {
        // Both gate sending; they are not the same event, and the caller can tell them apart.
        assertFalse(SensitiveSendGate.maySendSensitive(SecurityOutcome.RequireReview))
        assertFalse(SensitiveSendGate.maySendSensitive(SecurityOutcome.Alarm))
        assertTrue(SensitiveSendGate.maySendSensitive(SecurityOutcome.Continue))
        assertTrue(SensitiveSendGate.maySendSensitive(SecurityOutcome.AcceptApproved))
        assertTrue(SecurityOutcome.RequireReview != SecurityOutcome.Alarm)
    }
}
