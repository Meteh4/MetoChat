@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.attachment.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntSize
import com.metoly.metochat.feature.chat.impl.ui.model.DrawToolUi
import com.metoly.metochat.feature.chat.impl.ui.model.EditRectUi
import com.metoly.metochat.feature.chat.impl.ui.model.ImageEditsUi
import com.metoly.metochat.feature.chat.impl.ui.model.StrokeUi
import com.metoly.metochat.feature.chat.impl.ui.model.TextOverlayUi
import com.metoly.metochat.feature.chat.impl.ui.model.TextStyleUi
import com.metoly.metochat.feature.chat.impl.ui.sticker.editor.StickerOrientation
import com.metoly.metochat.feature.chat.impl.ui.sticker.editor.StickerViewport
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.collections.immutable.toImmutableList

/** What the editor does with a finger on the photo. */
internal enum class ImageEditTool { Crop, Draw, Text }

/** The crop frame's locked proportions; `null` ratio means free, `0` the photo's own. */
internal enum class CropAspect(val ratio: Float?) {
    Free(null),
    Original(0f),
    Square(1f),
    FourByThree(4f / 3f),
    ThreeByFour(3f / 4f),
    SixteenByNine(16f / 9f),
    NineBySixteen(9f / 16f),
}

/** How an eraser touch chooses strokes; the brush tools never erase. */
internal enum class Brush { Pen, Marker, Eraser }

/**
 * The media editor's working copy of one photo's edits (ADR 0024): the edits themselves with an
 * undo / redo history, the active tool and its settings, the selected text and the viewport.
 * [source] is the decoded photo's size, which the frame coordinates are normalized to. Every
 * change goes through [commit], so each is one undo step; crop drags update live and commit at
 * the end of the drag.
 */
