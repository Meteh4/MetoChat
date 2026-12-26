@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.home.impl.navigation

import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavMetadataKey
import androidx.navigation3.runtime.get
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SceneStrategy
import androidx.navigation3.scene.SceneStrategyScope

/** Marks an entry of the Home tab NavDisplay with its [HomeTab]. */
internal object HomeTabKey : NavMetadataKey<HomeTab>

/**
 * Shows only the selected (top) tab. Its back target is the start tab, so system back and
 * predictive back on a secondary tab preview and return to [HomeTab.Start]. On the start tab back
 * is not handled here and falls through to the root back stack.
 */
internal class HomeTabSceneStrategy : SceneStrategy<HomeTab> {

    override fun SceneStrategyScope<HomeTab>.calculateScene(entries: List<NavEntry<HomeTab>>): Scene<HomeTab>? {
        val entry = entries.lastOrNull() ?: return null
        val tab = entry.metadata[HomeTabKey] ?: return null
        val previousEntries = if (tab == HomeTab.Start) {
            emptyList()
        } else {
            entries.filter { it.metadata[HomeTabKey] == HomeTab.Start }
        }
        return HomeTabScene(tab = tab, entry = entry, previousEntries = previousEntries)
    }
}

private class HomeTabScene(
    private val tab: HomeTab,
    private val entry: NavEntry<HomeTab>,
    override val previousEntries: List<NavEntry<HomeTab>>,
) : Scene<HomeTab> {

    override val key: Any get() = tab

    override val entries: List<NavEntry<HomeTab>> = listOf(entry)

    override val content: @Composable () -> Unit = { entry.Content() }

    override fun equals(other: Any?): Boolean =
        other is HomeTabScene && tab == other.tab && entry == other.entry && previousEntries == other.previousEntries

    override fun hashCode(): Int = 31 * (31 * tab.hashCode() + entry.hashCode()) + previousEntries.hashCode()
}
