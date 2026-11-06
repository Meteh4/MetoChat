@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.sticker.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import com.metoly.metochat.feature.chat.impl.ui.sticker.StickerCrop
import com.metoly.metochat.feature.chat.impl.ui.attachment.editor.ImageEditState
import com.metoly.metochat.feature.chat.impl.ui.model.DrawToolUi
import com.metoly.metochat.feature.chat.impl.ui.model.ImageEditsUi
import com.metoly.metochat.feature.chat.impl.ui.model.StrokeUi
import com.metoly.metochat.feature.chat.impl.ui.model.TextOverlayUi
import com.metoly.metochat.feature.chat.impl.ui.model.TextStyleUi
import com.metoly.metochat.feature.chat.impl.ui.sticker.applyStickerLasso
import com.metoly.metochat.feature.chat.impl.ui.sticker.paintStickerMask
import kotlinx.collections.immutable.toImmutableList
import io.github.yuroyami.imagekodec.KiteBitmap
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.min

/** What the editor does with a single-finger drag. */
internal enum class StickerEditorTool { Cutout, Erase, Restore, Crop, Move, Draw, Text }

/** One undoable step: everything a tool can change, in source space. */
private class StickerEditSnapshot(
    val crop: StickerCrop,
    val mask: ByteArray,
    val orientation: StickerOrientation,
    val overlays: ImageEditsUi,
)

/**
 * The editor's working document for one decoded [source]: the visibility mask and crop in source
 * space, the orientation it is shown and saved in, the undo/redo history, and the viewport. The
 * pixels of [source] never change; every tool writes the mask or the crop, so undo is a copy of
 * the mask (one byte a pixel, at most 1 MiB) and never of the image.
 */
@Stable
internal class StickerEditorState(val source: KiteBitmap) {

    private val pixelCount = source.width * source.height

    /** Masks are never written in place, so "unedited" is "still this array" (no scan needed). */
    private val opaqueMask = ByteArray(pixelCount) { 0xFF.toByte() }

    var tool: StickerEditorTool by mutableStateOf(StickerEditorTool.Cutout)
    var crop: StickerCrop by mutableStateOf(StickerCrop())
        private set
    var mask: ByteArray by mutableStateOf(opaqueMask)
        private set
    var orientation: StickerOrientation by mutableStateOf(StickerOrientation())
        private set
    var viewport: StickerViewport by mutableStateOf(StickerViewport())
        private set

    /** The canvas' last laid-out size, so the zoom buttons can zoom around its center. */
    var canvasSize: Size by mutableStateOf(Size.Zero)

    /** Brush diameter in dp on screen; a zoomed-in brush paints finer source pixels. */
    var brushSizeDp: Float by mutableStateOf(DEFAULT_BRUSH_DP)

    /** Whether the saved sticker gets the white sticker border. */
    var outline: Boolean by mutableStateOf(true)

    /** Drawing and text overlays share the photo editor's normalized frame and value models. */
    var overlays: ImageEditsUi by mutableStateOf(ImageEditsUi())
        private set
    var drawColor: Int by mutableStateOf(ImageEditState.DEFAULT_COLOR)
    var drawTool: DrawToolUi by mutableStateOf(DrawToolUi.Pen)
    var textColor: Int by mutableStateOf(ImageEditState.DEFAULT_COLOR)
    var textStyle: TextStyleUi by mutableStateOf(TextStyleUi.Plain)
    var selectedTextId: String? by mutableStateOf(null)
        private set

    private var nextTextId = 1
    private val undoStack = mutableStateListOf<StickerEditSnapshot>()
    private val redoStack = mutableStateListOf<StickerEditSnapshot>()

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
    val selectedText: TextOverlayUi? get() = selectedTextId?.let { id -> overlays.texts.firstOrNull { it.id == id } }

    val hasEdits: Boolean
        get() = !crop.isFull || !orientation.isIdentity || mask !== opaqueMask || !overlays.isIdentity

