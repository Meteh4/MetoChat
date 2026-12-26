@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.home.impl.navigation

import androidx.compose.runtime.CompositionLocalProvider
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.metadata
import com.metoly.metochat.core.ui.tab.LocalTabReselections
import kotlinx.coroutines.flow.Flow

/**
 * Builds Home's tab entries from the root entry provider, so each tab renders the destination
 * its feature module registered for [HomeTab.route] without Home depending on that feature.
 * The tab name is the content key: tab state is saved and restored per tab. Each tab also gets
 * its [reselections] (`LocalTabReselections`).
 */
internal fun homeTabEntryProvider(
    rootEntryProvider: (NavKey) -> NavEntry<NavKey>,
    reselections: (HomeTab) -> Flow<Unit>,
): (HomeTab) -> NavEntry<HomeTab> =
    { tab ->
        val destination = rootEntryProvider(tab.route)
        NavEntry(
            key = tab,
            contentKey = tab.name,
            metadata = destination.metadata + metadata { put(HomeTabKey, tab) },
        ) {
            CompositionLocalProvider(LocalTabReselections provides reselections(tab)) {
                destination.Content()
            }
        }
    }
