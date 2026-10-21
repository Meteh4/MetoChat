@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewModelScope
import com.metoly.metochat.core.domain.auth.usecase.ObserveAuthStateUseCase
import com.metoly.metochat.core.domain.connectivity.usecase.SetAppInForegroundUseCase
import com.metoly.metochat.core.domain.notification.usecase.ObserveInAppNotificationsUseCase
import com.metoly.metochat.core.domain.settings.usecase.ObserveThemePreferenceUseCase
import com.metoly.metochat.core.model.notification.InAppNotification
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn

/**
 * Drives the root graph and device theme from domain state and owns one [ViewModelStore] per graph.
 *
 * Screen ViewModels live in their graph's store, so leaving a graph (e.g. signing in) clears every
 * auth ViewModel, and returning later (signing out) starts from fresh state. Switching themes keeps
 * [AppUiState.root] unchanged so open screens, scroll positions, and modal sheets stay intact.
 */
internal class AppViewModel(
    observeAuthState: ObserveAuthStateUseCase,
    private val setAppInForeground: SetAppInForegroundUseCase,
    observeInAppNotifications: ObserveInAppNotificationsUseCase,
    observeThemePreference: ObserveThemePreferenceUseCase,
) : ViewModel() {

    /** Messages of other people, announced inside the app while it is on screen (ADR 0013). */
    val inAppNotifications: Flow<InAppNotification> = observeInAppNotifications()

    private val authState = observeAuthState()
    private val themePreference = observeThemePreference()

    val uiState: StateFlow<AppUiState> = combine(authState, themePreference) { auth, theme ->
        AppUiState(root = auth.toRootState(), theme = theme)
    }
        .distinctUntilChanged()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = AppUiState(
                root = authState.value.toRootState(),
                theme = themePreference.value,
            ),
        )

    private val graphOwners = mutableMapOf<RootState, GraphViewModelStoreOwner>()

    /** Called when the app enters (`true`) or leaves (`false`) the foreground. */
    fun onForegroundChanged(isInForeground: Boolean) {
        setAppInForeground(isInForeground)
    }

    fun graphViewModelStoreOwner(root: RootState): ViewModelStoreOwner =
        graphOwners.getOrPut(root) { GraphViewModelStoreOwner() }

    /** Called when a graph leaves composition; clears it only if the app really moved to another graph. */
    fun onGraphDisposed(root: RootState) {
        if (uiState.value.root != root) {
            graphOwners.remove(root)?.viewModelStore?.clear()
        }
    }

    override fun onCleared() {
        graphOwners.values.forEach { it.viewModelStore.clear() }
        graphOwners.clear()
        super.onCleared()
    }

    private class GraphViewModelStoreOwner : ViewModelStoreOwner {
        override val viewModelStore: ViewModelStore = ViewModelStore()
    }
}
