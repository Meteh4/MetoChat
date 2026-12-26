@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.core.designsystem.component.LocalMetoToastState
import com.metoly.metochat.core.designsystem.component.MetoGlassTitlePill
import com.metoly.metochat.core.designsystem.component.MetoSecondaryButton
import com.metoly.metochat.core.designsystem.component.MetoToastHost
import com.metoly.metochat.core.designsystem.component.MetoToastKind
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.metoBackdropSource
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.layout.LocalMetoBottomBarInset
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.notification.NotificationPermissionPrompt
import com.metoly.metochat.core.model.user.DataExportDeliveryMethod
import com.metoly.metochat.core.ui.avatar.MetoAvatarViewer
import com.metoly.metochat.core.ui.effect.ObserveAsEvents
import com.metoly.metochat.core.ui.file.rememberSaveFileAs
import com.metoly.metochat.core.ui.permission.AppPermission
import com.metoly.metochat.core.ui.permission.rememberAppSettingsOpener
import com.metoly.metochat.core.ui.permission.rememberPermissionRequest
import com.metoly.metochat.feature.profile.impl.resources.Res
import com.metoly.metochat.feature.profile.impl.resources.profile_action_sign_out
import com.metoly.metochat.feature.profile.impl.resources.profile_data_export_requested_email_toast
import com.metoly.metochat.feature.profile.impl.resources.profile_data_export_requested_in_app_toast
import com.metoly.metochat.feature.profile.impl.resources.profile_data_export_save_failed_toast
import com.metoly.metochat.feature.profile.impl.resources.profile_data_export_saved_toast
import com.metoly.metochat.feature.profile.impl.resources.profile_delete_account_code_sent
import com.metoly.metochat.feature.profile.impl.resources.profile_error_photo_too_large
import com.metoly.metochat.feature.profile.impl.resources.profile_error_sign_out
import com.metoly.metochat.feature.profile.impl.resources.profile_notifications_hidden_by_system
import com.metoly.metochat.feature.profile.impl.resources.profile_avatar_close
import com.metoly.metochat.feature.profile.impl.resources.profile_photo_pick_failed
import com.metoly.metochat.feature.profile.impl.resources.profile_title
import com.metoly.metochat.feature.profile.impl.ui.blocked.BlockedUsersViewModel
import com.metoly.metochat.feature.profile.impl.ui.blocked.ProfileBlockedUsersSheet
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

