@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.attachment.editor

import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.metoly.metochat.feature.chat.impl.ui.model.EditRectUi
import com.metoly.metochat.feature.chat.impl.ui.sticker.StickerCrop
import com.metoly.metochat.feature.chat.impl.ui.sticker.editor.drawCropOverlay

/**
 * The editor's work surface: the whole turned photo with its strokes and texts, zoomed and panned
 * by the viewport, the stroke in progress, and the crop frame. The crop frame is live with the
 * crop tool and a quiet shade with the others. Transparent around the photo, so the screen's
 * backdrop shows through and the glass chrome has it to blur. Gestures are [imageEditGestures];
 * the stroke in progress is read in the draw phase only.
 */
@Composable
internal fun ImageEditCanvas(
    state: ImageEditState,
    painter: Painter,
    enabled: Boolean,
    hiddenTextId: String?,
    onEditText: (id: String) -> Unit,
    onCommitted: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val textMeasurer = rememberTextMeasurer()
    val livePoints = remember(state) { mutableStateListOf<Offset>() }
    val cropLine = MaterialTheme.colorScheme.primary
    Canvas(
        modifier = modifier
            .clipToBounds()
            .onSizeChanged { state.canvasSize = it.toSize() }
            .pointerInput(state, enabled) {
                if (!enabled) return@pointerInput
                imageEditGestures(
                    state = state,
                    livePoints = livePoints,
                    textMeasurer = textMeasurer,
                    onEditText = onEditText,
                    onCommitted = onCommitted,
                )
            },
    ) {
        val shown = state.shownSize
        val footprint = state.viewport.imageRect(size, shown.width, shown.height)
        if (footprint.isEmpty) return@Canvas
        drawEditedPhoto(
            painter = painter,
            edits = state.edits,
            footprint = footprint,
            textMeasurer = textMeasurer,
            hiddenTextId = hiddenTextId,
            selectedTextId = state.selectedTextId.takeIf { state.tool == ImageEditTool.Text },
        )
        if (livePoints.isNotEmpty()) {
            val (color, width) = when (state.brush) {
                Brush.Eraser -> Color.White.copy(alpha = ERASER_TRAIL_ALPHA) to ERASER_TRAIL_WIDTH.toPx()
                Brush.Marker -> Color(state.brushColor.withAlpha(MARKER_ALPHA)) to state.brushWidthDp.dp.toPx()
                Brush.Pen -> Color(state.brushColor) to state.brushWidthDp.dp.toPx()
            }
            drawLiveStroke(livePoints, color, width)
        }
        val crop = state.edits.shownCrop
        if (state.tool == ImageEditTool.Crop) {
            drawCropOverlay(footprint, crop.toStickerCrop(), Color.Black.copy(alpha = CROP_SHADE_ALPHA), cropLine)
        } else if (!crop.isFull) {
            val line = cropLine.copy(alpha = IDLE_CROP_LINE_ALPHA)
            drawCropOverlay(footprint, crop.toStickerCrop(), Color.Black.copy(alpha = IDLE_CROP_SHADE_ALPHA), line)
        }
    }
}

private fun EditRectUi.toStickerCrop(): StickerCrop = StickerCrop(left, top, right, bottom)

private const val MARKER_ALPHA = 0x80
private const val ERASER_TRAIL_ALPHA = 0.4f
private val ERASER_TRAIL_WIDTH = 28.dp
private const val CROP_SHADE_ALPHA = 0.5f
private const val IDLE_CROP_SHADE_ALPHA = 0.3f
private const val IDLE_CROP_LINE_ALPHA = 0.7f
