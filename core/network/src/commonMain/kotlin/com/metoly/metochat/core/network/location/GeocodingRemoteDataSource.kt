@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.location

import com.metoly.metochat.core.network.location.dto.PlaceDto

/**
 * Place lookups on OpenStreetMap Nominatim (free; usage policy: at most one request per second,
 * an identifying User-Agent, no autocomplete). Methods throw Ktor exceptions; `core:data` maps them.
 */
public interface GeocodingRemoteDataSource {

    /** The place at a coordinate, or `null` when nothing is there. */
    public suspend fun reverse(latitude: Double, longitude: Double, language: String): PlaceDto?

    /** Places matching [query], best first. */
    public suspend fun search(query: String, language: String, limit: Int): List<PlaceDto>
}

/** The geocoding service answered with an error status (e.g. 429 when rate limited, 5xx when down). */
public class GeocodingServiceException(public val statusCode: Int) : Exception("Geocoding failed with HTTP $statusCode")
