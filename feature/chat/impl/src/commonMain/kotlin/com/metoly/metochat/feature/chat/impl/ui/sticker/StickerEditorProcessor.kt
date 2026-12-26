@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.sticker

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.metoly.metochat.feature.chat.impl.ui.attachment.editor.RenderedImageFormat
import com.metoly.metochat.feature.chat.impl.ui.attachment.editor.drawStroke
import com.metoly.metochat.feature.chat.impl.ui.attachment.editor.encode
import com.metoly.metochat.feature.chat.impl.ui.attachment.editor.drawTextOverlay
import com.metoly.metochat.feature.chat.impl.ui.model.ImageEditsUi
import com.metoly.metochat.feature.chat.impl.ui.sticker.editor.StickerOrientation
import io.github.yuroyami.imagekodec.ImageKodec
import io.github.yuroyami.imagekodec.KiteBitmap
import io.github.yuroyami.imagekodec.flippedHorizontal
import io.github.yuroyami.imagekodec.rotated180
import io.github.yuroyami.imagekodec.rotated270
import io.github.yuroyami.imagekodec.rotated90
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** The crop rectangle is normalized to the decoded source image. */
internal data class StickerCrop(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f,
) {
    val isFull: Boolean get() = left <= 0f && top <= 0f && right >= 1f && bottom >= 1f
}

/** Applies an antialiased freehand lasso to the current visibility mask. */
internal fun applyStickerLasso(
    width: Int,
    height: Int,
    currentMask: ByteArray,
    polygon: List<Offset>,
): ByteArray {
    if (width <= 0 || height <= 0 || currentMask.size != width * height || polygon.size < 3) return currentMask
    val result = currentMask.copyOf()
    val intersections = ArrayList<Float>(polygon.size)
    val coverage = IntArray(width)
    val subSamples = 4

    for (y in 0 until height) {
        coverage.fill(0)
        for (sampleY in 0 until subSamples) {
            val scanY = y + (sampleY + 0.5f) / subSamples
            intersections.clear()
            var previous = polygon.last()
            for (point in polygon) {
                if ((previous.y > scanY) != (point.y > scanY)) {
                    val x = previous.x + (scanY - previous.y) * (point.x - previous.x) / (point.y - previous.y)
                    intersections += x
                }
                previous = point
            }
            intersections.sort()
            var pair = 0
            while (pair + 1 < intersections.size) {
                val left = intersections[pair]
                val right = intersections[pair + 1]
                val startX = floor(left).toInt().coerceAtLeast(0)
                val endX = ceil(right).toInt().coerceAtMost(width)
                for (x in startX until endX) {
                    for (sampleX in 0 until subSamples) {
                        val sample = x + (sampleX + 0.5f) / subSamples
                        if (sample in left..<right) coverage[x]++
                    }
                }
                pair += 2
            }
        }
        val rowOffset = y * width
        for (x in 0 until width) {
            val index = rowOffset + x
            val oldAlpha = result[index].toInt() and 0xFF
            result[index] = (oldAlpha * coverage[x] / (subSamples * subSamples)).toByte()
        }
    }
    return result
}

/** Paints a soft-edged brush into the alpha mask; restore never increases alpha past full opacity. */
internal fun paintStickerMask(
    width: Int,
    height: Int,
    currentMask: ByteArray,
    points: List<Offset>,
    radius: Float,
    restore: Boolean,
): ByteArray {
    if (width <= 0 || height <= 0 || currentMask.size != width * height || points.isEmpty()) return currentMask
    val result = currentMask.copyOf()
    val safeRadius = radius.coerceAtLeast(1f)
    val feather = max(1f, safeRadius * 0.16f)

    fun paintAt(center: Offset) {
        val left = floor(center.x - safeRadius - feather).toInt().coerceAtLeast(0)
        val right = ceil(center.x + safeRadius + feather).toInt().coerceAtMost(width - 1)
        val top = floor(center.y - safeRadius - feather).toInt().coerceAtLeast(0)
        val bottom = ceil(center.y + safeRadius + feather).toInt().coerceAtMost(height - 1)
        for (y in top..bottom) {
            for (x in left..right) {
                val distance = sqrt((x - center.x) * (x - center.x) + (y - center.y) * (y - center.y))
                val coverage = ((safeRadius + feather - distance) / feather).coerceIn(0f, 1f)
                if (coverage <= 0f) continue
                val index = y * width + x
                val before = result[index].toInt() and 0xFF
                val after = if (restore) {
                    max(before, (255f * coverage).roundToInt())
                } else {
                    (before * (1f - coverage)).roundToInt()
                }
                result[index] = after.toByte()
            }
        }
    }

    if (points.size == 1) {
        paintAt(points.first())
    } else {
        for (segment in 0 until points.lastIndex) {
            val start = points[segment]
            val end = points[segment + 1]
            val distance = sqrt((end.x - start.x) * (end.x - start.x) + (end.y - start.y) * (end.y - start.y))
            val steps = max(1, ceil(distance / (safeRadius * 0.35f)).toInt())
            for (step in 0..steps) {
                val fraction = step.toFloat() / steps
                paintAt(Offset(start.x + (end.x - start.x) * fraction, start.y + (end.y - start.y) * fraction))
            }
        }
    }
    return result
}

