@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.profile.impl.ui.devices

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import com.metoly.metochat.core.model.user.DevicePlatform
import com.metoly.metochat.core.domain.device.DeviceRevokeOutcome
import com.metoly.metochat.core.domain.device.DeviceSecurityNotice
import com.metoly.metochat.core.domain.device.DeviceSecurityRow
import com.metoly.metochat.core.domain.device.MlsForkIncident
import com.metoly.metochat.core.domain.device.MlsCommitRecoverySummary
import com.metoly.metochat.core.domain.device.MlsForkRecoverySummary
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/**
 * One device on the Devices screen.
 *
 * @property name the name the installation reported, or `null` for a session that never did — the
 *   screen then shows a localized neutral label (`Res.string.profile_devices_name_unknown`).
 * @property platform the operating system family; `Unknown` until the device has reported in.
 * @property osVersion the raw version string ("16", "18.1", "Linux 6.8"); the screen names the
 *   platform around it, so this is never composed in the view model.
 * @property appVersion the MetoChat version the installation reported, if it sent one.
 * @property activity how long ago the device was last seen, symbolic so the row can say "2 hours
 *   ago" with the plural rules of the language.
 * @property isStale unseen for [com.metoly.metochat.core.model.user.DeviceSession.STALE_AFTER]:
 *   shown as inactive instead of pretending it is in use.
 */
@Immutable
@Serializable
internal data class DeviceUi(
    val id: String,
    val name: String? = null,
    val platform: DevicePlatform,
    val osVersion: String? = null,
    val appVersion: String? = null,
    val activity: DeviceActivityUi = DeviceActivityUi.Now,
    val isCurrent: Boolean = false,
    val isStale: Boolean = false,
)

/** When a device was last seen, without formatting it into a sentence yet. */
@Immutable
@Serializable
internal sealed interface DeviceActivityUi {

    // Nothing older than [com.metoly.metochat.core.model.user.DeviceSession.STALE_AFTER] is
    // described here: a session unseen for a month is not "five weeks ago", it is inactive, and
    // the row says so.


    @Serializable
    data object Now : DeviceActivityUi

    @Serializable
    data class Minutes(val value: Int) : DeviceActivityUi

    @Serializable
    data class Hours(val value: Int) : DeviceActivityUi

    @Serializable
    data object Yesterday : DeviceActivityUi

    @Serializable
    data class Days(val value: Int) : DeviceActivityUi

    @Serializable
    data class Weeks(val value: Int) : DeviceActivityUi
}

/**
 * The Devices screen: the current device, the others, and the confirmation the user is answering.
 *
 * @property isLoading no list has arrived yet and one is on its way.
 * @property isRefreshing a refresh runs while an older list is still on screen.
 * @property loadError the last refresh failed and there is nothing newer to show; the banner says
 *   so and offers the retry.
 * @property confirmation the destructive question on screen, `null` when none.
 * @property revokingDeviceId the device being signed out; its row answers with a spinner and the
 *   list cannot be asked for another sign-out until it ends.
 * @property securityActionDeviceId the device whose keys are being revoked. A separate field on purpose:
 *   signing a session out and retiring MLS keys are different writes with different answers, and sharing one
 *   "busy" id would let a session sign-out swallow a key revocation's spinner (and its refusal).
 * @property isLoadErrorDismissed the user put the refresh error away; the list stays on screen
 *   but no longer pretends to be current, so the row says it is not up to date.
 */
@Immutable
@Serializable
internal data class DevicesUiState(
    val devices: ImmutableList<DeviceUi> = persistentListOf(),
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val loadError: DevicesLoadError? = null,
    val confirmation: DeviceRevocationConfirmation? = null,
    val revokingDeviceId: String? = null,
    val securityActionDeviceId: String? = null,
    val isRevokingOthers: Boolean = false,
    val isLoadErrorDismissed: Boolean = false,
    val securityRows: ImmutableList<DeviceSecurityRow> = persistentListOf(),
    val securityNotices: ImmutableList<DeviceSecurityNotice> = persistentListOf(),
    val mlsForkIncidents: ImmutableList<MlsForkIncident>? = null,
    val securityLoadError: String? = null,
    val isSecurityLoading: Boolean = false,
    val isRequestingMlsSelfUpdate: Boolean = false,
    val isRecoveringMlsGroups: Boolean = false,
    val isRecoveringMlsFork: Boolean = false,
) {
    val currentDevice: DeviceUi? get() = devices.firstOrNull { it.isCurrent }

    val otherDevices: List<DeviceUi> get() = devices.filterNot { it.isCurrent }

    val isBusy: Boolean get() = revokingDeviceId != null || isRevokingOthers || securityActionDeviceId != null || isRequestingMlsSelfUpdate || isRecoveringMlsGroups || isRecoveringMlsFork
}

