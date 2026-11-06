@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.home.impl.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * Back stack of the Home tabs. Every tab opened so far stays in [backStack], so its entry (saved
 * UI state and ViewModels) lives until Home itself leaves the root back stack; selecting a tab only
 * moves it to the top. Reordering never pops an entry, so nothing is reloaded on tab switches.
 */
@Stable
internal class HomeTabsState(openedTabs: List<HomeTab>) {

    val backStack: SnapshotStateList<HomeTab> = openedTabs.toMutableStateList()

    val selectedTab: HomeTab get() = backStack.last()

    // Not saved: a tap is handled right away or not at all.
    private val reselections = HomeTab.entries.associateWith { MutableSharedFlow<Unit>(extraBufferCapacity = 1) }

    /** Taps on [tab] while it is already shown (see `OnTabReselected`). */
    fun reselections(tab: HomeTab): Flow<Unit> = reselections.getValue(tab)

    fun select(tab: HomeTab) {
        if (backStack.last() == tab) {
            reselections.getValue(tab).tryEmit(Unit)
            return
        }
        // One atomic change, so NavDisplay never observes the intermediate stack.
        Snapshot.withMutableSnapshot {
            backStack.remove(tab)
            backStack.add(tab)
        }
    }

    /** System back on a secondary tab returns to the start tab (it is never handled on the start tab). */
    fun onBack() {
        select(HomeTab.Start)
    }

    companion object {
        /** Saves the opened tabs, in stack order, as their names. */
        val Saver: Saver<HomeTabsState, Any> = listSaver(
            save = { state -> state.backStack.map { tab -> tab.name } },
            // A tab this version no longer has is dropped rather than thrown at: a state saved by
            // an older build must still open the app (a rename is one release away).
            restore = { names ->
                val tabs = names.mapNotNull { name -> HomeTab.entries.firstOrNull { it.name == name } }
                HomeTabsState(tabs.ifEmpty { listOf(HomeTab.Start) })
            },
        )
    }
}

@Composable
internal fun rememberHomeTabsState(): HomeTabsState =
    rememberSaveable(saver = HomeTabsState.Saver) { HomeTabsState(listOf(HomeTab.Start)) }
