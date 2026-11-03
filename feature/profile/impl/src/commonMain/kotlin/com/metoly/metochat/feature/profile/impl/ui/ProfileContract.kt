@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.notification.PushPermission
import com.metoly.metochat.core.model.notification.PushPlatform
import com.metoly.metochat.core.model.presence.PresenceError
import com.metoly.metochat.core.model.presence.PresenceVisibility
import com.metoly.metochat.core.model.settings.ThemePreference
import com.metoly.metochat.core.model.sticker.StickerBackupStatus
import com.metoly.metochat.core.model.user.AccountDeletionError
import com.metoly.metochat.core.model.user.DataExportDeliveryMethod
import com.metoly.metochat.core.model.user.DataExportError
import com.metoly.metochat.core.model.user.DataExportJob
import com.metoly.metochat.core.model.user.ProfileError
import kotlinx.serialization.Serializable

/**
 * @property username the handle without the "@", what the details sheet starts from.
 * @property nickname the handle including the "@" prefix, once the profile has loaded.
 * @property firstName the given name the user entered; `null` until they edited their profile.
 *   The details sheet then starts from the [fullName] split at its last space.
 * @property bio the short text the user wrote about themselves; `null` or blank when none.
 * @property isAvatarUpdating a photo is being uploaded or removed; the avatar's edit button shows
 *   a progress ring and the photo stays as it was until the server confirmed the change.
 * @property sheet the open profile overlay (glass sheet or full-screen photo), `null` when none (ADR 0017).
 * @property isSignOutConfirmationVisible logging out is confirmed first: it is easy to hit and
 * costs a new sign-in (and the offline cache) to undo.
 * @property pendingStickerBackupChanges sticker-library changes this device has not backed up yet
 *   (ADR 0041), read from [stickerBackupStatus]. While it is above zero, logging out is confirmed
 *   as a destructive action and the dialog says that those changes cannot be recovered.
 * @property stickerBackupStatus the same fact with its reason, so the profile can tell "on its way"
 *   from "waiting for a connection" and offer the retry only when a tap can help (ADR 0041).
 * @property notifications the notification settings of this account and this device (ADR 0013).
 * @property devices how many devices the account is signed in on; `null` until the server said.
 */
@Immutable
@Serializable
internal data class ProfileUiState(
    val userId: String? = null,
    val username: String? = null,
    val nickname: String? = null,
    val fullName: String? = null,
    val firstName: String? = null,
    val lastName: String? = null,
    val bio: String? = null,
    val email: String? = null,
    val avatarUrl: String? = null,
    val isAvatarUpdating: Boolean = false,
    val sheet: ProfileSheet? = null,
    val isSigningOut: Boolean = false,
    val isSignOutConfirmationVisible: Boolean = false,
    val pendingStickerBackupChanges: Int = 0,
    val stickerBackupStatus: StickerBackupStatus = StickerBackupStatus.UpToDate,
    val isDeleteAccountConfirmationVisible: Boolean = false,
    val isSendingDeleteAccountCode: Boolean = false,
    val latestDataExportJob: DataExportJob? = null,
    val notifications: NotificationSettingsUiState = NotificationSettingsUiState(),
    val theme: ThemePreference = ThemePreference.Default,
    val presenceVisibility: PresenceVisibility = PresenceVisibility.Default,
    val devices: ProfileDevicesUi = ProfileDevicesUi(),
) {
    val isDeletingAccount: Boolean
        get() = isSendingDeleteAccountCode || (sheet as? ProfileSheet.DeleteAccount)?.isDeleting == true
}

/**
 * The Devices row's summary (ADR 0038): the count is `null` until the server's first answer, so the
 * row can say "where you are signed in" instead of a count it does not have yet.
 */
@Immutable
@Serializable
internal data class ProfileDevicesUi(
    val signedInDeviceCount: Int? = null,
)

/** The profile screen's transient overlays; only one sheet or photo viewer is open at a time. */
@Serializable
internal sealed interface ProfileSheet {

    /** Choose a new profile photo or remove the current one. */
    @Serializable
    data object Photo : ProfileSheet

