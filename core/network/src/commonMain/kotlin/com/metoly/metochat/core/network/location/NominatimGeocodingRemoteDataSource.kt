@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.location

import com.metoly.metochat.core.common.http.AppHttpIdentity
import com.metoly.metochat.core.network.location.dto.PlaceDto
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Nominatim client. Requests are serialized and spaced at least one second apart (usage policy),
 * whatever the callers do.
 */
internal class NominatimGeocodingRemoteDataSource(
    private val clock: Clock = Clock.System,
    private val client: HttpClient = createNominatimClient(),
) : GeocodingRemoteDataSource {

    private val json = Json { ignoreUnknownKeys = true }
    private val gate = Mutex()
    private var lastRequestAt: Instant? = null

    override suspend fun reverse(latitude: Double, longitude: Double, language: String): PlaceDto? {
        val body = request("reverse") {
            parameter("lat", latitude)
            parameter("lon", longitude)
            parameter("zoom", REVERSE_ZOOM)
            parameter("accept-language", language)
        }
        val place = json.decodeFromString(PlaceDto.serializer(), body)
        return place.takeIf { it.error == null && it.latitude != null && it.longitude != null }
    }

    override suspend fun search(query: String, language: String, limit: Int): List<PlaceDto> {
        val body = request("search") {
            parameter("q", query)
            parameter("limit", limit)
            parameter("accept-language", language)
        }
        return json.decodeFromString(ListSerializer(PlaceDto.serializer()), body)
    }

    private suspend fun request(endpoint: String, parameters: HttpRequestBuilder.() -> Unit): String =
        gate.withLock {
            lastRequestAt?.let { last ->
                val wait = MIN_INTERVAL - (clock.now() - last)
                if (wait.isPositive()) delay(wait)
            }
            try {
                val response: HttpResponse = client.get("$BASE_URL/$endpoint") {
                    parameter("format", "jsonv2")
                    parameters()
                }
                if (!response.status.isSuccess()) throw GeocodingServiceException(response.status.value)
                response.bodyAsText()
            } finally {
                lastRequestAt = clock.now()
            }
        }

    private companion object {
        const val BASE_URL = "https://nominatim.openstreetmap.org"
        const val REVERSE_ZOOM = 18
        val MIN_INTERVAL = 1.seconds
    }
}

private fun createNominatimClient(): HttpClient = HttpClient {
    expectSuccess = false
    install(HttpTimeout) {
        requestTimeoutMillis = 15_000
        connectTimeoutMillis = 10_000
    }
    defaultRequest {
        headers.append(HttpHeaders.UserAgent, AppHttpIdentity.USER_AGENT)
        headers.append(HttpHeaders.Referrer, AppHttpIdentity.WEBSITE)
    }
}
