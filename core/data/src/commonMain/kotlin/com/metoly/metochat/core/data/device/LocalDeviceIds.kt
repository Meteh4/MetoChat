@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

/**
 * What a local device identifier is allowed to be (P02-002).
 *
 * The identifier says **this installation**, and nothing else. It is not an account identifier, not a key identifier, and never derived from either: ADR 0065 §3 puts the
 * device's cryptographic identity in the MLS leaf, and this value must stay unable to stand in for it. That is why the check below is a *format* check rather than a
 * convention — an identifier that is reused account-wide, or one whose bits came from hardware or from the account, is refused before it reaches the directory.
 *
 * The shipping format is a canonical lowercase UUID v4: 122 random bits, generated once per installation and stored in the device preferences, which is why a reinstall
 * presents itself as a **new device** (it is one: it has a new key, and the old key's history is not its history).
 *
 * **v4 specifically, not "a UUID".** A v1 UUID carries a timestamp and a MAC address; a v3/v5 UUID is a hash of a name, which is exactly the "derived from the account"
 * shape this identifier must never take. Accepting any UUID would let either into the directory under the same field, and the difference would be invisible afterwards.
 */
internal object LocalDeviceIds {

    private const val CANONICAL_LENGTH: Int = 36
    private val HYPHEN_POSITIONS: Set<Int> = setOf(8, 13, 18, 23)
    private const val VERSION_INDEX: Int = 14
    private const val VARIANT_INDEX: Int = 19

    /**
     * Whether [raw] may be used as a local device identifier.
     *
     * Case matters: an uppercase variant is a different string to every database and every map, so accepting it would create two identifiers for one installation and
     * that is a collision by any other name.
     */
    fun isWellFormed(raw: String): Boolean {
        if (raw.length != CANONICAL_LENGTH) return false
        if (raw.any { character -> character !in '0'..'9' && character !in 'a'..'f' && character != '-' }) return false
        if (raw.withIndex().any { (index, character) -> (index in HYPHEN_POSITIONS) != (character == '-') }) return false
        // RFC 4122 version 4 and the two fixed high bits of the variant octet (10xx).
        if (raw[VERSION_INDEX] != '4') return false
        return raw[VARIANT_INDEX] in setOf('8', '9', 'a', 'b')
    }

    /**
     * The identifier a directory row may be bound to.
     *
     * Two things are refused together because they fail the same way: a malformed identifier cannot be trusted to name one installation, and an identifier already bound
     * to another key names *a different installation that happens to share a string* — adopting it would mean two devices writing as one identity. Neither is repaired here;
     * a caller reports the refusal and the person decides (ADR 0065 §5).
     */
    fun bind(
        candidate: String,
        signingKeyFingerprint: String,
        existing: DeviceBinding?,
    ): DeviceIdBinding = when {
        !isWellFormed(candidate) -> DeviceIdBinding.Refused(DeviceIdRefusal.Malformed)
        existing == null -> DeviceIdBinding.Fresh(candidate)
        existing.deviceId != candidate -> DeviceIdBinding.Refused(DeviceIdRefusal.Malformed)
        existing.signingKeyFingerprint == signingKeyFingerprint -> DeviceIdBinding.Existing(existing)
        else -> DeviceIdBinding.Refused(DeviceIdRefusal.BoundToAnotherKey(existing.signingKeyFingerprint))
    }
}

/** A directory row: this identifier, bound to exactly one signing key. */
internal data class DeviceBinding(
    val deviceId: String,
    val signingKeyFingerprint: String,
)

/** What [LocalDeviceIds.bind] decided. */
internal sealed interface DeviceIdBinding {

    /** Nothing was registered under this identifier yet; the caller registers it as a **pending** device (P02-007). */
    data class Fresh(val deviceId: String) : DeviceIdBinding

    /** This installation is already registered under this identifier and the same key. */
    data class Existing(val binding: DeviceBinding) : DeviceIdBinding

    /** The identifier may not be used, and why. Never a reason to generate a new identity silently. */
    data class Refused(val reason: DeviceIdRefusal) : DeviceIdBinding
}

/** Why an identifier was refused. */
internal sealed interface DeviceIdRefusal {

    /** Not a canonical UUID v4: empty, truncated, uppercase, a v1/v3/v5, or something that is not an identifier at all. */
    data object Malformed : DeviceIdRefusal

    /**
     * The identifier is registered to a different signing key — a copied identifier, a restored container, or a collision. The local installation is a **different
     * device** and must be treated as one; reusing the row would let two keys speak as one device.
     */
    data class BoundToAnotherKey(val existingFingerprint: String) : DeviceIdRefusal
}
