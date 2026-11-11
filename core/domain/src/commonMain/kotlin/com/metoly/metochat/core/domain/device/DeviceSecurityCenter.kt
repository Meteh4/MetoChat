@file:Suppress("SpellCheckingInspection")

package com.metoly.metochat.core.domain.device

/**
 * The account's devices as a person should see them (P02-019, P02-022, P02-023).
 *
 * The three roadmap items share one screen, so they share one snapshot: a list of devices with the state and the wording that belongs to each, and the key changes that
 * are waiting for a decision. Keeping them together is what stops the list saying "active" while the notice says "unreviewed" about the same key.
 */
@kotlinx.serialization.Serializable
public data class DeviceSecurityRow(
    public val deviceId: String,
    /** The device this app is running on. A list that cannot say which row is yours has not answered the first question a person asks. */
    public val isCurrentDevice: Boolean,
    public val keyVersion: Int,
    public val signingKeyFingerprint: String,
    /** Stable resource key for the assurance label; only one of the possible values is a verification. */
    public val assuranceLabelKey: String,
    /** Whether new sensitive content may be sent **to this device** right now. */
    public val maySendSensitive: Boolean,
    /** Whether this device is an approved recipient at all (`active`); a revoked row is listed but cannot receive. */
    public val canReceive: Boolean,
    /** The directory state as the server names it, for a row that wants to be literal. */
    public val lifecycleLabel: String,
    public val isVerified: Boolean,
) {
    /** Short form for a narrow row: the tail of the identifier, never enough to be mistaken for another device. */
    public val shortId: String get() = deviceId.takeLast(8)
}

/** A key change nobody has reviewed yet, with exactly the fingerprint the person is being asked about. */
@kotlinx.serialization.Serializable
public data class DeviceSecurityNotice(
    public val deviceId: String,
    public val keyVersion: Int,
    public val signingKeyFingerprint: String,
    /** A rollback is reported as an alarm, not offered as something to approve. */
    public val isAlarm: Boolean,
)

/**
 * @property failureMessage the last read failed and the rows are stale; `null` when the snapshot is fresh.
 */
@kotlinx.serialization.Serializable
public data class DeviceSecuritySnapshot(
    public val rows: List<DeviceSecurityRow>,
    public val notices: List<DeviceSecurityNotice>,
    public val failureMessage: String? = null,
)

/**
 * The surface behind the security screen.
 *
 * `approve` names the **version and fingerprint that were displayed**, not merely the device: approving "the device" while the directory has moved on is exactly how a
 * review becomes a formality. A `false` return means the decision did not match what was shown, and the caller must re-read before asking again. There is intentionally
 * no dismiss/refuse operation here: removing a local notice is not the same as revoking a server-side device.
 */
public interface DeviceSecurityCenter {

    public suspend fun load(): DeviceSecuritySnapshot

    public suspend fun approve(deviceId: String, keyVersion: Int, signingKeyFingerprint: String): Boolean

}
