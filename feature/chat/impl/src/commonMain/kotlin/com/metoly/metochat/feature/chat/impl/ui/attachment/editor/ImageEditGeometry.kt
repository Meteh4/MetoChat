package com.metoly.metochat.feature.chat.impl.ui.attachment.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import com.metoly.metochat.feature.chat.impl.ui.model.EditRectUi
import com.metoly.metochat.feature.chat.impl.ui.model.ImageEditsUi
import com.metoly.metochat.feature.chat.impl.ui.sticker.editor.StickerOrientation
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The geometry shared by everything that shows edited photos (ADR 0024). Edits live in the photo's
 * frame (normalized source coordinates); the photo is shown turned by its [orientation], and what
 * is shown is the [shownCrop]. A *footprint* is the rectangle the whole turned photo would cover
 * on a canvas; from it every point of the photo's frame maps to the canvas and back.
 */
internal val ImageEditsUi.orientation: StickerOrientation
    get() = StickerOrientation(quarterTurns = quarterTurns, mirrored = mirrored)

/** The crop as it is shown, after the turns. */
internal val ImageEditsUi.shownCrop: EditRectUi
    get() = orientation.shown(crop)

/** The pixel size of the rendered photo for a source of [sourceWidth] × [sourceHeight] decoded pixels. */
internal fun ImageEditsUi.outputSize(sourceWidth: Int, sourceHeight: Int): IntSize {
    val width = (crop.width * sourceWidth).roundToInt().coerceAtLeast(1)
    val height = (crop.height * sourceHeight).roundToInt().coerceAtLeast(1)
    return if (swapsAxes) IntSize(height, width) else IntSize(width, height)
}

/** The shown size of the whole turned photo, for the aspect of a fitted frame. */
internal fun ImageEditsUi.shownSize(sourceWidth: Int, sourceHeight: Int): IntSize =
    if (swapsAxes) IntSize(sourceHeight, sourceWidth) else IntSize(sourceWidth, sourceHeight)

/** A source-frame rectangle as it appears after the turns (axis-aligned rectangles stay rectangles). */
internal fun StickerOrientation.shown(rect: EditRectUi): EditRectUi {
    val a = fromSource(Offset(rect.left, rect.top))
    val b = fromSource(Offset(rect.right, rect.bottom))
    return EditRectUi(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y))
}

/** The inverse of [shown]. */
internal fun StickerOrientation.unshown(rect: EditRectUi): EditRectUi {
    val a = toSource(Offset(rect.left, rect.top))
    val b = toSource(Offset(rect.right, rect.bottom))
    return EditRectUi(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y))
}

/** The footprint of the whole turned photo when its [shownCrop] exactly fills [frame]. */
internal fun footprintFor(frame: Rect, shownCrop: EditRectUi): Rect {
    if (frame.isEmpty || shownCrop.width <= 0f || shownCrop.height <= 0f) return Rect.Zero
    val width = frame.width / shownCrop.width
    val height = frame.height / shownCrop.height
    val left = frame.left - shownCrop.left * width
    val top = frame.top - shownCrop.top * height
    return Rect(left, top, left + width, top + height)
}

/** The part of a [footprint] a shown-frame rectangle covers. */
internal fun EditRectUi.onCanvas(footprint: Rect): Rect = Rect(
    left = footprint.left + left * footprint.width,
    top = footprint.top + top * footprint.height,
    right = footprint.left + right * footprint.width,
    bottom = footprint.top + bottom * footprint.height,
)

/** Where a point of the photo's frame lands on a canvas whose turned photo covers [footprint]. */
internal fun StickerOrientation.toCanvas(point: Offset, footprint: Rect): Offset {
    val shown = fromSource(point)
    return Offset(footprint.left + shown.x * footprint.width, footprint.top + shown.y * footprint.height)
}

/** The inverse of [toCanvas]; [clamp] pins points outside the photo to its edge instead of returning `null`. */
internal fun StickerOrientation.toSource(position: Offset, footprint: Rect, clamp: Boolean): Offset? {
    if (footprint.width <= 0f || footprint.height <= 0f) return null
    val u = (position.x - footprint.left) / footprint.width
    val v = (position.y - footprint.top) / footprint.height
    if (!clamp && (u < 0f || u > 1f || v < 0f || v > 1f)) return null
    return toSource(Offset(u.coerceIn(0f, 1f), v.coerceIn(0f, 1f)))
}

/** A clockwise angle of the photo's frame as it appears after the turns and the mirror. */
internal fun StickerOrientation.shownRotation(degrees: Float): Float {
    val turned = degrees + QUARTER_TURN_DEGREES * quarterTurns
    return if (mirrored) -turned else turned
}

/** The inverse of [shownRotation]: a change of angle made on screen, in the photo's frame. */
internal fun StickerOrientation.sourceRotationDelta(shownDelta: Float): Float =
    if (mirrored) -shownDelta else shownDelta

/** The shorter side of a footprint, which widths and font sizes are fractions of. */
internal val Rect.shorterSide: Float get() = min(width, height)

/** The largest rectangle of [aspect] (width / height) centred in [bounds]; the whole of [bounds] when `null`. */
internal fun EditRectUi.centredWithAspect(aspect: Float?, shownSize: IntSize): EditRectUi {
    if (aspect == null || aspect <= 0f || shownSize.width <= 0 || shownSize.height <= 0) return this
    val boundsWidth = width * shownSize.width
    val boundsHeight = height * shownSize.height
    var newWidth = boundsWidth
    var newHeight = newWidth / aspect
    if (newHeight > boundsHeight) {
        newHeight = boundsHeight
        newWidth = newHeight * aspect
    }
    val centerX = (left + right) / 2f
    val centerY = (top + bottom) / 2f
    val halfWidth = newWidth / shownSize.width / 2f
    val halfHeight = newHeight / shownSize.height / 2f
    return EditRectUi(centerX - halfWidth, centerY - halfHeight, centerX + halfWidth, centerY + halfHeight)
        .clampedToPhoto()
}

/** Keeps a rectangle inside the photo, moving it rather than shrinking it where it can. */
internal fun EditRectUi.clampedToPhoto(): EditRectUi {
    var l = left
    var t = top
    var r = right
    var b = bottom
    if (l < 0f) {
        r -= l
        l = 0f
    }
    if (t < 0f) {
        b -= t
        t = 0f
    }
    if (r > 1f) {
        l -= r - 1f
        r = 1f
    }
    if (b > 1f) {
        t -= b - 1f
        b = 1f
    }
    return EditRectUi(l.coerceIn(0f, 1f), t.coerceIn(0f, 1f), r.coerceIn(0f, 1f), b.coerceIn(0f, 1f))
}

internal const val QUARTER_TURN_DEGREES = 90f
