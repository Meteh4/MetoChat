@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.map

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntSize
import com.metoly.metochat.core.model.location.GeoPoint
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.round
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** Camera of an [OsmMap]: what it is centered on and how far it is zoomed in. Survives recreation. */
@Stable
public class OsmMapState(initialCenter: GeoPoint, initialZoom: Double) {

    internal var mercatorCenter: MercatorPoint by mutableStateOf(WebMercator.project(initialCenter))
        private set

    public var zoom: Double by mutableStateOf(initialZoom.coerceIn(MIN_ZOOM, MAX_ZOOM))
        private set

    /**
     * The camera is on its way: a finger is panning or pinching, or [animateTo] is flying. Settles
     * back to `false` a moment after the last change, so a pin can lift while the map moves.
     */
    public var isMoving: Boolean by mutableStateOf(false)
        internal set

    /** The size of the map on screen in pixels, as last laid out; zero before the first layout. */
    internal var viewportPx: IntSize = IntSize.Zero

    /** [TileSize] in pixels of the last layout, for the pan maths of [animateTo]. */
    internal var tilePx: Float = 0f

    /** The flight of [animateTo] in progress, if any; a gesture or a newer flight cancels it. */
    private var flight: Job? = null

    /** The point under the center of the map (where a location pin points). */
    public val center: GeoPoint get() = WebMercator.unproject(mercatorCenter)

    public fun moveTo(center: GeoPoint, zoom: Double = this.zoom) {
        mercatorCenter = WebMercator.project(center)
        this.zoom = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
    }

    /**
     * Flies to [center] when it is near (within [MAX_ANIMATED_SCREENS] screens at the current
     * zoom and at most [MAX_ANIMATED_ZOOM_DELTA] zoom levels away) and jumps otherwise. A long
     * flight would stream the tiles of every level and place on the way (tile usage policy).
     */
    public suspend fun animateTo(
        center: GeoPoint,
        zoom: Double = this.zoom,
        animationSpec: AnimationSpec<Float> = tween(FLY_MILLIS, easing = FastOutSlowInEasing),
    ) {
        val start = mercatorCenter
        val startZoom = this.zoom
        val target = WebMercator.project(center)
        val targetZoom = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        // The world repeats sideways: fly the short way around.
        val dx = (target.x - start.x).let { it - round(it) }
        val dy = target.y - start.y
        flight?.cancel()
        if (!isNearEnoughToFly(dx, dy, targetZoom - startZoom)) {
            moveTo(center, targetZoom)
            return
        }
        // The flight is a child job, so a finger (or a newer flight) can cancel it without
        // canceling the caller; a canceled flight simply stays where it was.
        coroutineScope {
            val job = launch {
                animate(initialValue = 0f, targetValue = 1f, animationSpec = animationSpec) { fraction, _ ->
                    mercatorCenter = MercatorPoint(x = start.x + dx * fraction, y = start.y + dy * fraction)
                    this@OsmMapState.zoom = startZoom + (targetZoom - startZoom) * fraction
                }
                mercatorCenter = MercatorPoint(x = start.x + dx, y = target.y)
                this@OsmMapState.zoom = targetZoom
            }
            flight = job
            job.join()
            if (flight === job) flight = null
        }
    }

    private fun isNearEnoughToFly(dx: Double, dy: Double, zoomDelta: Double): Boolean {
        if (abs(zoomDelta) > MAX_ANIMATED_ZOOM_DELTA) return false
        val viewport = viewportPx
        if (viewport == IntSize.Zero || tilePx <= 0f) return false
        val worldPx = tilePx * 2.0.pow(zoom)
        val screens = max(abs(dx) * worldPx / viewport.width, abs(dy) * worldPx / viewport.height)
        return screens <= MAX_ANIMATED_SCREENS
    }

    public fun zoomIn() {
        zoom = (zoom + 1).coerceAtMost(MAX_ZOOM)
    }

    public fun zoomOut() {
        zoom = (zoom - 1).coerceAtLeast(MIN_ZOOM)
    }

    /** Moves the map content by a drag of ([dx], [dy]) pixels; [tilePx] is [TileSize] in pixels. */
    internal fun panBy(dx: Float, dy: Float, tilePx: Float) {
        flight?.cancel()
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
        flight?.cancel()
        zoom = (zoom + log2(factor.toDouble())).coerceIn(MIN_ZOOM, MAX_ZOOM)
    }

    public companion object {
        public const val MIN_ZOOM: Double = 2.0
        public const val MAX_ZOOM: Double = 19.0

        /** Street level: good for picking a meeting point. */
        public const val STREET_ZOOM: Double = 16.0

        private const val FLY_MILLIS = 450
        private const val MAX_ANIMATED_SCREENS = 1.5
        private const val MAX_ANIMATED_ZOOM_DELTA = 1.0

        public val Saver: Saver<OsmMapState, Any> = listSaver(
            save = { state -> listOf(state.center.latitude, state.center.longitude, state.zoom) },
            // `null` hands the remembered value back to the screen's own initial centre and zoom:
            // anything that is not the three numbers this version wrote is not a place to restore.
            restore = { values ->
                val latitude = values.getOrNull(0) as? Double
                val longitude = values.getOrNull(1) as? Double
                val zoom = values.getOrNull(2) as? Double
                if (latitude != null && longitude != null && zoom != null) {
                    OsmMapState(GeoPoint(latitude, longitude), zoom)
                } else {
                    null
                }
            },
        )
    }
}

@Composable
public fun rememberOsmMapState(initialCenter: GeoPoint, initialZoom: Double = OsmMapState.STREET_ZOOM): OsmMapState =
    rememberSaveable(saver = OsmMapState.Saver) { OsmMapState(initialCenter, initialZoom) }