    /** The size of the image as shown, after [orientation]. */
    val shownSize: Pair<Int, Int> get() = orientation.orientedSize(source.width, source.height)

    fun applyLasso(points: List<Offset>) {
        if (points.size < 3) return
        commit { mask = applyStickerLasso(source.width, source.height, mask, points) }
    }

    fun paint(points: List<Offset>, radiusPx: Float, restore: Boolean) {
        if (points.isEmpty()) return
        commit { mask = paintStickerMask(source.width, source.height, mask, points, radiusPx, restore) }
    }

    /** Sets the crop from a rectangle drawn on screen (normalized oriented coordinates). */
    fun cropShown(shown: StickerCrop) {
        if (shown.right - shown.left < MIN_CROP_FRACTION || shown.bottom - shown.top < MIN_CROP_FRACTION) return
        commit { crop = orientation.cropToSource(shown) }
    }

    fun clearCrop() {
        if (crop.isFull) return
        commit { crop = StickerCrop() }
    }

    fun rotate() = commit { orientation = orientation.rotated() }

    fun mirror() = commit { orientation = orientation.mirroredHorizontally() }

    /** Replaces the mask with the alpha of an automatic cutout (already in source dimensions). */
    fun applyCutoutMask(cutout: ByteArray) {
        if (cutout.size != pixelCount) return
        commit { mask = cutout }
    }

    /** Adds a photo-editor style stroke; points and width are normalized to the source frame. */
    fun addStroke(points: List<Offset>, width: Float) {
        if (points.isEmpty()) return
        val coordinates = FloatArray(points.size * 2)
        points.forEachIndexed { index, point ->
            coordinates[index * 2] = point.x / source.width
            coordinates[index * 2 + 1] = point.y / source.height
        }
        val color = if (drawTool == DrawToolUi.Marker) {
            (drawColor and 0x00FFFFFF) or MARKER_ALPHA
        } else drawColor
        val stroke = StrokeUi(drawTool, color, width, coordinates)
        commit { overlays = overlays.copy(strokes = (overlays.strokes + stroke).toImmutableList()) }
    }

    fun addText(text: String, at: Offset): TextOverlayUi? {
        if (text.isBlank()) return null
        val overlay = TextOverlayUi(
            id = "sticker-text-${nextTextId++}",
            text = text,
            color = textColor,
            style = textStyle,
            x = at.x,
            y = at.y,
            scale = DEFAULT_TEXT_SCALE,
            rotation = 0f,
        )
        commit { overlays = overlays.copy(texts = (overlays.texts + overlay).toImmutableList()) }
        selectedTextId = overlay.id
        return overlay
    }

    fun moveText(id: String, at: Offset) {
        if (overlays.texts.none { it.id == id }) return
        selectText(id)
        commit {
            overlays = overlays.copy(texts = overlays.texts.map { item ->
                if (item.id == id) item.copy(x = at.x, y = at.y) else item
            }.toImmutableList())
        }
    }

    fun updateText(id: String, text: String) {
        if (overlays.texts.none { it.id == id }) return
        if (text.isBlank()) {
            removeText(id)
            return
        }
        commit {
            overlays = overlays.copy(texts = overlays.texts.map { item ->
                if (item.id == id) item.copy(text = text) else item
            }.toImmutableList())
        }
    }

    fun selectText(id: String?) {
        selectedTextId = id
        selectedText?.let { text ->
            textColor = text.color
            textStyle = text.style
        }
    }

    fun chooseTextColor(color: Int) {
        textColor = color
        selectedText?.takeIf { it.color != color }?.let { selected ->
            commit { overlays = overlays.copy(texts = overlays.texts.map {
                if (it.id == selected.id) it.copy(color = color) else it
            }.toImmutableList()) }
        }
    }

    fun chooseTextStyle(style: TextStyleUi) {
        textStyle = style
        selectedText?.takeIf { it.style != style }?.let { selected ->
            commit { overlays = overlays.copy(texts = overlays.texts.map {
                if (it.id == selected.id) it.copy(style = style) else it
            }.toImmutableList()) }
        }
    }

