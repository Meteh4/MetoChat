@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.metoly.metochat.DeepLinkRoutes
import com.metoly.metochat.app.AppViewModel
import com.metoly.metochat.app.RootState
import com.metoly.metochat.core.designsystem.component.MetoGlassSheet
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.LocalMetoOverlayBackdropState
import com.metoly.metochat.core.designsystem.decoration.MetoStarBackdrop
import com.metoly.metochat.core.designsystem.decoration.metoBackdropSource
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.navigation.EntryProviderInstaller
import com.metoly.metochat.core.navigation.LocalNavEntryProvider
import com.metoly.metochat.core.navigation.Navigator
import org.koin.compose.getKoin

/**
 * One Navigation 3 graph (auth or main). Destinations are contributed by feature modules via
 * [EntryProviderInstaller]; the shell never references feature screens directly.
 */
@Composable
internal fun RootNavigation(root: RootState, appViewModel: AppViewModel) {
    val koin = getKoin()
    val installers = remember(koin) { koin.getAll<EntryProviderInstaller>() }

    val graphOwner = remember(root) { appViewModel.graphViewModelStoreOwner(root) }
    DisposableEffect(root) {
        onDispose { appViewModel.onGraphDisposed(root) }
    }

    val backStack = rememberNavBackStack(NavSavedStateConfiguration, root.startDestination())
    val navigator = remember(backStack) { Navigator(backStack) }
    val entryProvider = remember(navigator, installers) {
        entryProvider {
            installers.forEach { installer -> with(installer) { install(navigator) } }
        }
    }

    // A notification tapped while the app was closed (or while the session was still being
    // restored) waits here until this graph can show it (R-NAV-13).
    val deepLinkRoutes = remember(koin) { koin.get<DeepLinkRoutes>() }
    val pendingDeepLink by deepLinkRoutes.pending.collectAsStateWithLifecycle()
    LaunchedEffect(pendingDeepLink, root) {
        val stack = pendingDeepLink ?: return@LaunchedEffect
        if (root != RootState.Main) return@LaunchedEffect
        navigator.replaceAll(stack)
        deepLinkRoutes.consume()
    }

    val transitions = root.navTransitions()
    val sceneStrategies = remember { listOf(MetoBottomSheetSceneStrategy<NavKey>()) }

    CompositionLocalProvider(
        LocalViewModelStoreOwner provides graphOwner,
        // Lets container destinations (Home's tabs) render other features' entries without depending on them.
        LocalNavEntryProvider provides entryProvider,
    ) {
        GraphContainer(root = root) { contentAlignment ->
            NavDisplay(
                backStack = backStack,
                onBack = { navigator.goBack() },
                contentAlignment = contentAlignment,
                entryDecorators = listOf(
                    rememberSaveableStateHolderNavEntryDecorator(),
                    rememberViewModelStoreNavEntryDecorator(),
                ),
                sceneStrategies = sceneStrategies,
                sizeTransform = transitions.sizeTransform,
                transitionSpec = { transitions.forward() },
                popTransitionSpec = { transitions.backward() },
                predictivePopTransitionSpec = { transitions.backward() },
                entryProvider = entryProvider,
            )
        }
    }
}

/**
 * Presentation of a graph around its [NavDisplay].
 *
 * The auth graph is one persistent glass sheet over an animated backdrop, with the
 * [NavDisplay] *inside* the sheet: the blur surface and the backdrop are created once, and only
 * the sheet content animates (and the sheet resizes) while the user navigates. Destinations
 * reach the backdrop through [LocalMetoBackdropState].
 *
 * The other graphs capture their whole screen as [LocalMetoOverlayBackdropState], the backdrop
 * glass menus and popups blur.
 */
@Composable
private fun GraphContainer(
    root: RootState,
    content: @Composable (contentAlignment: Alignment) -> Unit,
) {
    when (root) {
        RootState.Auth -> {
            val backdropState = rememberMetoBackdropState()
            Box(modifier = Modifier.fillMaxSize()) {
                MetoStarBackdrop(state = backdropState)
                CompositionLocalProvider(LocalMetoBackdropState provides backdropState) {
                    MetoGlassSheet {
                        content(Alignment.TopCenter)
                    }
                }
            }
        }
        RootState.Loading, RootState.Main -> {
            // Captures the whole graph so menus and popups (own windows) can blur what lies under them.
            val overlayBackdropState = rememberMetoBackdropState()
            Box(
                modifier = Modifier.fillMaxSize().metoBackdropSource(overlayBackdropState),
                propagateMinConstraints = true,
            ) {
                CompositionLocalProvider(LocalMetoOverlayBackdropState provides overlayBackdropState) {
                    content(Alignment.TopStart)
                }
            }
        }
    }
}

private fun RootState.navTransitions(): NavTransitions = when (this) {
    RootState.Auth -> NavTransitions.InSheet
    RootState.Loading, RootState.Main -> NavTransitions.SharedAxis
}
