@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.attachment.editor

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.toSize
import com.metoly.metochat.feature.chat.impl.ui.model.TextOverlayUi
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * The edit canvas' one gesture loop, by tool. Crop: a finger on a corner, an edge or inside the
 * frame drags it; elsewhere, fingers pan and pinch the photo. Draw: one finger draws (or erases);
 * the moment a second finger lands the stroke is dropped and the fingers pinch and pan instead,
 * so zooming in never leaves a stray mark.
 * Text: a finger on a text moves it, two fingers on it resize and turn it, a tap on the selected
 * text opens it for typing ([onEditText]); away from the texts, fingers pan and pinch the photo.
 * [livePoints] is the stroke in progress, in canvas pixels, for the canvas to draw.
 */
internal suspend fun PointerInputScope.imageEditGestures(
    state: ImageEditState,
    livePoints: SnapshotStateList<Offset>,
    textMeasurer: TextMeasurer,
    onEditText: (id: String) -> Unit,
    onCommitted: () -> Unit,
) {
    awaitEachGesture {
        val canvas = size.toSize()
        val footprint = state.viewport.imageRect(canvas, state.shownSize.width, state.shownSize.height)
        val first = awaitFirstDown(requireUnconsumed = false)
        when (state.tool) {
            ImageEditTool.Crop -> cropGesture(state, first, footprint, slop = HANDLE_SLOP_DP * density)
            ImageEditTool.Draw -> drawGesture(state, first, footprint, livePoints, onCommitted)
            ImageEditTool.Text -> textGesture(state, first, footprint, textMeasurer, onEditText)
        }
    }
}

private suspend fun AwaitPointerEventScope.cropGesture(
    state: ImageEditState,
    first: PointerInputChange,
    footprint: Rect,
    slop: Float,
) {
    if (footprint.isEmpty) return
    val handle = cropHandleAt(first.position, state.edits.shownCrop.onCanvas(footprint), slop)
        ?: return viewportGesture(state)
    first.consume()
    do {
        val event = awaitPointerEvent()
        val change = event.changes.firstOrNull { it.id == first.id } ?: break
        val delta = change.positionChange()
        if (delta != Offset.Zero) {
            val normalized = Offset(delta.x / footprint.width, delta.y / footprint.height)
            state.dragCrop(state.edits.shownCrop.dragged(handle, normalized, state.aspectRatio, state.shownSize))
        }
        change.consume()
    } while (change.pressed)
    state.endCropDrag()
}

/** Fingers away from anything to edit: one pans the zoomed photo, two pinch and pan it. */
private suspend fun AwaitPointerEventScope.viewportGesture(state: ImageEditState) {
    var pointerCount = 1
    do {
        val event = awaitPointerEvent()
        val pressed = event.changes.filter { it.pressed }
        if (pressed.size == pointerCount) {
            val zoom = event.calculateZoom()
            val pan = event.calculatePan()
            if (zoom != 1f) state.zoomBy(zoom, event.calculateCentroid(useCurrent = true))
            if (pan != Offset.Zero) state.panBy(pan)
        }
        pointerCount = pressed.size
        event.changes.forEach { it.consume() }
    } while (pressed.isNotEmpty())
}