/** The destructive question the screen asks before ending a session. */
@Immutable
@Serializable
internal sealed interface DeviceRevocationConfirmation {

    @Serializable
    data class One(val device: DeviceUi) : DeviceRevocationConfirmation

    @Serializable
    data class Others(val count: Int) : DeviceRevocationConfirmation

    /**
     * The key-revocation question (P03-098). It is its own case rather than [One] because the two actions do
     * different things to different objects and their copy must differ: [One] ends a session, this one retires
     * a device's key material while explicitly not claiming the group eviction that P03-102 still owes.
     */
    @Serializable
    data class KeyPackage(val row: DeviceSecurityRow) : DeviceRevocationConfirmation

    /** Explicit confirmation before attempting any locally rejected ordered MLS Commit. */
    @Serializable
    data object MlsCommitRecovery : DeviceRevocationConfirmation

    /** The user confirmed ADR 0078 §2 fork recovery for exactly [conversationId] (P04-059). */
    @Serializable
    data class MlsForkRecovery(val conversationId: String) : DeviceRevocationConfirmation
}

/** Why the list could not be loaded; each one is worded on the screen. */
@Serializable
internal enum class DevicesLoadError {
    Network,
    SessionEnded,
    Unknown,
}

@Serializable
internal sealed interface DevicesAction {

    @Serializable
    data object Open : DevicesAction

    @Serializable
    data object RefreshClicked : DevicesAction

    /** Asks to sign [device] out; it cannot be the current one. */
    @Serializable
    data class SignOutClicked(val device: DeviceUi) : DevicesAction

    @Serializable
    data object SignOutOthersClicked : DevicesAction

    /** Confirms whichever question is open. */
    @Serializable
    data object ConfirmationAccepted : DevicesAction

    @Serializable
    data object ConfirmationDismissed : DevicesAction

    @Serializable
    data object LoadErrorDismissed : DevicesAction

    /** User reports suspected compromise and asks to rotate this installation's MLS leaf in joined groups. */
    @Serializable
    data object RequestImmediateMlsSelfUpdate : DevicesAction

    /** Opens a confirmation before scanning joined groups for a locally rejected Commit to supersede. */
    @Serializable
    data object RecoverRejectedMlsCommitsClicked : DevicesAction

    /** Opens the confirmation before running ADR 0078 §2 recovery for this conversation's group. */
    @Serializable
    data class RecoverMlsForkClicked(val conversationId: String) : DevicesAction

    @Serializable
    data class ApproveSecurityNotice(val notice: DeviceSecurityNotice) : DevicesAction

    /** Asks to retire [row]'s key material. Refused here for the current device and for an out-of-service row. */
    @Serializable
    data class RevokeDeviceClicked(val row: DeviceSecurityRow) : DevicesAction
}

/** What the screen says out loud once an action ended; the list itself follows the repository. */
@Serializable
internal sealed interface DevicesEffect {

    /** @property deviceName the name the installation reported; `null` when it never did. */
    @Serializable
    data class SignedOut(val deviceName: String?) : DevicesEffect

    @Serializable
    data class OthersSignedOut(val count: Int) : DevicesEffect

    @Serializable
    data object SignOutFailed : DevicesEffect

    /** The bulk sign-out failed; the wording differs from a single device (ADR 0038). */
    @Serializable
    data object OthersSignOutFailed : DevicesEffect

    /** This device was signed out elsewhere; the app returns to Auth. */
    @Serializable
    data object SessionEnded : DevicesEffect

    /**
     * Key distribution to that device stopped. The wording stops there on purpose — no "removed from the
     * group", "can no longer read", or "loses access": none of those is what the write did.
     */
    @Serializable
    data class KeyDistributionStopped(val deviceId: String) : DevicesEffect

    /**
     * The revoke did not produce a new revocation. [reason] is the server's answer, and the screen words it —
     * including [DeviceRevokeOutcome.Unavailable], which says "no answer", not "nothing happened".
     */
    @Serializable
    data class RevokeUnchanged(val deviceId: String, val reason: DeviceRevokeOutcome) : DevicesEffect

    /** Every joined group has a durable immediate marker; server/native acceptance may still be pending. */
    @Serializable
    data object MlsSelfUpdateQueued : DevicesEffect

    /** No immediate rotation marker could be durably recorded for the joined groups. */
    @Serializable
    data object MlsSelfUpdateQueueFailed : DevicesEffect

    /** The user-confirmed recovery scan's measured outcome; no server-side MLS validation is implied. */
    @Serializable
    data class MlsCommitRecoveryFinished(val summary: MlsCommitRecoverySummary) : DevicesEffect

    /** The user-confirmed fork recovery's measured outcome (P04-059); no server-side MLS validation is implied. */
    @Serializable
    data class MlsForkRecoveryFinished(val summary: MlsForkRecoverySummary) : DevicesEffect
}
