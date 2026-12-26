@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.location.repository

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.model.location.GeoPoint
import com.metoly.metochat.core.model.location.LocationError
import com.metoly.metochat.core.model.location.Place

/**
 * The device position and place lookups (OpenStreetMap Nominatim: free, rate limited to one
 * request per second, so callers debounce and never search while the user types).
 */
public interface LocationRepository {

    /** `false` when this device has no way to find its position (the picker then starts from a map). */
    public val canLocateDevice: Boolean

    /**
     * The current position, or a recent one. The caller must have asked for the location
     * permission first (it fails with [LocationError.PermissionDenied] otherwise).
     */
    public suspend fun currentLocation(): AppResult<GeoPoint, LocationError>

    /** The address or place at [point]; `null` when there is nothing named there (e.g. the sea). */
    public suspend fun describe(point: GeoPoint): AppResult<Place?, LocationError>

    /** Places matching [query], best match first. */
    public suspend fun search(query: String): AppResult<List<Place>, LocationError>
}
