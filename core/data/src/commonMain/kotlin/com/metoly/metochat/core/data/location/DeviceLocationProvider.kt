@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.location

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.model.location.GeoPoint
import com.metoly.metochat.core.model.location.LocationError

/**
 * The platform's location service (Android `LocationManager`, iOS Core Location through a Swift
 * bridge bound by `:shared`). Public so the iOS entry point can provide it.
 */
public interface DeviceLocationProvider {

    /** `false` when the device has no location service at all. */
    public val isSupported: Boolean

    /**
     * A fresh position, or a recent one when no fix arrives in time. Fails with
     * [LocationError.PermissionDenied] when the user has not granted location access.
     */
    public suspend fun currentLocation(): AppResult<GeoPoint, LocationError>
}

/** Platforms without a location service (Desktop): the picker starts from the map instead. */
public object UnsupportedDeviceLocationProvider : DeviceLocationProvider {
    override val isSupported: Boolean = false

    override suspend fun currentLocation(): AppResult<GeoPoint, LocationError> = AppResult.Failure(LocationError.Unavailable)
}
