@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.attachment.editor

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.metoly.metochat.feature.chat.impl.ui.model.ImageEditsUi
import com.metoly.metochat.feature.chat.impl.ui.model.StrokeUi
import com.metoly.metochat.feature.chat.impl.ui.model.TextOverlayUi
import com.metoly.metochat.feature.chat.impl.ui.model.TextStyleUi
import com.metoly.metochat.feature.chat.impl.ui.sticker.editor.StickerOrientation

/**
 * Draws a photo with its edits: the turned photo filling [footprint], then the strokes and the
 * texts in the same frame. One routine for the editor's canvas, the preview pages, the strip's
 * thumbnails and the rendered copy, so they cannot disagree. The caller clips to the crop.
 * [hiddenTextId] leaves one text out (the one being typed); [selectedTextId] frames one.
 */
internal fun DrawScope.drawEditedPhoto(
    painter: Painter,
    edits: ImageEditsUi,
    footprint: Rect,
    textMeasurer: TextMeasurer,
    hiddenTextId: String? = null,
    selectedTextId: String? = null,
) {
    if (footprint.isEmpty) return
    val orientation = edits.orientation
    drawOrientedPainter(painter, footprint, orientation)
    edits.strokes.forEach { stroke -> drawStroke(stroke, footprint, orientation) }
    edits.texts.forEach { text ->
        if (text.id != hiddenTextId) {
            drawTextOverlay(text, footprint, orientation, textMeasurer, selected = text.id == selectedTextId)
        }
    }
}

/**
 * The photo turned as [orientation] shows it, covering [footprint]. The mirror is listed before
 * the turns because canvas transforms pre-concatenate: the photo is turned first, then mirrored.
 */
internal fun DrawScope.drawOrientedPainter(painter: Painter, footprint: Rect, orientation: StickerOrientation) {
    val pivot = footprint.center
    val drawn = if (orientation.swapsAxes) {
        Rect(pivot - Offset(footprint.height / 2f, footprint.width / 2f), Size(footprint.height, footprint.width))
    } else {
        footprint
    }
    withTransform({
        if (orientation.mirrored) scale(scaleX = -1f, scaleY = 1f, pivot = pivot)
        if (orientation.quarterTurns != 0) {
            rotate(degrees = QUARTER_TURN_DEGREES * orientation.quarterTurns, pivot = pivot)
        }
    }) {
        translate(left = drawn.left, top = drawn.top) {
            with(painter) { draw(size = Size(drawn.width, drawn.height)) }
        }
    }
}

internal fun DrawScope.drawStroke(stroke: StrokeUi, footprint: Rect, orientation: StickerOrientation) {
    val width = stroke.width * footprint.shorterSide
    val points = stroke.points
    if (points.size < 2) return
    val color = Color(stroke.color)
    if (points.size == 2) {
        drawCircle(color, radius = width / 2f, center = orientation.toCanvas(Offset(points[0], points[1]), footprint))
        return
    }
    val path = Path()
    val start = orientation.toCanvas(Offset(points[0], points[1]), footprint)
    path.moveTo(start.x, start.y)
    var index = 2
    while (index + 1 < points.size) {
        val point = orientation.toCanvas(Offset(points[index], points[index + 1]), footprint)
        path.lineTo(point.x, point.y)
        index += 2
    }
    drawPath(path, color, style = Stroke(width = width, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** A stroke still being drawn, in canvas points, with the brush's own look. */
internal fun DrawScope.drawLiveStroke(points: List<Offset>, color: Color, width: Float) {
    if (points.isEmpty()) return
    if (points.size == 1) {
        drawCircle(color, radius = width / 2f, center = points.first())
        return
    }
    val path = Path()
    path.moveTo(points.first().x, points.first().y)
    for (index in 1 until points.size) path.lineTo(points[index].x, points[index].y)
    drawPath(path, color, style = Stroke(width = width, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** The laid-out text of an overlay at the size it has on a canvas whose photo covers [footprint]. */
internal fun measureOverlay(
    text: TextOverlayUi,
    footprint: Rect,
    textMeasurer: TextMeasurer,
    density: Density,
): TextLayoutResult {
    val fontSize = text.scale * footprint.shorterSide
    val style = with(density) {
        TextStyle(
            color = Color(text.color),
            fontSize = fontSize.toSp(),
            lineHeight = (fontSize * LINE_HEIGHT).toSp(),
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
    }
    val maxWidth = (footprint.shorterSide * MAX_TEXT_WIDTH).toInt().coerceAtLeast(1)
    return textMeasurer.measure(text.text, style, constraints = Constraints(maxWidth = maxWidth), density = density)
}

internal fun DrawScope.drawTextOverlay(
    text: TextOverlayUi,
    footprint: Rect,
    orientation: StickerOrientation,
    textMeasurer: TextMeasurer,
    selected: Boolean = false,
) {
    val layout = measureOverlay(text, footprint, textMeasurer, density = this)
    val size = layout.size.toSize()
    val center = orientation.toCanvas(Offset(text.x, text.y), footprint)
    val topLeft = center - Offset(size.width / 2f, size.height / 2f)
    val color = Color(text.color)
    val contrast = color.contrast()
    val padding = text.scale * footprint.shorterSide * PILL_PADDING
    withTransform({ rotate(orientation.shownRotation(text.rotation), pivot = center) }) {
        when (text.style) {
            TextStyleUi.Plain -> Unit
            TextStyleUi.Pill -> drawRoundRect(
                color = contrast.copy(alpha = PILL_ALPHA),
                topLeft = topLeft - Offset(padding, padding / 2f),
                size = Size(size.width + padding * 2f, size.height + padding),
                cornerRadius = CornerRadius(padding),
            )
            TextStyleUi.Outline -> drawText(
                textLayoutResult = layout,
                color = contrast,
                topLeft = topLeft,
                drawStyle = Stroke(width = text.scale * footprint.shorterSide * OUTLINE_WIDTH, join = StrokeJoin.Round),
            )
        }
        drawText(textLayoutResult = layout, topLeft = topLeft)
        if (selected) {
            drawRect(
                color = Color.White,
                topLeft = topLeft - Offset(padding, padding),
                size = Size(size.width + padding * 2f, size.height + padding * 2f),
                style = Stroke(
                    width = 1.5.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())),
                ),
            )
        }
    }
}

/** Black or white, whichever reads on this colour. */
internal fun Color.contrast(): Color = if (luminance() > LIGHT_LUMINANCE) Color.Black else Color.White

private const val LINE_HEIGHT = 1.15f
private const val MAX_TEXT_WIDTH = 0.9f
private const val PILL_PADDING = 0.35f
private const val PILL_ALPHA = 0.85f
private const val OUTLINE_WIDTH = 0.1f
private const val LIGHT_LUMINANCE = 0.5f
