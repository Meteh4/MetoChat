package com.metoly.metochat.core.data.common

import io.github.jan.supabase.exceptions.HttpRequestException
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.postgrest.exception.PostgrestRestException
import io.ktor.client.plugins.HttpRequestTimeoutException
import kotlinx.serialization.Serializable

private const val HTTP_UNAUTHORIZED = 401
private const val DOMAIN_ERROR_CLASS = "MC"

/** Infrastructure-level classification of a failed Supabase call, shared by the feature error mappers. */
@Serializable
internal sealed interface RemoteFailure {

    /** A database RPC rejected the call with one of the [RemoteErrorCodes]. */
    @Serializable
    data class Domain(val code: String) : RemoteFailure

    @Serializable
    data object SessionExpired : RemoteFailure

    @Serializable
    data object Network : RemoteFailure

    @Serializable
    data object Unknown : RemoteFailure
}

internal fun Throwable.toRemoteFailure(): RemoteFailure = when (this) {
    is PostgrestRestException -> postgrestFailure(code = code, statusCode = statusCode)
    is RestException -> if (statusCode == HTTP_UNAUTHORIZED) RemoteFailure.SessionExpired else RemoteFailure.Unknown
    is HttpRequestTimeoutException, is HttpRequestException -> RemoteFailure.Network
    else -> RemoteFailure.Unknown
}

private fun postgrestFailure(code: String?, statusCode: Int): RemoteFailure = when {
    code == RemoteErrorCodes.NOT_AUTHENTICATED || statusCode == HTTP_UNAUTHORIZED -> RemoteFailure.SessionExpired
    code != null && code.startsWith(DOMAIN_ERROR_CLASS) -> RemoteFailure.Domain(code)
    else -> RemoteFailure.Unknown
}
