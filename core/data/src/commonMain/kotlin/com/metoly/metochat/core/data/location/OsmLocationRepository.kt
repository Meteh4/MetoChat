@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.location

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.common.LruCache
import com.metoly.metochat.core.domain.location.repository.LocationRepository
import com.metoly.metochat.core.model.location.GeoPoint
import com.metoly.metochat.core.model.location.LocationError
import com.metoly.metochat.core.model.location.Place
import com.metoly.metochat.core.network.location.GeocodingRemoteDataSource
import com.metoly.metochat.core.network.location.GeocodingServiceException
import com.metoly.metochat.core.network.location.dto.PlaceDto
import io.ktor.client.plugins.HttpRequestTimeoutException
import kotlin.math.round
import kotlinx.io.IOException

/**
 * Device positions from the platform and place names from OpenStreetMap Nominatim, in the
 * user's language. Answers are cached for the session: the same pin is often described twice
 * (picker, then message) and Nominatim allows one request per second.
 */
internal class OsmLocationRepository(
    private val device: DeviceLocationProvider,
    private val geocoding: GeocodingRemoteDataSource,
    private val languageTag: () -> String,
) : LocationRepository {

    private val log = Logger.withTag("LocationRepository")
    private val descriptions = LruCache<String, Place?>(MAX_CACHED_DESCRIPTIONS)

    override val canLocateDevice: Boolean get() = device.isSupported

    override suspend fun currentLocation(): AppResult<GeoPoint, LocationError> =
        if (device.isSupported) device.currentLocation() else AppResult.Failure(LocationError.Unavailable)

    override suspend fun describe(point: GeoPoint): AppResult<Place?, LocationError> {
        // ~1 m precision: nearby taps share an answer.
        val key = "${point.latitude.roundTo5()},${point.longitude.roundTo5()}"
        descriptions.getOrMiss(key)?.let { return AppResult.Success(it.value) }
        return suspendRunCatching { geocoding.reverse(point.latitude, point.longitude, languageTag()) }.fold(
            onSuccess = { dto ->
                val place = dto?.toPlace()
                descriptions.put(key, place)
                AppResult.Success(place)
            },
            onFailure = { error ->
                log.w(error) { "Describing a location failed" }
                AppResult.Failure(error.toLocationError())
            },
        )
    }

    override suspend fun search(query: String): AppResult<List<Place>, LocationError> =
        suspendRunCatching { geocoding.search(query, languageTag(), SEARCH_LIMIT) }.fold(
            onSuccess = { places -> AppResult.Success(places.mapNotNull { it.toPlace() }) },
            onFailure = { error ->
                log.w(error) { "Searching places failed" }
                AppResult.Failure(error.toLocationError())
            },
        )

    private fun Throwable.toLocationError(): LocationError = when (this) {
        is GeocodingServiceException, is HttpRequestTimeoutException, is IOException -> LocationError.Network
        else -> LocationError.Unknown
    }

    private fun Double.roundTo5(): Long = round(this * COORDINATE_SCALE).toLong()

    private companion object {
        const val SEARCH_LIMIT = 10
        const val MAX_CACHED_DESCRIPTIONS = 64
        const val COORDINATE_SCALE = 100_000.0
    }
}

/** A Nominatim result as a [Place]; `null` when it lacks coordinates or any name. */
internal fun PlaceDto.toPlace(): Place? {
    val latitude = latitude?.toDoubleOrNull() ?: return null
    val longitude = longitude?.toDoubleOrNull() ?: return null
    val point = GeoPoint(latitude, longitude).takeIf { it.isValid } ?: return null
    val address = displayName?.trim()?.ifEmpty { null }
    val name = name?.trim()?.ifEmpty { null } ?: address?.substringBefore(',')?.trim()?.ifEmpty { null } ?: return null
    return Place(point = point, name = name, address = address?.takeIf { it != name })
}
