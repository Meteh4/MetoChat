@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.location

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Mean Earth radius in metres (IUGG), the radius the haversine formula is quoted for. */
private const val EARTH_RADIUS_METRES = 6_371_008.8
private const val DEGREES_HALF_TURN = 180.0

/**
 * The great-circle distance from this point to [other] in metres (haversine): exact enough for
 * "is the pin on me?" and "how far is this place?", and stable for very near points.
 */
public fun GeoPoint.distanceTo(other: GeoPoint): Double {
    val latitude1 = latitude.toRadians()
    val latitude2 = other.latitude.toRadians()
    val deltaLatitude = (other.latitude - latitude).toRadians()
    val deltaLongitude = (other.longitude - longitude).toRadians()
    val half = sin(deltaLatitude / 2) * sin(deltaLatitude / 2) +
        cos(latitude1) * cos(latitude2) * sin(deltaLongitude / 2) * sin(deltaLongitude / 2)
    return 2 * EARTH_RADIUS_METRES * asin(sqrt(min(1.0, half)))
}

private fun Double.toRadians(): Double = this * PI / DEGREES_HALF_TURN
