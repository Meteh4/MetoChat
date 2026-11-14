@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

/**
 * A key change that needs a person (P02-023).
 *
 * It has no `dismiss`. That is the whole design: the acceptance says a background refresh must not be able to make the notice go away, and the surest way to guarantee
 * that is to not offer the operation at all. A notice is cleared by **resolving** it — approving a fingerprint, or refusing the device — and nothing else.
 */
internal data class KeyChangeNotice(
    val accountId: String,
    val deviceId: String,
    val classification: KeyChangeClass,
    val presentedFingerprint: String,
    val presentedVersion: Int,
) {
    val isAlarm: Boolean get() = classification is KeyChangeClass.Rollback
}

/**
 * Turns directory answers into notices and holds them until somebody acts (P02-023).
 *
 * Re-observing the same unreviewed change does **not** clear the notice and does not create a second one: a refresh that repeats itself is not a decision, and a list
 * that grows on every poll would train the person to ignore it.
 */
internal class KeyChangeNoticeQueue(private val ledger: KeyHistoryLedger) {

    private val notices = mutableListOf<KeyChangeNotice>()

    fun pending(): List<KeyChangeNotice> = notices.toList()

    /**
     * Feeds one directory answer through the ledger and returns the notice it produced, if any.
     *
     * An unreviewed change is (re)listed; an unchanged or approved answer removes a notice that the same fingerprint has resolved, because by then the ledger accepted
     * that exact key.
     */
    fun observe(
        record: DeviceKeyRecord,
        decision: KeyHistoryDecision = ledger.observe(record),
    ): KeyChangeNotice? {
        val unresolved = when (val classification = decision.classification) {
            is KeyChangeClass.Unexplained, is KeyChangeClass.Rollback -> classification
            KeyChangeClass.FirstSeen, KeyChangeClass.Unchanged, KeyChangeClass.Approved -> null
        }
        if (unresolved == null) {
            // Nothing to review for this device any more: an approval or a return to the accepted key resolved whatever was listed.
            notices.removeAll { it.accountId == record.accountId && it.deviceId == record.deviceId }
            return null
        }
        val notice = KeyChangeNotice(
            accountId = record.accountId,
            deviceId = record.deviceId,
            classification = unresolved,
            presentedFingerprint = record.signingKeyFingerprint,
            presentedVersion = record.keyVersion,
        )
        val index = notices.indexOfFirst { it.accountId == record.accountId && it.deviceId == record.deviceId }
        if (index >= 0) notices[index] = notice else notices += notice
        return notice
    }

    /**
     * Records the person's decision. Approval must name the fingerprint that was actually shown: approving "the device" while the directory has moved on is how a
     * review becomes a formality.
     */
    fun approve(accountId: String, deviceId: String, version: Int, reviewedFingerprint: String): Boolean {
        val notice = notices.firstOrNull { it.accountId == accountId && it.deviceId == deviceId } ?: return false
        if (notice.presentedVersion != version || notice.presentedFingerprint != reviewedFingerprint) return false
        ledger.approve(accountId, deviceId, version, reviewedFingerprint)
        notices.removeAll { it.accountId == accountId && it.deviceId == deviceId }
        return true
    }

    /** Refusing is a resolution too: the device stops being a recipient and the notice is no longer a question. */
    fun refuse(accountId: String, deviceId: String): Boolean =
        notices.removeAll { it.accountId == accountId && it.deviceId == deviceId }
}
