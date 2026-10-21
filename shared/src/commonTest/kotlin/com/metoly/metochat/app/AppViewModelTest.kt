@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.app

import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.domain.auth.usecase.ObserveAuthStateUseCase
import com.metoly.metochat.core.domain.connectivity.repository.ConnectivityRepository
import com.metoly.metochat.core.domain.connectivity.usecase.SetAppInForegroundUseCase
import com.metoly.metochat.core.domain.notification.repository.InAppNotificationCenter
import com.metoly.metochat.core.domain.notification.usecase.ObserveInAppNotificationsUseCase
import com.metoly.metochat.core.domain.settings.repository.ThemePreferencesRepository
import com.metoly.metochat.core.domain.settings.usecase.ObserveThemePreferenceUseCase
import com.metoly.metochat.core.model.auth.AuthState
import com.metoly.metochat.core.model.auth.AuthUser
import com.metoly.metochat.core.model.notification.InAppNotification
import com.metoly.metochat.core.model.settings.ThemePreference
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `initial uiState immediately reflects stored theme on cold start or process death`() = runTest {
        val authFlow = MutableStateFlow<AuthState>(
            AuthState.SignedIn(AuthUser(id = "user-1", email = "user@example.com")),
        )
        val themeFlow = MutableStateFlow(ThemePreference.Dark)

        val viewModel = createViewModel(authFlow = authFlow, themeFlow = themeFlow)

        // Before advancing coroutines, frame 0 already holds the persisted theme and graph.
        assertEquals(
            AppUiState(root = RootState.Main, theme = ThemePreference.Dark),
            viewModel.uiState.value,
        )
    }

    @Test
    fun `switching theme updates uiState without resetting the active graph ViewModelStore`() = runTest {
        val authFlow = MutableStateFlow<AuthState>(
            AuthState.SignedIn(AuthUser(id = "user-1", email = "user@example.com")),
        )
        val themeFlow = MutableStateFlow(ThemePreference.System)

        val viewModel = createViewModel(authFlow = authFlow, themeFlow = themeFlow)
        val mainGraphOwner = viewModel.graphViewModelStoreOwner(RootState.Main)

        themeFlow.value = ThemePreference.Light
        advanceUntilIdle()
        assertEquals(ThemePreference.Light, viewModel.uiState.value.theme)
        assertEquals(RootState.Main, viewModel.uiState.value.root)
        assertSame(mainGraphOwner, viewModel.graphViewModelStoreOwner(RootState.Main))

        themeFlow.value = ThemePreference.Dark
        advanceUntilIdle()
        assertEquals(ThemePreference.Dark, viewModel.uiState.value.theme)
        assertSame(mainGraphOwner, viewModel.graphViewModelStoreOwner(RootState.Main))
    }

    private fun createViewModel(
        authFlow: StateFlow<AuthState>,
        themeFlow: StateFlow<ThemePreference>,
    ): AppViewModel {
        val sessionRepository = object : SessionRepository {
            override val authState: StateFlow<AuthState> = authFlow
            override suspend fun signOut() = com.metoly.metochat.core.common.AppResult.Success(Unit)
            override suspend fun sendReauthenticationCode() = com.metoly.metochat.core.common.AppResult.Success(Unit)
        }
        val connectivityRepository = object : ConnectivityRepository {
            override val isOnline: StateFlow<Boolean> = MutableStateFlow(true)
            override fun setAppInForeground(isInForeground: Boolean) = Unit
        }
        val notificationCenter = object : InAppNotificationCenter {
            override fun observeNotifications(): Flow<InAppNotification> = emptyFlow()
            override fun setActiveConversation(conversationId: com.metoly.metochat.core.model.conversation.ConversationId?) = Unit
            override val activeConversation: StateFlow<com.metoly.metochat.core.model.conversation.ConversationId?> =
                MutableStateFlow(null)
        }
        val themeRepository = object : ThemePreferencesRepository {
            override val themePreference: StateFlow<ThemePreference> = themeFlow
            override suspend fun setThemePreference(theme: ThemePreference) = Unit
        }
        return AppViewModel(
            observeAuthState = ObserveAuthStateUseCase(sessionRepository),
            setAppInForeground = SetAppInForegroundUseCase(connectivityRepository),
            observeInAppNotifications = ObserveInAppNotificationsUseCase(notificationCenter),
            observeThemePreference = ObserveThemePreferenceUseCase(themeRepository),
        )
    }
}
