@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.auth.usecase.ObserveAuthStateUseCase
import com.metoly.metochat.core.domain.auth.usecase.SignOutUseCase
import com.metoly.metochat.core.domain.notification.usecase.ObserveNotificationPreferencesUseCase
import com.metoly.metochat.core.domain.notification.usecase.ObservePushChannelUseCase
import com.metoly.metochat.core.domain.notification.usecase.ObservePushPermissionUseCase
import com.metoly.metochat.core.domain.notification.usecase.SyncPushRegistrationUseCase
import com.metoly.metochat.core.domain.notification.usecase.UpdateNotificationPreferencesUseCase
import com.metoly.metochat.core.domain.presence.usecase.ObservePresenceVisibilityUseCase
import com.metoly.metochat.core.domain.presence.usecase.RefreshPresenceVisibilityUseCase
import com.metoly.metochat.core.domain.presence.usecase.SetPresenceVisibilityUseCase
import com.metoly.metochat.core.domain.settings.usecase.ObserveThemePreferenceUseCase
import com.metoly.metochat.core.domain.settings.usecase.SetThemePreferenceUseCase
import com.metoly.metochat.core.domain.sticker.ObserveStickerBackupStatusUseCase
import com.metoly.metochat.core.domain.sticker.RequestStickerBackupUseCase
import com.metoly.metochat.core.domain.user.usecase.CheckUsernameAvailabilityUseCase
import com.metoly.metochat.core.domain.user.usecase.DeleteAccountUseCase
import com.metoly.metochat.core.domain.user.usecase.DownloadDataExportArchiveUseCase
import com.metoly.metochat.core.domain.user.usecase.ObserveCurrentUserProfileUseCase
import com.metoly.metochat.core.domain.user.usecase.ObserveDeviceSessionsUseCase
import com.metoly.metochat.core.domain.user.usecase.ObserveLatestDataExportJobUseCase
import com.metoly.metochat.core.domain.user.usecase.RefreshDeviceSessionsUseCase
import com.metoly.metochat.core.domain.user.usecase.RefreshLatestDataExportJobUseCase
import com.metoly.metochat.core.domain.user.usecase.RemoveAvatarUseCase
import com.metoly.metochat.core.domain.user.usecase.RequestDataExportUseCase
import com.metoly.metochat.core.domain.user.usecase.SendAccountDeletionCodeUseCase
import com.metoly.metochat.core.domain.user.usecase.UpdateAvatarUseCase
import com.metoly.metochat.core.domain.user.usecase.UpdateBioUseCase
import com.metoly.metochat.core.domain.user.usecase.UpdateProfileDetailsUseCase
import com.metoly.metochat.core.domain.validation.BioValidator
import com.metoly.metochat.core.domain.validation.PersonNameValidator
import com.metoly.metochat.core.domain.validation.UsernameValidator
import com.metoly.metochat.core.model.auth.AuthState
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.notification.NotificationError
import com.metoly.metochat.core.model.notification.NotificationPreferences
import com.metoly.metochat.core.model.presence.PresenceVisibility
import com.metoly.metochat.core.model.settings.ThemePreference
import com.metoly.metochat.core.model.sticker.StickerBackupStatus
import com.metoly.metochat.core.model.user.AccountDeletionError
import com.metoly.metochat.core.model.user.DataExportDeliveryMethod
import com.metoly.metochat.core.model.user.DataExportError
import com.metoly.metochat.core.model.user.DataExportJob
import com.metoly.metochat.core.model.user.ProfileError
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.core.model.user.UsernameAvailability
import com.metoly.metochat.core.model.validation.CodeValidationError
import com.metoly.metochat.core.model.validation.EmailValidationError
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

/**
 * The signed-in user's own profile — photo, names, username, bio (ADR 0017) — and the
 * notification settings of this account and device (ADR 0013).
 *
 * Every edit is stored on the server and the screen mirrors what it confirmed: the profile shown
 * comes from the repository's flow, so a saved change appears when the stored row does, and a
 * refused one leaves the screen as it was and says why — in the field it concerns while the sheet
 * is open, as a toast otherwise. The notification switches work the same way: while a change is on
 * its way the tapped value is shown (and the switches are disabled), so the screen never looks
 * broken; a refusal simply brings the stored value back and reports the reason.
 *
 * The Devices row (ADR 0038) only counts the sessions the repository already follows: the list
 * itself lives on its own screen, which asks the server again when it opens.
 *
 * Logging out is confirmed (R-FB-7), and when the sticker library still has changes the private
 * backup has not accepted, the confirmation says those changes cannot be recovered and asks the
 * question as a destructive one (ADR 0041). The count comes from the same durable markers the
 * sticker picker reports, so the guard survives a restart and a lost connection.
 *
 * This class is large (28 use cases, ~840 lines) and the size is **accepted debt**, not an
 * oversight: the review's register (R-13, `docs/reviews/2026-10-21-device-sessions-review.md`)
 * records the split that should happen next — data export and notification settings are the two
 * self-contained halves — and the reason it was not attempted blind. A parameter holder would hide
 * the same graph without shrinking the state machine. Do the split with a compiler in the loop,
 * the next time this file changes behaviour; the sign-out guard and the backup notice added here
 * are two more symptoms (28 parameters), not a reason to postpone it again.
 *
 * One concrete cost is already paid: Koin's generated `viewModelOf(::ProfileViewModel)` stops at 22
 * constructor parameters, so the DI module spells this class's definition out by name.
 */
