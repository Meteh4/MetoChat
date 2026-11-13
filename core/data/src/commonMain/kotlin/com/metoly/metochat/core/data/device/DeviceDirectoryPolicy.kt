@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

/**
 * Where a device stands in the account's directory (P02-006).
 *
 * The five states exist because "registered" and "may act" are different facts, and ADR 0065 §5 keeps them apart: **authentication never activates a device.** A session
 * proves who is signed in; only an owner-approved pairing or recovery decision turns a pending device into an active one.
 */
internal enum class DeviceLifecycle {

    /** Registered, key published, waiting for the owner's approval. **May not send** and is not a recipient. */
    PendingApproval,

    /** Approved. The only state that may send in the new protocol and the only state that enters a recipient set. */
    Active,

    /** Revoked by the owner or by a recovery decision. Its past messages stay readable; it may not send and is never a recipient. */
    Revoked,

    /** A device that was superseded by another one for the same installation (a reinstall). Distinguished from [Revoked] because the person did not lose a device. */
    Replaced,

    /**
     * A device that only ever existed under the pre-MLS protocol. It holds no leaf credential, so it is neither a recipient nor a sender here; keeping the state means
     * "we know about it and it is not part of this protocol" rather than "we forgot it".
     */
    LegacyOnly,
}

/** One directory row, as the client believes it. */
internal data class DeviceDirectoryEntry(
    val binding: DeviceBinding,
    val lifecycle: DeviceLifecycle,
    /**
     * Which generation of this device's leaf key the row describes (P02-014). A rotated key is a new version of the same device, so it is part of the row rather than
     * of the binding: the binding names the key, the version orders the keys.
     */
    val version: Int = 1,
    /** Protocol suite is part of the signed credential identity; a comparison must not erase a downgrade boundary. */
    val ciphersuite: String = DeviceBindingFormat.SUPPORTED_CIPHERSUITES.single(),
)

/** What this installation may do, given its own row. */
internal sealed interface DeviceStanding {

    /** This device may send and may be a recipient: an active row whose key is ours. */
    data object Active : DeviceStanding

    /** Registered but not approved: receive-only, and only after the owner approves (P02-007). */
    data object AwaitingApproval : DeviceStanding

    /** Not usable for the new protocol, and why. */
    data class Blocked(val reason: Reason) : DeviceStanding

    enum class Reason { Revoked, Replaced, LegacyOnly, NotRegistered }
}

/**
 * The rule that turns directory rows into a recipient set and a local standing (P02-006, P02-007).
 *
 * The two questions are answered together on purpose: a policy that says who may receive but not who may send would let a pending device into groups it cannot honestly
 * participate in.
 */
internal object DeviceDirectoryPolicy {

    /**
     * The devices that may receive a new-protocol message: **active only**, and only the row whose key is the one the caller holds.
     *
     * Pending, revoked, replaced and legacy-only devices are dropped rather than downgraded. An empty answer is a legitimate outcome — it means there is nobody to send to
     * yet — and must not be read as "send to whoever is left".
     */
    fun recipientSet(entries: List<DeviceDirectoryEntry>): List<DeviceDirectoryEntry> =
        entries.filter { entry -> entry.lifecycle == DeviceLifecycle.Active }

    /** What this installation may do, given its own row (`null` when the directory has no row for it yet). */
    fun standing(own: DeviceDirectoryEntry?): DeviceStanding = when (own?.lifecycle) {
        DeviceLifecycle.Active -> DeviceStanding.Active
        DeviceLifecycle.PendingApproval -> DeviceStanding.AwaitingApproval
        DeviceLifecycle.Revoked -> DeviceStanding.Blocked(DeviceStanding.Reason.Revoked)
        DeviceLifecycle.Replaced -> DeviceStanding.Blocked(DeviceStanding.Reason.Replaced)
        DeviceLifecycle.LegacyOnly -> DeviceStanding.Blocked(DeviceStanding.Reason.LegacyOnly)
        null -> DeviceStanding.Blocked(DeviceStanding.Reason.NotRegistered)
    }

    /** Whether a device in [lifecycle] may send new-protocol messages. Only [DeviceLifecycle.Active] may. */
    fun maySend(lifecycle: DeviceLifecycle): Boolean = lifecycle == DeviceLifecycle.Active
}
