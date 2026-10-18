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
import com.metoly.metochat.feature.chat.impl.ui.sticker.applyStickerLasso
import com.metoly.metochat.feature.chat.impl.ui.sticker.paintStickerMask
import io.github.yuroyami.imagekodec.KiteBitmap

/** What the editor does with a single-finger drag. */
internal enum class StickerEditorTool { Cutout, Erase, Restore, Crop, Move }

/** One undoable step: everything a tool can change, in source space. */
private class StickerEditSnapshot(val crop: StickerCrop, val mask: ByteArray, val orientation: StickerOrientation)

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

    /** The canvas' last laid-out size, so the zoom buttons can zoom around its centre. */
    var canvasSize: Size by mutableStateOf(Size.Zero)

    /** Brush diameter in dp on screen; a zoomed-in brush paints finer source pixels. */
    var brushSizeDp: Float by mutableStateOf(DEFAULT_BRUSH_DP)

    /** Whether the saved sticker gets the white sticker border. */
    var outline: Boolean by mutableStateOf(true)

    private val undoStack = mutableStateListOf<StickerEditSnapshot>()
    private val redoStack = mutableStateListOf<StickerEditSnapshot>()

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    val hasEdits: Boolean
        get() = !crop.isFull || !orientation.isIdentity || mask !== opaqueMask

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

    fun reset() {
        if (!hasEdits) return
        commit {
            crop = StickerCrop()
            mask = opaqueMask
            orientation = StickerOrientation()
        }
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

    /** One tap of a zoom button: scales around the canvas centre. */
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

    private fun snapshot() = StickerEditSnapshot(crop, mask, orientation)

    private fun restore(snapshot: StickerEditSnapshot) {
        crop = snapshot.crop
        mask = snapshot.mask
        orientation = snapshot.orientation
    }

    private companion object {
        const val MAX_UNDO_STEPS = 24
        const val DEFAULT_BRUSH_DP = 22f
        const val MIN_CROP_FRACTION = 0.05f
    }
}

@Composable
internal fun rememberStickerEditorState(source: KiteBitmap): StickerEditorState =
    remember(source) { StickerEditorState(source) }
