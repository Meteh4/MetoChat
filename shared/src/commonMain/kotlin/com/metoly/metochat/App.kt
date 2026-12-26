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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.setSingletonImageLoaderFactory
import com.metoly.metochat.app.AppViewModel
import com.metoly.metochat.app.LocalBlockedScreen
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
import com.metoly.metochat.core.data.local.LocalBlockedState
import com.metoly.metochat.core.domain.media.repository.MediaFileRepository
import com.metoly.metochat.core.domain.media.repository.MediaRepository
import com.metoly.metochat.core.domain.notification.DesktopNotificationService
import com.metoly.metochat.core.domain.notification.NotificationPermissionPrompt
import com.metoly.metochat.core.domain.notification.PushMessaging
import com.metoly.metochat.core.domain.notification.usecase.SyncPushRegistrationUseCase
import com.metoly.metochat.core.model.notification.DesktopNotification
import com.metoly.metochat.core.model.notification.InAppNotification
import com.metoly.metochat.core.model.notification.PushPlatform
import com.metoly.metochat.core.ui.notification.MetoNotificationBannerHost
import com.metoly.metochat.core.ui.permission.AppPermission
import com.metoly.metochat.core.ui.permission.rememberPermissionRequest
import com.metoly.metochat.core.ui.notification.rememberMetoNotificationBannerState
import com.metoly.metochat.core.ui.notification.toChatDeepLink
import com.metoly.metochat.core.ui.notification.toDesktopNotification
import com.metoly.metochat.core.ui.notification.toNotificationCopy
import com.metoly.metochat.image.createMetoImageLoader
import com.metoly.metochat.navigation.RootNavigation
import kotlinx.coroutines.flow.filterNotNull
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
    val mediaFiles = koinInject<MediaFileRepository>()
    setSingletonImageLoaderFactory { context -> createMetoImageLoader(context, mediaRepository, mediaFiles) }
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
        AutomaticNotificationPermission(uiState.root)
        // P01-037: the one gate in front of everything. A block is decided by data, not by navigation, so it sits above the root graph and cannot be dismissed into.
        val blockedState = koinInject<LocalBlockedState>()
        val blocked by blockedState.reason.collectAsStateWithLifecycle()
        var retryingBlock by remember { mutableStateOf(false) }
        val retryScope = rememberCoroutineScope()
        AppToastLayer {
            AppNotificationLayer(appViewModel) {
                val block = blocked
                if (block != null) {
                    LocalBlockedScreen(
                        reason = block,
                        retrying = retryingBlock,
                        onRetry = {
                            retryingBlock = true
                            retryScope.launch {
                                blockedState.retry()
                                retryingBlock = false
                            }
                        },
                    )
                } else {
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
}

/** Ask on the first signed-in screen, not while loading or on the login form (ADR 0013).
 * The existing eager registration watches permission/target; the explicit sync handles a callback
 * that arrives after the session became ready. A refusal is never reprompted automatically.
 */
@Composable
private fun AutomaticNotificationPermission(root: RootState) {
    val push = koinInject<PushMessaging>()
    if (!push.isSupported || push.platform == PushPlatform.Desktop) return

    val prompt = koinInject<NotificationPermissionPrompt>()
    val sync = koinInject<SyncPushRegistrationUseCase>()
    val scope = rememberCoroutineScope()
    val request = rememberPermissionRequest(AppPermission.Notifications) { granted ->
        if (granted) scope.launch { sync() }
    }
    LaunchedEffect(root) {
        if (root == RootState.Main && prompt.claimAutomaticRequest()) request()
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
 * Announces new messages on Desktop, which is the one platform with no OS push channel (ADR 0013,
 * ADR 0042). One announcement, two surfaces, never both at once:
 *
 * * while the window is **on screen**, the in-app banner above every screen, because the user is
 *   already looking at the app and a system banner would cover it;
 * * while the window is **in the background**, a native desktop notification through the system's
 *   notification area, because a banner in an unfocused window is a message the user never sees.
 *
 * Either way a tap opens the conversation through the very deep link a push carries (R-NAV-13), so
 * the back stack behind the chat is the app's own.
 *
 * On Android and iOS, the OS owns background pushes but suppresses foreground alerts. The
 * in-app banner therefore announces messages while a phone is on screen; Desktop shows that same
 * banner while focused and a native notification while behind other windows (ADR 0013/0042).
 */
@Composable
private fun AppNotificationLayer(appViewModel: AppViewModel, content: @Composable () -> Unit) {
    val platform = koinInject<PushMessaging>().platform
    val bannerState = rememberMetoNotificationBannerState()
    val scope = rememberCoroutineScope()
    val notifications = remember(appViewModel) { appViewModel.inAppNotifications }
    val desktopNotifications = if (platform == PushPlatform.Desktop) {
        koinInject<DesktopNotificationService>()
    } else {
        null
    }
    // Only Desktop chooses between a focused window and the OS notification area. On phones the
    // UI is composed in the foreground; background delivery belongs to FCM/APNs, not this collector.
    val isWindowFocused = if (platform == PushPlatform.Desktop) {
        remember { observeDesktopWindowFocus() }.collectAsStateWithLifecycle(initialValue = true)
    } else {
        null
    }
    // The announcement waiting for the desktop notification area. Only one waits at a time.
    var pendingDesktopNotification by remember { mutableStateOf<InAppNotification?>(null) }

    LaunchedEffect(notifications, platform) {
        // A new banner replaces the old one rather than waiting for its five-second timer.
        notifications.collect { notification ->
            when (notificationSurfaceOf(platform, isAppFocused = isWindowFocused?.value ?: true)) {
                NotificationSurface.Banner -> scope.launch { bannerState.show(notification) }
                NotificationSurface.NativeNotification -> pendingDesktopNotification = notification
            }
        }
    }

    // The wording of a desktop announcement comes from compose resources, which only a composable
    // can read: the pending one is therefore worded here, not in the collector above.
    val pending = pendingDesktopNotification
    if (pending != null && desktopNotifications != null) {
        val desktopNotification = pending.toSystemNotification()
        // Keyed on the announced message, not on its text: a second identical line must still post.
        LaunchedEffect(desktopNotification.id) {
            desktopNotifications.show(desktopNotification)
            pendingDesktopNotification = null
        }
    }

    // A tap on a desktop notification raised the window and left its deep link: open it, exactly as
    // the banner's tap does.
    LaunchedEffect(desktopNotifications) {
        if (desktopNotifications == null) return@LaunchedEffect
        desktopNotifications.pendingDeepLink.filterNotNull().collect { link ->
            desktopNotifications.takePendingDeepLink()
            handleDeepLink(link)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        content()
        MetoNotificationBannerHost(
            state = bannerState,
            onOpen = { notification: InAppNotification ->
                bannerState.dismiss()
                handleDeepLink(notification.conversationId.toChatDeepLink())
            },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .padding(horizontal = MetoSpacing.lg)
                .padding(top = MetoSpacing.sm),
        )
    }
}

/** The same announcement, worded for the system's notification area and carrying the same link. */
@Composable
private fun InAppNotification.toSystemNotification(): DesktopNotification =
    toDesktopNotification(copy = toNotificationCopy(), deepLink = conversationId.toChatDeepLink())
