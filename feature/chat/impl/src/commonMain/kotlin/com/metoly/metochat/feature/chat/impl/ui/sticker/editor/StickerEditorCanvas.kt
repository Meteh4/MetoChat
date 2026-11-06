@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.sticker.editor

import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.metoly.metochat.feature.chat.impl.ui.attachment.editor.Brush
import com.metoly.metochat.feature.chat.impl.ui.attachment.editor.drawLiveStroke
import com.metoly.metochat.feature.chat.impl.ui.attachment.editor.drawStroke
import com.metoly.metochat.feature.chat.impl.ui.attachment.editor.drawTextOverlay
import com.metoly.metochat.feature.chat.impl.ui.sticker.toComposeImageBitmap
import io.github.yuroyami.imagekodec.KiteBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The editor's work surface: the masked image, zoomed and panned by the viewport, with the active
 * tool's overlay — the crop frame, the lasso being traced, the brush stroke and its cursor. It is
 * transparent around the image: the screen draws the checkerboard behind it, edge to edge, so the
 * glass chrome has it to blur. Gestures are [stickerEditorGestures]; everything in progress is
 * read in the draw phase only, so a stroke never recomposes the screen around the canvas.
 */
@Composable
internal fun StickerEditorCanvas(
    state: StickerEditorState,
    enabled: Boolean,
    onStrokeCommitted: () -> Unit,
    hiddenTextId: String?,
    onEditText: (id: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current.density
    val textMeasurer = rememberTextMeasurer()
    val previewRaster by produceState(initialValue = state.source, key1 = state.source, key2 = state.mask) {
        value = withContext(Dispatchers.Default) { state.source.withStickerMask(state.mask) }
    }
    val previewImage = remember(previewRaster) { previewRaster.toComposeImageBitmap() }
    val livePoints = remember(state) { mutableStateListOf<Offset>() }
    val colors = MaterialTheme.colorScheme
    val cropLine = colors.primary
    val eraseColor = colors.error
    val restoreColor = colors.tertiary

    Canvas(
        modifier = modifier
            .clipToBounds()
            .onSizeChanged { state.canvasSize = it.toSize() }
            .pointerInput(state, enabled) {
                if (!enabled) return@pointerInput
                stickerEditorGestures(
                    state = state,
                    livePoints = livePoints,
                    density = density,
                    textMeasurer = textMeasurer,
                    onStrokeCommitted = onStrokeCommitted,
                    onEditText = onEditText,
                )
            },
    ) {
        val (shownWidth, shownHeight) = state.shownSize
        val rect = state.viewport.imageRect(size, shownWidth, shownHeight)
        drawOrientedImage(previewImage, rect, state.orientation)
        val toCanvas = { point: Offset ->
            sourceToCanvas(point, rect, state.orientation, state.source.width, state.source.height)
        }
        clipRect(rect.left, rect.top, rect.right, rect.bottom) {
            state.overlays.strokes.forEach { stroke -> drawStroke(stroke, rect, state.orientation) }
            state.overlays.texts.filterNot { it.id == hiddenTextId }.forEach { text ->
                drawTextOverlay(
                    text = text,
                    footprint = rect,
                    orientation = state.orientation,
                    textMeasurer = textMeasurer,
                    selected = state.tool == StickerEditorTool.Text && text.id == state.selectedTextId,
                )
            }
            when (state.tool) {
                StickerEditorTool.Crop -> {
                    val shown = if (livePoints.size > 1) {
                        cropBetween(state, livePoints.first(), livePoints.last())
                    } else {
                        state.orientation.cropFromSource(state.crop)
                    }
                    drawCropOverlay(rect, shown, Color.Black.copy(alpha = CROP_SHADE_ALPHA), cropLine)
                }
                StickerEditorTool.Cutout -> drawStrokePreview(
                    livePoints,
                    toCanvas,
                    Color.White,
                    2.dp.toPx(),
                    close = true,
                )
                StickerEditorTool.Erase, StickerEditorTool.Restore -> {
                    val brushWidth = state.brushSizeDp * density
                    val color = if (state.tool == StickerEditorTool.Erase) eraseColor else restoreColor
                    val preview = color.copy(alpha = BRUSH_PREVIEW_ALPHA)
                    drawStrokePreview(livePoints, toCanvas, preview, brushWidth, close = false)
                    livePoints.lastOrNull()?.let { last -> drawBrushCursor(toCanvas(last), brushWidth / 2f) }
                }
                StickerEditorTool.Draw -> {
                    val points = livePoints.map(toCanvas)
                    val (color, width) = when (state.drawBrush) {
                        Brush.Eraser -> Color.White.copy(alpha = ERASER_TRAIL_ALPHA) to ERASER_TRAIL_WIDTH.toPx()
                        Brush.Marker -> {
                            val marker = (state.drawColor and 0x00FFFFFF) or MARKER_ALPHA
                            Color(marker) to state.drawBrushWidthDp * density
                        }
                        Brush.Pen -> Color(state.drawColor) to state.drawBrushWidthDp * density
                    }
                    drawLiveStroke(points, color, width)
                }
                StickerEditorTool.Text, StickerEditorTool.Move -> Unit
            }
        }
        if (state.tool != StickerEditorTool.Crop && !state.crop.isFull) {
            val shown = state.orientation.cropFromSource(state.crop)
            drawCropOverlay(rect, shown, Color.Black.copy(alpha = IDLE_CROP_SHADE_ALPHA), cropLine.copy(alpha = 0.7f))
        }
    }
}

/** The source with the mask multiplied into its alpha, for the live preview. */
private fun KiteBitmap.withStickerMask(mask: ByteArray): KiteBitmap {
    if (mask.size != argb.size) return this
    val pixels = argb.copyOf()
    for (index in pixels.indices) {
        val sourceAlpha = pixels[index] ushr 24
        val alpha = sourceAlpha * (mask[index].toInt() and 0xFF) / 255
        pixels[index] = (pixels[index] and 0x00FFFFFF) or (alpha shl 24)
    }
    return KiteBitmap(width, height, pixels)
}

private const val CROP_SHADE_ALPHA = 0.5f
private const val IDLE_CROP_SHADE_ALPHA = 0.3f
private const val BRUSH_PREVIEW_ALPHA = 0.55f
private const val ERASER_TRAIL_ALPHA = 0.4f
private const val MARKER_ALPHA = 0x80000000.toInt()
private val ERASER_TRAIL_WIDTH = 28.dp
