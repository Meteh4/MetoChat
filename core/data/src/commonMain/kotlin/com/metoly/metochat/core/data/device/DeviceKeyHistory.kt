@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

/** One device's public key material, as the directory reports it. */
internal data class DeviceKeyRecord(
    val accountId: String,
    val deviceId: String,
    val keyVersion: Int,
    val signingKeyFingerprint: String,
)

/**
 * What this installation last accepted for one device (P02-016).
 *
 * [approved] is the owner's answer per version — a fingerprint a person actually compared — and it is kept per version on purpose: a replacement invalidates the
 * previous verification instead of inheriting it (P02-021).
 */
internal data class KeyHistoryCheckpoint(
    val accountId: String,
    val deviceId: String,
    val keyVersion: Int,
    val signingKeyFingerprint: String,
    val approved: Map<Int, String> = emptyMap(),
)

/**
 * The four classes of a directory answer (P02-017), and **why there are four rather than "changed" and "not changed"**.
 *
 * - *First seen* is trust-on-first-use: a decision that has not been made yet.
 * - *Approved* is a change somebody compared and accepted.
 * - *Unexplained* is a change nobody has looked at: the case that must not become a silent switch.
 * - *Rollback* is the directory answering with something **older** than what was already accepted, which no legitimate update does.
 *
 * Each carries a different security outcome ([SecurityOutcome]) so no two of them are handled by the same code path by accident. None of them says anything about the
 * *relationship* between the accounts involved: a classification is a fact about key material, and it is never rendered in terms of who the person talks to.
 */
internal sealed interface KeyChangeClass {

    /** Nothing was known for this device before. The pin is trust-on-first-use and must be displayed as such. */
    data object FirstSeen : KeyChangeClass

    /** Same version, same fingerprint: the ordinary case, and the only one that needs no attention. */
    data object Unchanged : KeyChangeClass

    /** A higher version whose fingerprint the owner already compared and accepted. */
    data object Approved : KeyChangeClass

    /** A fingerprint nobody approved: a new version, or a substitution at the same one. */
    data class Unexplained(val previousVersion: Int, val previousFingerprint: String) : KeyChangeClass

    /**
     * The directory answered with a version lower than the accepted one. This is not an update path with a bug; it is history moving backwards, and it is treated as
     * an attack until somebody proves otherwise.
     */
    data class Rollback(val acceptedVersion: Int, val answeredVersion: Int) : KeyChangeClass
}

/** What the app may do next, given a classification. */
internal enum class SecurityOutcome {

    /** Trust-on-first-use: sending continues, and the identity is shown as **unverified**, never as authenticated. */
    PinFirstContact,

    /** Nothing changed. */
    Continue,

    /** A change the owner already approved. */
    AcceptApproved,

    /** Sensitive sends stop until a person reviews the change (P02-018). Reading history continues. */
    RequireReview,

    /** History moved backwards: the same block as [RequireReview], reported as what it is. */
    Alarm,
}

/** The classification, and the outcome it implies. */
internal object KeyHistoryPolicy {

    fun classify(checkpoint: KeyHistoryCheckpoint?, incoming: DeviceKeyRecord): KeyChangeClass {
        if (checkpoint == null) return KeyChangeClass.FirstSeen
        if (incoming.keyVersion < checkpoint.keyVersion) {
            return KeyChangeClass.Rollback(acceptedVersion = checkpoint.keyVersion, answeredVersion = incoming.keyVersion)
        }
        if (incoming.keyVersion == checkpoint.keyVersion) {
            return if (incoming.signingKeyFingerprint == checkpoint.signingKeyFingerprint) {
                KeyChangeClass.Unchanged
            } else {
                // Same version, different key: not a rotation, a substitution.
                KeyChangeClass.Unexplained(previousVersion = checkpoint.keyVersion, previousFingerprint = checkpoint.signingKeyFingerprint)
            }
        }
        val approvedForThisVersion = checkpoint.approved[incoming.keyVersion]
        return if (approvedForThisVersion == incoming.signingKeyFingerprint) {
            KeyChangeClass.Approved
        } else {
            KeyChangeClass.Unexplained(previousVersion = checkpoint.keyVersion, previousFingerprint = checkpoint.signingKeyFingerprint)
        }
    }

    fun outcome(classification: KeyChangeClass): SecurityOutcome = when (classification) {
        KeyChangeClass.FirstSeen -> SecurityOutcome.PinFirstContact
        KeyChangeClass.Unchanged -> SecurityOutcome.Continue
        KeyChangeClass.Approved -> SecurityOutcome.AcceptApproved
        is KeyChangeClass.Unexplained -> SecurityOutcome.RequireReview
        is KeyChangeClass.Rollback -> SecurityOutcome.Alarm
    }
}

/**
 * What stops when an identity change has not been reviewed (P02-018).
 *
 * The gate is deliberately narrow: it stops **sensitive sends** — the operations that put new content under a key the person has not accepted — and leaves reading
 * alone, because blocking history on a key event would punish the person for somebody else's change. The acceptance is that the person is never *silently switched*:
 * the switch itself is what the gate refuses, not the app.
 */
internal object SensitiveSendGate {

    fun maySendSensitive(outcome: SecurityOutcome): Boolean = when (outcome) {
        SecurityOutcome.PinFirstContact,
        SecurityOutcome.Continue,
        SecurityOutcome.AcceptApproved,
        -> true
        SecurityOutcome.RequireReview,
        SecurityOutcome.Alarm,
        -> false
    }
}
