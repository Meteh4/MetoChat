package com.metoly.metochat

import androidx.compose.animation.Crossfade
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.app.AppViewModel
import com.metoly.metochat.app.RootState
import com.metoly.metochat.core.designsystem.component.MetoLoadingScreen
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.navigation.RootNavigation
import org.koin.compose.viewmodel.koinViewModel

/**
 * Root composable shared by Android, iOS and Desktop.
 * Requires [initKoin] to have been called by the platform entry point.
 */
@Composable
public fun App() {
    MetoChatTheme {
        val appViewModel = koinViewModel<AppViewModel>()
        val rootState by appViewModel.rootState.collectAsStateWithLifecycle()
        Crossfade(targetState = rootState, label = "RootState") { root ->
            when (root) {
                RootState.Loading -> MetoLoadingScreen()
                RootState.Auth, RootState.Main -> RootNavigation(root = root, appViewModel = appViewModel)
            }
        }
    }
}