private suspend fun AwaitPointerEventScope.drawGesture(
    state: ImageEditState,
    first: PointerInputChange,
    footprint: Rect,
    livePoints: SnapshotStateList<Offset>,
    onCommitted: () -> Unit,
) {
    val sourcePoints = ArrayList<Offset>()
    var transforming = false
    var pointerCount = 1
    livePoints.clear()
    if (!footprint.isEmpty) {
        livePoints += first.position
        state.orientation.toSource(first.position, footprint)?.let { sourcePoints += it }
    }
    do {
        val event = awaitPointerEvent()
        val pressed = event.changes.filter { it.pressed }
        if (pressed.size >= 2 && !transforming) {
            transforming = true
            livePoints.clear()
            sourcePoints.clear()
        }
        if (transforming) {
            if (pressed.size == pointerCount) {
                val zoom = event.calculateZoom()
                val pan = event.calculatePan()
                if (zoom != 1f) state.zoomBy(zoom, event.calculateCentroid(useCurrent = true))
                if (pan != Offset.Zero) state.panBy(pan)
            }
            pointerCount = pressed.size
        } else {
            val change = event.changes.firstOrNull { it.id == first.id } ?: event.changes.first()
            if (change.pressed && !footprint.isEmpty) {
                val previous = livePoints.lastOrNull()
                if (previous == null || (change.position - previous).getDistance() >= MIN_POINT_DISTANCE_PX) {
                    if (livePoints.size < MAX_STROKE_POINTS) {
                        livePoints += change.position
                        state.orientation.toSource(change.position, footprint)?.let { sourcePoints += it }
                    }
                }
            }
        }
        event.changes.forEach { it.consume() }
    } while (pressed.isNotEmpty())

    if (!transforming && sourcePoints.isNotEmpty() && !footprint.isEmpty) {
        val shorterSide = footprint.shorterSide
        if (state.brush == Brush.Eraser) {
            state.eraseStrokes(sourcePoints, radius = ERASER_RADIUS_DP * density / shorterSide)
        } else {
            state.addStroke(sourcePoints, width = state.brushWidthDp * density / shorterSide)
        }
        onCommitted()
    }
    livePoints.clear()
}

private suspend fun AwaitPointerEventScope.textGesture(
    state: ImageEditState,
    first: PointerInputChange,
    footprint: Rect,
    textMeasurer: TextMeasurer,
    onEditText: (id: String) -> Unit,
) {
    val hit = if (footprint.isEmpty) null else state.textAt(first.position, footprint, textMeasurer, this)
    val wasSelected = hit != null && hit.id == state.selectedTextId
    if (hit != null) state.selectedTextId = hit.id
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
                    if (zoom != 1f) state.zoomBy(zoom, event.calculateCentroid(useCurrent = true))
                    if (pan != Offset.Zero) state.panBy(pan)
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
                    state.panBy(delta)
                }
            }
        }
        pointerCount = maxOf(pointerCount, pressed.size)
        event.changes.forEach { it.consume() }
    } while (pressed.isNotEmpty())
    state.endTextDrag()

    if (!moved && pointerCount == 1) {
        when {
            hit == null -> state.selectedTextId = null
            wasSelected -> onEditText(hit.id)
        }
    }
}

/** The text moved by [pan] (canvas pixels), scaled by [zoom] and turned by [turn] degrees as seen on screen. */
private fun TextOverlayUi.transformed(
    zoom: Float,
    turn: Float,
    pan: Offset,
    state: ImageEditState,
    footprint: Rect,
): TextOverlayUi {
    val orientation = state.orientation
    val center = orientation.toCanvas(Offset(x, y), footprint) + pan
    val moved = orientation.toSource(center, footprint) ?: Offset(x, y)
    return copy(
        x = moved.x,
        y = moved.y,
        scale = (scale * zoom).coerceIn(ImageEditState.MIN_TEXT_SCALE, ImageEditState.MAX_TEXT_SCALE),
        rotation = rotation + orientation.sourceRotationDelta(turn),
    )
}

/** The topmost text under [position], allowing a little room around it for fingers. */
private fun ImageEditState.textAt(
    position: Offset,
    footprint: Rect,
    textMeasurer: TextMeasurer,
    density: Density,
): TextOverlayUi? {
    val slop = HANDLE_SLOP_DP * density.density
    return edits.texts.lastOrNull { text ->
        val layout = measureOverlay(text, footprint, textMeasurer, density)
        val center = orientation.toCanvas(Offset(text.x, text.y), footprint)
        val local = (position - center).rotatedBy(-orientation.shownRotation(text.rotation))
        abs(local.x) <= layout.size.width / 2f + slop && abs(local.y) <= layout.size.height / 2f + slop
    }
}

private fun Offset.rotatedBy(degrees: Float): Offset {
    val radians = degrees * PI.toFloat() / HALF_TURN_DEGREES
    val cos = cos(radians)
    val sin = sin(radians)
    return Offset(x * cos - y * sin, x * sin + y * cos)
}

private const val HANDLE_SLOP_DP = 24f
private const val ERASER_RADIUS_DP = 14f
private const val MIN_POINT_DISTANCE_PX = 1.5f
private const val MAX_STROKE_POINTS = 2_048
private const val HALF_TURN_DEGREES = 180f
