package com.metoly.metochat.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.metoly.metochat.app.AppViewModel
import com.metoly.metochat.app.RootState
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

    CompositionLocalProvider(LocalViewModelStoreOwner provides graphOwner) {
        NavDisplay(
            backStack = backStack,
            onBack = { navigator.goBack() },
            entryDecorators = listOf(
                rememberSaveableStateHolderNavEntryDecorator<NavKey>(),
                rememberViewModelStoreNavEntryDecorator<NavKey>(),
            ),
            transitionSpec = { NavTransitions.forward() },
            popTransitionSpec = { NavTransitions.backward() },
            predictivePopTransitionSpec = { NavTransitions.backward() },
            entryProvider = entryProvider,
        )
    }
}
