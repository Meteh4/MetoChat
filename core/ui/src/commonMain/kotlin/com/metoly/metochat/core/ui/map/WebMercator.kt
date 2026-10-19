@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.map

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.model.location.GeoPoint
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sinh
import kotlinx.serialization.Serializable

/**
 * A position on the Web Mercator world square used by map tiles: `x` grows east, `y` grows south,
 * both 0..1 (the whole world). Multiply by the world size in pixels to get screen coordinates.
 */
@Immutable
@Serializable
public data class MercatorPoint(val x: Double, val y: Double)

/** Web Mercator (EPSG:3857) projection, as used by OpenStreetMap tiles. */
public object WebMercator {

    /** Latitudes beyond this are outside the square map. */
    public const val MAX_LATITUDE: Double = 85.05112878

    public fun project(point: GeoPoint): MercatorPoint {
        val latitude = point.latitude.coerceIn(-MAX_LATITUDE, MAX_LATITUDE)
        val sine = sin(latitude * PI / DEGREES_HALF_TURN)
        return MercatorPoint(
            x = (point.longitude + DEGREES_HALF_TURN) / DEGREES_FULL_TURN,
            y = 0.5 - ln((1 + sine) / (1 - sine)) / (4 * PI),
        )
    }

    /** The inverse of [project]; `x` wraps around the world, `y` is clamped to it. */
    public fun unproject(point: MercatorPoint): GeoPoint {
        val x = point.x - kotlin.math.floor(point.x)
        val y = point.y.coerceIn(0.0, 1.0)
        val longitude = x * DEGREES_FULL_TURN - DEGREES_HALF_TURN
        val latitude = atan(sinh(PI * (1 - 2 * y))) * DEGREES_HALF_TURN / PI
        return GeoPoint(latitude = latitude, longitude = longitude)
    }

    private const val DEGREES_HALF_TURN = 180.0
    private const val DEGREES_FULL_TURN = 360.0
}
