@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.common

import co.touchlab.kermit.Logger
import io.github.jan.supabase.exceptions.HttpRequestException
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.exceptions.UnauthorizedRestException
import io.github.jan.supabase.postgrest.exception.PostgrestRestException
import io.ktor.client.plugins.HttpRequestTimeoutException
import kotlinx.serialization.Serializable

private const val HTTP_UNAUTHORIZED = 401
private const val DOMAIN_ERROR_CLASS = "MC"

/**
 * E2EE RPCs raise `EE…` SQLSTATE codes instead of `MC…`
 * (`supabase/migrations/20261111120000_e2ee_messaging.sql`, `…_e2ee_key_exchange.sql`). They are
 * still domain refusals, not infrastructure failures. Group key delivery adds the `EG…` class and
 * the additive MLS ledger uses the `EM…` class.
 */
private const val E2EE_ERROR_CLASS = "EE"
private const val GROUP_E2EE_ERROR_CLASS = "EG"
private const val MLS_ERROR_CLASS = "EM"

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
    // Some services report 401 inside a 400 response; supabase-kt still uses this type.
    is UnauthorizedRestException -> RemoteFailure.SessionExpired
    is RestException -> if (statusCode == HTTP_UNAUTHORIZED) RemoteFailure.SessionExpired else RemoteFailure.Unknown
    is HttpRequestTimeoutException, is HttpRequestException -> RemoteFailure.Network
    else -> RemoteFailure.Unknown
}

/**
 * PostgREST / Postgres codes meaning the database lacks a function, table or column the app
 * needs, i.e. the project's migrations are behind the app.
 */
private val SchemaOutdatedCodes = setOf("PGRST202", "PGRST204", "PGRST205", "42883", "42P01", "42703")

private val log = Logger.withTag("Supabase")

internal fun postgrestFailure(code: String?, statusCode: Int): RemoteFailure = when {
    code in SchemaOutdatedCodes -> {
        log.e {
            "Database schema is out of date ($code): apply the SQL files in supabase/migrations " +
                "(`supabase db push`, or run them in Dashboard > SQL Editor). See supabase/README.md."
        }
        RemoteFailure.Unknown
    }
    code == RemoteErrorCodes.NOT_AUTHENTICATED ||
        code == RemoteErrorCodes.E2EE_NOT_AUTHENTICATED ||
        code == RemoteErrorCodes.GROUP_E2EE_NOT_AUTHENTICATED ||
        statusCode == HTTP_UNAUTHORIZED -> RemoteFailure.SessionExpired
    code != null && (
        code.startsWith(DOMAIN_ERROR_CLASS) ||
            code.startsWith(E2EE_ERROR_CLASS) ||
            code.startsWith(GROUP_E2EE_ERROR_CLASS) ||
            code.startsWith(MLS_ERROR_CLASS)
        ) -> RemoteFailure.Domain(code)
    else -> RemoteFailure.Unknown
}
