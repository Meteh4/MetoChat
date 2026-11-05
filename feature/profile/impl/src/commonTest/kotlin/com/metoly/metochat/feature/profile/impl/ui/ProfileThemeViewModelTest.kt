@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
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
class ProfileThemeViewModelTest {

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
    fun `initial state mirrors persisted theme before any coroutine runs`() = runTest(dispatcher) {
        val themeStore = FakeThemePreferencesStore(initial = ThemePreference.Dark)
        val viewModel = createViewModel(themeStore = themeStore, collectState = false)

        // Frame 0 already carries the stored theme so the tile subtitle never flashes System.
        assertEquals(ThemePreference.Dark, viewModel.state.value.theme)
    }

    @Test
    fun `selecting a theme persists it and keeps the glass sheet open for live preview`() = runTest(dispatcher) {
        val themeStore = FakeThemePreferencesStore(initial = ThemePreference.System)
        val viewModel = createViewModel(themeStore = themeStore)

        viewModel.onAction(ProfileAction.OpenThemeClicked)
        advanceUntilIdle()
        assertEquals(ProfileSheet.Theme, viewModel.state.value.sheet)

        viewModel.onAction(ProfileAction.ThemeSelected(ThemePreference.Dark))
        advanceUntilIdle()
        assertEquals(ThemePreference.Dark, viewModel.state.value.theme)
        assertEquals(ThemePreference.Dark, themeStore.themePreference.value)
        assertEquals(ProfileSheet.Theme, viewModel.state.value.sheet)

        viewModel.onAction(ProfileAction.ThemeSelected(ThemePreference.Light))
        advanceUntilIdle()
        assertEquals(ThemePreference.Light, viewModel.state.value.theme)
        assertEquals(listOf(ThemePreference.Dark, ThemePreference.Light), themeStore.saved)

        viewModel.onAction(ProfileAction.SheetDismissed)
        advanceUntilIdle()
        assertNull(viewModel.state.value.sheet)
    }

    @Test
    fun `recreating the ViewModel over the persistent store preserves the chosen theme`() = runTest(dispatcher) {
        val themeStore = FakeThemePreferencesStore(initial = ThemePreference.System)

        val beforeProcessDeath = createViewModel(themeStore = themeStore)
        beforeProcessDeath.onAction(ProfileAction.ThemeSelected(ThemePreference.Dark))
        advanceUntilIdle()

        // New ViewModel instance over the surviving device store simulates process death recovery.
        val afterProcessDeath = createViewModel(themeStore = themeStore)
        advanceUntilIdle()

        assertEquals(ThemePreference.Dark, afterProcessDeath.state.value.theme)
    }

    @Test
    fun `restoring saved sheet after process death reopens Theme sheet and clears stale saving flags`() =
        runTest(dispatcher) {
            val themeStore = FakeThemePreferencesStore(initial = ThemePreference.Dark)
            val afterProcessDeath = createViewModel(themeStore = themeStore)

            val encodedThemeSheet = Json.encodeToString<ProfileSheet>(ProfileSheet.Theme)
            afterProcessDeath.onAction(
                ProfileAction.SheetRestored(Json.decodeFromString<ProfileSheet>(encodedThemeSheet)),
            )
            advanceUntilIdle()
            assertEquals(ProfileSheet.Theme, afterProcessDeath.state.value.sheet)

            afterProcessDeath.onAction(ProfileAction.SheetDismissed)
            val encodedDetailsSheet = Json.encodeToString<ProfileSheet>(
                ProfileSheet.Details(
                    usernameAvailability = UsernameAvailabilityUi.Checking,
                    isSaving = true,
                ),
            )
            afterProcessDeath.onAction(
                ProfileAction.SheetRestored(Json.decodeFromString<ProfileSheet>(encodedDetailsSheet)),
            )
            advanceUntilIdle()

            val restoredDetails = afterProcessDeath.state.value.sheet as ProfileSheet.Details
            assertFalse(restoredDetails.isSaving)
            assertEquals(UsernameAvailabilityUi.Unknown, restoredDetails.usernameAvailability)
        }

    @Test
    fun `tapping the profile photo opens a full screen viewer while the pencil still edits`() = runTest(dispatcher) {
        val url = "https://example.com/current-photo.jpg"
        val viewModel = createViewModel(FakeThemePreferencesStore(), avatarUrl = url)
        advanceUntilIdle()

        viewModel.onAction(ProfileAction.OpenPhotoPreviewClicked)
        advanceUntilIdle()
        val preview = ProfileSheet.PhotoPreview(ownerId = "user-1", url = url)
        assertEquals(preview, viewModel.state.value.sheet)
        assertTrue(preview.matchesCurrentPhoto(viewModel.state.value))
        assertEquals(preview, Json.decodeFromString<ProfileSheet>(Json.encodeToString<ProfileSheet>(preview)))

        viewModel.onAction(ProfileAction.SheetDismissed)
        advanceUntilIdle()
        assertNull(viewModel.state.value.sheet)
        viewModel.onAction(ProfileAction.EditPhotoClicked)
        advanceUntilIdle()
        assertEquals(ProfileSheet.Photo, viewModel.state.value.sheet)
    }