/**
 * Renders an edited transparent square PNG with smooth resampling, turned as [orientation] shows
 * it, with a clean white sticker border when [outline].
 */
internal fun encodeEditedStickerPng(
    source: KiteBitmap,
    crop: StickerCrop,
    mask: ByteArray,
    orientation: StickerOrientation = StickerOrientation(),
    outline: Boolean = true,
): ByteArray = ImageKodec.encodePng(renderEditedSticker(source, crop, mask, orientation, outline))

/** Bakes photo-editor style drawing and text over the masked source before crop/orientation/export. */
internal fun renderEditedStickerWithOverlays(
    source: KiteBitmap,
    crop: StickerCrop,
    mask: ByteArray,
    orientation: StickerOrientation,
    outline: Boolean,
    overlays: ImageEditsUi,
    textMeasurer: TextMeasurer,
): KiteBitmap {
    require(mask.size == source.argb.size)
    if (overlays.strokes.isEmpty() && overlays.texts.isEmpty()) {
        return renderEditedSticker(source, crop, mask, orientation, outline)
    }

    val maskedPixels = source.argb.copyOf()
    for (index in maskedPixels.indices) {
        val alpha = (maskedPixels[index] ushr 24) * (mask[index].toInt() and 0xFF) / 255
        maskedPixels[index] = (maskedPixels[index] and 0x00FFFFFF) or (alpha shl 24)
    }
    val maskedImage = KiteBitmap(source.width, source.height, maskedPixels).toComposeImageBitmap()
    val composite = ImageBitmap(source.width, source.height)
    val canvasSize = Size(source.width.toFloat(), source.height.toFloat())
    val sourceFootprint = Rect(0f, 0f, canvasSize.width, canvasSize.height)
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(composite), canvasSize) {
        drawImage(maskedImage)
        overlays.strokes.forEach { drawStroke(it, sourceFootprint, StickerOrientation()) }
        overlays.texts.forEach {
            drawTextOverlay(it, sourceFootprint, StickerOrientation(), textMeasurer)
        }
    }
    val flattened = ImageKodec.decode(composite.encode(RenderedImageFormat.Png, quality = 100))
    return renderEditedSticker(
        source = flattened,
        crop = crop,
        mask = ByteArray(flattened.argb.size) { 0xFF.toByte() },
        orientation = orientation,
        outline = outline,
    )
}

internal fun encodeEditedStickerWithOverlaysPng(
    source: KiteBitmap,
    crop: StickerCrop,
    mask: ByteArray,
    orientation: StickerOrientation,
    outline: Boolean,
    overlays: ImageEditsUi,
    textMeasurer: TextMeasurer,
): ByteArray = ImageKodec.encodePng(
    renderEditedStickerWithOverlays(source, crop, mask, orientation, outline, overlays, textMeasurer),
)

