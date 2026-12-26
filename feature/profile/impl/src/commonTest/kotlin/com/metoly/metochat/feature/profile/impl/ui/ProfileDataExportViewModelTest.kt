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
import com.metoly.metochat.core.model.settings.ThemePreference
import com.metoly.metochat.core.model.user.AccountDeletionError
import com.metoly.metochat.core.model.user.DataExportDeliveryMethod
import com.metoly.metochat.core.model.user.DataExportError
import com.metoly.metochat.core.model.user.DataExportJob
import com.metoly.metochat.core.model.user.DataExportStatus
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
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json

@OptIn(ExperimentalCoroutinesApi::class)
class ProfileDataExportViewModelTest {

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
    fun `opening DataExport sheet refreshes latest job and submits export request with selected delivery method`() =
        runTest(dispatcher) {
            val harness = createHarness()

            harness.viewModel.onAction(ProfileAction.OpenDataExportClicked)
            runCurrent()

            val sheet = harness.viewModel.state.value.sheet as ProfileSheet.DataExport
            assertEquals(DataExportDeliveryMethod.IN_APP, sheet.deliveryMethod)
            assertEquals(1, harness.refreshCount)

            harness.viewModel.onAction(ProfileAction.SelectDataExportDeliveryMethod(DataExportDeliveryMethod.EMAIL))
            runCurrent()
            assertEquals(
                DataExportDeliveryMethod.EMAIL,
                (harness.viewModel.state.value.sheet as ProfileSheet.DataExport).deliveryMethod,
            )

            harness.viewModel.onAction(ProfileAction.SubmitDataExportRequest)
            advanceUntilIdle()

            assertEquals(listOf(DataExportDeliveryMethod.EMAIL), harness.requestedMethods)
            assertEquals(
                ProfileEffect.DataExportRequested(DataExportDeliveryMethod.EMAIL),
                harness.viewModel.effects.first(),
            )
            assertEquals(DataExportStatus.PENDING, harness.viewModel.state.value.latestDataExportJob?.status)
        }

    @Test
    fun `rate limited export request emits DataExportFailed with RateLimited`() =
        runTest(dispatcher) {
            val harness = createHarness()
            harness.requestResult = AppResult.Failure(DataExportError.RateLimited)

            harness.viewModel.onAction(ProfileAction.OpenDataExportClicked)
            runCurrent()
            harness.viewModel.onAction(ProfileAction.SubmitDataExportRequest)
            advanceUntilIdle()

            assertEquals(
                ProfileEffect.DataExportFailed(DataExportError.RateLimited),
                harness.viewModel.effects.first(),
            )
            assertFalse((harness.viewModel.state.value.sheet as ProfileSheet.DataExport).isRequesting)
        }

    @Test
    fun `downloading ready archive updates progress and emits SaveDataExportArchive effect`() =
        runTest(dispatcher) {
            val harness = createHarness()
            val readyJob = DataExportJob(
                id = "job-42",
                userId = UserId("user-1"),
                deliveryMethod = DataExportDeliveryMethod.IN_APP,
                status = DataExportStatus.READY,
                storagePath = "user-1/job-42/metochat-export-2026-10-21.zip",
                fileName = "metochat-export-2026-10-21.zip",
                sizeBytes = 4096L,
                requestedAt = Instant.parse("2026-10-21T10:00:00Z"),
                completedAt = Instant.parse("2026-10-21T10:00:05Z"),
                expiresAt = Instant.parse("2026-10-22T10:00:05Z"),
            )
            harness.latestJobFlow.value = readyJob

            harness.viewModel.onAction(ProfileAction.OpenDataExportClicked)
            runCurrent()
            harness.viewModel.onAction(ProfileAction.DownloadDataExport)
            advanceUntilIdle()

            assertEquals(
                ProfileEffect.SaveDataExportArchive(
                    localPath = "cache/exports/job-42/metochat-export-2026-10-21.zip",
                    fileName = "metochat-export-2026-10-21.zip",
                ),
                harness.viewModel.effects.first(),
            )
            assertFalse((harness.viewModel.state.value.sheet as ProfileSheet.DataExport).isDownloading)
        }

