@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.settings.ThemePreference

private fun previewState(state: ProfileUiState = ProfileUiState()) = state.copy(
    username = "metin_k",
    nickname = "@metin_k",
    fullName = "Metin Kaya",
    firstName = "Metin",
    lastName = "Kaya",
    bio = "Coffee first, code second. Samsun ☕",
    email = "metin@example.com",
)

@Composable
private fun ProfilePreview(state: ProfileUiState, darkTheme: Boolean) {
    MetoChatTheme(darkTheme = darkTheme) {
        ProfileScreen(
            state = state,
            toastState = rememberMetoToastState(),
            onAction = {},
            onRequestNotificationPermission = {},
            onOpenNotificationSettings = null,
            canPromptForNotifications = true,
            onOpenStorage = {},
        )
    }
}

@Preview
@Composable
private fun ProfileDarkPreview() {
    ProfilePreview(previewState(ProfileUiState(theme = ThemePreference.Dark)), darkTheme = true)
}

@Preview
@Composable
private fun ProfileLightPreview() {
    ProfilePreview(previewState(ProfileUiState(theme = ThemePreference.Light)), darkTheme = false)
}

/** A photo on its way up: the pencil is a progress ring until the server confirmed it. */
@Preview
@Composable
private fun ProfileAvatarUpdatingPreview() {
    ProfilePreview(previewState(ProfileUiState(isAvatarUpdating = true)), darkTheme = true)
}

/** An account from before profile editing: no bio yet, so the row invites one. */
@Preview
@Composable
private fun ProfileWithoutBioPreview() {
    ProfilePreview(previewState().copy(bio = null), darkTheme = false)
}

@Preview
@Composable
private fun ProfileThemeSheetLightPreview() {
    MetoChatTheme(darkTheme = false) {
        ProfileThemeSheetContent(
            theme = ThemePreference.System,
            onSelect = {},
            modifier = Modifier
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(MetoSpacing.lg),
        )
    }
}

@Preview
@Composable
private fun ProfileThemeSheetDarkPreview() {
    MetoChatTheme(darkTheme = true) {
        ProfileThemeSheetContent(
            theme = ThemePreference.Dark,
            onSelect = {},
            modifier = Modifier
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(MetoSpacing.lg),
        )
    }
}
