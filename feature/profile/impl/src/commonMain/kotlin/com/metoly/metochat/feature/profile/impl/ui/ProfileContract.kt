package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.model.notification.PushPermission
import com.metoly.metochat.core.model.notification.PushPlatform
import kotlinx.serialization.Serializable

/**
 * @property nickname the handle including the "@" prefix, once the profile has loaded.
 * @property isSignOutConfirmationVisible logging out is confirmed first: it is easy to hit and
 * costs a new sign-in (and the offline cache) to undo.
 * @property notifications the notification settings of this account and this device (ADR 0013).
 */
@Immutable
@Serializable
internal data class ProfileUiState(
    val nickname: String? = null,
    val fullName: String? = null,
    val email: String? = null,
    val avatarUrl: String? = null,
    val isSigningOut: Boolean = false,
    val isSignOutConfirmationVisible: Boolean = false,
    val notifications: NotificationSettingsUiState = NotificationSettingsUiState(),
)

/**
 * The notification settings: what the **server** sends (the switches) and what this **device** may
 * show (the permission). A conversation can be silenced on top of the switches, from the chat itself.
 *
 * @property isPushSupported `false` on desktop (and in Android builds without a Firebase
 *   configuration): notifications then stay inside the app, which is what the switches still control.
 * @property platform which push channel this installation has, so the text can name it.
 * @property permission the permission the user gave on this device (or the platform state, `true`
 *   when there is no prompt to answer).
 * @property isSaving a switch is on its way to the server; the switches stay disabled until it lands,
 *   because a change is stored on the server and the screen only mirrors what it confirmed.
 */
@Immutable
@Serializable
internal data class NotificationSettingsUiState(
    val isPushSupported: Boolean = false,
    val platform: PushPlatform = PushPlatform.Desktop,
    val permission: PushPermission = PushPermission.NotDetermined,
    val messagesEnabled: Boolean = true,
    val groupsEnabled: Boolean = true,
    val friendRequestsEnabled: Boolean = true,
    val previewEnabled: Boolean = true,
    val isSaving: Boolean = false,
)

@Serializable
internal sealed interface ProfileAction {

    /** Asks for confirmation. */
    @Serializable
    data object SignOutClicked : ProfileAction

    @Serializable
    data object SignOutConfirmed : ProfileAction

    @Serializable
    data object SignOutDismissed : ProfileAction

    @Serializable
    data class MessagesToggled(val enabled: Boolean) : ProfileAction

    @Serializable
    data class GroupsToggled(val enabled: Boolean) : ProfileAction

    @Serializable
    data class FriendRequestsToggled(val enabled: Boolean) : ProfileAction

    @Serializable
    data class MessagePreviewToggled(val enabled: Boolean) : ProfileAction

    /** The user answered the system prompt (asked by the screen right before this). */
    @Serializable
    data class NotificationPermissionAnswered(val granted: Boolean) : ProfileAction
}

@Serializable
internal sealed interface ProfileEffect {

    @Serializable
    data object SignOutFailed : ProfileEffect

    /** A notification switch could not be stored (offline, expired session, refused device). */
    @Serializable
    data class NotificationSettingsFailed(val reason: NotificationFailureReason) : ProfileEffect

    /** Notifications were switched on, but the system still hides them. */
    @Serializable
    data object NotificationsHiddenBySystem : ProfileEffect
}

/** Why a notification setting did not change; the screen words it. */
@Serializable
internal enum class NotificationFailureReason {
    Network,
    SessionExpired,
    Device,
    Unknown,
}
