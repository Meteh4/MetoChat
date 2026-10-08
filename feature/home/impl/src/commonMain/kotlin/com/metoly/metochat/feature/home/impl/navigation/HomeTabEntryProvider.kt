package com.metoly.metochat.feature.home.impl.navigation

import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.metadata

/**
 * Builds Home's tab entries from the root entry provider, so each tab renders the destination
 * its feature module registered for [HomeTab.route] without Home depending on that feature.
 * The tab name is the content key: tab state is saved and restored per tab.
 */
internal fun homeTabEntryProvider(rootEntryProvider: (NavKey) -> NavEntry<NavKey>): (HomeTab) -> NavEntry<HomeTab> =
    { tab ->
        val destination = rootEntryProvider(tab.route)
        NavEntry(
            key = tab,
            contentKey = tab.name,
            metadata = destination.metadata + metadata { put(HomeTabKey, tab) },
        ) {
            destination.Content()
        }
    }