@Composable
internal fun ProfileDestination(
    onOpenStorage: () -> Unit,
    onOpenDevices: () -> Unit,
    viewModel: ProfileViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val toastState = rememberMetoToastState()
    val scope = rememberCoroutineScope()
    // A manual prompt also counts toward the one-time automatic request after sign-in.
    val permissionPrompt = koinInject<NotificationPermissionPrompt>()
    // Asked from the settings, right where the user sees that notifications are off (R-UI-*).
    val requestNotifications = rememberPermissionRequest(AppPermission.Notifications) { granted ->
        viewModel.onAction(ProfileAction.NotificationPermissionAnswered(granted))
    }
    val openNotificationSettings = rememberAppSettingsOpener()
    // The platform shows its prompt once (once ever on iOS, until the app is reinstalled): after the
    // user answered it, only the system settings can change the answer, so the row sends them there
    // instead of offering a button that would silently do nothing.
    var hasAnsweredThePrompt by rememberSaveable { mutableStateOf(false) }
    // Keeps an open profile sheet alive across OS process death without carrying stale in-flight
    // spinner flags (ADR 0035).
    var savedSheetJson by rememberSaveable { mutableStateOf<String?>(null) }
    var didRestoreSheet by remember { mutableStateOf(false) }
    if (!didRestoreSheet) {
        didRestoreSheet = true
        if (state.sheet == null) {
            savedSheetJson
                ?.let { raw -> runCatching { Json.decodeFromString<ProfileSheet>(raw) }.getOrNull() }
                ?.let { restored -> viewModel.onAction(ProfileAction.SheetRestored(restored)) }
        }
    }
    LaunchedEffect(state.sheet) {
        savedSheetJson = state.sheet?.let { open -> Json.encodeToString<ProfileSheet>(open) }
    }
    val pickPhoto = rememberProfilePhotoPicker(
        onPicked = { viewModel.onAction(ProfileAction.PhotoPicked(it)) },
        onFailed = { failure ->
            scope.launch {
                val message = when (failure) {
                    ProfilePhotoPickFailure.TooLarge -> Res.string.profile_error_photo_too_large
                    ProfilePhotoPickFailure.Unreadable -> Res.string.profile_photo_pick_failed
                }
                toastState.show(getString(message), MetoToastKind.Error)
            }
        },
    )
    val saveExportArchiveAs = rememberSaveFileAs(
        onSaved = { viewModel.onAction(ProfileAction.DataExportSavedToDevice) },
        onFailed = { viewModel.onAction(ProfileAction.DataExportSaveToDeviceFailed) },
    )

    ObserveAsEvents(viewModel.effects) { effect ->
        when (effect) {
            ProfileEffect.LaunchPhotoPicker -> pickPhoto()
            is ProfileEffect.ProfileUpdated -> scope.launch {
                toastState.show(getString(effect.change.message()), MetoToastKind.Success)
            }
            is ProfileEffect.ProfileUpdateFailed -> scope.launch {
                toastState.show(getString(effect.error.message()), MetoToastKind.Error)
            }
            ProfileEffect.SignOutFailed ->
                scope.launch { toastState.show(getString(Res.string.profile_error_sign_out), MetoToastKind.Error) }
            is ProfileEffect.NotificationSettingsFailed -> scope.launch {
                toastState.show(getString(effect.reason.message()), MetoToastKind.Error)
            }
            ProfileEffect.NotificationsHiddenBySystem -> scope.launch {
                toastState.show(getString(Res.string.profile_notifications_hidden_by_system), MetoToastKind.Error)
            }
            is ProfileEffect.PresenceVisibilityFailed -> scope.launch {
                toastState.show(getString(effect.error.message()), MetoToastKind.Error)
            }
            ProfileEffect.DeleteAccountCodeSent -> scope.launch {
                toastState.show(getString(Res.string.profile_delete_account_code_sent), MetoToastKind.Success)
            }
            is ProfileEffect.DeleteAccountFailed -> scope.launch {
                toastState.show(getString(effect.error.message()), MetoToastKind.Error)
            }
            is ProfileEffect.DataExportRequested -> scope.launch {
                val toastRes = when (effect.deliveryMethod) {
                    DataExportDeliveryMethod.IN_APP -> Res.string.profile_data_export_requested_in_app_toast
                    DataExportDeliveryMethod.EMAIL -> Res.string.profile_data_export_requested_email_toast
                }
                toastState.show(getString(toastRes), MetoToastKind.Success)
            }
            is ProfileEffect.SaveDataExportArchive -> saveExportArchiveAs(effect.localPath, effect.fileName)
            ProfileEffect.DataExportSaved -> scope.launch {
                toastState.show(getString(Res.string.profile_data_export_saved_toast), MetoToastKind.Success)
            }
            ProfileEffect.DataExportSaveFailed -> scope.launch {
                toastState.show(getString(Res.string.profile_data_export_save_failed_toast), MetoToastKind.Error)
            }
            is ProfileEffect.DataExportFailed -> scope.launch {
                toastState.show(getString(effect.error.message()), MetoToastKind.Error)
            }
        }
    }

    // The screen's toasts: a failure reported while one of its sheets is open is shown on the sheet.
    CompositionLocalProvider(LocalMetoToastState provides toastState) {
        ProfileScreen(
            state = state,
            toastState = toastState,
            onAction = viewModel::onAction,
            onRequestNotificationPermission = {
                hasAnsweredThePrompt = true
                permissionPrompt.markRequested()
                requestNotifications()
            },
            onOpenNotificationSettings = openNotificationSettings,
            canPromptForNotifications = !hasAnsweredThePrompt,
            onOpenStorage = onOpenStorage,
            onOpenDevices = onOpenDevices,
            blockedUsersViewModel = koinViewModel<BlockedUsersViewModel>(),
        )
    }

}

