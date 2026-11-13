@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

/** How a device came to be approved. Both are owner decisions; neither is a consequence of being signed in. */
internal enum class ApprovalSource {
    /** Owner-approved pairing (P08). */
    Pairing,

    /** The recorded recovery path (ADR 0079). */
    Recovery,
}

/**
 * The decision that activates a device, bound to **the exact device and key being approved** (P02-008).
 *
 * This exists so that the approval cannot drift from what it approved. A device id alone would let an approval for one key activate another (the id is not a key), and a
 * key alone would let an approval follow a key to a second installation. Both are carried, and both are checked.
 */
internal data class DeviceApproval(
    val deviceId: String,
    val signingKeyFingerprint: String,
    val source: ApprovalSource,
)

/** What [DeviceActivation.approve] did. */
internal sealed interface ActivationOutcome {

    /** The row is now [DeviceLifecycle.Active], with the binding it was pending under. */
    data class Activated(val entry: DeviceDirectoryEntry) : ActivationOutcome

    /** It was already active and the approval names the same device and key: nothing to do, nothing to undo. */
    data object AlreadyApproved : ActivationOutcome

    data class Refused(val reason: ActivationRefusal) : ActivationOutcome
}

/** Why an approval did not activate anything. */
internal sealed interface ActivationRefusal {

    /** Only a pending device can be activated. Revoked and replaced devices need a new registration, not an approval (ADR 0065 §5). */
    data object NotPending : ActivationRefusal

    /** The approval names another installation. */
    data object NotThisDevice : ActivationRefusal

    /** The approval names another key for this installation — a rotated or replaced leaf, which is a new decision. */
    data object NotThisKey : ActivationRefusal
}

/**
 * The activation transition, and nothing else (P02-008).
 *
 * It deliberately cannot be reached from authentication: the caller must already have an owner approval in hand. Revoking, replacing and re-registering are different
 * transitions with different consequences (a reinstall did not lose the person a device), so activating a non-pending row is a refusal rather than a shortcut.
 */
internal object DeviceActivation {

    fun approve(current: DeviceDirectoryEntry, approval: DeviceApproval): ActivationOutcome {
        if (approval.deviceId != current.binding.deviceId) return ActivationOutcome.Refused(ActivationRefusal.NotThisDevice)
        if (approval.signingKeyFingerprint != current.binding.signingKeyFingerprint) {
            return ActivationOutcome.Refused(ActivationRefusal.NotThisKey)
        }
        return when (current.lifecycle) {
            DeviceLifecycle.PendingApproval -> ActivationOutcome.Activated(current.copy(lifecycle = DeviceLifecycle.Active))
            DeviceLifecycle.Active -> ActivationOutcome.AlreadyApproved
            DeviceLifecycle.Revoked,
            DeviceLifecycle.Replaced,
            DeviceLifecycle.LegacyOnly,
            -> ActivationOutcome.Refused(ActivationRefusal.NotPending)
        }
    }
}
