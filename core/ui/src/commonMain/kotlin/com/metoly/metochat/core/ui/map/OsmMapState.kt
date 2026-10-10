package com.metoly.metochat.core.ui.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.metoly.metochat.core.model.location.GeoPoint
import kotlin.math.log2
import kotlin.math.pow

/** Camera of an [OsmMap]: what it is centred on and how far it is zoomed in. Survives recreation. */
@Stable
public class OsmMapState(initialCenter: GeoPoint, initialZoom: Double) {

    internal var mercatorCenter: MercatorPoint by mutableStateOf(WebMercator.project(initialCenter))
        private set

    public var zoom: Double by mutableStateOf(initialZoom.coerceIn(MIN_ZOOM, MAX_ZOOM))
        private set

    /** The point under the centre of the map (where a location pin points). */
    public val center: GeoPoint get() = WebMercator.unproject(mercatorCenter)

    public fun moveTo(center: GeoPoint, zoom: Double = this.zoom) {
        mercatorCenter = WebMercator.project(center)
        this.zoom = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
    }

    public fun zoomIn() {
        zoom = (zoom + 1).coerceAtMost(MAX_ZOOM)
    }

    public fun zoomOut() {
        zoom = (zoom - 1).coerceAtLeast(MIN_ZOOM)
    }

    /** Moves the map content by a drag of ([dx], [dy]) pixels; [tilePx] is [TileSize] in pixels. */
    internal fun panBy(dx: Float, dy: Float, tilePx: Float) {
        val worldPx = tilePx * 2.0.pow(zoom)
        val current = mercatorCenter
        mercatorCenter = MercatorPoint(
            x = current.x - dx / worldPx,
            y = (current.y - dy / worldPx).coerceIn(0.0, 1.0),
        )
    }

    /** Applies a pinch: [factor] > 1 zooms in. */
    internal fun zoomBy(factor: Float) {
        if (factor <= 0f) return
        zoom = (zoom + log2(factor.toDouble())).coerceIn(MIN_ZOOM, MAX_ZOOM)
    }

    public companion object {
        public const val MIN_ZOOM: Double = 2.0
        public const val MAX_ZOOM: Double = 19.0

        /** Street level: good for picking a meeting point. */
        public const val STREET_ZOOM: Double = 16.0

        public val Saver: Saver<OsmMapState, Any> = listSaver(
            save = { state -> listOf(state.center.latitude, state.center.longitude, state.zoom) },
            restore = { values -> OsmMapState(GeoPoint(values[0], values[1]), values[2]) },
        )
    }
}

@Composable
public fun rememberOsmMapState(initialCenter: GeoPoint, initialZoom: Double = OsmMapState.STREET_ZOOM): OsmMapState =
    rememberSaveable(saver = OsmMapState.Saver) { OsmMapState(initialCenter, initialZoom) }
