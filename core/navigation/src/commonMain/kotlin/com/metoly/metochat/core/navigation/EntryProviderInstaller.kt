@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.navigation

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey

/**
 * Contributed by every `feature:*:impl` module through Koin (`single<EntryProviderInstaller>`).
 * The app shell collects all installers and builds a single `entryProvider { }` from them,
 * so the shell never references feature screens directly.
 */
public interface EntryProviderInstaller {
    public fun EntryProviderScope<NavKey>.install(navigator: Navigator)
}