    fun textAt(point: Offset): TextOverlayUi? = overlays.texts.asReversed().firstOrNull { text ->
        val shorterSide = min(source.width, source.height).toFloat()
        val fontSize = text.scale * shorterSide
        val maximumTextWidth = shorterSide * MAX_TEXT_WIDTH
        val estimatedLines = text.text.split('\n').sumOf { line ->
            ceil((line.length * fontSize * AVERAGE_GLYPH_WIDTH / maximumTextWidth).toDouble())
                .toInt()
                .coerceAtLeast(1)
        }
        val horizontalPadding = fontSize * TEXT_HIT_PADDING
        val verticalPadding = fontSize * TEXT_HIT_PADDING
        val halfWidth = (min(text.text.length * fontSize * AVERAGE_GLYPH_WIDTH, maximumTextWidth) + horizontalPadding) / 2f
        val halfHeight = (estimatedLines * fontSize * LINE_HEIGHT + verticalPadding) / 2f
        val dx = (point.x - text.x) * source.width
        val dy = (point.y - text.y) * source.height
        abs(dx) <= halfWidth && abs(dy) <= halfHeight
    }

    fun removeText(id: String) {
        if (overlays.texts.none { it.id == id }) return
        if (selectedTextId == id) selectedTextId = null
        commit { overlays = overlays.copy(texts = overlays.texts.filterNot { it.id == id }.toImmutableList()) }
    }

    fun reset() {
        if (!hasEdits) return
        commit {
            crop = StickerCrop()
            mask = opaqueMask
            orientation = StickerOrientation()
            overlays = ImageEditsUi()
        }
        selectedTextId = null
        viewport = StickerViewport()
    }

    fun undo() {
        val previous = undoStack.removeLastOrNull() ?: return
        redoStack += snapshot()
        restore(previous)
    }

    fun redo() {
        val next = redoStack.removeLastOrNull() ?: return
        undoStack += snapshot()
        restore(next)
    }

    fun zoomBy(factor: Float, around: Offset, canvas: Size) {
        val (width, height) = shownSize
        viewport = viewport.zoomedBy(factor, around, canvas, width, height)
    }

    fun panBy(delta: Offset, canvas: Size) {
        val (width, height) = shownSize
        viewport = viewport.pannedBy(delta, canvas, width, height)
    }

    /** One tap of a zoom button: scales around the canvas center. */
    fun zoomStep(factor: Float) {
        if (canvasSize.width <= 0f || canvasSize.height <= 0f) return
        zoomBy(factor, Offset(canvasSize.width / 2f, canvasSize.height / 2f), canvasSize)
    }

    fun fitToCanvas() {
        viewport = StickerViewport()
    }

    private inline fun commit(change: () -> Unit) {
        undoStack += snapshot()
        if (undoStack.size > MAX_UNDO_STEPS) undoStack.removeAt(0)
        redoStack.clear()
        change()
    }

    private fun snapshot() = StickerEditSnapshot(crop, mask, orientation, overlays)

    private fun restore(snapshot: StickerEditSnapshot) {
        crop = snapshot.crop
        mask = snapshot.mask
        orientation = snapshot.orientation
        overlays = snapshot.overlays
        selectedTextId = null
    }

    private companion object {
        const val MAX_UNDO_STEPS = 24
        const val DEFAULT_BRUSH_DP = 22f
        const val DEFAULT_TEXT_SCALE = 0.08f
        const val AVERAGE_GLYPH_WIDTH = 0.56f
        const val MAX_TEXT_WIDTH = 0.9f
        const val LINE_HEIGHT = 1.15f
        const val TEXT_HIT_PADDING = 0.7f
        const val MARKER_ALPHA = 0x80000000.toInt()
        const val MIN_CROP_FRACTION = 0.05f
    }
}

@Composable
internal fun rememberStickerEditorState(source: KiteBitmap): StickerEditorState =
    remember(source) { StickerEditorState(source) }
