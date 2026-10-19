@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.map

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.sp
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.location.GeoPoint
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlin.time.Duration.Companion.milliseconds

/**
 * An interactive OpenStreetMap: drag to move, pinch or double-tap to zoom. Overlays (a center pin,
 * markers) go into [content]; the required attribution is always shown, in the bottom-start corner,
 * inset by [attributionInsets] so a card floating over the map can leave room for it.
 *
 * Glass chrome over the map (buttons, cards) must be a *sibling* of the map, not part of
 * [content], when the map is a backdrop source: Haze cannot blur an ancestor of the glass.
 */
@Composable
public fun OsmMap(
    state: OsmMapState,
    modifier: Modifier = Modifier,
    attributionInsets: PaddingValues = PaddingValues(),
    content: @Composable BoxScope.() -> Unit = {},
) {
    val tilePx = with(LocalDensity.current) { TileSize.toPx() }
    LaunchedEffect(state) {
        // A camera change marks the map as moving until it has rested for a moment.
        snapshotFlow { state.mercatorCenter to state.zoom }
            .drop(1)
            .collectLatest {
                state.isMoving = true
                delay(MOVE_SETTLE_MILLIS.milliseconds)
                state.isMoving = false
            }
    }
    Box(
        modifier = modifier
            .clipToBounds()
            .onSizeChanged { size ->
                state.viewportPx = size
                state.tilePx = tilePx
            },
    ) {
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
        OsmAttribution(modifier = Modifier.align(Alignment.BottomStart).padding(attributionInsets))
    }
}

/**
 * Keeps [content] centered over [point] of an [OsmMap] while it is panned and zoomed (use inside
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
            // The world repeats sideways: aim at the copy of the point nearest to the center.
            val dx = (target.x - center.x).let { it - round(it) }
            val dy = target.y - center.y
            IntOffset((dx * worldPx).roundToInt(), (dy * worldPx).roundToInt())
        },
    ) { content() }
}

/**
 * A still map of [point] with a pin, e.g., inside a message bubble. Not interactive; wrap it in a
 * clickable container to open a full map. The attribution is the compact one, as small as it
 * stays legible, since the card itself is small.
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
        OsmAttribution(modifier = Modifier.align(Alignment.BottomStart), compact = true)
    }
}

/**
 * "© OpenStreetMap contributors" (required by the tile policy) as a quiet watermark: small light
 * text in a translucent dark pill that reads on light and dark tiles alike. The full form links to
 * the copyright page; the [compact] form, for small still maps inside a tappable card, is smaller
 * and not a link of its own — the full map it opens carries the link.
 */
@Composable
public fun OsmAttribution(modifier: Modifier = Modifier, compact: Boolean = false) {
    val uriHandler = LocalUriHandler.current
    val scrim = Modifier
        .padding(if (compact) CompactAttributionMargin else AttributionMargin)
        .clip(CircleShape)
        .background(AttributionScrim)
    Text(
        text = OsmTiles.ATTRIBUTION,
        style = MaterialTheme.typography.labelSmall,
        fontSize = if (compact) CompactAttributionFontSize else AttributionFontSize,
        lineHeight = if (compact) CompactAttributionLineHeight else AttributionLineHeight,
        color = AttributionText,
        maxLines = 1,
        modifier = modifier
            .then(scrim)
            .then(
                if (compact) {
                    Modifier
                } else {
                    Modifier.clickable(role = Role.Button) { uriHandler.openUri(OsmTiles.COPYRIGHT_URL) }
                },
            )
            .padding(horizontal = if (compact) MetoSpacing.xs else MetoSpacing.sm, vertical = MetoSpacing.xxs),
    )
}

public const val STATIC_MAP_ZOOM: Double = 15.0

/** How long the camera must rest before [OsmMapState.isMoving] clears. */
private const val MOVE_SETTLE_MILLIS = 160L
private val AttributionScrim = Color.Black.copy(alpha = 0.42f)
private val AttributionText = Color.White.copy(alpha = 0.92f)
private val AttributionMargin = MetoSpacing.sm
private val CompactAttributionMargin = MetoSpacing.xs
private val AttributionFontSize = 10.sp
private val AttributionLineHeight = 12.sp
private val CompactAttributionFontSize = 8.sp
private val CompactAttributionLineHeight = 10.sp
