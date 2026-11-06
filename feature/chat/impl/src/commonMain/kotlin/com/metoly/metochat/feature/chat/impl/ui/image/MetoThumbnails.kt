@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.image

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.size.Scale

/**
 * The request a tile of a list sends the loader: [model] decoded at **the pixels the tile draws**,
 * never at the file's own size.
 *
 * A message photo is up to `MessageLimits.MAX_IMAGE_DIMENSION` (2048) px on its long edge, while a
 * tile of an album is 128–260 dp: decoding the file at its own size spends **up to ~24× the pixels
 * the screen can show**. Each of those bitmaps is one entry of the loader's memory cache, so a
 * handful of photos evicts everything around them and the next scroll re-decodes — for a sealed
 * photo that means re-reading (and, if the copy under the cache directory is gone, re-downloading)
 * the file before the tile can draw anything. That is the flash of nothing the user sees on the way
 * back into a chat.
 *
 * [Scale.FILL] because the tiles crop (`ContentScale.Crop`): the decoded bitmap has to cover the
 * box, not fit inside it, or a wide tile would upscale a narrow bitmap and look soft.
 *
 * An unbounded size (a tile in a row that scrolls) keeps the file's own size: there is nothing to
 * measure there, and guessing would only lose detail.
 */
@Composable
internal fun rememberThumbnail(
    model: Any?,
    widthPx: Int,
    heightPx: Int,
    scale: Scale = Scale.FILL,
): ImageRequest {
    val context = LocalPlatformContext.current
    val width = widthPx.takeIf { it > 0 }
    val height = heightPx.takeIf { it > 0 }
    return remember(context, model, width, height, scale) {
        ImageRequest.Builder(context)
            .data(model)
            .apply {
                if (width != null && height != null) size(width, height).scale(scale)
            }
            .build()
    }
}

/** The pixels [this] is drawn at on this device, or `0` when it has no size to speak of. */
@Composable
internal fun Dp.pixels(): Int {
    if (value.isNaN() || value.isInfinite() || value <= 0f) return 0
    val density = LocalDensity.current
    return with(density) { this@pixels.roundToPx() }
}
