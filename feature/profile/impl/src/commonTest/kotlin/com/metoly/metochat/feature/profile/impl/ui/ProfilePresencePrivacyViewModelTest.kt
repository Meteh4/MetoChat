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
import com.metoly.metochat.core.domain.sticker.ObserveStickerBackupStatusUseCase
import com.metoly.metochat.core.domain.sticker.RequestStickerBackupUseCase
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
import com.metoly.metochat.core.model.presence.PresenceError
import com.metoly.metochat.core.model.presence.PresenceVisibility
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
import kotlin.test.assertNull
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
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json

@OptIn(ExperimentalCoroutinesApi::class)
class ProfilePresencePrivacyViewModelTest {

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
    fun `opening presence privacy sheet refreshes visibility and persists selected options`() = runTest(dispatcher) {
        val store = FakePresencePrivacyStore(initial = PresenceVisibility.EVERYONE)
        val viewModel = createViewModel(store)
        advanceUntilIdle()
        assertEquals(1, store.refreshCalls)
        assertEquals(PresenceVisibility.EVERYONE, viewModel.state.value.presenceVisibility)

        viewModel.onAction(ProfileAction.OpenPresencePrivacyClicked)
        advanceUntilIdle()
        assertEquals(ProfileSheet.PresencePrivacy, viewModel.state.value.sheet)
        assertEquals(2, store.refreshCalls)

        viewModel.onAction(ProfileAction.PresenceVisibilitySelected(PresenceVisibility.FRIENDS))
        advanceUntilIdle()
        assertEquals(PresenceVisibility.FRIENDS, viewModel.state.value.presenceVisibility)
        assertEquals(ProfileSheet.PresencePrivacy, viewModel.state.value.sheet)

        viewModel.onAction(ProfileAction.PresenceVisibilitySelected(PresenceVisibility.NOBODY))
        advanceUntilIdle()
        assertEquals(PresenceVisibility.NOBODY, viewModel.state.value.presenceVisibility)
        assertEquals(listOf(PresenceVisibility.FRIENDS, PresenceVisibility.NOBODY), store.saved)

        viewModel.onAction(ProfileAction.SheetDismissed)
        advanceUntilIdle()
        assertNull(viewModel.state.value.sheet)
    }

    @Test
    fun `server failure when updating visibility emits PresenceVisibilityFailed and preserves stored state`() =
        runTest(dispatcher) {
            val store = FakePresencePrivacyStore(initial = PresenceVisibility.FRIENDS).apply {
                failure = PresenceError.Network
            }
            val viewModel = createViewModel(store)
            advanceUntilIdle()

            viewModel.onAction(ProfileAction.PresenceVisibilitySelected(PresenceVisibility.NOBODY))
            advanceUntilIdle()

            assertEquals(PresenceVisibility.FRIENDS, viewModel.state.value.presenceVisibility)
            assertEquals(
                ProfileEffect.PresenceVisibilityFailed(PresenceError.Network),
                viewModel.effects.first(),
            )
        }

    @Test
    fun `restoring PresencePrivacy sheet after process death reopens cleanly`() = runTest(dispatcher) {
        val store = FakePresencePrivacyStore(initial = PresenceVisibility.NOBODY)
        val viewModel = createViewModel(store)

        val encoded = Json.encodeToString<ProfileSheet>(ProfileSheet.PresencePrivacy)
        viewModel.onAction(ProfileAction.SheetRestored(Json.decodeFromString<ProfileSheet>(encoded)))
        advanceUntilIdle()

        assertEquals(ProfileSheet.PresencePrivacy, viewModel.state.value.sheet)
        assertEquals(PresenceVisibility.NOBODY, viewModel.state.value.presenceVisibility)
    }

    private fun TestScope.createViewModel(store: FakePresencePrivacyStore): ProfileViewModel {
        val sessionRepository = object : SessionRepository {
            override val authState: StateFlow<AuthState> = MutableStateFlow(
                AuthState.SignedIn(AuthUser(id = "user-1", email = "user@example.com")),
            )
            override suspend fun sendReauthenticationCode(): EmptyResult<AuthError> = AppResult.Success(Unit)
            override suspend fun signOut(): EmptyResult<AuthError> = AppResult.Success(Unit)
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
            override suspend fun deleteAccount(email: String, code: String): EmptyResult<AccountDeletionError> =
                AppResult.Success(Unit)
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
            ): AppResult<DataExportJob, DataExportError> = AppResult.Failure(DataExportError.Unknown)
            override suspend fun downloadExportArchive(
                job: DataExportJob,
                onProgress: (Float?) -> Unit,
            ): AppResult<String, DataExportError> = AppResult.Failure(DataExportError.Unknown)
        }
        val deviceSessionRepository = object : DeviceSessionRepository {
            override val sessions: StateFlow<List<DeviceSession>?> = MutableStateFlow(null)
            override suspend fun refresh(): EmptyResult<DeviceSessionError> = AppResult.Success(Unit)
            override suspend fun revoke(deviceSessionId: String): EmptyResult<DeviceSessionError> =
                AppResult.Success(Unit)
            override suspend fun revokeOthers(): AppResult<Int, DeviceSessionError> = AppResult.Success(0)
        }
        val stickerBackup = FakeStickerBackupRepository()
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
            signOut = SignOutUseCase(sessionRepository, pushRegistration, store),
            observeStickerBackupStatus = ObserveStickerBackupStatusUseCase(stickerBackup),
            requestStickerBackup = RequestStickerBackupUseCase(stickerBackup),
            sendAccountDeletionCode = SendAccountDeletionCodeUseCase(sessionRepository),
            deleteAccount = DeleteAccountUseCase(profileRepository, sessionRepository),
            observeLatestDataExportJob = ObserveLatestDataExportJobUseCase(dataExportRepository),
            refreshLatestDataExportJob = RefreshLatestDataExportJobUseCase(dataExportRepository),
            requestDataExport = RequestDataExportUseCase(dataExportRepository),
            downloadDataExportArchive = DownloadDataExportArchiveUseCase(dataExportRepository),
            observeDeviceSessions = ObserveDeviceSessionsUseCase(deviceSessionRepository),
            refreshDeviceSessions = RefreshDeviceSessionsUseCase(deviceSessionRepository),
            observePresenceVisibility = ObservePresenceVisibilityUseCase(store),
            refreshPresenceVisibility = RefreshPresenceVisibilityUseCase(store),
            setPresenceVisibility = SetPresenceVisibilityUseCase(store),
        )
        backgroundScope.launch { viewModel.state.collect {} }
        return viewModel
    }

    private class FakePresencePrivacyStore(
        initial: PresenceVisibility = PresenceVisibility.Default,
    ) : PresenceRepository {
        private val state = MutableStateFlow(initial)
        val saved = mutableListOf<PresenceVisibility>()
        var refreshCalls = 0
        var failure: PresenceError? = null

        override fun observeOnlineUserIds(): Flow<Set<UserId>> = emptyFlow()

        override fun observeOwnVisibility(): StateFlow<PresenceVisibility> = state

        override suspend fun refreshOwnVisibility(): AppResult<PresenceVisibility, PresenceError> {
            refreshCalls++
            return AppResult.Success(state.value)
        }

        override suspend fun setOwnVisibility(visibility: PresenceVisibility): EmptyResult<PresenceError> {
            failure?.let { return AppResult.Failure(it) }
            saved += visibility
            state.value = visibility
            return AppResult.Success(Unit)
        }
    }
}