internal class ProfileViewModel(
    observeAuthState: ObserveAuthStateUseCase,
    observeCurrentUserProfile: ObserveCurrentUserProfileUseCase,
    observeNotificationPreferences: ObserveNotificationPreferencesUseCase,
    private val updateNotificationPreferences: UpdateNotificationPreferencesUseCase,
    observePushPermission: ObservePushPermissionUseCase,
    observePushChannel: ObservePushChannelUseCase,
    private val syncPushRegistration: SyncPushRegistrationUseCase,
    observeThemePreference: ObserveThemePreferenceUseCase,
    private val setThemePreference: SetThemePreferenceUseCase,
    private val updateProfileDetails: UpdateProfileDetailsUseCase,
    private val updateBio: UpdateBioUseCase,
    private val updateAvatar: UpdateAvatarUseCase,
    private val removeAvatar: RemoveAvatarUseCase,
    private val checkUsernameAvailability: CheckUsernameAvailabilityUseCase,
    private val signOut: SignOutUseCase,
    observeStickerBackupStatus: ObserveStickerBackupStatusUseCase,
    private val requestStickerBackup: RequestStickerBackupUseCase,
    private val sendAccountDeletionCode: SendAccountDeletionCodeUseCase,
    private val deleteAccount: DeleteAccountUseCase,
    observeLatestDataExportJob: ObserveLatestDataExportJobUseCase,
    private val refreshLatestDataExportJob: RefreshLatestDataExportJobUseCase,
    private val requestDataExport: RequestDataExportUseCase,
    private val downloadDataExportArchive: DownloadDataExportArchiveUseCase,
    observeDeviceSessions: ObserveDeviceSessionsUseCase,
    private val refreshDeviceSessions: RefreshDeviceSessionsUseCase,
    observePresenceVisibility: ObservePresenceVisibilityUseCase,
    private val refreshPresenceVisibility: RefreshPresenceVisibilityUseCase,
    private val setPresenceVisibility: SetPresenceVisibilityUseCase,
) : ViewModel() {

    private val _effects = Channel<ProfileEffect>(Channel.BUFFERED)
    val effects: Flow<ProfileEffect> = _effects.receiveAsFlow()

    private val isSigningOut = MutableStateFlow(false)
    private val isSignOutConfirmationVisible = MutableStateFlow(false)
    private val isDeleteAccountConfirmationVisible = MutableStateFlow(false)
    private val isSendingDeleteAccountCode = MutableStateFlow(false)
    private var deleteCodeCooldownJob: Job? = null
    private val isSavingNotifications = MutableStateFlow(false)
    private val sheet = MutableStateFlow<ProfileSheet?>(null)
    private val isAvatarUpdating = MutableStateFlow(false)

    /** The username as typed in the details sheet; looked up once the typing pauses. */
    private val typedUsername = MutableStateFlow("")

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
            mentionsEnabled = preferences.mentionsEnabled,
            previewEnabled = preferences.previewEnabled,
            isSaving = isSaving,
        )
    }

    /**
     * How far the private sticker backup is (ADR 0041). The sign-out dialog reads its count and the
     * notice above the log-out button reads the whole status; both come from this one flow, so the
     * two can never disagree. A failed read falls back to "up to date" too — the guard warns about
     * a known backlog, it does not invent one (see the review's D1).
     *
     * A `StateFlow` with an initial value (PROJECT_RULES §13), so the first frame is not held back
     * by the database read; Room's answer replaces the initial value as soon as it arrives.
     */
    private val stickerBackupStatus: StateFlow<StickerBackupStatus> = observeStickerBackupStatus()
        .catch { emit(StickerBackupStatus.UpToDate) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, StickerBackupStatus.UpToDate)

    private val accountActions = combine(
        isSigningOut,
        isSignOutConfirmationVisible,
        isDeleteAccountConfirmationVisible,
        isSendingDeleteAccountCode,
        stickerBackupStatus,
    ) { signOutBusy, signOutConfirming, deleteConfirming, sendingDeleteCode, backupStatus ->
        AccountActionsState(
            isSigningOut = signOutBusy,
            isSignOutConfirmationVisible = signOutConfirming,
            isDeleteAccountConfirmationVisible = deleteConfirming,
            isSendingDeleteAccountCode = sendingDeleteCode,
            stickerBackupStatus = backupStatus,
        )
    }
    private val editing = combine(sheet, isAvatarUpdating) { openSheet, avatarBusy -> openSheet to avatarBusy }
    private val themePreference = observeThemePreference()
    private val presenceVisibility = observePresenceVisibility()
    private val latestDataExportJob = observeLatestDataExportJob()
    private val devices = observeDeviceSessions().map { sessions ->
        ProfileDevicesUi(signedInDeviceCount = sessions?.size)
    }
    private val appSettings = combine(
        notifications,
        themePreference,
        presenceVisibility,
        latestDataExportJob,
        devices,
    ) { notificationSettings, theme, visibility, exportJob, deviceSummary ->
        AppSettingsState(
            notifications = notificationSettings,
            theme = theme,
            presenceVisibility = visibility,
            latestDataExportJob = exportJob,
            devices = deviceSummary,
        )
    }

    val state: StateFlow<ProfileUiState> =
        combine(
            observeAuthState(),
            observeCurrentUserProfile(),
            accountActions,
            editing,
            appSettings,
        ) {
                authState,
                profile,
                account,
                (openSheet, avatarBusy),
                settings,
            ->
            val user = (authState as? AuthState.SignedIn)?.user
            val fullName = profile?.displayName ?: user?.displayName
            val (firstName, lastName) = profile.names(fullName)
            // A profile flow can lag behind an account switch. Never reuse the previous owner's
            // photo (or its viewer binding) while the new signed-in account is being restored.
            val avatarUrl = if (user != null && profile?.id?.value == user.id) {
                profile?.avatarUrl ?: user.avatarUrl
            } else user?.avatarUrl
            ProfileUiState(
                userId = user?.id,
                username = profile?.username,
                nickname = profile?.username?.let { "@$it" },
                fullName = fullName,
                firstName = firstName,
                lastName = lastName,
                bio = profile?.bio,
                email = user?.email,
                avatarUrl = avatarUrl,
                isAvatarUpdating = avatarBusy,
                sheet = openSheet,
                isSigningOut = account.isSigningOut,
                isSignOutConfirmationVisible = account.isSignOutConfirmationVisible,
                pendingStickerBackupChanges = account.pendingStickerBackupChanges,
                stickerBackupStatus = account.stickerBackupStatus,
                isDeleteAccountConfirmationVisible = account.isDeleteAccountConfirmationVisible,
                isSendingDeleteAccountCode = account.isSendingDeleteAccountCode,
                latestDataExportJob = settings.latestDataExportJob,
                notifications = settings.notifications,
                theme = settings.theme,
                presenceVisibility = settings.presenceVisibility,
                devices = settings.devices,
            )
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            ProfileUiState(
                theme = themePreference.value,
                presenceVisibility = presenceVisibility.value,
                latestDataExportJob = latestDataExportJob.value,
            ),
        )

    init {
        // The row's count should be the truth as of opening the tab, not as of the app's start.
        viewModelScope.launch { refreshDeviceSessions() }
        viewModelScope.launch { refreshPresenceVisibility() }
        viewModelScope.launch {
            observeNotificationPreferences().collect { result ->
                if (result is AppResult.Success) storedPreferences.value = result.data
            }
        }
        viewModelScope.launch { observeTypedUsername() }
    }

    fun onAction(action: ProfileAction) {
        when (action) {
            ProfileAction.EditPhotoClicked -> onEditPhoto()
            ProfileAction.OpenPhotoPreviewClicked -> {
                val current = state.value
                val owner = current.userId?.takeIf(String::isNotBlank)
                val url = current.avatarUrl?.takeIf(String::isNotBlank)
                if (!isSigningOut.value && !isAccountDeletionBusy() && owner != null && url != null) {
                    openSheet(ProfileSheet.PhotoPreview(owner, url))
                }
            }
            ProfileAction.ChoosePhotoClicked -> {
                sheet.value = null
                _effects.trySend(ProfileEffect.LaunchPhotoPicker)
            }
            is ProfileAction.PhotoPicked -> changePhoto(action.photo)
            ProfileAction.RemovePhotoClicked -> removePhoto()
            ProfileAction.OpenDetailsClicked -> openSheet(ProfileSheet.Details())
            ProfileAction.OpenBioClicked -> openSheet(ProfileSheet.Bio())
            ProfileAction.OpenNotificationsClicked -> openSheet(ProfileSheet.Notifications)
            ProfileAction.OpenThemeClicked -> openSheet(ProfileSheet.Theme)
            ProfileAction.OpenPresencePrivacyClicked -> openPresencePrivacySheet()
            ProfileAction.OpenBlockedUsersClicked -> openSheet(ProfileSheet.BlockedUsers)
            is ProfileAction.SheetRestored -> restoreSheet(action.sheet)
            ProfileAction.SheetDismissed -> dismissSheet()
            ProfileAction.FirstNameEdited -> updateDetailsSheet { copy(firstNameError = null) }
            ProfileAction.LastNameEdited -> updateDetailsSheet { copy(lastNameError = null) }
            is ProfileAction.UsernameEdited -> onUsernameEdited(action.username)
            is ProfileAction.SaveDetails -> saveDetails(action.firstName, action.lastName, action.username)
            ProfileAction.BioEdited -> updateBioSheet { copy(error = null) }
            is ProfileAction.SaveBio -> saveBio(action.bio)
            ProfileAction.SignOutClicked ->
                if (!isSigningOut.value && !isAccountDeletionBusy()) isSignOutConfirmationVisible.value = true
            ProfileAction.SignOutConfirmed -> {
                isSignOutConfirmationVisible.value = false
                signOutUser()
            }
            ProfileAction.SignOutDismissed -> isSignOutConfirmationVisible.value = false
            ProfileAction.SyncStickerBackupClicked -> requestStickerBackup()
            ProfileAction.DeleteAccountClicked ->
                if (!isSigningOut.value && !isAccountDeletionBusy()) isDeleteAccountConfirmationVisible.value = true
            ProfileAction.DeleteAccountConfirmationDismissed ->
                if (!isSendingDeleteAccountCode.value) isDeleteAccountConfirmationVisible.value = false
            ProfileAction.RequestDeleteAccountCode -> requestDeleteAccountCode()
            ProfileAction.DeleteAccountEmailEdited -> updateDeleteAccountSheet { copy(emailError = null) }
            ProfileAction.DeleteAccountCodeEdited -> updateDeleteAccountSheet { copy(codeError = null) }
            ProfileAction.ResendDeleteAccountCode -> resendDeleteAccountCode()
            is ProfileAction.ConfirmDeleteAccount -> confirmDeleteAccount(action.email, action.code)
            is ProfileAction.MessagesToggled -> save(current().copy(messagesEnabled = action.enabled))
            is ProfileAction.GroupsToggled -> save(current().copy(groupsEnabled = action.enabled))
            is ProfileAction.FriendRequestsToggled -> save(current().copy(friendRequestsEnabled = action.enabled))
            is ProfileAction.MentionsToggled -> save(current().copy(mentionsEnabled = action.enabled))
            is ProfileAction.MessagePreviewToggled -> save(current().copy(previewEnabled = action.enabled))
            is ProfileAction.NotificationPermissionAnswered -> onPermissionAnswered(action.granted)
            is ProfileAction.ThemeSelected -> selectTheme(action.theme)
            is ProfileAction.PresenceVisibilitySelected -> selectPresenceVisibility(action.visibility)
            ProfileAction.OpenRetentionClicked -> openRetentionSheet()
            ProfileAction.OpenDataExportClicked -> openDataExportSheet()
            is ProfileAction.SelectDataExportDeliveryMethod ->
                updateDataExportSheet { copy(deliveryMethod = action.method) }
            ProfileAction.SubmitDataExportRequest -> submitDataExportRequest()
            ProfileAction.RefreshDataExportStatus -> refreshDataExportStatus()
            ProfileAction.DownloadDataExport -> downloadDataExport()
            ProfileAction.DataExportSavedToDevice ->
                viewModelScope.launch { _effects.send(ProfileEffect.DataExportSaved) }
            ProfileAction.DataExportSaveToDeviceFailed ->
                viewModelScope.launch { _effects.send(ProfileEffect.DataExportSaveFailed) }
        }
    }

    // Sheets

    private fun openSheet(target: ProfileSheet) {
        if (isBusyInSheet()) return
        typedUsername.value = ""
        sheet.value = target
    }

    private fun restoreSheet(saved: ProfileSheet) {
        if (sheet.value == null) {
            val sanitized = saved.sanitizedAfterProcessDeath()
            sheet.value = sanitized
            if (sanitized is ProfileSheet.DataExport) {
                viewModelScope.launch { refreshLatestDataExportJob() }
            }
        }
    }

    /** A sheet with a save on its way stays: closing it would hide where the answer lands. */
    private fun dismissSheet() {
        if (!isBusyInSheet()) {
            deleteCodeCooldownJob?.cancel()
            sheet.value = null
        }
    }

    private fun isBusyInSheet(): Boolean = when (val open = sheet.value) {
        is ProfileSheet.Details -> open.isSaving
        is ProfileSheet.Bio -> open.isSaving
        is ProfileSheet.DeleteAccount -> open.isDeleting || open.isResendingCode
        is ProfileSheet.DataExport -> open.isRequesting || open.isDownloading
        is ProfileSheet.Retention -> false
        ProfileSheet.Photo,
        is ProfileSheet.PhotoPreview,
        ProfileSheet.Notifications,
        ProfileSheet.Theme,
        ProfileSheet.PresencePrivacy,
        ProfileSheet.BlockedUsers,
        null,
        -> false
    }

    private fun isAccountDeletionBusy(): Boolean =
        isSendingDeleteAccountCode.value || (sheet.value as? ProfileSheet.DeleteAccount)?.isDeleting == true

    private fun selectTheme(theme: ThemePreference) {
        viewModelScope.launch {
            setThemePreference(theme)
        }
    }

    private fun openPresencePrivacySheet() {
        if (isBusyInSheet()) return
        openSheet(ProfileSheet.PresencePrivacy)
        viewModelScope.launch { refreshPresenceVisibility() }
    }

    private fun selectPresenceVisibility(visibility: PresenceVisibility) {
        viewModelScope.launch {
            when (val result = setPresenceVisibility(visibility)) {
                is AppResult.Success -> Unit
                is AppResult.Failure -> _effects.send(ProfileEffect.PresenceVisibilityFailed(result.error))
            }
        }
    }

    private inline fun updateDetailsSheet(transform: ProfileSheet.Details.() -> ProfileSheet.Details) {
        sheet.update { open -> if (open is ProfileSheet.Details) transform(open) else open }
    }

    private inline fun updateBioSheet(transform: ProfileSheet.Bio.() -> ProfileSheet.Bio) {
        sheet.update { open -> if (open is ProfileSheet.Bio) transform(open) else open }
    }

    private inline fun updateDeleteAccountSheet(
        transform: ProfileSheet.DeleteAccount.() -> ProfileSheet.DeleteAccount,
    ) {
        sheet.update { open -> if (open is ProfileSheet.DeleteAccount) transform(open) else open }
    }

    private inline fun updateDataExportSheet(
        transform: ProfileSheet.DataExport.() -> ProfileSheet.DataExport,
    ) {
        sheet.update { open -> if (open is ProfileSheet.DataExport) transform(open) else open }
    }

    // Photo

    private fun onEditPhoto() {
        if (isAvatarUpdating.value) return
        // Without a photo there is nothing to remove, so the only choice is made for the user.
        if (state.value.avatarUrl == null) _effects.trySend(ProfileEffect.LaunchPhotoPicker) else sheet.value = ProfileSheet.Photo
    }

    private fun changePhoto(photo: LocalFile) {
        if (isAvatarUpdating.value) return
        isAvatarUpdating.value = true
        viewModelScope.launch {
            val result = updateAvatar(photo)
            isAvatarUpdating.value = false
            report(result, ProfileChange.Photo)
        }
    }

    private fun removePhoto() {
        if (isAvatarUpdating.value) return
        sheet.value = null
        isAvatarUpdating.value = true
        viewModelScope.launch {
            val result = removeAvatar()
            isAvatarUpdating.value = false
            report(result, ProfileChange.PhotoRemoved)
        }
    }

    // Profile information

    private fun onUsernameEdited(username: String) {
        updateDetailsSheet { copy(usernameError = null, usernameAvailability = UsernameAvailabilityUi.Unknown) }
        typedUsername.value = username
    }

    /**
     * Looks the typed username up once the typing pauses. The user's own handle and a handle that
     * does not pass the rules are not asked about; a newer keystroke cancels the lookup in flight.
     */
    @OptIn(FlowPreview::class)
    private suspend fun observeTypedUsername() {
        typedUsername
            .debounce(USERNAME_LOOKUP_DEBOUNCE_MILLIS.milliseconds)
            .distinctUntilChanged()
            .collectLatest { typed ->
                if (sheet.value !is ProfileSheet.Details) return@collectLatest
                val normalized = UsernameValidator.normalize(typed)
                if (normalized == state.value.username || UsernameValidator.validate(normalized) != null) {
                    updateDetailsSheet { copy(usernameAvailability = UsernameAvailabilityUi.Unknown) }
                    return@collectLatest
                }
                updateDetailsSheet { copy(usernameAvailability = UsernameAvailabilityUi.Checking) }
                val availability = when (val result = checkUsernameAvailability(normalized)) {
                    is AppResult.Success -> when (result.data) {
                        UsernameAvailability.Available -> UsernameAvailabilityUi.Available
                        UsernameAvailability.Taken -> UsernameAvailabilityUi.Taken
                        UsernameAvailability.Yours -> UsernameAvailabilityUi.Unknown
                    }
                    // Offline or refused: the save will tell; a stale badge would mislead.
                    is AppResult.Failure -> UsernameAvailabilityUi.Unknown
                }
                // Only if the field still holds what was looked up.
                if (typedUsername.value == typed) updateDetailsSheet { copy(usernameAvailability = availability) }
            }
    }

    private fun saveDetails(firstName: String, lastName: String, username: String) {
        val open = sheet.value as? ProfileSheet.Details ?: return
        if (open.isSaving) return
        val current = state.value
        val unchanged = PersonNameValidator.normalize(firstName) == current.firstName.orEmpty() &&
            PersonNameValidator.normalize(lastName) == current.lastName.orEmpty() &&
            UsernameValidator.normalize(username) == current.username
        if (unchanged) {
            sheet.value = null
            return
        }
        sheet.value = open.copy(firstNameError = null, lastNameError = null, usernameError = null, isSaving = true)
        viewModelScope.launch {
            when (val result = updateProfileDetails(firstName, lastName, username)) {
                is AppResult.Success -> {
                    sheet.value = null
                    _effects.send(ProfileEffect.ProfileUpdated(ProfileChange.Details))
                }
                is AppResult.Failure -> when (val error = result.error) {
                    is ProfileError.InvalidFirstName ->
                        updateDetailsSheet { copy(firstNameError = error.reason.toFieldError(), isSaving = false) }
                    is ProfileError.InvalidLastName ->
                        updateDetailsSheet { copy(lastNameError = error.reason.toFieldError(), isSaving = false) }
                    is ProfileError.InvalidUsername ->
                        updateDetailsSheet { copy(usernameError = error.reason.toFieldError(), isSaving = false) }
                    ProfileError.UsernameTaken -> updateDetailsSheet {
                        copy(
                            usernameError = ProfileFieldError.Taken,
                            usernameAvailability = UsernameAvailabilityUi.Taken,
                            isSaving = false,
                        )
                    }
                    else -> {
                        updateDetailsSheet { copy(isSaving = false) }
                        _effects.send(ProfileEffect.ProfileUpdateFailed(error))
                    }
                }
            }
        }
    }

    // Bio

    private fun saveBio(bio: String) {
        val open = sheet.value as? ProfileSheet.Bio ?: return
        if (open.isSaving) return
        if (BioValidator.normalize(bio) == BioValidator.normalize(state.value.bio.orEmpty())) {
            sheet.value = null
            return
        }
        sheet.value = open.copy(error = null, isSaving = true)
        viewModelScope.launch {
            when (val result = updateBio(bio)) {
                is AppResult.Success -> {
                    sheet.value = null
                    _effects.send(ProfileEffect.ProfileUpdated(ProfileChange.Bio))
                }
                is AppResult.Failure -> when (val error = result.error) {
                    is ProfileError.InvalidBio -> updateBioSheet { copy(error = ProfileFieldError.TooLong, isSaving = false) }
                    else -> {
                        updateBioSheet { copy(isSaving = false) }
                        _effects.send(ProfileEffect.ProfileUpdateFailed(error))
                    }
                }
            }
        }
    }

    private suspend fun report(result: EmptyResult<ProfileError>, change: ProfileChange) {
        when (result) {
            is AppResult.Success -> _effects.send(ProfileEffect.ProfileUpdated(change))
            is AppResult.Failure -> _effects.send(ProfileEffect.ProfileUpdateFailed(result.error))
        }
    }

    // Notifications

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

    // Sign out

    private fun signOutUser() {
        if (isSigningOut.value || isAccountDeletionBusy()) return
        isSigningOut.value = true
        viewModelScope.launch {
            // On success the app root switches to the auth graph and this screen is disposed.
            if (signOut() is AppResult.Failure) {
                isSigningOut.value = false
                _effects.send(ProfileEffect.SignOutFailed)
            }
        }
    }

    // Delete account (ADR 0036)

    private fun requestDeleteAccountCode() {
        if (isSendingDeleteAccountCode.value || isSigningOut.value) return
        isSendingDeleteAccountCode.value = true
        viewModelScope.launch {
            when (val result = sendAccountDeletionCode()) {
                is AppResult.Success -> {
                    isSendingDeleteAccountCode.value = false
                    isDeleteAccountConfirmationVisible.value = false
                    sheet.value = ProfileSheet.DeleteAccount(
                        resendSecondsRemaining = DELETE_CODE_COOLDOWN_SECONDS,
                    )
                    startDeleteCodeCooldown()
                    _effects.send(ProfileEffect.DeleteAccountCodeSent)
                }
                is AppResult.Failure -> {
                    isSendingDeleteAccountCode.value = false
                    if (result.error == AccountDeletionError.EmailSendLimitReached) {
                        isDeleteAccountConfirmationVisible.value = false
                        sheet.value = ProfileSheet.DeleteAccount(
                            resendSecondsRemaining = DELETE_CODE_COOLDOWN_SECONDS,
                        )
                        startDeleteCodeCooldown()
                    }
                    _effects.send(ProfileEffect.DeleteAccountFailed(result.error))
                }
            }
        }
    }

    private fun resendDeleteAccountCode() {
        val open = sheet.value as? ProfileSheet.DeleteAccount ?: return
        if (open.isDeleting || open.isResendingCode || open.resendSecondsRemaining > 0) return
        sheet.value = open.copy(codeError = null, isResendingCode = true)
        viewModelScope.launch {
            when (val result = sendAccountDeletionCode()) {
                is AppResult.Success -> {
                    updateDeleteAccountSheet {
                        copy(
                            isResendingCode = false,
                            resendSecondsRemaining = DELETE_CODE_COOLDOWN_SECONDS,
                        )
                    }
                    startDeleteCodeCooldown()
                    _effects.send(ProfileEffect.DeleteAccountCodeSent)
                }
                is AppResult.Failure -> {
                    updateDeleteAccountSheet {
                        copy(
                            isResendingCode = false,
                            resendSecondsRemaining = if (result.error == AccountDeletionError.EmailSendLimitReached) {
                                DELETE_CODE_COOLDOWN_SECONDS
                            } else {
                                resendSecondsRemaining
                            },
                        )
                    }
                    if (result.error == AccountDeletionError.EmailSendLimitReached) {
                        startDeleteCodeCooldown()
                    }
                    _effects.send(ProfileEffect.DeleteAccountFailed(result.error))
                }
            }
        }
    }

    private fun confirmDeleteAccount(email: String, code: String) {
        val open = sheet.value as? ProfileSheet.DeleteAccount ?: return
        if (open.isDeleting || open.isResendingCode) return
        sheet.value = open.copy(emailError = null, codeError = null, isDeleting = true)
        viewModelScope.launch {
            // On success DeleteAccountUseCase signs out and the app root transitions to Auth,
            // disposing this screen while SessionLocalDataOwner erases local Room + file caches.
            when (
                val result = deleteAccount(
                    email = email,
                    currentAccountEmail = state.value.email,
                    code = code,
                )
            ) {
                is AppResult.Success -> {
                    deleteCodeCooldownJob?.cancel()
                    sheet.value = null
                }
                is AppResult.Failure -> when (val error = result.error) {
                    is AccountDeletionError.InvalidEmail -> updateDeleteAccountSheet {
                        copy(emailError = error.reason.toDeleteEmailError(), isDeleting = false)
                    }
                    AccountDeletionError.EmailMismatch -> updateDeleteAccountSheet {
                        copy(emailError = DeleteAccountEmailError.Mismatch, isDeleting = false)
                    }
                    is AccountDeletionError.InvalidCode -> updateDeleteAccountSheet {
                        copy(codeError = error.reason.toDeleteCodeError(), isDeleting = false)
                    }
                    AccountDeletionError.InvalidOrExpiredCode -> updateDeleteAccountSheet {
                        copy(codeError = DeleteAccountCodeError.InvalidOrExpired, isDeleting = false)
                    }
                    else -> {
                        updateDeleteAccountSheet { copy(isDeleting = false) }
                        _effects.send(ProfileEffect.DeleteAccountFailed(error))
                    }
                }
            }
        }
    }

    private fun startDeleteCodeCooldown() {
        deleteCodeCooldownJob?.cancel()
        deleteCodeCooldownJob = viewModelScope.launch {
            while (true) {
                delay(1_000L)
                val open = sheet.value as? ProfileSheet.DeleteAccount ?: break
                val next = (open.resendSecondsRemaining - 1).coerceAtLeast(0)
                updateDeleteAccountSheet { copy(resendSecondsRemaining = next) }
                if (next == 0) break
            }
        }
    }

    // DSAR data export (ADR 0037)

    private fun openRetentionSheet() {
        if (isBusyInSheet()) return
        openSheet(ProfileSheet.Retention)
    }

    private fun openDataExportSheet() {
        if (isBusyInSheet()) return
        val preferredMethod = latestDataExportJob.value?.deliveryMethod ?: DataExportDeliveryMethod.IN_APP
        openSheet(ProfileSheet.DataExport(deliveryMethod = preferredMethod))
        viewModelScope.launch { refreshLatestDataExportJob() }
    }

    private fun submitDataExportRequest() {
        val open = sheet.value as? ProfileSheet.DataExport ?: return
        if (open.isRequesting || open.isDownloading || latestDataExportJob.value?.isActive == true) return
        val method = open.deliveryMethod
        sheet.value = open.copy(isRequesting = true)
        viewModelScope.launch {
            when (val result = requestDataExport(method)) {
                is AppResult.Success -> {
                    updateDataExportSheet { copy(isRequesting = false) }
                    _effects.send(ProfileEffect.DataExportRequested(method))
                }
                is AppResult.Failure -> {
                    updateDataExportSheet { copy(isRequesting = false) }
                    _effects.send(ProfileEffect.DataExportFailed(result.error))
                }
            }
        }
    }

    private fun refreshDataExportStatus() {
        val open = sheet.value as? ProfileSheet.DataExport ?: return
        if (open.isRefreshing || open.isRequesting) return
        sheet.value = open.copy(isRefreshing = true)
        viewModelScope.launch {
            val result = refreshLatestDataExportJob()
            updateDataExportSheet { copy(isRefreshing = false) }
            if (result is AppResult.Failure) {
                _effects.send(ProfileEffect.DataExportFailed(result.error))
            }
        }
    }

    private fun downloadDataExport() {
        val open = sheet.value as? ProfileSheet.DataExport ?: return
        if (open.isDownloading || open.isRequesting) return
        val job = latestDataExportJob.value ?: return
        if (!job.canDownload) {
            viewModelScope.launch {
                _effects.send(ProfileEffect.DataExportFailed(DataExportError.ArchiveNotReady))
            }
            return
        }
        sheet.value = open.copy(isDownloading = true, downloadProgress = 0f)
        viewModelScope.launch {
            when (
                val result = downloadDataExportArchive(job) { progress ->
                    updateDataExportSheet { copy(downloadProgress = progress) }
                }
            ) {
                is AppResult.Success -> {
                    updateDataExportSheet { copy(isDownloading = false, downloadProgress = null) }
                    val fileName = job.fileName?.takeIf { it.isNotBlank() } ?: "metochat-export-${job.id}.zip"
                    _effects.send(
                        ProfileEffect.SaveDataExportArchive(
                            localPath = result.data,
                            fileName = fileName,
                        ),
                    )
                }
                is AppResult.Failure -> {
                    updateDataExportSheet { copy(isDownloading = false, downloadProgress = null) }
                    _effects.send(ProfileEffect.DataExportFailed(result.error))
                }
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
        const val USERNAME_LOOKUP_DEBOUNCE_MILLIS = 500L
        const val DELETE_CODE_COOLDOWN_SECONDS = 60
    }
}

private data class AccountActionsState(
    val isSigningOut: Boolean = false,
    val isSignOutConfirmationVisible: Boolean = false,
    val isDeleteAccountConfirmationVisible: Boolean = false,
    val isSendingDeleteAccountCode: Boolean = false,
    val stickerBackupStatus: StickerBackupStatus = StickerBackupStatus.UpToDate,
) {
    /** The dialog's count, read from the status so the two cannot drift apart. */
    val pendingStickerBackupChanges: Int
        get() = stickerBackupStatus.pendingChangeCount
}

private data class AppSettingsState(
    val notifications: NotificationSettingsUiState = NotificationSettingsUiState(),
    val theme: ThemePreference = ThemePreference.Default,
    val presenceVisibility: PresenceVisibility = PresenceVisibility.Default,
    val latestDataExportJob: DataExportJob? = null,
    val devices: ProfileDevicesUi = ProfileDevicesUi(),
)

private fun EmailValidationError.toDeleteEmailError(): DeleteAccountEmailError = when (this) {
    EmailValidationError.Blank -> DeleteAccountEmailError.Blank
    EmailValidationError.Invalid -> DeleteAccountEmailError.InvalidFormat
}

private fun CodeValidationError.toDeleteCodeError(): DeleteAccountCodeError = when (this) {
    CodeValidationError.Blank -> DeleteAccountCodeError.Blank
    CodeValidationError.Invalid -> DeleteAccountCodeError.InvalidFormat
}

/**
 * The names the details sheet starts from: the ones the user entered, or — for an account that
 * only has a display name from sign-up — that name split at its last space, which is right for
 * most names and is only a suggestion the user corrects once.
 */
private fun UserProfile?.names(fullName: String?): Pair<String?, String?> {
    if (this != null && firstName != null) return firstName to lastName
    val name = fullName?.trim().orEmpty()
    if (name.isEmpty()) return null to null
    val split = name.lastIndexOf(' ')
    return if (split <= 0) name to null else name.substring(0, split).trim() to name.substring(split + 1)
}
