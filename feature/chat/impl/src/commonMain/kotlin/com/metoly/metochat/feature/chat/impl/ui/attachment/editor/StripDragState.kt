@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.attachment.editor

import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * A thumbnail being dragged to a new place in the strip. The lifted tile follows the finger; when
 * its centre passes the centre of a neighbour, the list is asked to move it there ([onMove] with
 * the index among the media, the leading "+" tile not counted). The tile's translation is
 * worked out against where the list currently lays it out, so a move needs no catching up.
 */
@Stable
internal class StripDragState(
    private val listState: LazyListState,
    private val onMove: (key: String, toIndex: Int) -> Unit,
) {
    var draggingKey: String? by mutableStateOf(null)
        private set
    private var liftedAt = 0
    private var travelled by mutableFloatStateOf(0f)

    fun start(key: String) {
        liftedAt = visibleItem(key)?.offset ?: return
        travelled = 0f
        draggingKey = key
    }

    /** Where the lifted tile should be drawn relative to where the list has laid it out. */
    fun translationOf(key: String): Float {
        if (draggingKey != key) return 0f
        val item = visibleItem(key) ?: return 0f
        return liftedAt + travelled - item.offset
    }

    /** Returns `true` when the tile changed place. */
    fun drag(deltaX: Float): Boolean {
        val key = draggingKey ?: return false
        travelled += deltaX
        val visible = listState.layoutInfo.visibleItemsInfo
        val dragged = visible.firstOrNull { it.key == key } ?: return false
        val centre = liftedAt + travelled + dragged.size / 2f
        val target = visible.firstOrNull { item ->
            item.key != key && item.key != ADD_TILE_KEY && centre >= item.offset && centre < item.offset + item.size
        } ?: return false
        val targetCentre = target.offset + target.size / 2f
        val passed = if (target.index > dragged.index) centre >= targetCentre else centre <= targetCentre
        if (!passed) return false
        onMove(key, target.index - 1)
        return true
    }

    fun end() {
        draggingKey = null
        travelled = 0f
    }

    private fun visibleItem(key: String): LazyListItemInfo? =
        listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }
}

/** The key of the strip's leading "+" tile, which never takes part in a drag. */
internal const val ADD_TILE_KEY = "add-more"