/** The sticker as [encodeEditedStickerPng] saves it, before encoding. */
internal fun renderEditedSticker(
    source: KiteBitmap,
    crop: StickerCrop,
    mask: ByteArray,
    orientation: StickerOrientation,
    outline: Boolean,
): KiteBitmap {
    require(source.width > 0 && source.height > 0 && source.argb.size == source.width * source.height)
    require(mask.size == source.width * source.height)

    var left = (crop.left.coerceIn(0f, 1f) * source.width).roundToInt().coerceIn(0, source.width - 1)
    var top = (crop.top.coerceIn(0f, 1f) * source.height).roundToInt().coerceIn(0, source.height - 1)
    var right = (crop.right.coerceIn(0f, 1f) * source.width).roundToInt().coerceIn(left + 1, source.width)
    var bottom = (crop.bottom.coerceIn(0f, 1f) * source.height).roundToInt().coerceIn(top + 1, source.height)
    // Background removers preserve the source canvas, which can leave a tiny visible subject
    // surrounded by a large transparent margin. Fit the visible alpha × editor mask, not that
    // empty canvas, while retaining a small amount of edge room inside the user's crop.
    visibleStickerBounds(source, mask, left, top, right, bottom)?.let { bounds ->
        val paddingX = ceil((bounds.right - bounds.left) * VISIBLE_CONTENT_PADDING).toInt().coerceAtLeast(1)
        val paddingY = ceil((bounds.bottom - bounds.top) * VISIBLE_CONTENT_PADDING).toInt().coerceAtLeast(1)
        left = (bounds.left - paddingX).coerceAtLeast(left)
        top = (bounds.top - paddingY).coerceAtLeast(top)
        right = (bounds.right + paddingX).coerceAtMost(right)
        bottom = (bounds.bottom + paddingY).coerceAtMost(bottom)
    }
    val cropWidth = right - left
    val cropHeight = bottom - top

    val contentLimit = OUTPUT_SIZE - OUTPUT_PADDING * 2
    val scale = min(contentLimit.toFloat() / cropWidth, contentLimit.toFloat() / cropHeight)
    val contentWidth = (cropWidth * scale).roundToInt().coerceIn(1, contentLimit)
    val contentHeight = (cropHeight * scale).roundToInt().coerceIn(1, contentLimit)
    val offsetX = (OUTPUT_SIZE - contentWidth) / 2
    val offsetY = (OUTPUT_SIZE - contentHeight) / 2
    val pixels = IntArray(OUTPUT_SIZE * OUTPUT_SIZE)

    for (y in 0 until contentHeight) {
        val sourceY = (top + (y + 0.5f) * cropHeight / contentHeight - 0.5f).coerceIn(top.toFloat(), (bottom - 1).toFloat())
        for (x in 0 until contentWidth) {
            val sourceX = (left + (x + 0.5f) * cropWidth / contentWidth - 0.5f).coerceIn(left.toFloat(), (right - 1).toFloat())
            pixels[(offsetY + y) * OUTPUT_SIZE + offsetX + x] = sampleMaskedPixel(source, mask, sourceX, sourceY)
        }
    }

    if (outline) addWhiteOutline(pixels)
    return KiteBitmap(OUTPUT_SIZE, OUTPUT_SIZE, pixels).oriented(orientation)
}

/** Turns and mirrors a square render as the editor showed it (the mirror comes after the turns). */
private fun KiteBitmap.oriented(orientation: StickerOrientation): KiteBitmap {
    val turned = when (orientation.quarterTurns) {
        1 -> rotated90()
        2 -> rotated180()
        3 -> rotated270()
        else -> this
    }
    return if (orientation.mirrored) turned.flippedHorizontal() else turned
}

/**
 * The visibility mask an automatic cutout gives the editor: the cutout's alpha, resampled with the
 * nearest pixel to the editor's source size when the two differ. Fully transparent cutout pixels
 * hide the source; everything else keeps the cutout's confidence as coverage.
 */
internal fun cutoutMaskFor(cutout: KiteBitmap, width: Int, height: Int): ByteArray {
    val mask = ByteArray(width * height)
    for (y in 0 until height) {
        val cutoutY = (y.toLong() * cutout.height / height).toInt().coerceIn(0, cutout.height - 1)
        for (x in 0 until width) {
            val cutoutX = (x.toLong() * cutout.width / width).toInt().coerceIn(0, cutout.width - 1)
            mask[y * width + x] = (cutout.argb[cutoutY * cutout.width + cutoutX] ushr 24).toByte()
        }
    }
    return mask
}

private data class StickerBounds(val left: Int, val top: Int, val right: Int, val bottom: Int)

