@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.sticker.editor

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.toSize
import com.metoly.metochat.feature.chat.impl.ui.attachment.editor.Brush
import com.metoly.metochat.feature.chat.impl.ui.attachment.editor.ImageEditState
import com.metoly.metochat.feature.chat.impl.ui.attachment.editor.measureOverlay
import com.metoly.metochat.feature.chat.impl.ui.attachment.editor.shorterSide
import com.metoly.metochat.feature.chat.impl.ui.attachment.editor.shownRotation
import com.metoly.metochat.feature.chat.impl.ui.attachment.editor.sourceRotationDelta
import com.metoly.metochat.feature.chat.impl.ui.attachment.editor.toCanvas
import com.metoly.metochat.feature.chat.impl.ui.attachment.editor.toSource
import com.metoly.metochat.feature.chat.impl.ui.model.TextOverlayUi
import com.metoly.metochat.feature.chat.impl.ui.sticker.StickerCrop
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The editor canvas' one gesture loop. Draw paints or erases overlay strokes; Text selects, edits,
 * moves, scales and turns labels; the other tools edit the cutout, crop or viewport. A second
 * finger on a label transforms it, and a second finger elsewhere pinches and pans the photo.
 */
internal suspend fun PointerInputScope.stickerEditorGestures(
    state: StickerEditorState,
    livePoints: SnapshotStateList<Offset>,
    density: Float,
    textMeasurer: TextMeasurer,
    onStrokeCommitted: () -> Unit,
    onEditText: (id: String) -> Unit,
) {
    var lastTapMillis = 0L
    var lastTapPosition = Offset.Zero
    awaitEachGesture {
        val canvas = size.toSize()
        val first = awaitFirstDown(requireUnconsumed = false)
        livePoints.clear()
        if (state.tool == StickerEditorTool.Text) {
            textGesture(state, first, canvas, textMeasurer, onEditText, onStrokeCommitted)
            return@awaitEachGesture
        }

        val tool = state.tool
        val startSource = toSource(state, first.position, canvas, clamp = false)
        var transforming = tool == StickerEditorTool.Move || startSource == null
        var stroking = !transforming
        var moved = false
        var pointerCount = 1
        var lastUptimeMillis = first.uptimeMillis
        livePoints.clear()
        if (stroking && startSource != null) livePoints += startSource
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
        val isBrush = tool == StickerEditorTool.Draw || tool == StickerEditorTool.Erase || tool == StickerEditorTool.Restore
        if (isDoubleTap && !isBrush) {
            if (state.viewport.isFitted) state.zoomBy(DOUBLE_TAP_ZOOM, first.position, canvas) else state.fitToCanvas()
        } else if (stroking) {
            commitStroke(state, tool, livePoints.toList(), canvas, density)
            onStrokeCommitted()
        }
        livePoints.clear()
    }
}

private suspend fun AwaitPointerEventScope.textGesture(
    state: StickerEditorState,
    first: PointerInputChange,
    canvas: Size,
    textMeasurer: TextMeasurer,
    onEditText: (id: String) -> Unit,
    onCommitted: () -> Unit,
) {
    val (shownWidth, shownHeight) = state.shownSize
    val footprint = state.viewport.imageRect(canvas, shownWidth, shownHeight)
    if (footprint.isEmpty) return
    val hit = state.textAt(first.position, footprint, textMeasurer, this)
    val wasSelected = hit != null && hit.id == state.selectedTextId
    if (hit != null) state.selectText(hit.id)

    var moved = false
    var pointerCount = 1
    do {
        val event = awaitPointerEvent()
        val pressed = event.changes.filter { it.pressed }
        if (pressed.size >= 2) {
            if (pressed.size == pointerCount) {
                val zoom = event.calculateZoom()
                val turn = event.calculateRotation()
                val pan = event.calculatePan()
                if (hit != null) {
                    state.dragText(hit.id) { it.transformed(zoom, turn, pan, state, footprint) }
                } else {
                    if (zoom != 1f) state.zoomBy(zoom, event.calculateCentroid(useCurrent = true), canvas)
                    if (pan != Offset.Zero) state.panBy(pan, canvas)
                }
                moved = true
            }
        } else if (pressed.size == 1) {
            val change = pressed.first()
            val delta = change.positionChange()
            if ((change.position - first.position).getDistance() > viewConfiguration.touchSlop) moved = true
            if (delta != Offset.Zero && moved) {
                if (hit != null) {
                    state.dragText(hit.id) { it.transformed(1f, 0f, delta, state, footprint) }
                } else {
                    state.panBy(delta, canvas)
                }
            }
        }
        pointerCount = max(pointerCount, pressed.size)
        event.changes.forEach { it.consume() }
    } while (pressed.isNotEmpty())

    if (state.endTextDrag()) onCommitted()
    if (!moved && pointerCount == 1) {
        when {
            hit == null -> state.selectText(null)
            wasSelected -> onEditText(hit.id)
        }
    }
}

/** Hit-testing uses the actual laid-out text bounds, including its screen rotation and finger slop. */
private fun StickerEditorState.textAt(
    position: Offset,
    footprint: androidx.compose.ui.geometry.Rect,
    textMeasurer: TextMeasurer,
    density: Density,
): TextOverlayUi? {
    val slop = TEXT_HIT_SLOP_DP * density.density
    return overlays.texts.lastOrNull { text ->
        val layout = measureOverlay(text, footprint, textMeasurer, density)
        val center = orientation.toCanvas(Offset(text.x, text.y), footprint)
        val local = (position - center).rotatedBy(-orientation.shownRotation(text.rotation))
        abs(local.x) <= layout.size.width / 2f + slop && abs(local.y) <= layout.size.height / 2f + slop
    }
}

private fun TextOverlayUi.transformed(
    zoom: Float,
    turn: Float,
    pan: Offset,
    state: StickerEditorState,
    footprint: androidx.compose.ui.geometry.Rect,
): TextOverlayUi {
    val center = state.orientation.toCanvas(Offset(x, y), footprint) + pan
    val moved = state.orientation.toSource(center, footprint) ?: Offset(x, y)
    return copy(
        x = moved.x,
        y = moved.y,
        scale = (scale * zoom).coerceIn(ImageEditState.MIN_TEXT_SCALE, ImageEditState.MAX_TEXT_SCALE),
        rotation = rotation + state.orientation.sourceRotationDelta(turn),
    )
}

private fun Offset.rotatedBy(degrees: Float): Offset {
    val radians = degrees * PI.toFloat() / HALF_TURN_DEGREES
    val cosine = cos(radians)
    val sine = sin(radians)
    return Offset(x * cosine - y * sine, x * sine + y * cosine)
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
            if (state.drawBrush == Brush.Eraser) {
                state.eraseStrokes(points, radius = ERASER_RADIUS_DP * density / rect.shorterSide.coerceAtLeast(1f))
            } else {
                val width = state.drawBrushWidthDp * density / rect.shorterSide.coerceAtLeast(1f)
                state.addStroke(points, width)
            }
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
private const val ERASER_RADIUS_DP = 14f
private const val TEXT_HIT_SLOP_DP = 24f
private const val HALF_TURN_DEGREES = 180f