@Stable
internal class ImageEditState(
    val initial: ImageEditsUi,
    val source: IntSize,
    initialTool: ImageEditTool = ImageEditTool.Crop,
) {

    var edits: ImageEditsUi by mutableStateOf(initial)
        private set
    var tool: ImageEditTool by mutableStateOf(initialTool)
    var aspect: CropAspect by mutableStateOf(CropAspect.Free)
    var brush: Brush by mutableStateOf(Brush.Pen)
    var brushColor: Int by mutableStateOf(DEFAULT_COLOR)
    var brushWidthDp: Float by mutableFloatStateOf(DEFAULT_BRUSH_DP)
    var textColor: Int by mutableStateOf(DEFAULT_COLOR)
    var textStyle: TextStyleUi by mutableStateOf(TextStyleUi.Plain)
    var selectedTextId: String? by mutableStateOf(null)
    var viewport: StickerViewport by mutableStateOf(StickerViewport())
    var canvasSize: Size by mutableStateOf(Size.Zero)

    private var undoStack: List<ImageEditsUi> by mutableStateOf(emptyList())
    private var redoStack: List<ImageEditsUi> by mutableStateOf(emptyList())
    private var dragStart: ImageEditsUi? = null

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
    val hasChanges: Boolean get() = edits != initial
    val orientation: StickerOrientation get() = edits.orientation
    val shownSize: IntSize get() = edits.shownSize(source.width, source.height)
    val selectedText: TextOverlayUi? get() = selectedTextId?.let { id -> edits.texts.firstOrNull { it.id == id } }

    /** The frame's proportions in shown pixels, `null` when free. */
    val aspectRatio: Float?
        get() = when (aspect) {
            CropAspect.Free -> null
            CropAspect.Original -> shownSize.width.toFloat() / shownSize.height
            else -> aspect.ratio
        }

    fun undo() {
        val previous = undoStack.lastOrNull() ?: return
        redoStack = redoStack + edits
        undoStack = undoStack.dropLast(1)
        edits = previous
        selectedTextId = null
    }

    fun redo() {
        val next = redoStack.lastOrNull() ?: return
        undoStack = undoStack + edits
        redoStack = redoStack.dropLast(1)
        edits = next
        selectedTextId = null
    }

    /** Back to the photo as picked (the step is undoable, like any other). */
    fun reset() = commit { ImageEditsUi() }

    fun rotate() = commit { it.copy(quarterTurns = (it.quarterTurns + 1) % QUARTER_TURNS) }

    fun mirror() = commit { it.copy(mirrored = !it.mirrored) }

    /** Fits the crop frame to the chosen proportions; a free aspect leaves it as it is. */
    fun applyAspect(aspect: CropAspect) {
        this.aspect = aspect
        val ratio = aspectRatio ?: return
        val shown = orientation.shown(edits.crop).centredWithAspect(ratio, shownSize)
        commit { it.copy(crop = orientation.unshown(shown)) }
    }

    fun clearCrop() {
        aspect = CropAspect.Free
        commit { it.copy(crop = EditRectUi.Full) }
    }

    /** A crop frame drag in progress: shown live, remembered as one step by [endCropDrag]. */
    fun dragCrop(shown: EditRectUi) {
        if (dragStart == null) dragStart = edits
        edits = edits.copy(crop = orientation.unshown(shown))
    }

    fun endCropDrag() = endDrag()

    /** Turns the drag since [dragStart] into one undoable step. */
    private fun endDrag() {
        val start = dragStart ?: return
        dragStart = null
        val result = edits
        if (result == start) return
        edits = start
        commit { result }
    }

    /** [points] are in the photo's frame; [width] is a fraction of the photo's shorter side. */
    fun addStroke(points: List<Offset>, width: Float) {
        if (points.isEmpty()) return
        val flat = FloatArray(points.size * 2)
        points.forEachIndexed { index, point ->
            flat[index * 2] = point.x
            flat[index * 2 + 1] = point.y
        }
        val tool = if (brush == Brush.Marker) DrawToolUi.Marker else DrawToolUi.Pen
        val color = if (brush == Brush.Marker) brushColor.withAlpha(MARKER_ALPHA) else brushColor
        commit { it.copy(strokes = (it.strokes + StrokeUi(tool, color, width, flat)).toImmutableList()) }
    }

    /** Removes every stroke that passes within [radius] (photo's frame) of any of [points]. */
    fun eraseStrokes(points: List<Offset>, radius: Float) {
        val kept = edits.strokes.filterNot { stroke -> stroke.passesNear(points, radius + stroke.width / 2f) }
        if (kept.size != edits.strokes.size) commit { it.copy(strokes = kept.toImmutableList()) }
    }

    @OptIn(ExperimentalUuidApi::class)
    fun addText(text: String, at: Offset = Offset(CENTER, CENTER)): TextOverlayUi {
        val overlay = TextOverlayUi(
            id = Uuid.random().toString(),
            text = text,
            color = textColor,
            style = textStyle,
            x = at.x,
            y = at.y,
            scale = DEFAULT_TEXT_SCALE,
            rotation = 0f,
        )
        commit { it.copy(texts = (it.texts + overlay).toImmutableList()) }
        selectedTextId = overlay.id
        return overlay
    }

    fun updateText(id: String, change: (TextOverlayUi) -> TextOverlayUi) {
        if (edits.texts.none { it.id == id }) return
        commit { it.copy(texts = it.texts.map { text -> if (text.id == id) change(text) else text }.toImmutableList()) }
    }

    /** A move, pinch or turn of a text in progress: shown live, committed by [endTextDrag]. */
    fun dragText(id: String, change: (TextOverlayUi) -> TextOverlayUi) {
        if (dragStart == null) dragStart = edits
        val texts = edits.texts.map { text -> if (text.id == id) change(text) else text }
        edits = edits.copy(texts = texts.toImmutableList())
    }

    fun endTextDrag() = endDrag()

    fun removeText(id: String) {
        if (selectedTextId == id) selectedTextId = null
        commit { it.copy(texts = it.texts.filterNot { text -> text.id == id }.toImmutableList()) }
    }

    fun zoomBy(factor: Float, around: Offset) {
        viewport = viewport.zoomedBy(factor, around, canvasSize, shownSize.width, shownSize.height)
    }

    fun panBy(delta: Offset) {
        viewport = viewport.pannedBy(delta, canvasSize, shownSize.width, shownSize.height)
    }

    fun fitToCanvas() {
        viewport = StickerViewport()
    }

    private inline fun commit(change: (ImageEditsUi) -> ImageEditsUi) {
        val next = change(edits)
        if (next == edits) return
        undoStack = (undoStack + edits).takeLast(MAX_HISTORY)
        redoStack = emptyList()
        edits = next
    }

    companion object {
        const val DEFAULT_COLOR: Int = 0xFFFFFFFF.toInt()
        const val DEFAULT_BRUSH_DP = 6f
        const val MIN_BRUSH_DP = 2f
        const val MAX_BRUSH_DP = 32f
        const val DEFAULT_TEXT_SCALE = 0.08f
        const val MIN_TEXT_SCALE = 0.02f
        const val MAX_TEXT_SCALE = 0.5f
        private const val CENTER = 0.5f
        private const val QUARTER_TURNS = 4
        private const val MAX_HISTORY = 50
        private const val MARKER_ALPHA = 0x80
    }
}

@Composable
internal fun rememberImageEditState(
    key: String,
    initial: ImageEditsUi,
    source: IntSize,
    initialTool: ImageEditTool,
): ImageEditState = remember(key, source) { ImageEditState(initial, source, initialTool) }

/** [alpha] replaces the colour's own alpha (0..255). */
internal fun Int.withAlpha(alpha: Int): Int = (this and 0x00FFFFFF) or (alpha shl 24)

private fun StrokeUi.passesNear(points: List<Offset>, radius: Float): Boolean {
    val radiusSquared = radius * radius
    var index = 0
    while (index + 1 < this.points.size) {
        val x = this.points[index]
        val y = this.points[index + 1]
        for (point in points) {
            val dx = point.x - x
            val dy = point.y - y
            if (dx * dx + dy * dy <= radiusSquared) return true
        }
        index += 2
    }
    return false
}