    /** Only display the photo if its signed-in owner and current URL still match after restore. */
    @Immutable
    @Serializable
    data class PhotoPreview(val ownerId: String, val url: String) : ProfileSheet

    /**
     * First name, last name and username. The text lives in the sheet's fields; the view model
     * keeps what it decided about them: a field's error (cleared as soon as the field is edited
     * again), whether the typed username is still free, and whether a save is on its way.
     */
    @Serializable
    data class Details(
        val firstNameError: ProfileFieldError? = null,
        val lastNameError: ProfileFieldError? = null,
        val usernameError: ProfileFieldError? = null,
        val usernameAvailability: UsernameAvailabilityUi = UsernameAvailabilityUi.Unknown,
        val isSaving: Boolean = false,
    ) : ProfileSheet

    @Serializable
    data class Bio(
        val error: ProfileFieldError? = null,
        val isSaving: Boolean = false,
    ) : ProfileSheet

    /** The notification settings, as they were on the screen before (ADR 0013). */
    @Serializable
    data object Notifications : ProfileSheet

    /** How this device chooses between light and dark surfaces (ADR 0035). */
    @Serializable
    data object Theme : ProfileSheet

    /** Who may see online status and last-seen activity (ADR 0039). */
    @Serializable
    data object PresencePrivacy : ProfileSheet

    /**
     * Second-stage email + OTP verification glass sheet for permanent account deletion (ADR 0036).
     */
    @Immutable
    @Serializable
    data class DeleteAccount(
        val emailError: DeleteAccountEmailError? = null,
        val codeError: DeleteAccountCodeError? = null,
        val resendSecondsRemaining: Int = 0,
        val isResendingCode: Boolean = false,
        val isDeleting: Boolean = false,
    ) : ProfileSheet

    /** Informational policy sheet; server-wide retention is not a per-account setting. */
    @Serializable
    data object Retention : ProfileSheet

    /** The accounts the user blocked, where one can be unblocked (ADR 0029 §3). */
    @Serializable
    data object BlockedUsers : ProfileSheet

    /**
     * Glass sheet for requesting, inspecting, and downloading a DSAR personal data archive (ADR 0037).
     */
    @Immutable
    @Serializable
    data class DataExport(
        val deliveryMethod: DataExportDeliveryMethod = DataExportDeliveryMethod.IN_APP,
        val isRequesting: Boolean = false,
        val isRefreshing: Boolean = false,
        val isDownloading: Boolean = false,
        val downloadProgress: Float? = null,
    ) : ProfileSheet
}

/** Why the email confirmation field of the account-deletion sheet was refused (ADR 0036). */
@Serializable
internal enum class DeleteAccountEmailError {
    Blank,
    InvalidFormat,
    Mismatch,
}

/** Why the OTP verification code field of the account-deletion sheet was refused (ADR 0036). */
@Serializable
internal enum class DeleteAccountCodeError {
    Blank,
    InvalidFormat,
    InvalidOrExpired,
}

/** Why a field of the details or bio sheet was refused; the sheet words it per field. */
@Serializable
internal enum class ProfileFieldError {
    Blank,
    TooShort,
    TooLong,
    Invalid,
    Taken,
}

/**
 * What the server said about the username being typed, shown under the field while the user is
 * still choosing. [Unknown] covers the user's own current handle and a handle that does not pass
 * the rules yet, when there is nothing to ask the server.
 */
@Serializable
internal enum class UsernameAvailabilityUi {
    Unknown,
    Checking,
    Available,
    Taken,
}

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
    val mentionsEnabled: Boolean = true,
    val previewEnabled: Boolean = true,
    val isSaving: Boolean = false,
)

@Serializable
internal sealed interface ProfileAction {

    // Profile photo

    /** The pencil on the avatar: opens the photo sheet, or the picker right away when there is no photo. */
    @Serializable
    data object EditPhotoClicked : ProfileAction

    /** The existing photo (not the pencil) opens a full-screen, zoomable preview. */
    @Serializable
    data object OpenPhotoPreviewClicked : ProfileAction

    @Serializable
    data object ChoosePhotoClicked : ProfileAction

