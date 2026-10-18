@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewModelScope
import com.metoly.metochat.core.domain.auth.usecase.ObserveAuthStateUseCase
import com.metoly.metochat.core.domain.connectivity.usecase.SetAppInForegroundUseCase
import com.metoly.metochat.core.domain.notification.usecase.ObserveInAppNotificationsUseCase
import com.metoly.metochat.core.model.notification.InAppNotification
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * Drives the root graph from the auth state and owns one [ViewModelStore] per graph.
 *
 * Screen ViewModels live in their graph's store, so leaving a graph (e.g. signing in) clears every
 * auth ViewModel, and returning later (signing out) starts from fresh state. The stores survive
 * configuration changes because this ViewModel does.
 */
internal class AppViewModel(
    observeAuthState: ObserveAuthStateUseCase,
    private val setAppInForeground: SetAppInForegroundUseCase,
    observeInAppNotifications: ObserveInAppNotificationsUseCase,
) : ViewModel() {

    /** Messages of other people, announced inside the app while it is on screen (ADR 0013). */
    val inAppNotifications: Flow<InAppNotification> = observeInAppNotifications()

    private val authState = observeAuthState()

    val rootState: StateFlow<RootState> = authState
        .map { it.toRootState() }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, authState.value.toRootState())

    private val graphOwners = mutableMapOf<RootState, GraphViewModelStoreOwner>()

    /** Called when the app enters (`true`) or leaves (`false`) the foreground. */
    fun onForegroundChanged(isInForeground: Boolean) {
        setAppInForeground(isInForeground)
    }

    fun graphViewModelStoreOwner(root: RootState): ViewModelStoreOwner =
        graphOwners.getOrPut(root) { GraphViewModelStoreOwner() }

    /** Called when a graph leaves composition; clears it only if the app really moved to another graph. */
    fun onGraphDisposed(root: RootState) {
        if (rootState.value != root) {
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
