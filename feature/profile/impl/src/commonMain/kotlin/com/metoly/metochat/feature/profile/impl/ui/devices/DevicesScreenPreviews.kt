@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui.devices

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.model.user.DevicePlatform
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/** The list with a mix of platforms, one stale device and one row mid-sign-out. */
@Preview(name = "Devices — light")
@Composable
private fun DevicesContentLightPreview() {
    MetoChatTheme(darkTheme = false) {
        DevicesContent(
            state = previewState(),
            toastState = rememberMetoToastState(),
            onAction = {},
            onBack = {},
        )
    }
}

/** The same list in the dark theme. */
@Preview(name = "Devices — dark")
@Composable
private fun DevicesContentDarkPreview() {
    MetoChatTheme(darkTheme = true) {
        DevicesContent(
            state = previewState(),
            toastState = rememberMetoToastState(),
            onAction = {},
            onBack = {},
        )
    }
}

/** The one-question dialog the screen asks before ending a session. */
@Preview(name = "Devices — confirm — light")
@Composable
private fun DevicesConfirmLightPreview() {
    MetoChatTheme(darkTheme = false) {
        DevicesContent(
            state = previewState().copy(
                confirmation = DeviceRevocationConfirmation.One(previewState().otherDevices.first()),
            ),
            toastState = rememberMetoToastState(),
            onAction = {},
            onBack = {},
        )
    }
}

/** The same question in the dark theme. */
@Preview(name = "Devices — confirm — dark")
@Composable
private fun DevicesConfirmDarkPreview() {
    MetoChatTheme(darkTheme = true) {
        DevicesContent(
            state = previewState().copy(
                confirmation = DeviceRevocationConfirmation.One(previewState().otherDevices.first()),
            ),
            toastState = rememberMetoToastState(),
            onAction = {},
            onBack = {},
        )
    }
}

/** The list before the first answer arrives. */
@Preview(name = "Devices — loading — light")
@Composable
private fun DevicesLoadingLightPreview() {
    MetoChatTheme(darkTheme = false) {
        DevicesContent(
            state = DevicesUiState(isLoading = true),
            toastState = rememberMetoToastState(),
            onAction = {},
            onBack = {},
        )
    }
}

/** The list when it could not be loaded. */
@Preview(name = "Devices — error — dark")
@Composable
private fun DevicesErrorDarkPreview() {
    MetoChatTheme(darkTheme = true) {
        DevicesContent(
            state = DevicesUiState(loadError = DevicesLoadError.Network),
            toastState = rememberMetoToastState(),
            onAction = {},
            onBack = {},
        )
    }
}

/** The list when this installation is the only one signed in. */
@Preview(name = "Devices — only this device — light")
@Composable
private fun DevicesSingleDeviceLightPreview() {
    MetoChatTheme(darkTheme = false) {
        DevicesContent(
            state = DevicesUiState(devices = persistentListOf(previewCurrentDevice)),
            toastState = rememberMetoToastState(),
            onAction = {},
            onBack = {},
        )
    }
}

/** A failed refresh keeps the previous sessions visible and offers a retry. */
@Preview(name = "Devices — stale list — dark")
@Composable
private fun DevicesStaleListPreview() {
    MetoChatTheme(darkTheme = true) {
        DevicesContent(
            state = previewState().copy(isRefreshing = false, loadError = DevicesLoadError.Network),
            toastState = rememberMetoToastState(),
            onAction = {},
            onBack = {},
        )
    }
}

/** A pending revocation disables the other destructive actions. */
@Preview(name = "Devices — signing out — light")
@Composable
private fun DevicesRevokingPreview() {
    MetoChatTheme(darkTheme = false) {
        DevicesContent(
            state = previewState().copy(isRefreshing = false, revokingDeviceId = "laptop"),
            toastState = rememberMetoToastState(),
            onAction = {},
            onBack = {},
        )
    }
}

private fun previewState(): DevicesUiState = DevicesUiState(
    isRefreshing = true,
    devices = (listOf(previewCurrentDevice) + previewOtherDevices).toImmutableList(),
)

private val previewCurrentDevice = DeviceUi(
    id = "current",
    name = "Pixel 8",
    platform = DevicePlatform.ANDROID,
    osVersion = "16",
    appVersion = "1.4.0",
    activity = DeviceActivityUi.Now,
    isCurrent = true,
)

private val previewOtherDevices = persistentListOf(
    DeviceUi(
        id = "laptop",
        name = "MacBook Pro",
        platform = DevicePlatform.DESKTOP,
        osVersion = "14.6",
        appVersion = "1.4.0",
        activity = DeviceActivityUi.Weeks(2),
    ),
    DeviceUi(
        id = "phone",
        name = "iPhone 15",
        platform = DevicePlatform.IOS,
        osVersion = "18.1",
        appVersion = "1.3.2",
        activity = DeviceActivityUi.Yesterday,
    ),
    DeviceUi(
        id = "tablet",
        name = "iPad Air",
        platform = DevicePlatform.IOS,
        osVersion = "17.4",
        appVersion = "1.2.0",
        activity = DeviceActivityUi.Weeks(6),
        isStale = true,
    ),
)
