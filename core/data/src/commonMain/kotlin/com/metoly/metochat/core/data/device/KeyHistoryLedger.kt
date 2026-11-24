@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What one answer from the directory produced. */
internal data class KeyHistoryDecision(
    val classification: KeyChangeClass,
    val outcome: SecurityOutcome,
    /** The checkpoint after this answer: unchanged when the answer was not acceptable. */
    val checkpoint: KeyHistoryCheckpoint,
)

/**
 * The per-account, per-device key history this installation has accepted (P02-016).
 *
 * Two rules make it a checkpoint rather than a cache:
 *
 * 1. **It never moves backwards.** A directory answer older than the accepted version is classified as [KeyChangeClass.Rollback] and the checkpoint is left exactly
 *    where it was, so a stale or malicious response cannot undo a decision that was already made. That is P02-014's acceptance seen from the client side: an older
 *    response cannot overwrite a newer local checkpoint.
 * 2. **An unapproved change does not advance it either.** The new fingerprint is reported to the caller and *not* stored; storing it would make the next answer look
 *    "unchanged" and the review would silently disappear.
 *
 * The ledger itself is in memory; durability lives one layer up. [KeyHistoryRepository]
 * writes accepted checkpoints through the [KeyHistoryStorage] port on every accepted
 * observation, so what survives a restart is exactly the set of keys a person has
 * accepted - never a pin nobody reviewed (P02-021).
 *
 * The persistence this comment used to call "one interface away" now exists; what is
 * still absent is a *group scope* on the record, which is P04-034 and not a storage
 * concern.
 */
internal class KeyHistoryLedger {

    private val checkpoints = MutableStateFlow<Map<String, KeyHistoryCheckpoint>>(emptyMap())

    /**
     * What the directory last **said** about a device, which is not the same as what was accepted: an unexplained change is remembered here precisely so that
     * [isVerified] can answer "no" while the review is outstanding, without the checkpoint itself moving.
     */
    private val lastSeen = MutableStateFlow<Map<String, DeviceKeyRecord>>(emptyMap())

    /** Every accepted checkpoint, for a device list that must show what was verified and when a version stops being verified. */
    val accepted: StateFlow<Map<String, KeyHistoryCheckpoint>> = checkpoints.asStateFlow()

    fun checkpointFor(accountId: String, deviceId: String): KeyHistoryCheckpoint? =
        checkpoints.value[key(accountId, deviceId)]

    /**
     * Restores an accepted checkpoint read back from storage (P02-021).
     *
     * Restoration is not observation: nothing about the directory is learned here, so it cannot justify an outcome either — what it restores is the pair "this
     * version, this fingerprint, compared by a person", and the rules from then on are the same as if the approval had happened in this session.
     */
    fun restore(checkpoint: KeyHistoryCheckpoint) {
        val storageKey = key(checkpoint.accountId, checkpoint.deviceId)
        checkpoints.value = checkpoints.value + (storageKey to checkpoint)
        lastSeen.value = lastSeen.value + (
            storageKey to DeviceKeyRecord(
                accountId = checkpoint.accountId,
                deviceId = checkpoint.deviceId,
                keyVersion = checkpoint.keyVersion,
                signingKeyFingerprint = checkpoint.signingKeyFingerprint,
            )
        )
    }

