package com.metoly.metochat.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.metoly.metochat.app.AppViewModel
import com.metoly.metochat.app.RootState
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.MetoStarBackdrop
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.navigation.EntryProviderInstaller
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
        entryProvider<NavKey> {
            installers.forEach { installer -> with(installer) { install(navigator) } }
        }
    }

    val transitions = root.navTransitions()

    CompositionLocalProvider(LocalViewModelStoreOwner provides graphOwner) {
        GraphBackground(root = root) {
            NavDisplay(
                backStack = backStack,
                onBack = { navigator.goBack() },
                entryDecorators = listOf(
                    rememberSaveableStateHolderNavEntryDecorator<NavKey>(),
                    rememberViewModelStoreNavEntryDecorator<NavKey>(),
                ),
                transitionSpec = { transitions.forward() },
                popTransitionSpec = { transitions.backward() },
                predictivePopTransitionSpec = { transitions.backward() },
                entryProvider = entryProvider,
            )
        }
    }
}

/**
 * The auth graph renders its destinations as glass sheets over one persistent, animated
 * backdrop. The backdrop lives outside [NavDisplay] so it never animates or restarts while the
 * user moves between auth sheets; destinations reach it through [LocalMetoBackdropState].
 */
@Composable
private fun GraphBackground(root: RootState, content: @Composable () -> Unit) {
    when (root) {
        RootState.Auth -> {
            val backdropState = rememberMetoBackdropState()
            Box(modifier = Modifier.fillMaxSize()) {
                MetoStarBackdrop(state = backdropState)
                CompositionLocalProvider(LocalMetoBackdropState provides backdropState, content = content)
            }
        }
        RootState.Loading, RootState.Main -> content()
    }
}

private fun RootState.navTransitions(): NavTransitions = when (this) {
    RootState.Auth -> NavTransitions.Sheet
    RootState.Loading, RootState.Main -> NavTransitions.SharedAxis
}