/**
 * The "Profile" tab: who is signed in (with the photo they can change), the settings that open in
 * glass sheets — profile information, bio, personal data export (ADR 0037), account deletion
 * (ADR 0036), theme (ADR 0035), notifications (ADR 0013) — the storage (ADR 0014) and devices
 * (ADR 0038) screens, and logging out.
 */
@Composable
internal fun ProfileScreen(
    state: ProfileUiState,
    toastState: MetoToastState,
    onAction: (ProfileAction) -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onOpenNotificationSettings: (() -> Unit)?,
    canPromptForNotifications: Boolean,
    onOpenStorage: () -> Unit,
    onOpenDevices: () -> Unit,
    blockedUsersViewModel: BlockedUsersViewModel,
    modifier: Modifier = Modifier,
) {
    val bottomBarInset = LocalMetoBottomBarInset.current
    val profileBackdrop = rememberMetoBackdropState()
    var topBarHeight by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val topBarInset = with(density) { topBarHeight.toDp() }
    Scaffold(
        modifier = modifier,
        // The floating navigation bar covers the bottom inset; only content clears it.
        contentWindowInsets = ScaffoldDefaults.contentWindowInsets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top),
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            ProfilePage(
                state = state,
                onAction = onAction,
                onOpenStorage = onOpenStorage,
                onOpenDevices = onOpenDevices,
                onOpenRetention = { onAction(ProfileAction.OpenRetentionClicked) },
                topBarInset = topBarInset,
                bottomBarInset = bottomBarInset,
                modifier = Modifier.fillMaxSize().metoBackdropSource(profileBackdrop),
            )
            CompositionLocalProvider(LocalMetoBackdropState provides profileBackdrop) {
                MetoGlassTitlePill(
                    title = stringResource(Res.string.profile_title),
                    modifier = Modifier.align(Alignment.TopCenter)
                        .widthIn(max = MetoSpacing.formMaxWidth)
                        .fillMaxWidth()
                        .padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.xs)
                        .onSizeChanged { topBarHeight = it.height },
                )
                MetoToastHost(
                    state = toastState,
                    modifier = Modifier.align(Alignment.BottomCenter)
                        .padding(bottom = bottomBarInset + MetoSpacing.md)
                        .padding(horizontal = MetoSpacing.lg),
                )
            }
        }
    }
    ProfileSheets(
        state = state,
        onAction = onAction,
        onRequestNotificationPermission = onRequestNotificationPermission,
        onOpenNotificationSettings = onOpenNotificationSettings,
        canPromptForNotifications = canPromptForNotifications,
        blockedUsersViewModel = blockedUsersViewModel,
    )
    if (state.isSignOutConfirmationVisible) {
        SignOutConfirmationDialog(
            pendingStickerBackupChanges = state.pendingStickerBackupChanges,
            onConfirm = { onAction(ProfileAction.SignOutConfirmed) },
            onDismiss = { onAction(ProfileAction.SignOutDismissed) },
        )
    }
    if (state.isDeleteAccountConfirmationVisible) {
        DeleteAccountConfirmationDialog(
            isSendingCode = state.isSendingDeleteAccountCode,
            onConfirm = { onAction(ProfileAction.RequestDeleteAccountCode) },
            onDismiss = { onAction(ProfileAction.DeleteAccountConfirmationDismissed) },
        )
    }
}

