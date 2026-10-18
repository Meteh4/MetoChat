@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme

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
    ProfilePreview(previewState(), darkTheme = true)
}

@Preview
@Composable
private fun ProfileLightPreview() {
    ProfilePreview(previewState(), darkTheme = false)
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
