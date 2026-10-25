@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import org.koin.compose.viewmodel.koinViewModel
import com.metoly.metochat.core.model.presence.PresenceVisibility
import com.metoly.metochat.core.model.settings.ThemePreference
import com.metoly.metochat.core.model.user.DataExportDeliveryMethod
import com.metoly.metochat.core.model.user.DataExportJob
import com.metoly.metochat.core.model.user.DataExportStatus
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.feature.profile.impl.ui.blocked.BlockedUsersViewModel
import kotlin.time.Instant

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
            onOpenDevices = {},
            retentionViewModel = koinViewModel<RetentionViewModel>(),
            blockedUsersViewModel = koinViewModel<BlockedUsersViewModel>(),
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

@Preview
@Composable
private fun ProfilePresencePrivacySheetLightPreview() {
    MetoChatTheme(darkTheme = false) {
        ProfilePresencePrivacySheetContent(
            visibility = PresenceVisibility.EVERYONE,
            onSelect = {},
            modifier = Modifier
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(MetoSpacing.lg),
        )
    }
}

@Preview
@Composable
private fun ProfilePresencePrivacySheetDarkPreview() {
    MetoChatTheme(darkTheme = true) {
        ProfilePresencePrivacySheetContent(
            visibility = PresenceVisibility.FRIENDS,
            onSelect = {},
            modifier = Modifier
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(MetoSpacing.lg),
        )
    }
}

@Preview
@Composable
private fun ProfileDeleteAccountSheetLightPreview() {
    MetoChatTheme(darkTheme = false) {
        ProfileDeleteAccountSheetContent(
            sheet = ProfileSheet.DeleteAccount(resendSecondsRemaining = 45),
            accountEmail = "metin@example.com",
            emailState = rememberTextFieldState("metin@example.com"),
            codeState = rememberTextFieldState("123456"),
            canSubmit = true,
            canResend = false,
            onResend = {},
            onSubmit = {},
            modifier = Modifier
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(MetoSpacing.lg),
        )
    }
}

@Preview
@Composable
private fun ProfileDeleteAccountSheetDarkPreview() {
    MetoChatTheme(darkTheme = true) {
        ProfileDeleteAccountSheetContent(
            sheet = ProfileSheet.DeleteAccount(
                emailError = DeleteAccountEmailError.Mismatch,
                codeError = DeleteAccountCodeError.InvalidOrExpired,
            ),
            accountEmail = "metin@example.com",
            emailState = rememberTextFieldState("other@example.com"),
            codeState = rememberTextFieldState("000000"),
            canSubmit = true,
            canResend = true,
            onResend = {},
            onSubmit = {},
            modifier = Modifier
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(MetoSpacing.lg),
        )
    }
}

@Preview
@Composable
private fun ProfileDataExportSheetReadyPreview() {
    MetoChatTheme(darkTheme = false) {
        ProfileDataExportSheetContent(
            sheet = ProfileSheet.DataExport(deliveryMethod = DataExportDeliveryMethod.IN_APP),
            latestJob = DataExportJob(
                id = "job-1",
                userId = UserId("user-1"),
                deliveryMethod = DataExportDeliveryMethod.IN_APP,
                status = DataExportStatus.READY,
                storagePath = "user-1/job-1/metochat-export-2026-10-21.zip",
                fileName = "metochat-export-2026-10-21.zip",
                sizeBytes = 1_482_240L,
                requestedAt = Instant.parse("2026-10-21T10:00:00Z"),
                completedAt = Instant.parse("2026-10-21T10:00:12Z"),
                expiresAt = Instant.parse("2026-10-22T10:00:12Z"),
                nextAllowedRequestAt = Instant.parse("2026-10-22T10:00:00Z"),
            ),
            onAction = {},
            modifier = Modifier
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(MetoSpacing.lg),
        )
    }
}

@Preview
@Composable
private fun ProfileDataExportSheetProcessingDarkPreview() {
    MetoChatTheme(darkTheme = true) {
        ProfileDataExportSheetContent(
            sheet = ProfileSheet.DataExport(deliveryMethod = DataExportDeliveryMethod.EMAIL),
            latestJob = DataExportJob(
                id = "job-2",
                userId = UserId("user-1"),
                deliveryMethod = DataExportDeliveryMethod.EMAIL,
                status = DataExportStatus.PROCESSING,
                requestedAt = Instant.parse("2026-10-21T11:30:00Z"),
                nextAllowedRequestAt = Instant.parse("2026-10-22T11:30:00Z"),
            ),
            onAction = {},
            modifier = Modifier
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(MetoSpacing.lg),
        )
    }
}


