@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.profile.impl.ui.devices

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import com.metoly.metochat.core.model.user.DevicePlatform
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
 * @property signedInAt when this exact login session began, for distinguishing older and newer
 *   installations with the same reported device name. It is not proof that a device was lost.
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
    val signedInAt: String? = null,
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
    val isRevokingOthers: Boolean = false,
    val isLoadErrorDismissed: Boolean = false,
) {
    val currentDevice: DeviceUi? get() = devices.firstOrNull { it.isCurrent }

    val otherDevices: List<DeviceUi> get() = devices.filterNot { it.isCurrent }

    val isBusy: Boolean get() = revokingDeviceId != null || isRevokingOthers
}

/** A lost-installation choice needs a fresh, completed session-list read, never a stale cache. */
internal fun DevicesUiState.canOfferRecoveryRevocation(): Boolean =
    !isBusy && !isLoading && !isRefreshing && loadError == null

/** The question must still refer to that exact, noncurrent session on a fresh list. */
internal fun DevicesUiState.canConfirmRecoveryRevocation(device: DeviceUi): Boolean =
    !device.isCurrent && device.signedInAt != null && canOfferRecoveryRevocation() && otherDevices.any {
        it.id == device.id && it.signedInAt == device.signedInAt
    }

/** The destructive question the screen asks before ending a session. */
@Immutable
@Serializable
internal sealed interface DeviceRevocationConfirmation {

    @Serializable
    data class One(val device: DeviceUi) : DeviceRevocationConfirmation

    @Serializable
    data class Others(val count: Int) : DeviceRevocationConfirmation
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
}
