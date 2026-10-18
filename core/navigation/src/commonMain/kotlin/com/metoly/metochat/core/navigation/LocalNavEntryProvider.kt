@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.navigation

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey

/**
 * The entry provider of the current graph, built by the app shell from every registered
 * [EntryProviderInstaller]. Hosts of nested `NavDisplay`s (e.g. the Home tabs) resolve the entries
 * of other features through it, so they never depend on those features' `impl` modules (R-MOD-1).
 */
public val LocalNavEntryProvider: ProvidableCompositionLocal<(NavKey) -> NavEntry<NavKey>> =
    staticCompositionLocalOf { error("LocalNavEntryProvider is provided by the app shell's root navigation") }