/** The scrolling page: the header, the settings tiles and sign-out, in one form-wide column. */
@Composable
private fun ProfilePage(
    state: ProfileUiState,
    onAction: (ProfileAction) -> Unit,
    onOpenStorage: () -> Unit,
    onOpenDevices: () -> Unit,
    onOpenRetention: () -> Unit,
    bottomBarInset: Dp,
    topBarInset: Dp,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .widthIn(max = MetoSpacing.formMaxWidth)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = MetoSpacing.xl, top = topBarInset + MetoSpacing.lg, end = MetoSpacing.xl)
                .padding(bottom = bottomBarInset + MetoSpacing.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
        ) {
            ProfileHeader(state = state, onAction = onAction)
            Spacer(Modifier.height(MetoSpacing.xl))
            ProfileSettingsGroup(
                state = state,
                onAction = onAction,
                onOpenStorage = onOpenStorage,
                onOpenDevices = onOpenDevices,
                onOpenRetention = onOpenRetention,
            )
            Spacer(Modifier.height(MetoSpacing.xl))
            // A backlog used to be visible only inside a chat (ADR 0041, B-11): here it is one tap
            // away from the action, and it draws nothing while the library is safe.
            StickerBackupNotice(
                status = state.stickerBackupStatus,
                onSyncNow = { onAction(ProfileAction.SyncStickerBackupClicked) },
            )
            MetoSecondaryButton(
                text = stringResource(Res.string.profile_action_sign_out),
                onClick = { onAction(ProfileAction.SignOutClicked) },
                enabled = !state.isDeletingAccount,
                loading = state.isSigningOut,
                icon = { Icon(painter = painterResource(MetoIcons.Logout), contentDescription = null) },
            )
        }
    }
}

/** Only the current profile overlay is composed (glass sheet or full-screen photo). */
@Composable
private fun ProfileSheets(
    state: ProfileUiState,
    onAction: (ProfileAction) -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onOpenNotificationSettings: (() -> Unit)?,
    canPromptForNotifications: Boolean,
    blockedUsersViewModel: BlockedUsersViewModel,
) {
    when (val sheet = state.sheet) {
        ProfileSheet.Photo -> ProfilePhotoSheet(onAction = onAction)
        is ProfileSheet.PhotoPreview -> if (sheet.matchesCurrentPhoto(state)) {
            MetoAvatarViewer(
                url = sheet.url,
                closeContentDescription = stringResource(Res.string.profile_avatar_close),
                onClose = { onAction(ProfileAction.SheetDismissed) },
            )
        }
        is ProfileSheet.Details -> ProfileDetailsSheet(
            sheet = sheet,
            firstName = state.firstName,
            lastName = state.lastName,
            username = state.username,
            onAction = onAction,
        )
        is ProfileSheet.Bio -> ProfileBioSheet(sheet = sheet, bio = state.bio, onAction = onAction)
        ProfileSheet.Notifications -> ProfileNotificationsSheet(
            settings = state.notifications,
            onAction = onAction,
            onRequestNotificationPermission = onRequestNotificationPermission,
            onOpenNotificationSettings = onOpenNotificationSettings,
            canPromptForNotifications = canPromptForNotifications,
        )
        ProfileSheet.Theme -> ProfileThemeSheet(
            theme = state.theme,
            onAction = onAction,
        )
        ProfileSheet.PresencePrivacy -> ProfilePresencePrivacySheet(
            visibility = state.presenceVisibility,
            onSelect = { selected -> onAction(ProfileAction.PresenceVisibilitySelected(selected)) },
            onDismiss = { onAction(ProfileAction.SheetDismissed) },
        )
        is ProfileSheet.DeleteAccount -> ProfileDeleteAccountSheet(
            sheet = sheet,
            accountEmail = state.email,
            onAction = onAction,
        )
        is ProfileSheet.DataExport -> ProfileDataExportSheet(
            sheet = sheet,
            latestJob = state.latestDataExportJob,
            onAction = onAction,
        )
        ProfileSheet.Retention -> ProfileRetentionSheet(
            onDismiss = { onAction(ProfileAction.SheetDismissed) },
        )
        ProfileSheet.BlockedUsers -> ProfileBlockedUsersSheet(
            viewModel = blockedUsersViewModel,
            onDismiss = { onAction(ProfileAction.SheetDismissed) },
        )
        null -> Unit
    }
}

/** A saved or delayed photo dialog must never display another account's or a replaced photo. */
internal fun ProfileSheet.PhotoPreview.matchesCurrentPhoto(state: ProfileUiState): Boolean =
    ownerId.isNotBlank() && url.isNotBlank() &&
        state.userId == ownerId && state.avatarUrl == url &&
        !state.isSigningOut && !state.isDeletingAccount
