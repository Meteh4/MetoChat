@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.attachment.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import com.metoly.metochat.feature.chat.impl.ui.model.EditRectUi
import kotlin.math.abs
import kotlin.math.min

/** What a finger on the crop frame holds. */
internal enum class CropHandle(
    val movesLeft: Boolean,
    val movesTop: Boolean,
    val movesRight: Boolean,
    val movesBottom: Boolean,
) {
    TopLeft(true, true, false, false),
    TopRight(false, true, true, false),
    BottomLeft(true, false, false, true),
    BottomRight(false, false, true, true),
    Top(false, true, false, false),
    Bottom(false, false, false, true),
    Left(true, false, false, false),
    Right(false, false, true, false),

    /** The whole frame moves. */
    Inside(false, false, false, false),
    ;

    val isCorner: Boolean get() = (movesLeft || movesRight) && (movesTop || movesBottom)
    val movesWidth: Boolean get() = movesLeft || movesRight
    val movesHeight: Boolean get() = movesTop || movesBottom
}

/** Which handle of the crop [frame] (canvas pixels) is under [position], corners before edges, `null` outside. */
internal fun cropHandleAt(position: Offset, frame: Rect, slop: Float): CropHandle? {
    val nearLeft = abs(position.x - frame.left) <= slop
    val nearRight = abs(position.x - frame.right) <= slop
    val nearTop = abs(position.y - frame.top) <= slop
    val nearBottom = abs(position.y - frame.bottom) <= slop
    val withinX = position.x >= frame.left - slop && position.x <= frame.right + slop
    val withinY = position.y >= frame.top - slop && position.y <= frame.bottom + slop
    return when {
        nearLeft && nearTop -> CropHandle.TopLeft
        nearRight && nearTop -> CropHandle.TopRight
        nearLeft && nearBottom -> CropHandle.BottomLeft
        nearRight && nearBottom -> CropHandle.BottomRight
        nearTop && withinX -> CropHandle.Top
        nearBottom && withinX -> CropHandle.Bottom
        nearLeft && withinY -> CropHandle.Left
        nearRight && withinY -> CropHandle.Right
        frame.contains(position) -> CropHandle.Inside
        else -> null
    }
}

/**
 * The crop frame after [handle] moved by [delta] (shown frame, normalized). The frame never
 * leaves the photo or gets smaller than [MIN_CROP_FRACTION] of it, and keeps [aspect]
 * (width / height in shown pixels of a photo of [shown] size) when one is locked. The side
 * opposite the handle stays put, and an edge drag keeps the frame centered on the other axis.
 */
internal fun EditRectUi.dragged(handle: CropHandle, delta: Offset, aspect: Float?, shown: IntSize): EditRectUi {
    if (handle == CropHandle.Inside) {
        return EditRectUi(left + delta.x, top + delta.y, right + delta.x, bottom + delta.y).clampedToPhoto()
    }
    var l = if (handle.movesLeft) (left + delta.x).coerceIn(0f, right - MIN_CROP_FRACTION) else left
    var t = if (handle.movesTop) (top + delta.y).coerceIn(0f, bottom - MIN_CROP_FRACTION) else top
    var r = if (handle.movesRight) (right + delta.x).coerceIn(left + MIN_CROP_FRACTION, 1f) else right
    var b = if (handle.movesBottom) (bottom + delta.y).coerceIn(top + MIN_CROP_FRACTION, 1f) else bottom
    if (aspect == null || shown.width <= 0 || shown.height <= 0) return EditRectUi(l, t, r, b)

    // Normalized height for a normalized width at this aspect, and the other way round.
    val heightPerWidth = shown.width / (aspect * shown.height)
    var width = r - l
    var height = b - t
    val followsWidth = handle.movesWidth && (handle.isCorner || !handle.movesHeight)
    if (followsWidth) height = width * heightPerWidth else width = height / heightPerWidth
    // Shrink until the frame fits the photo, keeping the proportions.
    val roomX = if (handle.movesLeft) r else if (handle.movesRight) 1f - l else 1f
    val roomY = if (handle.movesTop) b else if (handle.movesBottom) 1f - t else 1f
    val scale = min(1f, min(roomX / width, roomY / height))
    width *= scale
    height *= scale
    when {
        handle.movesLeft -> l = r - width
        handle.movesRight -> r = l + width
        else -> {
            val centerX = (l + r) / 2f
            l = centerX - width / 2f
            r = centerX + width / 2f
        }
    }
    when {
        handle.movesTop -> t = b - height
        handle.movesBottom -> b = t + height
        else -> {
            val centerY = (t + b) / 2f
            t = centerY - height / 2f
            b = centerY + height / 2f
        }
    }
    return EditRectUi(l, t, r, b).clampedToPhoto()
}

/** The smallest crop frame, as a fraction of the photo's sides. */
internal const val MIN_CROP_FRACTION = 0.1f
