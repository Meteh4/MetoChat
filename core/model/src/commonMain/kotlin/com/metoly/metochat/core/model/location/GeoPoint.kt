@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.location

import kotlinx.serialization.Serializable

/** A WGS 84 coordinate in degrees. */
@Serializable
public data class GeoPoint(
    val latitude: Double,
    val longitude: Double,
) {
    public val isValid: Boolean
        get() = latitude in -90.0..90.0 && longitude in -180.0..180.0
}
