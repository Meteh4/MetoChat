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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Edge length of a tile on screen at an integer zoom. Smaller than the tile's 256 pixels on dense
 * screens, so labels stay readable without loading more tiles than necessary.
 */
internal val TileSize: Dp = 192.dp

/**
 * Draws the OpenStreetMap tiles covering this box, centred on [center] at [zoom] (fractional
 * zooms scale the tiles of the level below). Only visible tiles are composed and loaded.
 */
@Composable
internal fun OsmTileLayer(center: MercatorPoint, zoom: Double, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier = modifier.clipToBounds().background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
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
                    MapTile(zoom = tileZoom, x = wrappedX, y = y, size = tileDp, offset = offset)
                }
            }
        }
    }
}

@Composable
private fun MapTile(zoom: Int, x: Int, y: Int, size: Dp, offset: IntOffset) {
    val context = LocalPlatformContext.current
    val request = remember(zoom, x, y) {
        ImageRequest.Builder(context)
            .data(OsmTiles.url(zoom, x, y))
            .httpHeaders(OsmTiles.headers)
            .build()
    }
    AsyncImage(
        model = request,
        contentDescription = null,
        contentScale = ContentScale.FillBounds,
        modifier = Modifier
            // Tiles may be larger than the map and must not be centred by the parent.
            .wrapContentSize(Alignment.TopStart, unbounded = true)
            // A layer offset: moving tiles while panning does not re-measure them.
            .graphicsLayer {
                translationX = offset.x.toFloat()
                translationY = offset.y.toFloat()
            }
            .requiredSize(size),
    )
}
