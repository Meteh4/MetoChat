@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.domain.auth.usecase.ObserveAuthStateUseCase
import com.metoly.metochat.core.domain.auth.usecase.SignOutUseCase
import com.metoly.metochat.core.domain.notification.PushMessaging
import com.metoly.metochat.core.domain.notification.repository.NotificationRepository
import com.metoly.metochat.core.domain.notification.repository.PushRegistrationRepository
import com.metoly.metochat.core.domain.notification.usecase.ObserveNotificationPreferencesUseCase
import com.metoly.metochat.core.domain.notification.usecase.ObservePushChannelUseCase
import com.metoly.metochat.core.domain.notification.usecase.ObservePushPermissionUseCase
import com.metoly.metochat.core.domain.notification.usecase.SyncPushRegistrationUseCase
import com.metoly.metochat.core.domain.notification.usecase.UpdateNotificationPreferencesUseCase
import com.metoly.metochat.core.domain.presence.repository.PresenceRepository
import com.metoly.metochat.core.domain.presence.usecase.ObservePresenceVisibilityUseCase
import com.metoly.metochat.core.domain.presence.usecase.RefreshPresenceVisibilityUseCase
import com.metoly.metochat.core.domain.presence.usecase.SetPresenceVisibilityUseCase
import com.metoly.metochat.core.domain.settings.repository.ThemePreferencesRepository
import com.metoly.metochat.core.domain.settings.usecase.ObserveThemePreferenceUseCase
import com.metoly.metochat.core.domain.settings.usecase.SetThemePreferenceUseCase
import com.metoly.metochat.core.domain.user.repository.DataExportRepository
import com.metoly.metochat.core.domain.user.repository.DeviceSessionRepository
import com.metoly.metochat.core.domain.user.repository.ProfileRepository
import com.metoly.metochat.core.domain.user.repository.UserRepository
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
import com.metoly.metochat.core.model.auth.AuthError
import com.metoly.metochat.core.model.auth.AuthState
import com.metoly.metochat.core.model.auth.AuthUser
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.notification.NotificationError
import com.metoly.metochat.core.model.notification.NotificationPreferences
import com.metoly.metochat.core.model.notification.PushPermission
import com.metoly.metochat.core.model.notification.PushPlatform
import com.metoly.metochat.core.model.settings.ThemePreference
import com.metoly.metochat.core.model.user.AccountDeletionError
import com.metoly.metochat.core.model.user.DataExportDeliveryMethod
import com.metoly.metochat.core.model.user.DataExportError
import com.metoly.metochat.core.model.user.DataExportJob
import com.metoly.metochat.core.model.user.DeviceSession
import com.metoly.metochat.core.model.user.DeviceSessionError
import com.metoly.metochat.core.model.user.ProfileDetails
import com.metoly.metochat.core.model.user.ProfileError
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.model.user.UserProfile
import com.metoly.metochat.core.model.user.UsernameAvailability
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json

