package com.metoly.metochat.core.data.giphy

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.domain.giphy.repository.GiphyStickerRepository
import com.metoly.metochat.core.model.giphy.GiphyError
import com.metoly.metochat.core.model.giphy.GiphySticker
import com.metoly.metochat.core.model.message.GiphyStickerIds
import com.metoly.metochat.core.network.giphy.GiphyApiKeyMissingException
import com.metoly.metochat.core.network.giphy.GiphyBetaBudgetExceededException
import com.metoly.metochat.core.network.giphy.GiphyInvalidProviderUrlException
import com.metoly.metochat.core.network.giphy.GiphyMediaTooLargeException
import com.metoly.metochat.core.network.giphy.GiphyRemoteDataSource
import com.metoly.metochat.core.network.giphy.GiphyServiceException

/** Direct GIPHY repository. It intentionally has no URL, rendition, or media cache. */
internal class DefaultGiphyStickerRepository(
    private val remote: GiphyRemoteDataSource,
) : GiphyStickerRepository {

    private val log = Logger.withTag("GiphyStickerRepository")

    override suspend fun search(query: String, limit: Int): AppResult<List<GiphySticker>, GiphyError> =
        suspendRunCatching {
            remote.search(query, limit)
                .filter { GiphyStickerIds.isValid(it.id) }
                .map { it.toDomain() }
        }
            .fold(
                onSuccess = { AppResult.Success(it) },
                onFailure = { failure("search", it) },
            )

    override suspend fun getById(id: String): AppResult<GiphySticker, GiphyError> {
        if (!GiphyStickerIds.isValid(id)) return AppResult.Failure(GiphyError.InvalidInput)
        return suspendRunCatching { remote.getById(id)?.toDomain() }
            .fold(
                onSuccess = { sticker -> sticker?.let { AppResult.Success(it) } ?: AppResult.Failure(GiphyError.NotFound) },
                onFailure = { failure("sticker lookup", it) },
            )
    }

    override suspend fun loadMedia(url: String): AppResult<ByteArray, GiphyError> =
        suspendRunCatching { remote.loadMedia(url) }
            .fold(
                onSuccess = { AppResult.Success(it) },
                onFailure = { failure("media download", it) },
            )

    override suspend fun registerAction(url: String): EmptyResult<GiphyError> =
        suspendRunCatching { remote.registerAction(url) }
            .fold(
                onSuccess = { AppResult.Success(Unit) },
                onFailure = {
                    logFailure("analytics registration", it)
                    AppResult.Failure(mapError(it))
                },
            )

    private fun failure(operation: String, throwable: Throwable): AppResult.Failure<GiphyError> {
        logFailure(operation, throwable)
        return AppResult.Failure(mapError(throwable))
    }

    /** Log status/type only: exception messages can contain request URLs and API query parameters. */
    private fun logFailure(operation: String, throwable: Throwable) {
        log.w { "GIPHY $operation failed: ${throwable.safeFailureSummary()}" }
    }

    private fun Throwable.safeFailureSummary(): String = when (this) {
        is GiphyApiKeyMissingException -> "API key is not configured for this target"
        is GiphyBetaBudgetExceededException -> "local hourly request budget is exhausted"
        is GiphyInvalidProviderUrlException -> "provider URL failed HTTPS/host validation"
        is GiphyMediaTooLargeException -> "rendition exceeded the 12 MiB in-memory limit"
        is GiphyServiceException -> "HTTP $statusCode"
        else -> "${this::class.simpleName ?: "unknown exception"} (message omitted to avoid logging request secrets)"
    }

    private fun mapError(throwable: Throwable): GiphyError = when (throwable) {
        is GiphyApiKeyMissingException -> GiphyError.NotConfigured
        is GiphyBetaBudgetExceededException -> GiphyError.RateLimited
        is GiphyInvalidProviderUrlException -> GiphyError.Unavailable
        is GiphyMediaTooLargeException -> GiphyError.Unavailable
        is GiphyServiceException -> when {
            throwable.statusCode == HTTP_NOT_FOUND -> GiphyError.NotFound
            throwable.statusCode == HTTP_TOO_MANY_REQUESTS -> GiphyError.RateLimited
            throwable.statusCode >= HTTP_SERVER_ERROR -> GiphyError.Unavailable
            else -> GiphyError.Network
        }
        else -> GiphyError.Network
    }

    private companion object {
        const val HTTP_NOT_FOUND = 404
        const val HTTP_TOO_MANY_REQUESTS = 429
        const val HTTP_SERVER_ERROR = 500
    }
}
