@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.avatar

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import coil3.Image
import kotlin.math.max
import kotlin.math.min

/** Only the list row's leading avatar participates in its ambient light. */
internal val LocalAmbientAvatarImage = staticCompositionLocalOf<((Image) -> Unit)?> { null }

/** A software view of Coil's fixed-size avatar decode. */
internal expect fun avatarSampleBitmap(image: Image): ImageBitmap

/** Pick the most represented chromatic family, rather than a muddy average of unrelated colors. */
internal fun avatarAmbientColor(bitmap: ImageBitmap): Color? {
    val pixels = bitmap.toPixelMap()
    val buckets = Array(12) { FloatArray(4) }
    val gray = FloatArray(4)
    val side = min(pixels.width, pixels.height)
    if (side == 0) return null
    val left = (pixels.width - side) / 2
    val top = (pixels.height - side) / 2
    // Sample a fixed grid from the same center crop shown by the circular avatar.
    for (y in 0 until 24) {
        for (x in 0 until 24) {
            // Match the circular crop and discard transparent pixels.
            val dx = (x + 0.5f) / 24f * 2f - 1f
            val dy = (y + 0.5f) / 24f * 2f - 1f
            if (dx * dx + dy * dy > 1f) continue
            val pixel = pixels[left + x * side / 24, top + y * side / 24]
            if (pixel.alpha < 0.5f) continue
            val high = max(pixel.red, max(pixel.green, pixel.blue))
            val low = min(pixel.red, min(pixel.green, pixel.blue))
            val delta = high - low
            // Gray/near-black/near-white areas should not drown out a meaningful photo color.
            if (delta < 0.10f || high < 0.12f) {
                gray[0] += pixel.red
                gray[1] += pixel.green
                gray[2] += pixel.blue
                gray[3] += 1f
                continue
            }
            val hue = when (high) {
                pixel.red -> ((pixel.green - pixel.blue) / delta + 6f) % 6f
                pixel.green -> (pixel.blue - pixel.red) / delta + 2f
                else -> (pixel.red - pixel.green) / delta + 4f
            }
            val bucket = buckets[((hue * 2f).toInt()).coerceIn(0, 11)]
            val weight = delta * pixel.alpha
            bucket[0] += pixel.red * weight
            bucket[1] += pixel.green * weight
            bucket[2] += pixel.blue * weight
            bucket[3] += weight
        }
    }
    val chromatic = buckets.maxByOrNull { it[3] } ?: return null
    val best = if (chromatic[3] > 0f) chromatic else gray
    if (best[3] == 0f) return null
    // Even very dark photos cast a visible, restrained light on a dark surface.
    return Color(
        0.25f + 0.75f * best[0] / best[3],
        0.25f + 0.75f * best[1] / best[3],
        0.25f + 0.75f * best[2] / best[3],
    )
}

/** The same stable color used by the placeholder itself. */
internal fun avatarPlaceholderColor(userId: String?, groupId: String?): Color? =
    avatarColorKey(userId, groupId, hasCustomPlaceholder = groupId != null)
        ?.let { avatarPaletteColor(it) }