    /** The screen copied the picked image into the app's cache; the file is the view model's now. */
    @Serializable
    data class PhotoPicked(val photo: LocalFile) : ProfileAction

    @Serializable
    data object RemovePhotoClicked : ProfileAction

    // Sheets

    @Serializable
    data object OpenDetailsClicked : ProfileAction

    @Serializable
    data object OpenBioClicked : ProfileAction

    @Serializable
    data object OpenNotificationsClicked : ProfileAction

    @Serializable
    data object OpenThemeClicked : ProfileAction

    @Serializable
    data object OpenPresencePrivacyClicked : ProfileAction

    /** Opens the blocked-accounts management sheet (ADR 0029 §3). */
    @Serializable
    data object OpenBlockedUsersClicked : ProfileAction

    /** Restores an open sheet from saved UI state after OS process death. */
    @Serializable
    data class SheetRestored(val sheet: ProfileSheet) : ProfileAction

    @Serializable
    data object SheetDismissed : ProfileAction

    // Profile information

    @Serializable
    data object FirstNameEdited : ProfileAction

    @Serializable
    data object LastNameEdited : ProfileAction

    /** Carries the text so the availability of the handle can be looked up while typing. */
    @Serializable
    data class UsernameEdited(val username: String) : ProfileAction

    @Serializable
    data class SaveDetails(val firstName: String, val lastName: String, val username: String) : ProfileAction

    // Bio

    @Serializable
    data object BioEdited : ProfileAction

    @Serializable
    data class SaveBio(val bio: String) : ProfileAction

    // Sign out

    /** Asks for confirmation. */
    @Serializable
    data object SignOutClicked : ProfileAction

    @Serializable
    data object SignOutConfirmed : ProfileAction

    @Serializable
    data object SignOutDismissed : ProfileAction

    /**
     * "Sync now" on the sticker-backup notice: asks the synchronizer for an attempt rather than
     * waiting for the next automatic trigger (ADR 0041).
     */
    @Serializable
    data object SyncStickerBackupClicked : ProfileAction

    // Delete account (ADR 0036)

    /** Opens the first-stage destructive warning dialog. */
    @Serializable
    data object DeleteAccountClicked : ProfileAction

    /** Dismisses the first-stage destructive warning dialog. */
    @Serializable
    data object DeleteAccountConfirmationDismissed : ProfileAction

    /** Confirms the first-stage dialog: sends a verification code to the user's email and opens the sheet. */
    @Serializable
    data object RequestDeleteAccountCode : ProfileAction

    @Serializable
    data object DeleteAccountEmailEdited : ProfileAction

    @Serializable
    data object DeleteAccountCodeEdited : ProfileAction

    @Serializable
    data object ResendDeleteAccountCode : ProfileAction

    @Serializable
    data class ConfirmDeleteAccount(val email: String, val code: String) : ProfileAction

    // Notifications

    @Serializable
    data class MessagesToggled(val enabled: Boolean) : ProfileAction

    @Serializable
    data class GroupsToggled(val enabled: Boolean) : ProfileAction

    @Serializable
    data class FriendRequestsToggled(val enabled: Boolean) : ProfileAction

    /** A mention stops overriding the group switch and the chat's mute (ADR 0040). */
    @Serializable
    data class MentionsToggled(val enabled: Boolean) : ProfileAction

    @Serializable
    data class MessagePreviewToggled(val enabled: Boolean) : ProfileAction

    /** The user answered the system prompt (asked by the screen right before this). */
    @Serializable
    data class NotificationPermissionAnswered(val granted: Boolean) : ProfileAction

    // Appearance

    @Serializable
    data class ThemeSelected(val theme: ThemePreference) : ProfileAction

    // Presence & last-seen privacy (ADR 0039)

    @Serializable
    data class PresenceVisibilitySelected(val visibility: PresenceVisibility) : ProfileAction

    /** Data retention: opens the retention sheet. */
    @Serializable
    data object OpenRetentionClicked : ProfileAction

    // DSAR data export (ADR 0037)

    @Serializable
    data object OpenDataExportClicked : ProfileAction

    @Serializable
    data class SelectDataExportDeliveryMethod(val method: DataExportDeliveryMethod) : ProfileAction

