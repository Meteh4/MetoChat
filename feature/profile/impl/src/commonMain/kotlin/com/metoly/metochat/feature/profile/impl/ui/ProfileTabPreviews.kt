@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.message.repository.BackupState

private val SampleProfile = ProfileUiState(
    userId = "preview-user",
    nickname = "@metin_k",
    fullName = "Metin Kaya",
    email = "metin@example.com",
    bio = "Coffee first, code second.",
    devices = ProfileDevicesUi(signedInDeviceCount = 2),
)

@Preview
@Composable
private fun ProfileTabLightPreview() {
    ProfileTabPreview(SampleProfile, darkTheme = false)
}

@Preview
@Composable
private fun ProfileTabDarkPreview() {
    ProfileTabPreview(SampleProfile, darkTheme = true)
}

@Preview
@Composable
private fun ProfileTabMissingDetailsPreview() {
    ProfileTabPreview(ProfileUiState(nickname = "@metin_k", isAvatarUpdating = true), darkTheme = true)
}

@Preview
@Composable
private fun ProfileTabLongNamePreview() {
    ProfileTabPreview(
        SampleProfile.copy(fullName = "Alexandria Catherine Montgomery-Wellington", email = "alexandria.long.name@example.com"),
        darkTheme = false,
    )
}

/** Renders the content without Koin or a network-backed view model. */
@Composable
private fun ProfileTabPreview(state: ProfileUiState, darkTheme: Boolean) {
    MetoChatTheme(darkTheme = darkTheme) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(MetoSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.xl),
        ) {
            ProfileHeader(state = state, onAction = {})
            ProfileSettingsGroup(
                state = state,
                onAction = {},
                onOpenStorage = {},
                onOpenDevices = {},
                onOpenRetention = {},
                backupState = BackupState.HasBackup,
            )
        }
    }
}