    /**
     * Compares [incoming] with what was accepted and answers what may happen next.
     *
     * Only [KeyChangeClass.FirstSeen], [KeyChangeClass.Unchanged] and [KeyChangeClass.Approved] move the checkpoint; the other two leave it untouched and expect the
     * caller to surface the review (P02-018, P02-023).
     */
    fun observe(incoming: DeviceKeyRecord): KeyHistoryDecision {
        val current = checkpoints.value[key(incoming.accountId, incoming.deviceId)]
        val classification = KeyHistoryPolicy.classify(current, incoming)
        val outcome = KeyHistoryPolicy.outcome(classification)

        val next = when (classification) {
            KeyChangeClass.FirstSeen -> KeyHistoryCheckpoint(
                accountId = incoming.accountId,
                deviceId = incoming.deviceId,
                keyVersion = incoming.keyVersion,
                signingKeyFingerprint = incoming.signingKeyFingerprint,
            )
            KeyChangeClass.Unchanged, KeyChangeClass.Approved -> current?.copy(
                keyVersion = incoming.keyVersion,
                signingKeyFingerprint = incoming.signingKeyFingerprint,
            ) ?: current
            is KeyChangeClass.Unexplained, is KeyChangeClass.Rollback -> current
        }

        if (next != null && next != current) {
            checkpoints.value = checkpoints.value + (key(incoming.accountId, incoming.deviceId) to next)
        }
        // A rollback is rejected rather than remembered: the directory answering with something older is not news about the device.
        if (classification !is KeyChangeClass.Rollback) {
            lastSeen.value = lastSeen.value + (key(incoming.accountId, incoming.deviceId) to incoming)
        }
        return KeyHistoryDecision(
            classification = classification,
            outcome = outcome,
            // A decision always reports the checkpoint that is now in force, which for a refused change is the old one.
            checkpoint = next ?: checkpoints.value.getValue(key(incoming.accountId, incoming.deviceId)),
        )
    }

    /**
     * Records the owner's explicit verification of one version and fingerprint (P02-021).
     *
     * It is bound to the exact fingerprint: approving version 2 says nothing about version 3, and a later replacement therefore invalidates the old decision instead of
     * inheriting it.
     */
    fun approve(accountId: String, deviceId: String, keyVersion: Int, signingKeyFingerprint: String): KeyHistoryCheckpoint {
        val current = checkpoints.value.getValue(key(accountId, deviceId))
        val updated = current.copy(approved = current.approved + (keyVersion to signingKeyFingerprint))
        checkpoints.value = checkpoints.value + (key(accountId, deviceId) to updated)
        return updated
    }

    /**
     * Whether the device **as the directory currently presents it** was compared and accepted by a person.
     *
     * Two things must agree for this to be true: the accepted checkpoint was verified, and the directory is not currently presenting something else. That is what makes
     * a replacement invalidate the old decision (P02-021) instead of hiding behind it — an outstanding review reads as *unverified*, which is the honest answer while
     * nobody has looked at the new key.
     */
    fun isVerified(accountId: String, deviceId: String): Boolean {
        val current = checkpoints.value[key(accountId, deviceId)] ?: return false
        val seen = lastSeen.value[key(accountId, deviceId)]
        if (seen != null && (seen.keyVersion != current.keyVersion || seen.signingKeyFingerprint != current.signingKeyFingerprint)) {
            return false
        }
        return current.approved[current.keyVersion] == current.signingKeyFingerprint
    }

    /**
     * Whether a directory identity conflicts with an accepted checkpoint or has not been approved
     * after the checkpoint was established. A device never seen by this installation is a first
     * contact, not an unexplained change; the caller may decide whether first contact is allowed by
     * its product policy without turning it into a false rotation alarm.
     */
    fun hasUnapprovedChange(incoming: DeviceKeyRecord): Boolean {
        val current = checkpoints.value[key(incoming.accountId, incoming.deviceId)] ?: return false
        if (
            current.keyVersion == incoming.keyVersion &&
            current.signingKeyFingerprint == incoming.signingKeyFingerprint
        ) {
            // First contact and an unchanged checkpoint are both allowed by the existing TOFU
            // policy. Only a changed credential needs an approval entry for its new version.
            return false
        }
        // A rollback is stale directory state even when that older fingerprint was once approved;
        // the caller must not encrypt against it while the accepted checkpoint is newer.
        if (incoming.keyVersion < current.keyVersion) return true
        return current.approved[incoming.keyVersion] != incoming.signingKeyFingerprint
    }

    internal companion object {
        /**
         * The one place that formats a device's identity for a map key.
         *
         * It is a companion function because it was *not* one for one commit: the repository built its own `":$deviceId"` string while the ledger used `"/"`, and the
         * mismatch made `load()` believe the ledger had never seen the device — so a stale store overwrote a newer checkpoint. The test caught it; the fix is not a
         * corrected second format but a single format.
         */
        fun key(accountId: String, deviceId: String): String = "$accountId/$deviceId"
    }
}
