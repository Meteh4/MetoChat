package com.metoly.metochat.feature.profile.impl.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.auth.usecase.ObserveAuthStateUseCase
import com.metoly.metochat.core.domain.auth.usecase.SignOutUseCase
import com.metoly.metochat.core.domain.notification.usecase.ObserveNotificationPreferencesUseCase
import com.metoly.metochat.core.domain.notification.usecase.ObservePushChannelUseCase
import com.metoly.metochat.core.domain.notification.usecase.ObservePushPermissionUseCase
import com.metoly.metochat.core.domain.notification.usecase.SyncPushRegistrationUseCase
import com.metoly.metochat.core.domain.notification.usecase.UpdateNotificationPreferencesUseCase
import com.metoly.metochat.core.domain.user.usecase.ObserveCurrentUserProfileUseCase
import com.metoly.metochat.core.model.auth.AuthState
import com.metoly.metochat.core.model.notification.NotificationError
import com.metoly.metochat.core.model.notification.NotificationPreferences
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * The signed-in user's own profile and the notification settings of this account and device
 * (ADR 0013).
 *
 * The switches are the server's: the screen shows what the server confirmed, and a change is only
 * reflected once it was stored. While it is on its way the tapped value is shown (and the switches
 * are disabled), so the screen never looks broken; a refusal simply brings the stored value back
 * and reports the reason.
 */
internal class ProfileViewModel(
    observeAuthState: ObserveAuthStateUseCase,
    observeCurrentUserProfile: ObserveCurrentUserProfileUseCase,
    observeNotificationPreferences: ObserveNotificationPreferencesUseCase,
    private val updateNotificationPreferences: UpdateNotificationPreferencesUseCase,
    observePushPermission: ObservePushPermissionUseCase,
    observePushChannel: ObservePushChannelUseCase,
    private val syncPushRegistration: SyncPushRegistrationUseCase,
    private val signOut: SignOutUseCase,
) : ViewModel() {

    private val _effects = Channel<ProfileEffect>(Channel.BUFFERED)
    val effects: Flow<ProfileEffect> = _effects.receiveAsFlow()

    private val isSigningOut = MutableStateFlow(false)
    private val isSignOutConfirmationVisible = MutableStateFlow(false)
    private val isSavingNotifications = MutableStateFlow(false)

    /** The values the server confirmed; replaced by the tapped one while a change is in flight. */
    private val storedPreferences = MutableStateFlow(NotificationPreferences.Default)
    private val pendingPreferences = MutableStateFlow<NotificationPreferences?>(null)

    private val notifications = combine(
        combine(storedPreferences, pendingPreferences) { stored, pending -> pending ?: stored },
        observePushPermission(),
        isSavingNotifications,
    ) { preferences, permission, isSaving ->
        NotificationSettingsUiState(
            isPushSupported = observePushChannel.isSupported,
            platform = observePushChannel.platform,
            permission = permission,
            messagesEnabled = preferences.messagesEnabled,
            groupsEnabled = preferences.groupsEnabled,
            friendRequestsEnabled = preferences.friendRequestsEnabled,
            previewEnabled = preferences.previewEnabled,
            isSaving = isSaving,
        )
    }

    val state: StateFlow<ProfileUiState> =
        combine(
            observeAuthState(),
            observeCurrentUserProfile(),
            isSigningOut,
            isSignOutConfirmationVisible,
            notifications,
        ) { authState, profile, signingOut, confirmingSignOut, notificationSettings ->
            val user = (authState as? AuthState.SignedIn)?.user
            ProfileUiState(
                nickname = profile?.username?.let { "@$it" },
                fullName = profile?.displayName ?: user?.displayName,
                email = user?.email,
                avatarUrl = profile?.avatarUrl ?: user?.avatarUrl,
                isSigningOut = signingOut,
                isSignOutConfirmationVisible = confirmingSignOut,
                notifications = notificationSettings,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), ProfileUiState())

    init {
        viewModelScope.launch {
            observeNotificationPreferences().collect { result ->
                if (result is AppResult.Success) storedPreferences.value = result.data
            }
        }
    }

    fun onAction(action: ProfileAction) {
        when (action) {
            ProfileAction.SignOutClicked -> if (!isSigningOut.value) isSignOutConfirmationVisible.value = true
            ProfileAction.SignOutConfirmed -> {
                isSignOutConfirmationVisible.value = false
                signOutUser()
            }
            ProfileAction.SignOutDismissed -> isSignOutConfirmationVisible.value = false
            is ProfileAction.MessagesToggled -> save(current().copy(messagesEnabled = action.enabled))
            is ProfileAction.GroupsToggled -> save(current().copy(groupsEnabled = action.enabled))
            is ProfileAction.FriendRequestsToggled -> save(current().copy(friendRequestsEnabled = action.enabled))
            is ProfileAction.MessagePreviewToggled -> save(current().copy(previewEnabled = action.enabled))
            is ProfileAction.NotificationPermissionAnswered -> onPermissionAnswered(action.granted)
        }
    }

    /** The settings as they are on screen (the tapped value wins while a change is in flight). */
    private fun current(): NotificationPreferences = pendingPreferences.value ?: storedPreferences.value

    private fun save(preferences: NotificationPreferences) {
        if (isSavingNotifications.value) return
        isSavingNotifications.value = true
        pendingPreferences.value = preferences
        viewModelScope.launch {
            val result = updateNotificationPreferences(preferences)
            // The repository mirrors what the server stored (the flow above), so dropping the pending
            // value is all it takes: stored and shown agree again, changed or not.
            pendingPreferences.value = null
            isSavingNotifications.value = false
            if (result is AppResult.Failure) {
                _effects.send(ProfileEffect.NotificationSettingsFailed(result.error.toReason()))
            }
        }
    }

    /**
     * The user answered the system prompt. The registration is brought in line with the answer: a
     * grant registers this device, a denial removes it (the server must not keep pushing to a device
     * that hides the notifications).
     */
    private fun onPermissionAnswered(granted: Boolean) {
        if (!granted) _effects.trySend(ProfileEffect.NotificationsHiddenBySystem)
        viewModelScope.launch {
            if (syncPushRegistration() is AppResult.Failure) {
                _effects.send(ProfileEffect.NotificationSettingsFailed(NotificationFailureReason.Unknown))
            }
        }
    }

    private fun signOutUser() {
        if (isSigningOut.value) return
        isSigningOut.value = true
        viewModelScope.launch {
            // On success the app root switches to the auth graph and this screen is disposed.
            if (signOut() is AppResult.Failure) {
                isSigningOut.value = false
                _effects.send(ProfileEffect.SignOutFailed)
            }
        }
    }

    private fun NotificationError.toReason(): NotificationFailureReason = when (this) {
        NotificationError.Network -> NotificationFailureReason.Network
        NotificationError.SessionExpired -> NotificationFailureReason.SessionExpired
        NotificationError.InvalidDevice -> NotificationFailureReason.Device
        NotificationError.Unknown -> NotificationFailureReason.Unknown
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
