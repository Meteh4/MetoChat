@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.sticker.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.metoly.metochat.feature.chat.impl.ui.sticker.StickerCrop
import kotlin.math.roundToInt

/** The transparency checkerboard behind the image, in two neutral surface tones. */
internal fun DrawScope.drawCheckerboard(light: Color, dark: Color) {
    val cell = CHECKER_CELL.toPx()
    var row = 0
    var y = 0f
    while (y < size.height) {
        var column = 0
        var x = 0f
        while (x < size.width) {
            drawRect(if ((row + column) % 2 == 0) light else dark, topLeft = Offset(x, y), size = Size(cell, cell))
            x += cell
            column++
        }
        y += cell
        row++
    }
}

/**
 * Draws the source image turned as [orientation] shows it, filling [rect] (the oriented
 * footprint). The mirror is listed before the turns because canvas transforms pre-concatenate:
 * the image is turned first and then mirrored, which is how the orientation is defined.
 */
internal fun DrawScope.drawOrientedImage(image: ImageBitmap, rect: Rect, orientation: StickerOrientation) {
    if (rect.isEmpty) return
    val pivot = rect.center
    val drawn = if (orientation.swapsAxes) {
        Rect(pivot - Offset(rect.height / 2f, rect.width / 2f), Size(rect.height, rect.width))
    } else {
        rect
    }
    withTransform({
        if (orientation.mirrored) scale(scaleX = -1f, scaleY = 1f, pivot = pivot)
        if (orientation.quarterTurns != 0) rotate(degrees = 90f * orientation.quarterTurns, pivot = pivot)
    }) {
        drawImage(
            image = image,
            dstOffset = IntOffset(drawn.left.roundToInt(), drawn.top.roundToInt()),
            dstSize = IntSize(drawn.width.roundToInt().coerceAtLeast(1), drawn.height.roundToInt().coerceAtLeast(1)),
        )
    }
}

/** Shades what the crop leaves out and frames what it keeps, with thirds and corner handles. */
internal fun DrawScope.drawCropOverlay(imageRect: Rect, crop: StickerCrop, shade: Color, lineColor: Color) {
    val kept = Rect(
        left = imageRect.left + crop.left * imageRect.width,
        top = imageRect.top + crop.top * imageRect.height,
        right = imageRect.left + crop.right * imageRect.width,
        bottom = imageRect.top + crop.bottom * imageRect.height,
    )
    val above = (kept.top - imageRect.top).coerceAtLeast(0f)
    val below = (imageRect.bottom - kept.bottom).coerceAtLeast(0f)
    val before = (kept.left - imageRect.left).coerceAtLeast(0f)
    val after = (imageRect.right - kept.right).coerceAtLeast(0f)
    drawRect(shade, Offset(imageRect.left, imageRect.top), Size(imageRect.width, above))
    drawRect(shade, Offset(imageRect.left, kept.bottom), Size(imageRect.width, below))
    drawRect(shade, Offset(imageRect.left, kept.top), Size(before, kept.height))
    drawRect(shade, Offset(kept.right, kept.top), Size(after, kept.height))
    val thin = 1.dp.toPx()
    for (fraction in 1..2) {
        val x = kept.left + kept.width * fraction / 3f
        val y = kept.top + kept.height * fraction / 3f
        drawLine(Color.White.copy(alpha = 0.6f), Offset(x, kept.top), Offset(x, kept.bottom), strokeWidth = thin)
        drawLine(Color.White.copy(alpha = 0.6f), Offset(kept.left, y), Offset(kept.right, y), strokeWidth = thin)
    }
    drawRect(lineColor, topLeft = kept.topLeft, size = kept.size, style = Stroke(width = 1.5.dp.toPx()))
    val handle = minOf(HANDLE_LENGTH.toPx(), kept.width / 3f, kept.height / 3f)
    val thick = 3.dp.toPx()
    val corners = listOf(
        kept.topLeft to Offset(1f, 1f),
        Offset(kept.right, kept.top) to Offset(-1f, 1f),
        Offset(kept.left, kept.bottom) to Offset(1f, -1f),
        kept.bottomRight to Offset(-1f, -1f),
    )
    for ((corner, direction) in corners) {
        val horizontal = corner + Offset(handle * direction.x, 0f)
        val vertical = corner + Offset(0f, handle * direction.y)
        drawLine(Color.White, corner, horizontal, strokeWidth = thick, cap = StrokeCap.Round)
        drawLine(Color.White, corner, vertical, strokeWidth = thick, cap = StrokeCap.Round)
    }
}

/**
 * A stroke in progress, mapped from source pixels: a dark halo under a light line, so it reads on
 * any photo. [close] joins the end to the start, as the lasso will.
 */
internal fun DrawScope.drawStrokePreview(
    points: List<Offset>,
    toCanvas: (Offset) -> Offset,
    color: Color,
    width: Float,
    close: Boolean,
) {
    if (points.isEmpty()) return
    val path = Path()
    val start = toCanvas(points.first())
    path.moveTo(start.x, start.y)
    for (index in 1 until points.size) {
        val mapped = toCanvas(points[index])
        path.lineTo(mapped.x, mapped.y)
    }
    if (close && points.size >= 3) path.close()
    val halo = Stroke(width = width + 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    drawPath(path, Color.Black.copy(alpha = 0.35f), style = halo)
    drawPath(path, color, style = Stroke(width = width, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** The brush cursor: a ring the size of the brush at [center], white with a dark halo. */
internal fun DrawScope.drawBrushCursor(center: Offset, radius: Float) {
    val halo = Stroke(3.dp.toPx())
    drawCircle(Color.Black.copy(alpha = 0.35f), radius = radius + 1.dp.toPx(), center = center, style = halo)
    drawCircle(Color.White, radius = radius, center = center, style = Stroke(1.5.dp.toPx()))
}

private val CHECKER_CELL = 14.dp
private val HANDLE_LENGTH = 18.dp
