package com.metoly.metochat.core.ui.map

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.location.GeoPoint
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.roundToInt

/**
 * An interactive OpenStreetMap: drag to move, pinch or double-tap to zoom. Overlays (a centre pin,
 * buttons) go into [content]; the required attribution is always shown.
 */
@Composable
public fun OsmMap(
    state: OsmMapState,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit = {},
) {
    val tilePx = with(LocalDensity.current) { TileSize.toPx() }
    Box(modifier = modifier.clipToBounds()) {
        OsmTileLayer(
            center = state.mercatorCenter,
            zoom = state.zoom,
            modifier = Modifier
                .matchParentSize()
                .pointerInput(state, tilePx) {
                    detectTransformGestures { _, pan, zoomChange, _ ->
                        state.panBy(pan.x, pan.y, tilePx)
                        if (zoomChange != 1f) state.zoomBy(zoomChange)
                    }
                }
                .pointerInput(state) { detectTapGestures(onDoubleTap = { state.zoomIn() }) },
        )
        content()
        OsmAttribution(modifier = Modifier.align(Alignment.BottomEnd))
    }
}

/**
 * Keeps [content] centred over [point] of an [OsmMap] while it is panned and zoomed (use inside
 * the map's content). The camera is read during layout, so moving the map never recomposes it.
 */
@Composable
public fun BoxScope.OsmMapMarker(state: OsmMapState, point: GeoPoint, content: @Composable () -> Unit) {
    val tilePx = with(LocalDensity.current) { TileSize.toPx() }
    val target = remember(point) { WebMercator.project(point) }
    Box(
        modifier = Modifier.align(Alignment.Center).offset {
            val worldPx = tilePx * 2.0.pow(state.zoom)
            val center = state.mercatorCenter
            // The world repeats sideways: aim at the copy of the point nearest to the centre.
            val dx = (target.x - center.x).let { it - round(it) }
            val dy = target.y - center.y
            IntOffset((dx * worldPx).roundToInt(), (dy * worldPx).roundToInt())
        },
    ) { content() }
}

/**
 * A still map of [point] with a pin, e.g. inside a message bubble. Not interactive; wrap it in a
 * clickable container to open a full map.
 */
@Composable
public fun OsmStaticMap(
    point: GeoPoint,
    modifier: Modifier = Modifier,
    zoom: Double = STATIC_MAP_ZOOM,
    pin: @Composable () -> Unit = {},
) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        OsmTileLayer(center = WebMercator.project(point), zoom = zoom, modifier = Modifier.matchParentSize())
        pin()
        OsmAttribution(modifier = Modifier.align(Alignment.BottomEnd))
    }
}

/** "© OpenStreetMap contributors", linking to the copyright page (required by the tile policy). */
@Composable
public fun OsmAttribution(modifier: Modifier = Modifier) {
    val uriHandler = LocalUriHandler.current
    Surface(
        onClick = { uriHandler.openUri(OsmTiles.COPYRIGHT_URL) },
        modifier = modifier.padding(AttributionMargin),
        shape = MaterialTheme.shapes.extraSmall,
        color = MaterialTheme.colorScheme.surface.copy(alpha = ATTRIBUTION_BACKGROUND_ALPHA),
    ) {
        Text(
            text = OsmTiles.ATTRIBUTION,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = MetoSpacing.xs),
        )
    }
}

public const val STATIC_MAP_ZOOM: Double = 15.0
private const val ATTRIBUTION_BACKGROUND_ALPHA = 0.75f
private val AttributionMargin = 2.dp