    @Test
    fun `profile viewer rejects a missing photo a replaced photo and an old account`() = runTest(dispatcher) {
        val empty = createViewModel(FakeThemePreferencesStore())
        advanceUntilIdle()
        empty.onAction(ProfileAction.OpenPhotoPreviewClicked)
        advanceUntilIdle()
        assertNull(empty.state.value.sheet)

        val first = "https://example.com/first.jpg"
        val session = MutableStateFlow<AuthState>(AuthState.SignedIn(AuthUser(
            id = "user-1", email = "user@example.com", avatarUrl = first,
        )))
        // The profile repository can still be emitting user 1 when the auth session changes.
        val profile = MutableStateFlow<UserProfile?>(UserProfile(
            id = UserId("user-1"), username = "first", avatarUrl = first,
        ))
        val viewModel = createViewModel(FakeThemePreferencesStore(), session = session, profileState = profile)
        advanceUntilIdle()
        viewModel.onAction(ProfileAction.OpenPhotoPreviewClicked)
        advanceUntilIdle()
        val preview = viewModel.state.value.sheet as ProfileSheet.PhotoPreview
        assertTrue(preview.matchesCurrentPhoto(viewModel.state.value))

        profile.value = profile.value?.copy(avatarUrl = "https://example.com/new.jpg")
        advanceUntilIdle()
        assertFalse(preview.matchesCurrentPhoto(viewModel.state.value))

        session.value = AuthState.SignedIn(AuthUser(
            id = "user-2", email = "another@example.com", avatarUrl = "https://example.com/other.jpg",
        ))
        advanceUntilIdle()
        assertEquals("user-2", viewModel.state.value.userId)
        assertEquals("https://example.com/other.jpg", viewModel.state.value.avatarUrl)
        assertFalse(preview.matchesCurrentPhoto(viewModel.state.value))
        viewModel.onAction(ProfileAction.OpenPhotoPreviewClicked)
        advanceUntilIdle()
        val newOwnerPreview = viewModel.state.value.sheet as ProfileSheet.PhotoPreview
        assertEquals("user-2", newOwnerPreview.ownerId)
        assertTrue(newOwnerPreview.matchesCurrentPhoto(viewModel.state.value))

        session.value = AuthState.SignedOut
        advanceUntilIdle()
        assertNull(viewModel.state.value.userId)
        assertNull(viewModel.state.value.avatarUrl)
        assertFalse(newOwnerPreview.matchesCurrentPhoto(viewModel.state.value))
    }

    @Test
    fun `signing out leaves the device theme preference untouched`() = runTest(dispatcher) {
        val themeStore = FakeThemePreferencesStore(initial = ThemePreference.Dark)
        val viewModel = createViewModel(themeStore = themeStore)

        viewModel.onAction(ProfileAction.SignOutConfirmed)
        advanceUntilIdle()

        assertEquals(ThemePreference.Dark, themeStore.themePreference.value)
        assertEquals(ThemePreference.Dark, viewModel.state.value.theme)
    }

    @Test
    fun `resolveTileTapOrigin mirrors keyboard fallback radio center between LTR and RTL`() {
        val tileOrigin = Offset(x = 100f, y = 500f)
        val tileSize = IntSize(width = 800, height = 120)

        val ltrFallback = resolveTileTapOrigin(
            tileOriginOnScreen = tileOrigin,
            tileSize = tileSize,
            lastPressLocalOffset = Offset.Unspecified,
            radioInsetPx = 42f,
            layoutDirection = LayoutDirection.Ltr,
        )
        val rtlFallback = resolveTileTapOrigin(
            tileOriginOnScreen = tileOrigin,
            tileSize = tileSize,
            lastPressLocalOffset = Offset.Unspecified,
            radioInsetPx = 42f,
            layoutDirection = LayoutDirection.Rtl,
        )

        assertEquals(Offset(x = 858f, y = 560f), ltrFallback)
        assertEquals(Offset(x = 142f, y = 560f), rtlFallback)
    }

    private fun TestScope.createViewModel(
        themeStore: FakeThemePreferencesStore,
        collectState: Boolean = true,
        avatarUrl: String? = null,
        session: StateFlow<AuthState> = MutableStateFlow(AuthState.SignedIn(AuthUser(
            id = "user-1", email = "user@example.com", avatarUrl = avatarUrl,
        ))),
        profileState: Flow<UserProfile?> = flowOf(null),
    ): ProfileViewModel {
        val sessionRepository = object : SessionRepository {
            override val authState: StateFlow<AuthState> = session
            override suspend fun sendReauthenticationCode(): EmptyResult<AuthError> = AppResult.Success(Unit)
            override suspend fun signOut(): EmptyResult<AuthError> = AppResult.Success(Unit)
        }
        val userRepository = object : UserRepository {
            override fun observeCurrentUserProfile(): Flow<UserProfile?> = profileState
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
            ): EmptyResult<AccountDeletionError> = AppResult.Success(Unit)
        }
        val notificationRepository = object : NotificationRepository {
            override fun observePreferences(): Flow<AppResult<NotificationPreferences, NotificationError>> =
                flowOf(AppResult.Success(NotificationPreferences.Default))

            override suspend fun updatePreferences(
                preferences: NotificationPreferences,
            ): EmptyResult<NotificationError> =
                AppResult.Success(Unit)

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
            signOut = SignOutUseCase(sessionRepository, pushRegistration, presenceRepository),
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
            observePresenceVisibility = ObservePresenceVisibilityUseCase(presenceRepository),
            refreshPresenceVisibility = RefreshPresenceVisibilityUseCase(presenceRepository),
            setPresenceVisibility = SetPresenceVisibilityUseCase(presenceRepository),
        )
        if (collectState) backgroundScope.launch { viewModel.state.collect {} }
        return viewModel
    }
}

private class FakeThemePreferencesStore(
    initial: ThemePreference = ThemePreference.Default,
) : ThemePreferencesRepository {
    private val state = MutableStateFlow(initial)
    val saved = mutableListOf<ThemePreference>()

    override val themePreference: StateFlow<ThemePreference> = state

    override suspend fun setThemePreference(theme: ThemePreference) {
        saved += theme
        state.value = theme
    }
}
