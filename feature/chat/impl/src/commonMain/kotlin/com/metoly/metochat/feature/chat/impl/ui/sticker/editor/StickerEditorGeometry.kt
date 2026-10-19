@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.sticker.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import com.metoly.metochat.feature.chat.impl.ui.sticker.StickerCrop
import kotlin.math.max
import kotlin.math.min

/**
 * How the source image is shown and exported: [quarterTurns] clockwise quarter turns, then a
 * horizontal mirror when [mirrored]. The pixels, the mask and the crop stay in source space;
 * only what the user sees and the saved sticker are turned, so turning is instant and undoable.
 */
internal data class StickerOrientation(val quarterTurns: Int = 0, val mirrored: Boolean = false) {

    val swapsAxes: Boolean get() = quarterTurns % 2 == 1

    val isIdentity: Boolean get() = quarterTurns == 0 && !mirrored

    fun rotated(): StickerOrientation = copy(quarterTurns = (quarterTurns + 1) % 4)

    /**
     * Mirrors what is on screen. The mirror is applied after the turns, so flipping a turned
     * image flips it as the user sees it, not around the source's axis.
     */
    fun mirroredHorizontally(): StickerOrientation = copy(mirrored = !mirrored)

    /** The size the oriented image has for a source of [width] × [height]. */
    fun orientedSize(width: Int, height: Int): Pair<Int, Int> =
        if (swapsAxes) height to width else width to height

    /** Maps a normalized source point (0..1 on both axes) to where it appears on screen. */
    fun fromSource(point: Offset): Offset {
        val turned = when (quarterTurns) {
            1 -> Offset(1f - point.y, point.x)
            2 -> Offset(1f - point.x, 1f - point.y)
            3 -> Offset(point.y, 1f - point.x)
            else -> point
        }
        return if (mirrored) Offset(1f - turned.x, turned.y) else turned
    }

    /** The inverse of [fromSource]: where a normalized screen point lies in the source. */
    fun toSource(point: Offset): Offset {
        val unmirrored = if (mirrored) Offset(1f - point.x, point.y) else point
        return when (quarterTurns) {
            1 -> Offset(unmirrored.y, 1f - unmirrored.x)
            2 -> Offset(1f - unmirrored.x, 1f - unmirrored.y)
            3 -> Offset(1f - unmirrored.y, unmirrored.x)
            else -> unmirrored
        }
    }

    /** A source-space crop as the user sees it; axis-aligned rectangles stay rectangles. */
    fun cropFromSource(crop: StickerCrop): StickerCrop {
        val a = fromSource(Offset(crop.left, crop.top))
        val b = fromSource(Offset(crop.right, crop.bottom))
        return StickerCrop(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y))
    }

    /** The inverse of [cropFromSource]. */
    fun cropToSource(crop: StickerCrop): StickerCrop {
        val a = toSource(Offset(crop.left, crop.top))
        val b = toSource(Offset(crop.right, crop.bottom))
        return StickerCrop(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y))
    }
}

/**
 * Where the oriented image sits on the canvas: fitted and centered at [zoom] 1, scaled around the
 * canvas center by [zoom], then moved by [pan] (canvas pixels). Pure, so pinches, the zoom
 * buttons and pointer mapping all agree and can be tested without a canvas.
 */
internal data class StickerViewport(val zoom: Float = MIN_ZOOM, val pan: Offset = Offset.Zero) {

    val isFitted: Boolean get() = zoom <= MIN_ZOOM && pan == Offset.Zero

    /** The rectangle the oriented image of [imageWidth] × [imageHeight] covers on a canvas of [canvas]. */
    fun imageRect(canvas: Size, imageWidth: Int, imageHeight: Int): Rect {
        val fitted = fittedImageRect(canvas, imageWidth, imageHeight)
        if (fitted.isEmpty) return fitted
        val center = Offset(canvas.width / 2f, canvas.height / 2f)
        val topLeft = center + (fitted.topLeft - center) * zoom + pan
        return Rect(topLeft, Size(fitted.width * zoom, fitted.height * zoom))
    }

