@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.sticker.editor

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.unit.toSize
import com.metoly.metochat.feature.chat.impl.ui.attachment.editor.shorterSide
import com.metoly.metochat.feature.chat.impl.ui.model.TextOverlayUi
import com.metoly.metochat.feature.chat.impl.ui.sticker.StickerCrop
import kotlin.math.max
import kotlin.math.min

/**
 * The editor canvas' one gesture loop. A single finger performs the selected tool's action: it
 * traces a lasso, paints, draws a stroke or crop rectangle, edits or repositions text, or moves
 * the image with the Move tool. The moment a second finger lands, the stroke is dropped and the fingers pinch and pan the viewport
 * instead so zooming in to work on a detail never leaves a stray mark. A double tap toggles
 * between the fitted view and a close-up around the tap, except with the brushes, where a tap is
 * a dab. [livePoints] is the stroke in progress, in source pixels, for the canvas to draw.
 */
internal suspend fun PointerInputScope.stickerEditorGestures(
    state: StickerEditorState,
    livePoints: SnapshotStateList<Offset>,
    density: Float,
    onStrokeStarted: () -> Unit,
    onStrokeCommitted: () -> Unit,
    onTextRequested: (existing: TextOverlayUi?, at: Offset) -> Unit,
) {
    var lastTapMillis = 0L
    var lastTapPosition = Offset.Zero
    awaitEachGesture {
        val canvas = size.toSize()
        val first = awaitFirstDown(requireUnconsumed = false)
        val tool = state.tool
        val startSource = toSource(state, first.position, canvas, clamp = false)
        var transforming = tool == StickerEditorTool.Move || startSource == null
        var stroking = !transforming
        var moved = false
        var pointerCount = 1
        var lastUptimeMillis = first.uptimeMillis
        livePoints.clear()
        if (stroking && startSource != null) {
            livePoints += startSource
            onStrokeStarted()
        }
        do {
            val event = awaitPointerEvent()
            val pressed = event.changes.filter { it.pressed }
            event.changes.firstOrNull()?.let { lastUptimeMillis = it.uptimeMillis }
            if (pressed.size >= 2 && !transforming) {
                transforming = true
                stroking = false
                livePoints.clear()
            }
            if (transforming) {
                if (pressed.size == pointerCount) {
                    val zoom = event.calculateZoom()
                    val pan = event.calculatePan()
                    if (zoom != 1f) state.zoomBy(zoom, event.calculateCentroid(useCurrent = true), canvas)
                    if (pan != Offset.Zero) state.panBy(pan, canvas)
                    if (zoom != 1f || pan != Offset.Zero) moved = true
                }
                pointerCount = pressed.size
                event.changes.forEach { it.consume() }
            } else if (stroking) {
                val change = event.changes.firstOrNull { it.id == first.id } ?: event.changes.first()
                if (change.pressed) {
                    if ((change.position - first.position).getDistance() > viewConfiguration.touchSlop) moved = true
                    toSource(state, change.position, canvas, clamp = true)?.let { appendPoint(livePoints, it) }
                    change.consume()
                }
            }
        } while (pressed.isNotEmpty())

        val isTap = !moved && pointerCount <= 1
        val isDoubleTap = isTap && lastUptimeMillis - lastTapMillis < DOUBLE_TAP_MILLIS &&
            (first.position - lastTapPosition).getDistance() < DOUBLE_TAP_SLOP_PX * density
        lastTapMillis = if (isTap && !isDoubleTap) lastUptimeMillis else 0L
        lastTapPosition = first.position
        val brush = tool == StickerEditorTool.Draw || tool == StickerEditorTool.Erase || tool == StickerEditorTool.Restore
        if (isDoubleTap && !brush && tool != StickerEditorTool.Text) {
            if (state.viewport.isFitted) state.zoomBy(DOUBLE_TAP_ZOOM, first.position, canvas) else state.fitToCanvas()
        } else if (stroking && tool == StickerEditorTool.Text) {
            val start = livePoints.firstOrNull()
            val end = livePoints.lastOrNull()
            if (start != null && end != null) {
                val startNormalized = Offset(start.x / state.source.width, start.y / state.source.height)
                val endNormalized = Offset(end.x / state.source.width, end.y / state.source.height)
                val existing = state.textAt(startNormalized)
                if (isTap) {
                    onTextRequested(existing, startNormalized)
                } else if (existing != null) {
                    state.moveText(existing.id, endNormalized)
                    onStrokeCommitted()
                }
            }
        } else if (stroking) {
            commitStroke(state, tool, livePoints.toList(), canvas, density)
            onStrokeCommitted()
        }
        livePoints.clear()
    }
}

private fun commitStroke(
    state: StickerEditorState,
    tool: StickerEditorTool,
    points: List<Offset>,
    canvas: Size,
    density: Float,
) {
    when (tool) {
        StickerEditorTool.Cutout -> state.applyLasso(points)
        StickerEditorTool.Erase, StickerEditorTool.Restore -> {
            val (width, height) = state.shownSize
            val rect = state.viewport.imageRect(canvas, width, height)
            val pixelsPerSourcePixel = rect.width / width
            val radiusPx = state.brushSizeDp / 2f * density / pixelsPerSourcePixel
            state.paint(points, radiusPx, restore = tool == StickerEditorTool.Restore)
        }
        StickerEditorTool.Crop -> {
            if (points.size > 1) state.cropShown(cropBetween(state, points.first(), points.last()))
        }
        StickerEditorTool.Draw -> {
            val rect = state.viewport.imageRect(canvas, state.shownSize.first, state.shownSize.second)
            val width = state.brushSizeDp * density / rect.shorterSide.coerceAtLeast(1f)
            state.addStroke(points, width)
        }
        StickerEditorTool.Text, StickerEditorTool.Move -> Unit
    }
}

/** The crop rectangle between two source points, as shown on screen (normalized, oriented). */
internal fun cropBetween(state: StickerEditorState, start: Offset, end: Offset): StickerCrop {
    val source = state.source
    val a = state.orientation.fromSource(Offset(start.x / source.width, start.y / source.height))
    val b = state.orientation.fromSource(Offset(end.x / source.width, end.y / source.height))
    return StickerCrop(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y))
}

private fun toSource(state: StickerEditorState, position: Offset, canvas: Size, clamp: Boolean): Offset? {
    val (width, height) = state.shownSize
    val rect = state.viewport.imageRect(canvas, width, height)
    return canvasToSource(position, rect, state.orientation, state.source.width, state.source.height, clamp)
}

private fun appendPoint(points: SnapshotStateList<Offset>, point: Offset) {
    val previous = points.lastOrNull()
    if (previous != null) {
        val dx = previous.x - point.x
        val dy = previous.y - point.y
        if (dx * dx + dy * dy < MIN_POINT_DISTANCE_SQUARED) return
    }
    if (points.size < MAX_GESTURE_POINTS) points += point
}

private const val DOUBLE_TAP_MILLIS = 300L
private const val DOUBLE_TAP_SLOP_PX = 32f
private const val DOUBLE_TAP_ZOOM = 2.5f
private const val MIN_POINT_DISTANCE_SQUARED = 2.25f
private const val MAX_GESTURE_POINTS = 4_096