    @Serializable
    data object SubmitDataExportRequest : ProfileAction

    @Serializable
    data object RefreshDataExportStatus : ProfileAction

    @Serializable
    data object DownloadDataExport : ProfileAction

    @Serializable
    data object DataExportSavedToDevice : ProfileAction

    @Serializable
    data object DataExportSaveToDeviceFailed : ProfileAction
}

@Serializable
internal sealed interface ProfileEffect {

    /** Open the platform's image picker; the screen owns the picker (FileKit) and reports back. */
    @Serializable
    data object LaunchPhotoPicker : ProfileEffect

    /** A change to the profile was stored; the screen confirms it briefly. */
    @Serializable
    data class ProfileUpdated(val change: ProfileChange) : ProfileEffect

    /** A change to the profile was refused for a reason no field can show (offline, session, photo). */
    @Serializable
    data class ProfileUpdateFailed(val error: ProfileError) : ProfileEffect

    @Serializable
    data object SignOutFailed : ProfileEffect

    /** A notification switch could not be stored (offline, expired session, refused device). */
    @Serializable
    data class NotificationSettingsFailed(val reason: NotificationFailureReason) : ProfileEffect

    /** Notifications were switched on, but the system still hides them. */
    @Serializable
    data object NotificationsHiddenBySystem : ProfileEffect

    /** Saving the presence & last-seen visibility setting failed on the server (ADR 0039). */
    @Serializable
    data class PresenceVisibilityFailed(val error: PresenceError) : ProfileEffect

    /** A verification code for account deletion was sent to the user's email (ADR 0036). */
    @Serializable
    data object DeleteAccountCodeSent : ProfileEffect

    /** Sending a code or deleting the account failed for a non-field reason (ADR 0036). */
    @Serializable
    data class DeleteAccountFailed(val error: AccountDeletionError) : ProfileEffect

    /** A DSAR data export job was enqueued (ADR 0037). */
    @Serializable
    data class DataExportRequested(val deliveryMethod: DataExportDeliveryMethod) : ProfileEffect

    /** Open the system "Save as…" file dialog for the downloaded `.zip` archive (ADR 0037). */
    @Serializable
    data class SaveDataExportArchive(val localPath: String, val fileName: String) : ProfileEffect

    /** The user saved the downloaded `.zip` archive to their device (ADR 0037). */
    @Serializable
    data object DataExportSaved : ProfileEffect

    /** Copying the `.zip` archive to the user's chosen destination failed (ADR 0037). */
    @Serializable
    data object DataExportSaveFailed : ProfileEffect

    /** Requesting, refreshing, or downloading a DSAR data export failed (ADR 0037). */
    @Serializable
    data class DataExportFailed(val error: DataExportError) : ProfileEffect
}

/** Which part of the profile a confirmed change was about; the screen words it. */
@Serializable
internal enum class ProfileChange {
    Details,
    Bio,
    Photo,
    PhotoRemoved,
}

/** Why a notification setting did not change; the screen words it. */
@Serializable
internal enum class NotificationFailureReason {
    Network,
    SessionExpired,
    Device,
    Unknown,
}

/** Clears transient in-flight network flags that lost their coroutine during OS process death. */
internal fun ProfileSheet.sanitizedAfterProcessDeath(): ProfileSheet = when (this) {
    is ProfileSheet.Details -> copy(
        usernameAvailability = UsernameAvailabilityUi.Unknown,
        isSaving = false,
    )
    is ProfileSheet.Bio -> copy(isSaving = false)
    is ProfileSheet.DeleteAccount -> copy(
        resendSecondsRemaining = 0,
        isResendingCode = false,
        isDeleting = false,
    )
    is ProfileSheet.DataExport -> copy(
        isRequesting = false,
        isRefreshing = false,
        isDownloading = false,
        downloadProgress = null,
    )
    ProfileSheet.Photo,
    is ProfileSheet.PhotoPreview,
    ProfileSheet.Notifications,
    ProfileSheet.Theme,
    ProfileSheet.PresencePrivacy,
    ProfileSheet.Retention,
    ProfileSheet.BlockedUsers,
    -> this
}