    /** Scales by [factor] keeping the canvas point [around] over the same image point. */
    fun zoomedBy(factor: Float, around: Offset, canvas: Size, imageWidth: Int, imageHeight: Int): StickerViewport {
        val newZoom = (zoom * factor).coerceIn(MIN_ZOOM, MAX_ZOOM)
        if (newZoom == zoom) return this
        val before = imageRect(canvas, imageWidth, imageHeight)
        if (before.isEmpty) return copy(zoom = newZoom)
        val ratio = newZoom / zoom
        val newTopLeft = around - (around - before.topLeft) * ratio
        val fitted = fittedImageRect(canvas, imageWidth, imageHeight)
        val center = Offset(canvas.width / 2f, canvas.height / 2f)
        val newPan = newTopLeft - center - (fitted.topLeft - center) * newZoom
        return StickerViewport(newZoom, newPan).clamped(canvas, imageWidth, imageHeight)
    }

    fun pannedBy(delta: Offset, canvas: Size, imageWidth: Int, imageHeight: Int): StickerViewport =
        copy(pan = pan + delta).clamped(canvas, imageWidth, imageHeight)

    /** Keeps the image reachable: it may not be pushed past the canvas center on any side. */
    fun clamped(canvas: Size, imageWidth: Int, imageHeight: Int): StickerViewport {
        if (zoom <= MIN_ZOOM) return StickerViewport()
        val rect = imageRect(canvas, imageWidth, imageHeight)
        if (rect.isEmpty) return this
        val centerX = canvas.width / 2f
        val centerY = canvas.height / 2f
        var dx = 0f
        var dy = 0f
        if (rect.left > centerX) dx = centerX - rect.left
        if (rect.right < centerX) dx = centerX - rect.right
        if (rect.top > centerY) dy = centerY - rect.top
        if (rect.bottom < centerY) dy = centerY - rect.bottom
        return if (dx == 0f && dy == 0f) this else copy(pan = pan + Offset(dx, dy))
    }

    companion object {
        const val MIN_ZOOM = 1f
        const val MAX_ZOOM = 8f

        /** One tap of the zoom buttons. */
        const val ZOOM_STEP = 1.5f
    }
}

/** The largest rectangle of the image's aspect that fits [canvas], centered; empty when either is empty. */
internal fun fittedImageRect(canvas: Size, imageWidth: Int, imageHeight: Int): Rect {
    if (canvas.width <= 0f || canvas.height <= 0f || imageWidth <= 0 || imageHeight <= 0) return Rect.Zero
    val scale = min(canvas.width / imageWidth, canvas.height / imageHeight)
    val width = imageWidth * scale
    val height = imageHeight * scale
    val left = (canvas.width - width) / 2f
    val top = (canvas.height - height) / 2f
    return Rect(left, top, left + width, top + height)
}

/**
 * Maps a canvas position to source pixel coordinates through [rect] (where the oriented image is
 * drawn) and [orientation]. Returns `null` for a point outside the image unless [clamp], which
 * pins it to the nearest edge so a stroke that leaves the image keeps painting along its border.
 */
internal fun canvasToSource(
    position: Offset,
    rect: Rect,
    orientation: StickerOrientation,
    sourceWidth: Int,
    sourceHeight: Int,
    clamp: Boolean,
): Offset? {
    if (rect.width <= 0f || rect.height <= 0f) return null
    val u = (position.x - rect.left) / rect.width
    val v = (position.y - rect.top) / rect.height
    if (!clamp && (u !in 0f..1f || v !in 0f..1f)) return null
    val source = orientation.toSource(Offset(u.coerceIn(0f, 1f), v.coerceIn(0f, 1f)))
    return Offset(
        (source.x * sourceWidth).coerceIn(0f, (sourceWidth - 1).toFloat()),
        (source.y * sourceHeight).coerceIn(0f, (sourceHeight - 1).toFloat()),
    )
}

/** The inverse of [canvasToSource] for drawing strokes that are kept in source pixels. */
internal fun sourceToCanvas(
    point: Offset,
    rect: Rect,
    orientation: StickerOrientation,
    sourceWidth: Int,
    sourceHeight: Int,
): Offset {
    val shown = orientation.fromSource(Offset(point.x / sourceWidth, point.y / sourceHeight))
    return Offset(rect.left + shown.x * rect.width, rect.top + shown.y * rect.height)
}
