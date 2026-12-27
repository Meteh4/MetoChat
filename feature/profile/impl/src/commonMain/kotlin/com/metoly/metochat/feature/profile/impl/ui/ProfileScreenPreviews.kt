@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.friend.repository.BlockedUsersRepository
import com.metoly.metochat.core.domain.friend.usecase.LoadBlockedUsersPageUseCase
import com.metoly.metochat.core.domain.friend.usecase.SetBlockedUserUseCase
import com.metoly.metochat.core.model.friend.BlockedUser
import com.metoly.metochat.core.model.notification.PushPermission
import com.metoly.metochat.core.model.notification.PushPlatform
import com.metoly.metochat.core.model.presence.PresenceVisibility
import com.metoly.metochat.core.model.settings.ThemePreference
import com.metoly.metochat.core.model.user.DataExportDeliveryMethod
import com.metoly.metochat.core.model.user.DataExportJob
import com.metoly.metochat.core.model.user.DataExportStatus
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.feature.profile.impl.ui.blocked.BlockedUsersViewModel
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

private object PreviewBlockedUsersRepository : BlockedUsersRepository {
    override suspend fun loadPage(after: BlockedUser?, limit: Int) = AppResult.Success(emptyList<BlockedUser>())

    override suspend fun setBlocked(userId: UserId, blocked: Boolean) = AppResult.Success(Unit)
}

private val ReadmeProfile = ProfileUiState(
    userId = "preview-user",
    username = "avery",
    nickname = "@avery",
    fullName = "Avery Morgan",
    bio = "Coffee, code, and weekend adventures.",
    email = "avery@example.com",
    devices = ProfileDevicesUi(signedInDeviceCount = 2),
)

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
        val blockedUsersViewModel = remember {
            BlockedUsersViewModel(
                loadPage = LoadBlockedUsersPageUseCase(PreviewBlockedUsersRepository),
                setBlocked = SetBlockedUserUseCase(PreviewBlockedUsersRepository),
            )
        }
        ProfileScreen(
            state = state,
            toastState = rememberMetoToastState(),
            onAction = {},
            onRequestNotificationPermission = {},
            onOpenNotificationSettings = null,
            canPromptForNotifications = true,
            onOpenStorage = {},
            onOpenDevices = {},
            blockedUsersViewModel = blockedUsersViewModel,
        )
    }
}

@Preview(name = "README — Profile", widthDp = 392, heightDp = 852)
@Composable
private fun ProfileReadmePreview() {
    ProfilePreview(state = ReadmeProfile, darkTheme = false)
}

@Preview(name = "README — Notification settings", widthDp = 392, heightDp = 852)
@Composable
private fun SettingsReadmePreview() {
    ProfilePreview(
        state = ReadmeProfile.copy(
            sheet = ProfileSheet.Notifications,
            notifications = NotificationSettingsUiState(
                isPushSupported = true,
                platform = PushPlatform.Android,
                permission = PushPermission.Granted,
                previewEnabled = false,
            ),
        ),
        darkTheme = true,
    )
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
                requestedAt = Clock.System.now() - 30.minutes,
                completedAt = Clock.System.now() - 29.minutes,
                expiresAt = Clock.System.now() + 23.hours,
                nextAllowedRequestAt = Clock.System.now() + 23.hours,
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
                requestedAt = Clock.System.now() - 2.minutes,
                nextAllowedRequestAt = Clock.System.now() + 23.hours,
            ),
            onAction = {},
            modifier = Modifier
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(MetoSpacing.lg),
        )
    }
}



/** The first request, before any job exists, in the sheet's light and dark themes. */
@Preview
@Composable
private fun ProfileDataExportSheetNewLightPreview() {
    DataExportPreview(sheet = ProfileSheet.DataExport(), job = null, darkTheme = false)
}

@Preview
@Composable
private fun ProfileDataExportSheetNewDarkPreview() {
    DataExportPreview(sheet = ProfileSheet.DataExport(deliveryMethod = DataExportDeliveryMethod.EMAIL), job = null, darkTheme = true)
}

/** Download progress and a failed job remain legible as independent states. */
@Preview
@Composable
private fun ProfileDataExportDownloadingPreview() {
    DataExportPreview(
        sheet = ProfileSheet.DataExport(isDownloading = true, downloadProgress = 0.6f),
        job = DataExportJob(
            id = "preview-download",
            userId = UserId("user-1"),
            deliveryMethod = DataExportDeliveryMethod.IN_APP,
            status = DataExportStatus.READY,
            storagePath = "user-1/preview/export.zip",
            fileName = "export.zip",
            sizeBytes = 1_482_240,
            requestedAt = Clock.System.now() - 30.minutes,
            expiresAt = Clock.System.now() + 23.hours,
        ),
        darkTheme = true,
    )
}

@Preview
@Composable
private fun ProfileDataExportFailedPreview() {
    DataExportPreview(
        sheet = ProfileSheet.DataExport(),
        job = DataExportJob(
            id = "preview-failed",
            userId = UserId("user-1"),
            deliveryMethod = DataExportDeliveryMethod.IN_APP,
            status = DataExportStatus.FAILED,
            requestedAt = Clock.System.now() - 30.minutes,
        ),
        darkTheme = false,
    )
}

@Composable
private fun DataExportPreview(sheet: ProfileSheet.DataExport, job: DataExportJob?, darkTheme: Boolean) {
    MetoChatTheme(darkTheme = darkTheme) {
        ProfileDataExportSheetContent(
            sheet = sheet,
            latestJob = job,
            onAction = {},
            modifier = Modifier.background(MaterialTheme.colorScheme.surfaceContainerLow).padding(MetoSpacing.lg),
        )
    }
}
