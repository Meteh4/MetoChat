@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.navigation

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetState
import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.contains
import androidx.navigation3.scene.OverlayScene
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SceneStrategy
import androidx.navigation3.scene.SceneStrategyScope
import com.metoly.metochat.core.designsystem.component.MetoGlassModalBottomSheet
import com.metoly.metochat.core.designsystem.component.rememberMetoModalBottomSheetState
import com.metoly.metochat.core.navigation.SceneMetadata

/**
 * Presents entries marked with [SceneMetadata.bottomSheet] in a Material 3 modal bottom sheet
 * over the previous entries, which stay composed (and keep their state) underneath.
 * Swiping the sheet away pops the entry; popping the entry slides the sheet out first.
 */
internal class MetoBottomSheetSceneStrategy<T : Any> : SceneStrategy<T> {

    override fun SceneStrategyScope<T>.calculateScene(entries: List<NavEntry<T>>): Scene<T>? {
        val entry = entries.lastOrNull() ?: return null
        if (SceneMetadata.BottomSheetKey !in entry.metadata) return null
        return BottomSheetScene(
            entry = entry,
            previousEntries = entries.dropLast(1),
            onDismiss = onBack,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
private class BottomSheetScene<T : Any>(
    private val entry: NavEntry<T>,
    override val previousEntries: List<NavEntry<T>>,
    private val onDismiss: () -> Unit,
) : OverlayScene<T> {

    override val key: Any = entry.contentKey

    override val entries: List<NavEntry<T>> = listOf(entry)

    override val overlaidEntries: List<NavEntry<T>> get() = previousEntries

    private var sheetState: SheetState? = null

    override val content: @Composable () -> Unit = {
        val state = rememberMetoModalBottomSheetState(skipPartiallyExpanded = true)
        sheetState = state
        MetoGlassModalBottomSheet(onDismissRequest = onDismiss, sheetState = state) {
            entry.Content()
        }
    }

    /** Runs the hide animation when the entry is popped by code (e.g. after a successful action). */
    override suspend fun onRemove() {
        sheetState?.hide()
    }
}
