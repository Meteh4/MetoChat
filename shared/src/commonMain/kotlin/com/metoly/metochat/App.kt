@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.setSingletonImageLoaderFactory
import com.metoly.metochat.app.AppViewModel
import com.metoly.metochat.app.RootState
import com.metoly.metochat.app.darkThemeOverride
import com.metoly.metochat.core.designsystem.component.LocalMetoToastState
import com.metoly.metochat.core.designsystem.component.LocalMetoToaster
import com.metoly.metochat.core.designsystem.component.MetoLoadingScreen
import com.metoly.metochat.core.designsystem.component.MetoToastAction
import com.metoly.metochat.core.designsystem.component.MetoToastHost
import com.metoly.metochat.core.designsystem.component.MetoToastKind
import com.metoly.metochat.core.designsystem.component.MetoToaster
import com.metoly.metochat.core.designsystem.component.MetoToasterDefaults
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.metoBackdropSource
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.designsystem.theme.MetoThemeTransitionHost
import com.metoly.metochat.core.designsystem.theme.rememberDeviceSystemDarkTheme
import com.metoly.metochat.core.domain.media.repository.MediaRepository
import com.metoly.metochat.core.domain.notification.PushMessaging
import com.metoly.metochat.core.model.notification.InAppNotification
import com.metoly.metochat.core.model.notification.PushPlatform
import com.metoly.metochat.core.ui.notification.MetoNotificationBannerHost
import com.metoly.metochat.core.ui.notification.rememberMetoNotificationBannerState
import com.metoly.metochat.image.createMetoImageLoader
import com.metoly.metochat.navigation.RootNavigation
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

/**
 * Root composable shared by Android, iOS and Desktop.
 * Requires [initKoin] to have been called by the platform entry point.
 */
@Composable
fun App() {
    val mediaRepository = koinInject<MediaRepository>()
    setSingletonImageLoaderFactory { context -> createMetoImageLoader(context, mediaRepository) }
    val appViewModel = koinViewModel<AppViewModel>()
    val uiState by appViewModel.uiState.collectAsStateWithLifecycle()
    val systemDark = rememberDeviceSystemDarkTheme()
    val darkTheme = uiState.theme.darkThemeOverride ?: systemDark
    MetoThemeTransitionHost(
        darkTheme = darkTheme,
        darkThemeOverride = uiState.theme.darkThemeOverride,
        modifier = Modifier.fillMaxSize(),
    ) {
        // Started = visible: renews live updates after the app was in the background.
        LifecycleStartEffect(appViewModel) {
            appViewModel.onForegroundChanged(isInForeground = true)
            onStopOrDispose { appViewModel.onForegroundChanged(isInForeground = false) }
        }
        AppToastLayer {
            AppNotificationLayer(appViewModel) {
                Crossfade(targetState = uiState.root, label = "RootState") { root ->
                    when (root) {
                        RootState.Loading -> MetoLoadingScreen()
                        RootState.Auth, RootState.Main -> RootNavigation(root = root, appViewModel = appViewModel)
                    }
                }
            }
        }
    }
}

/**
 * Provides [LocalMetoToaster] and shows its toasts above every screen.
 *
 * The toast floats over the whole app, which is outside every graph's backdrop, so this layer owns
 * the one its glass blurs (R-COMP-42/43): the app's content is captured first and the toast is
 * drawn as a later sibling, with that capture as its [LocalMetoBackdropState]. Being the last thing
 * composed here is also what makes it the topmost thing in the window — nothing the app draws comes
 * after it.
 */
@Composable
private fun AppToastLayer(content: @Composable () -> Unit) {
    val toastState = rememberMetoToastState()
    val scope = rememberCoroutineScope()
    val toaster = remember(toastState, scope) {
        object : MetoToaster {
            override fun show(message: String, kind: MetoToastKind) {
                scope.launch { toastState.show(message, kind) }
            }

            // The action rides along: a confirmation that outlives its sheet is the only place left
            // to offer the way to what it reports (R-COMP-43).
            override fun show(message: String, kind: MetoToastKind, action: MetoToastAction) {
                scope.launch { toastState.show(message, kind, action) }
            }
        }
    }
    val backdrop = rememberMetoBackdropState()

    Box(modifier = Modifier.fillMaxSize()) {
        Box(modifier = Modifier.fillMaxSize().metoBackdropSource(backdrop)) {
            // The app's toasts are the toasts of every layer that has none of its own: a modal
            // sheet opened over such a layer hosts them itself (R-COMP-43).
            CompositionLocalProvider(
                LocalMetoToaster provides toaster,
                LocalMetoToastState provides toastState,
                content = content,
            )
        }
        CompositionLocalProvider(LocalMetoBackdropState provides backdrop) {
            MetoToastHost(
                state = toastState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                    .padding(horizontal = MetoSpacing.lg)
                    .padding(bottom = MetoToasterDefaults.BottomOffset),
            )
        }
    }
}

/**
 * Shows the announcements of new messages above every screen (ADR 0013). The app is on screen, so no
 * OS notification is shown for them: this banner is the foreground counterpart of a push.
 *
 * Tapping it opens the conversation through the very deep link a push carries (R-NAV-13), so the
 * back stack behind the chat is the app's own.
 *
 * For now, it is drawn on Desktop only, which is the one platform with no OS push channel: on
 * Android and iOS a message already announces itself through the system, and two surfaces answering
 * one message is worse than either alone. Suspension, not removal — the state and the deep link stay
 * as they are, so switching the banner back on is this one condition.
 */
@Composable
private fun AppNotificationLayer(appViewModel: AppViewModel, content: @Composable () -> Unit) {
    if (koinInject<PushMessaging>().platform != PushPlatform.Desktop) {
        content()
        return
    }

    val bannerState = rememberMetoNotificationBannerState()
    val scope = rememberCoroutineScope()
    val notifications = remember(appViewModel) { appViewModel.inAppNotifications }
    LaunchedEffect(notifications) {
        // Banners replace each other instead of queueing: the newest message is the interesting one.
        notifications.collect { notification -> scope.launch { bannerState.show(notification) } }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        content()
        MetoNotificationBannerHost(
            state = bannerState,
            onOpen = { notification: InAppNotification ->
                bannerState.dismiss()
                handleDeepLink(notification.conversationId.value.toChatDeepLink())
            },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .padding(horizontal = MetoSpacing.lg)
                .padding(top = MetoSpacing.sm),
        )
    }
}

/** The link a push notification for one chat carries, so a tap behaves the same everywhere. */
private fun String.toChatDeepLink(): String = "metochat://chat/$this"
