package com.metoly.metochat.core.network.giphy

import com.metoly.metochat.core.network.giphy.dto.GiphyStickerByIdResponseDto
import com.metoly.metochat.core.network.giphy.dto.GiphyStickerDto
import com.metoly.metochat.core.network.giphy.dto.GiphyStickerResponseDto
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.Url
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json

/**
 * GIPHY client: search/get/action requests use the API returned by GIPHY, and media is fetched
 * directly from its HTTPS CDN. No response is put in Coil, Room, Supabase Storage, or a local cache.
 */
internal class GiphyHttpRemoteDataSource(
    private val apiKey: String,
    private val client: HttpClient = createGiphyHttpClient(),
    private val requestBudget: GiphyRequestBudget = GiphyRequestBudget(),
    private val json: Json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    },
) : GiphyRemoteDataSource {

    override suspend fun search(query: String, limit: Int): List<com.metoly.metochat.core.network.giphy.dto.GiphyStickerDto> {
        requireApiKey()
        requireRequestBudget()
        val endpoint = if (query.isEmpty()) "trending" else "search"
        val response = client.get("$API_BASE/stickers/$endpoint") {
            parameter("api_key", apiKey)
            parameter("limit", limit.coerceIn(1, MAX_LIMIT))
            parameter("rating", RATING)
            parameter("lang", LANGUAGE)
            parameter("bundle", BUNDLE)
            if (query.isNotEmpty()) parameter("q", query)
        }
        ensureSuccess(response)
        val envelope = json.decodeFromString<GiphyStickerResponseDto>(response.bodyAsText())
        return envelope.data
    }

    override suspend fun getById(id: String): com.metoly.metochat.core.network.giphy.dto.GiphyStickerDto? {
        requireApiKey()
        requireRequestBudget()
        val response = client.get("$API_BASE/stickers/$id") {
            parameter("api_key", apiKey)
            parameter("rating", RATING)
            parameter("bundle", BUNDLE)
        }
        ensureSuccess(response)
        return json.decodeFromString<GiphyStickerByIdResponseDto>(response.bodyAsText()).data
    }

    override suspend fun loadMedia(url: String): ByteArray {
        validateGiphyUrl(url, allowAnalyticsHost = false)
        val response = client.get(url) {
            headers.append(HttpHeaders.Accept, "image/webp,image/*;q=0.9,*/*;q=0.8")
        }
        ensureSuccess(response)
        response.headers[HttpHeaders.ContentLength]
            ?.toLongOrNull()
            ?.takeIf { it > MAX_MEDIA_BYTES }
            ?.let { throw GiphyMediaTooLargeException() }
        return response.body<ByteArray>().also { bytes ->
            if (bytes.size > MAX_MEDIA_BYTES) throw GiphyMediaTooLargeException()
        }
    }

    override suspend fun registerAction(url: String) {
        validateGiphyUrl(url, allowAnalyticsHost = true)
        requireRequestBudget()
        ensureSuccess(client.get(url))
    }

    private suspend fun requireRequestBudget() {
        if (!requestBudget.tryAcquire()) throw GiphyBetaBudgetExceededException()
    }

    private fun requireApiKey() {
        if (apiKey.isBlank()) throw GiphyApiKeyMissingException()
    }

    private fun validateGiphyUrl(url: String, allowAnalyticsHost: Boolean) {
        val parsed = runCatching { Url(url) }.getOrNull() ?: throw GiphyInvalidProviderUrlException()
        val isGiphyHost = parsed.host == "giphy.com" || parsed.host.endsWith(".giphy.com")
        val isAnalyticsHost = parsed.host == ANALYTICS_HOST
        if (parsed.protocol.name != "https" || !isGiphyHost || (isAnalyticsHost && !allowAnalyticsHost)) {
            throw GiphyInvalidProviderUrlException()
        }
    }

    private fun ensureSuccess(response: HttpResponse) {
        if (!response.status.isSuccess()) throw GiphyServiceException(response.status.value)
    }

    private companion object {
        const val API_BASE = "https://api.giphy.com/v1"
        const val ANALYTICS_HOST = "giphy-analytics.giphy.com"
        const val RATING = "g"
        const val LANGUAGE = "en"
        const val BUNDLE = "messaging_non_clips"
        const val MAX_LIMIT = 50
        const val MAX_MEDIA_BYTES = 12L * 1024L * 1024L
    }
}

private fun createGiphyHttpClient(): HttpClient = HttpClient {
    expectSuccess = false
    install(HttpTimeout) {
        requestTimeoutMillis = 20_000
        connectTimeoutMillis = 10_000
    }
    // Explicitly discourage intermediaries from retaining media or API responses. Ktor's cache
    // plugin is not installed, so there is no application-level response or disk cache either.
    defaultRequest {
        headers.append(HttpHeaders.CacheControl, "no-cache, no-store")
        headers.append(HttpHeaders.Pragma, "no-cache")
    }
}