    @Test
    fun `restoring DataExport sheet after process death clears transient in-flight flags and refreshes status`() =
        runTest(dispatcher) {
            val harness = createHarness()
            val encoded = Json.encodeToString<ProfileSheet>(
                ProfileSheet.DataExport(
                    deliveryMethod = DataExportDeliveryMethod.EMAIL,
                    isRequesting = true,
                    isRefreshing = true,
                    isDownloading = true,
                    downloadProgress = 0.65f,
                ),
            )

            harness.viewModel.onAction(ProfileAction.SheetRestored(Json.decodeFromString<ProfileSheet>(encoded)))
            advanceUntilIdle()

            val restored = harness.viewModel.state.value.sheet as ProfileSheet.DataExport
            assertEquals(DataExportDeliveryMethod.EMAIL, restored.deliveryMethod)
            assertFalse(restored.isRequesting)
            assertFalse(restored.isRefreshing)
            assertFalse(restored.isDownloading)
            assertNull(restored.downloadProgress)
            assertEquals(1, harness.refreshCount)
        }

    @Test
    fun `DataExportJob canDownloadAt respects 24-hour expiresAt boundary`() {
        val expiresAt = Instant.parse("2026-10-22T10:00:00Z")
        val job = DataExportJob(
            id = "job-99",
            userId = UserId("user-1"),
            deliveryMethod = DataExportDeliveryMethod.IN_APP,
            status = DataExportStatus.READY,
            storagePath = "user-1/job-99/metochat-export-2026-10-21.zip",
            fileName = "metochat-export-2026-10-21.zip",
            requestedAt = Instant.parse("2026-10-21T10:00:00Z"),
            expiresAt = expiresAt,
        )

        assertFalse(job.isExpiredAt(Instant.parse("2026-10-22T09:59:59Z")))
        assertEquals(true, job.canDownloadAt(Instant.parse("2026-10-22T09:59:59Z")))
        assertEquals(true, job.isExpiredAt(expiresAt))
        assertFalse(job.canDownloadAt(expiresAt))
    }

    private fun TestScope.createHarness(): Harness {
        val harness = Harness()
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
            override val latestJob: StateFlow<DataExportJob?> = harness.latestJobFlow

            override suspend fun refreshLatestJob(): AppResult<DataExportJob?, DataExportError> {
                harness.refreshCount++
                return AppResult.Success(harness.latestJobFlow.value)
            }

            override suspend fun requestExport(
                deliveryMethod: DataExportDeliveryMethod,
            ): AppResult<DataExportJob, DataExportError> {
                harness.requestedMethods += deliveryMethod
                val custom = harness.requestResult
                if (custom != null) return custom
                val created = DataExportJob(
                    id = "job-1",
                    userId = UserId("user-1"),
                    deliveryMethod = deliveryMethod,
                    status = DataExportStatus.PENDING,
                    requestedAt = Instant.parse("2026-10-21T10:00:00Z"),
                    nextAllowedRequestAt = Instant.parse("2026-10-22T10:00:00Z"),
                )
                harness.latestJobFlow.value = created
                return AppResult.Success(created)
            }

            override suspend fun downloadExportArchive(
                job: DataExportJob,
                onProgress: (Float?) -> Unit,
            ): AppResult<String, DataExportError> {
                onProgress(0.5f)
                onProgress(1f)
                return AppResult.Success("cache/exports/${job.id}/${job.fileName}")
            }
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
        backgroundScope.launch { viewModel.state.collect {} }
        harness.viewModel = viewModel
        return harness
    }

    private class Harness {
        lateinit var viewModel: ProfileViewModel
        val latestJobFlow = MutableStateFlow<DataExportJob?>(null)
        val requestedMethods = mutableListOf<DataExportDeliveryMethod>()
        var requestResult: AppResult<DataExportJob, DataExportError>? = null
        var refreshCount = 0
    }
}
