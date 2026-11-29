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
    /**
     * Whether the person may ask for this row to be retired (P03-098). Deliberately narrower than "exists":
     * the current device is excluded because revoking the keys of the installation you are typing on is a
     * logout decision, not a device-list one, and a row already out of service has nothing left to retire.
     */
    public val canBeRevoked: Boolean = false,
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
    /** Persisted local observations; an incident is suspicion, never a server-side or cross-device verdict. */
    public val mlsForkIncidents: List<MlsForkIncident>? = null,
)

/**
 * The surface behind the security screen.
 *
 * `approve` names the **version and fingerprint that were displayed**, not merely the device: approving "the device" while the directory has moved on is exactly how a
 * review becomes a formality. A `false` return means the decision did not match what was shown, and the caller must re-read before asking again. There is intentionally
 * no dismiss/refuse operation here: removing a local notice is not the same as revoking a server-side device.
 * [revoke] is that separate, account-level write, and it is the only one.
 */
public interface DeviceSecurityCenter {

    public suspend fun load(): DeviceSecuritySnapshot

    /**
     * Explicit user response to suspected compromise: request an immediate self-update for every locally
     * joined MLS group. `true` means the request markers were durably queued, not that each server receipt
     * and native flush has already succeeded; refused rotations retry on foreground. `false` means at least
     * one group could not be queued, and some other groups may already be queued or accepted. This does not
     * evict another device or establish post-compromise security.
     */
    public suspend fun requestImmediateMlsSelfUpdateForJoinedGroups(): Boolean = false

    /**
     * Explicit, separately confirmed recovery action. It may supersede only an ordered Commit that
     * this device's local OpenMLS state rejects; no server-side cryptographic validity is implied.
     */
    public suspend fun recoverRejectedMlsCommitsForJoinedGroups(): MlsCommitRecoverySummary =
        MlsCommitRecoverySummary(available = false, refused = 1)

    /**
     * Explicit, separately confirmed ADR 0078 §2 fork recovery for one conversation (P04-059).
     * Unavailable by default; the wired implementation reserves the durable attempt before any
     * staging, so a crash or retry can never exceed the attempt bound.
     */
    public suspend fun recoverMlsFork(conversationId: String): MlsForkRecoverySummary =
        MlsForkRecoverySummary()

    public suspend fun approve(deviceId: String, keyVersion: Int, signingKeyFingerprint: String): Boolean

    /**
     * Retires [deviceId]'s row at [keyVersion] — the account-level write behind P03-098's first clause.
     *
     * Like [approve], it names the **version that was displayed**: `revoke_mls_device` matches on
     * `(device_id, key_version)` and answers `EE022` when nothing in service matches, so a list that raced
     * ahead of a rotation cannot silently revoke a key version the person never saw.
     *
     * The return type carries no "already revoked" case, and that is not an oversight. `EE022` means only
     * "no `pending_approval`/`active` row matched", which covers an already-retired device, a superseded key
     * version, and a row this session has no claim on. Choosing between those from an error code would be a
     * guess dressed as a fact; the caller re-reads the directory and words the fresh row instead.
     */
    public suspend fun revoke(deviceId: String, keyVersion: Int): DeviceRevokeOutcome
}

/**
 * What a revoke request established — nothing more.
 *
 * [Retired] is the only case that claims a server-side change, and the screen pairs it with a re-read rather
 * than a promise: what the revocation does *not* do (remove the leaf from MLS groups) is tracked as P03-102,
 * and no label on this screen may describe it as done.
 */
@kotlinx.serialization.Serializable
public enum class DeviceRevokeOutcome {

    /** The directory row is now `revoked`; the append-only history recorded the transition. */
    Retired,

    /** `EE022`: no row in `pending_approval`/`active` matched that device and key version. Nothing was claimed. */
    NotEligible,

    /** `EE401`: no session. */
    NotAuthenticated,

    /**
     * No answer, or an answer this client cannot classify. The write may or may not have landed — which is
     * precisely why this is not reported as a failure to change anything.
     */
    Unavailable,
}