/** Finds non-negligible alpha × mask pixels within the requested crop; right and bottom are exclusive. */
private fun visibleStickerBounds(
    source: KiteBitmap,
    mask: ByteArray,
    left: Int,
    top: Int,
    right: Int,
    bottom: Int,
): StickerBounds? {
    var minX = right
    var minY = bottom
    var maxX = left - 1
    var maxY = top - 1
    for (y in top until bottom) {
        for (x in left until right) {
            val index = y * source.width + x
            val alpha = source.argb[index] ushr 24
            val coverage = mask[index].toInt() and 0xFF
            if (alpha * coverage / 255 > MIN_VISIBLE_ALPHA) {
                minX = min(minX, x)
                minY = min(minY, y)
                maxX = max(maxX, x)
                maxY = max(maxY, y)
            }
        }
    }
    return if (maxX < minX || maxY < minY) null else StickerBounds(minX, minY, maxX + 1, maxY + 1)
}

private fun sampleMaskedPixel(source: KiteBitmap, mask: ByteArray, x: Float, y: Float): Int {
    val x0 = floor(x).toInt().coerceIn(0, source.width - 1)
    val y0 = floor(y).toInt().coerceIn(0, source.height - 1)
    val x1 = (x0 + 1).coerceAtMost(source.width - 1)
    val y1 = (y0 + 1).coerceAtMost(source.height - 1)
    val fx = (x - floor(x)).coerceIn(0f, 1f)
    val fy = (y - floor(y)).coerceIn(0f, 1f)
    val weights = floatArrayOf((1f - fx) * (1f - fy), fx * (1f - fy), (1f - fx) * fy, fx * fy)
    val indices = intArrayOf(y0 * source.width + x0, y0 * source.width + x1, y1 * source.width + x0, y1 * source.width + x1)
    var alpha = 0f
    var redPremultiplied = 0f
    var greenPremultiplied = 0f
    var bluePremultiplied = 0f

    for (index in indices.indices) {
        val pixel = source.argb[indices[index]]
        val sourceAlpha = (pixel ushr 24) * (mask[indices[index]].toInt() and 0xFF) / 255f
        val weight = weights[index]
        alpha += sourceAlpha * weight
        redPremultiplied += ((pixel ushr 16) and 0xFF) * sourceAlpha * weight
        greenPremultiplied += ((pixel ushr 8) and 0xFF) * sourceAlpha * weight
        bluePremultiplied += (pixel and 0xFF) * sourceAlpha * weight
    }
    if (alpha <= 0f) return 0
    val outputAlpha = alpha.roundToInt().coerceIn(0, 255)
    val red = (redPremultiplied / alpha).roundToInt().coerceIn(0, 255)
    val green = (greenPremultiplied / alpha).roundToInt().coerceIn(0, 255)
    val blue = (bluePremultiplied / alpha).roundToInt().coerceIn(0, 255)
    return (outputAlpha shl 24) or (red shl 16) or (green shl 8) or blue
}

private fun addWhiteOutline(pixels: IntArray) {
    val radius = OUTLINE_RADIUS
    val radiusSquared = radius * radius
    val expandedAlpha = IntArray(pixels.size)
    for (y in 0 until OUTPUT_SIZE) {
        for (x in 0 until OUTPUT_SIZE) {
            val alpha = pixels[y * OUTPUT_SIZE + x] ushr 24
            if (alpha == 0) continue
            for (dy in -radius..radius) {
                val targetY = y + dy
                if (targetY !in 0 until OUTPUT_SIZE) continue
                for (dx in -radius..radius) {
                    if (dx * dx + dy * dy > radiusSquared) continue
                    val targetX = x + dx
                    if (targetX !in 0 until OUTPUT_SIZE) continue
                    val target = targetY * OUTPUT_SIZE + targetX
                    if (alpha > expandedAlpha[target]) expandedAlpha[target] = alpha
                }
            }
        }
    }
    for (index in pixels.indices) {
        if ((pixels[index] ushr 24) == 0 && expandedAlpha[index] > 0) {
            pixels[index] = (expandedAlpha[index] shl 24) or WHITE_RGB
        }
    }
}

private const val OUTPUT_SIZE = 512
private const val OUTPUT_PADDING = 36
private const val MIN_VISIBLE_ALPHA = 12
private const val VISIBLE_CONTENT_PADDING = 0.04f
private const val OUTLINE_RADIUS = 7
private const val WHITE_RGB = 0x00FFFFFF