@OptIn(ExperimentalCoroutinesApi::class)
class ProfileAccountDeletionViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `requesting deletion code closes confirmation dialog and opens DeleteAccount sheet with cooldown`() =
        runTest(dispatcher) {
            val harness = createHarness()

            harness.viewModel.onAction(ProfileAction.DeleteAccountClicked)
            runCurrent()
            assertTrue(harness.viewModel.state.value.isDeleteAccountConfirmationVisible)

            harness.viewModel.onAction(ProfileAction.RequestDeleteAccountCode)
            runCurrent()

            assertFalse(harness.viewModel.state.value.isDeleteAccountConfirmationVisible)
            val sheet = harness.viewModel.state.value.sheet as ProfileSheet.DeleteAccount
            assertEquals(60, sheet.resendSecondsRemaining)
            assertEquals(ProfileEffect.DeleteAccountCodeSent, harness.viewModel.effects.first())

            advanceTimeBy(3_000L)
            runCurrent()
            assertEquals(57, (harness.viewModel.state.value.sheet as ProfileSheet.DeleteAccount).resendSecondsRemaining)

            harness.viewModel.onAction(ProfileAction.SheetDismissed)
            runCurrent()
            assertNull(harness.viewModel.state.value.sheet)
        }

    @Test
    fun `confirming deletion validates fields, clears errors on edit, and signs out on success`() =
        runTest(dispatcher) {
            val harness = createHarness()

            harness.viewModel.onAction(ProfileAction.RequestDeleteAccountCode)
            runCurrent()

            // Client-side mismatch before touching the remote RPC.
            harness.viewModel.onAction(
                ProfileAction.ConfirmDeleteAccount(email = "wrong@example.com", code = "123456"),
            )
            runCurrent()
            assertEquals(
                DeleteAccountEmailError.Mismatch,
                (harness.viewModel.state.value.sheet as ProfileSheet.DeleteAccount).emailError,
            )
            assertEquals(0, harness.deleteCalls.size)

            harness.viewModel.onAction(ProfileAction.DeleteAccountEmailEdited)
            runCurrent()
            assertNull((harness.viewModel.state.value.sheet as ProfileSheet.DeleteAccount).emailError)

            // Server-side expired OTP surfaces inline on the code field.
            harness.deleteResult = AppResult.Failure(AccountDeletionError.InvalidOrExpiredCode)
            harness.viewModel.onAction(
                ProfileAction.ConfirmDeleteAccount(email = "user@example.com", code = "123456"),
            )
            runCurrent()
            assertEquals(
                DeleteAccountCodeError.InvalidOrExpired,
                (harness.viewModel.state.value.sheet as ProfileSheet.DeleteAccount).codeError,
            )
            assertEquals(0, harness.signOutCount)

            harness.viewModel.onAction(ProfileAction.DeleteAccountCodeEdited)
            runCurrent()
            assertNull((harness.viewModel.state.value.sheet as ProfileSheet.DeleteAccount).codeError)

            // Valid email + OTP deletes the account, closes the sheet, and signs out.
            harness.deleteResult = AppResult.Success(Unit)
            harness.viewModel.onAction(
                ProfileAction.ConfirmDeleteAccount(email = " User@Example.com ", code = " 12345678 "),
            )
            advanceUntilIdle()

            assertNull(harness.viewModel.state.value.sheet)
            assertEquals(listOf("user@example.com" to "12345678"), harness.deleteCalls)
            assertEquals(1, harness.signOutCount)
        }

    @Test
    fun `restoring DeleteAccount sheet after process death clears transient in-flight flags`() =
        runTest(dispatcher) {
            val harness = createHarness()
            val encoded = Json.encodeToString<ProfileSheet>(
                ProfileSheet.DeleteAccount(
                    emailError = DeleteAccountEmailError.Mismatch,
                    resendSecondsRemaining = 42,
                    isResendingCode = true,
                    isDeleting = true,
                ),
            )

            harness.viewModel.onAction(ProfileAction.SheetRestored(Json.decodeFromString<ProfileSheet>(encoded)))
            advanceUntilIdle()

            val restored = harness.viewModel.state.value.sheet as ProfileSheet.DeleteAccount
            assertEquals(DeleteAccountEmailError.Mismatch, restored.emailError)
            assertEquals(0, restored.resendSecondsRemaining)
            assertFalse(restored.isResendingCode)
            assertFalse(restored.isDeleting)
        }

    private fun TestScope.createHarness(): Harness {
        val harness = Harness()
        val sessionRepository = object : SessionRepository {
            override val authState: StateFlow<AuthState> = MutableStateFlow(
                AuthState.SignedIn(AuthUser(id = "user-1", email = "user@example.com")),
            )
            override suspend fun sendReauthenticationCode(): EmptyResult<AuthError> = harness.sendCodeResult
            override suspend fun signOut(): EmptyResult<AuthError> {
                harness.signOutCount++
                return AppResult.Success(Unit)
            }
        }
        val userRepository = object : UserRepository {
            override fun observeCurrentUserProfile(): Flow<UserProfile?> = flowOf(null)
            override suspend fun findByUsername(username: String): AppResult<UserProfile?, FriendError> =
                AppResult.Success(null)
            override suspend fun getProfile(userId: UserId): AppResult<UserProfile?, FriendError> =
                AppResult.Success(null)
        }
        val profileRepository = object : ProfileRepository {
            override suspend fun updateDetails(details: ProfileDetails): EmptyResult<ProfileError> =
                AppResult.Success(Unit)
            override suspend fun updateBio(bio: String?): EmptyResult<ProfileError> = AppResult.Success(Unit)
            override suspend fun updateAvatar(photo: LocalFile): EmptyResult<ProfileError> = AppResult.Success(Unit)
            override suspend fun removeAvatar(): EmptyResult<ProfileError> = AppResult.Success(Unit)
            override suspend fun checkUsernameAvailability(
                username: String,
            ): AppResult<UsernameAvailability, ProfileError> =
                AppResult.Success(UsernameAvailability.Available)

            override suspend fun deleteAccount(
                email: String,
                code: String,
            ): EmptyResult<AccountDeletionError> {
                harness.deleteCalls += email to code
                return harness.deleteResult
            }
        }
        val notificationRepository = object : NotificationRepository {
            override fun observePreferences(): Flow<AppResult<NotificationPreferences, NotificationError>> =
                flowOf(AppResult.Success(NotificationPreferences.Default))

            override suspend fun updatePreferences(
                preferences: NotificationPreferences,
            ): EmptyResult<NotificationError> = AppResult.Success(Unit)

            override suspend fun setConversationMuted(
                conversationId: ConversationId,
                mutedUntil: Instant?,
            ): EmptyResult<ConversationError> = AppResult.Success(Unit)
        }
        val pushMessaging = object : PushMessaging {
            override val isSupported: Boolean = false
            override val platform: PushPlatform = PushPlatform.Desktop
            override fun observePermission(): Flow<PushPermission> = flowOf(PushPermission.Granted)
            override fun observeTarget(): Flow<String?> = flowOf(null)
            override suspend fun requestRegistration() = Unit
        }
        val pushRegistration = object : PushRegistrationRepository {
            override suspend fun sync(): EmptyResult<NotificationError> = AppResult.Success(Unit)
            override suspend fun removeCurrentTarget(): EmptyResult<NotificationError> = AppResult.Success(Unit)
        }
        val themeStore = object : ThemePreferencesRepository {
            override val themePreference: StateFlow<ThemePreference> = MutableStateFlow(ThemePreference.Default)
            override suspend fun setThemePreference(theme: ThemePreference) = Unit
        }
        val dataExportRepository = object : DataExportRepository {
            override val latestJob: StateFlow<DataExportJob?> = MutableStateFlow(null)
            override suspend fun refreshLatestJob(): AppResult<DataExportJob?, DataExportError> =
                AppResult.Success(null)
            override suspend fun requestExport(
                deliveryMethod: DataExportDeliveryMethod,
            ): AppResult<DataExportJob, DataExportError> =
                AppResult.Failure(DataExportError.Unknown)
            override suspend fun downloadExportArchive(
                job: DataExportJob,
                onProgress: (Float?) -> Unit,
            ): AppResult<String, DataExportError> =
                AppResult.Failure(DataExportError.Unknown)
        }
        val deviceSessionRepository = object : DeviceSessionRepository {
            override val sessions: StateFlow<List<DeviceSession>?> = MutableStateFlow(null)
            override suspend fun refresh(): EmptyResult<DeviceSessionError> = AppResult.Success(Unit)
            override suspend fun revoke(deviceSessionId: String): EmptyResult<DeviceSessionError> =
                AppResult.Success(Unit)
            override suspend fun revokeOthers(): AppResult<Int, DeviceSessionError> = AppResult.Success(0)
        }
        val presenceRepository = object : PresenceRepository {
            override fun observeOnlineUserIds(): Flow<Set<UserId>> = emptyFlow()
        }
        val viewModel = ProfileViewModel(
            observeAuthState = ObserveAuthStateUseCase(sessionRepository),
            observeCurrentUserProfile = ObserveCurrentUserProfileUseCase(userRepository),
            observeNotificationPreferences = ObserveNotificationPreferencesUseCase(notificationRepository),
            updateNotificationPreferences = UpdateNotificationPreferencesUseCase(notificationRepository),
            observePushPermission = ObservePushPermissionUseCase(pushMessaging),
            observePushChannel = ObservePushChannelUseCase(pushMessaging),
            syncPushRegistration = SyncPushRegistrationUseCase(pushRegistration),
            observeThemePreference = ObserveThemePreferenceUseCase(themeStore),
            setThemePreference = SetThemePreferenceUseCase(themeStore),
            updateProfileDetails = UpdateProfileDetailsUseCase(profileRepository),
            updateBio = UpdateBioUseCase(profileRepository),
            updateAvatar = UpdateAvatarUseCase(profileRepository),
            removeAvatar = RemoveAvatarUseCase(profileRepository),
            checkUsernameAvailability = CheckUsernameAvailabilityUseCase(profileRepository),
            signOut = SignOutUseCase(sessionRepository, pushRegistration, presenceRepository),
            sendAccountDeletionCode = SendAccountDeletionCodeUseCase(sessionRepository),
            deleteAccount = DeleteAccountUseCase(profileRepository, sessionRepository),
            observeLatestDataExportJob = ObserveLatestDataExportJobUseCase(dataExportRepository),
            refreshLatestDataExportJob = RefreshLatestDataExportJobUseCase(dataExportRepository),
            requestDataExport = RequestDataExportUseCase(dataExportRepository),
            downloadDataExportArchive = DownloadDataExportArchiveUseCase(dataExportRepository),
            observeDeviceSessions = ObserveDeviceSessionsUseCase(deviceSessionRepository),
            refreshDeviceSessions = RefreshDeviceSessionsUseCase(deviceSessionRepository),
            observePresenceVisibility = ObservePresenceVisibilityUseCase(presenceRepository),
            refreshPresenceVisibility = RefreshPresenceVisibilityUseCase(presenceRepository),
            setPresenceVisibility = SetPresenceVisibilityUseCase(presenceRepository),
        )
        backgroundScope.launch { viewModel.state.collect {} }
        harness.viewModel = viewModel
        return harness
    }

    private class Harness {
        lateinit var viewModel: ProfileViewModel
        var sendCodeResult: EmptyResult<AuthError> = AppResult.Success(Unit)
        var deleteResult: EmptyResult<AccountDeletionError> = AppResult.Success(Unit)
        val deleteCalls = mutableListOf<Pair<String, String>>()
        var signOutCount = 0
    }
}
