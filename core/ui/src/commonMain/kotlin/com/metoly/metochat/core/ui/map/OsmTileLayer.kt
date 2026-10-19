@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.map

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import coil3.request.crossfade
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Edge length of a tile on screen at an integer zoom. Smaller than the tile's 256 pixels on dense
 * screens, so labels stay readable without loading more tiles than necessary.
 */
internal val TileSize: Dp = 192.dp

/**
 * Draws the OpenStreetMap tiles covering this box, centered on [center] at [zoom] (fractional
 * zooms scale the tiles of the level below). Only visible tiles are composed and loaded.
 *
 * In a dark theme the tiles are drawn through [DarkTileFilter]. The standard tiles are painted
 * for white paper and would glare in a dark chat, so the map follows the theme like every other
 * surface — the same inversion web maps apply for a night mode.
 */
@Composable
internal fun OsmTileLayer(center: MercatorPoint, zoom: Double, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val tileFilter = if (colors.surface.luminance() < DARK_SURFACE_LUMINANCE) DarkTileFilter else null
    BoxWithConstraints(modifier = modifier.clipToBounds().background(colors.surfaceContainerHigh)) {
        val density = LocalDensity.current
        val baseTilePx = with(density) { TileSize.toPx() }
        val widthPx = constraints.maxWidth.toFloat()
        val heightPx = constraints.maxHeight.toFloat()

        val tileZoom = floor(zoom).toInt().coerceIn(OsmTiles.MIN_ZOOM, OsmTiles.MAX_ZOOM)
        val tilesPerSide = 1 shl tileZoom
        val worldPx = baseTilePx * 2.0.pow(zoom)
        val tilePx = worldPx / tilesPerSide
        val left = center.x * worldPx - widthPx / 2
        val top = center.y * worldPx - heightPx / 2

        val firstX = floor(left / tilePx).toInt()
        val lastX = floor((left + widthPx) / tilePx).toInt()
        val firstY = floor(top / tilePx).toInt().coerceAtLeast(0)
        val lastY = floor((top + heightPx) / tilePx).toInt().coerceAtMost(tilesPerSide - 1)
        val tileDp = with(density) { tilePx.toFloat().toDp() }

        for (y in firstY..lastY) {
            for (x in firstX..lastX) {
                val wrappedX = ((x % tilesPerSide) + tilesPerSide) % tilesPerSide
                val offset = IntOffset(
                    x = (x * tilePx - left).roundToInt(),
                    y = (y * tilePx - top).roundToInt(),
                )
                // Keyed by position, so panning moves composed tiles instead of reloading them.
                key(tileZoom, x, y) {
                    MapTile(
                        zoom = tileZoom,
                        x = wrappedX,
                        y = y,
                        size = tileDp,
                        offset = offset,
                        colorFilter = tileFilter,
                    )
                }
            }
        }
    }
}

@Composable
private fun MapTile(zoom: Int, x: Int, y: Int, size: Dp, offset: IntOffset, colorFilter: ColorFilter?) {
    val context = LocalPlatformContext.current
    val request = remember(zoom, x, y) {
        ImageRequest.Builder(context)
            .data(OsmTiles.url(zoom, x, y))
            .httpHeaders(OsmTiles.headers)
            // Tiles arriving from the network fade in instead of popping; cached ones show at once.
            .crossfade(true)
            .build()
    }
    AsyncImage(
        model = request,
        contentDescription = null,
        contentScale = ContentScale.FillBounds,
        colorFilter = colorFilter,
        modifier = Modifier
            // Tiles may be larger than the map and must not be centered by the parent.
            .wrapContentSize(Alignment.TopStart, unbounded = true)
            // A layer offset: moving tiles while panning does not re-measure them.
            .graphicsLayer {
                translationX = offset.x.toFloat()
                translationY = offset.y.toFloat()
            }
            .requiredSize(size),
    )
}

private const val DARK_SURFACE_LUMINANCE = 0.5f

/**
 * Night tiles from the day ones. The colors are inverted and their hue turned half a circle, so
 * paper becomes near-black and ink near-white while water stays blue and parks stay green. The
 * contrast is eased a little (0.9) and the brightness (0.95) so that nothing is pure black or
 * blinding. The 5×4 matrix is hue-rotate(180°) folded into invert, brightness and contrast.
 */
private val DarkTileFilter: ColorFilter = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            0.4908f, -1.2227f, -0.1231f, 0f, 230.8f,
            -0.3642f, -0.3677f, -0.1231f, 0f, 230.8f,
            -0.3642f, -1.2227f, 0.7319f, 0f, 230.8f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
)
