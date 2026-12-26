@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.auth

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.domain.auth.AuthCallbackHandler
import com.metoly.metochat.core.domain.auth.AuthDeepLink
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.parseSessionFromFragment
import io.github.jan.supabase.auth.status.SessionSource
import io.ktor.http.Parameters
import io.ktor.http.Url
import io.ktor.http.parseQueryString

/**
 * Consumes `metochat://auth-callback` redirects (OAuth on Android/iOS).
 *
 * - `?code=` (PKCE) is exchanged for a session.
 * - `#access_token=` (implicit flow, e.g. links created before PKCE) is imported.
 * - `error` / `error_description` is forwarded to the visible screen.
 */
internal class SupabaseAuthCallbackHandler(
    private val auth: Auth,
    private val externalErrorBus: ExternalAuthErrorBus,
) : AuthCallbackHandler {

    private val log = Logger.withTag("AuthCallbackHandler")

    override suspend fun handle(url: String): Boolean {
        val parsed = suspendRunCatching { Url(url) }.getOrNull() ?: return false
        if (!parsed.protocol.name.equals(AuthDeepLink.SCHEME, ignoreCase = true) ||
            !parsed.host.equals(AuthDeepLink.HOST, ignoreCase = true)
        ) {
            return false
        }

        val query = parsed.parameters
        val fragment = parsed.fragment
        val fragmentParams = if (fragment.isBlank()) Parameters.Empty else parseQueryString(fragment)

        val error = query["error"] ?: fragmentParams["error"]
        val errorCode = query["error_code"] ?: fragmentParams["error_code"]
        val errorDescription = query["error_description"] ?: fragmentParams["error_description"]
        val code = query["code"]

        when {
            error != null || errorDescription != null -> {
                log.w { "Auth redirect returned an error: $error ($errorCode) $errorDescription" }
                externalErrorBus.emit(authErrorFromCallbackCode(errorCode = errorCode, error = error))
            }
            code != null -> suspendRunCatching { auth.exchangeCodeForSession(code) }
                .onFailure { throwable ->
                    log.w(throwable) { "Exchanging the auth code failed" }
                    externalErrorBus.emit(throwable.toAuthError())
                }
            fragmentParams["access_token"] != null -> suspendRunCatching { importSessionFromFragment(fragment) }
                .onFailure { throwable ->
                    log.w(throwable) { "Importing the session from the auth redirect failed" }
                    externalErrorBus.emit(throwable.toAuthError())
                }
            else -> log.w { "Auth redirect without code, token or error was ignored" }
        }
        return true
    }

    /** Public-API equivalent of supabase-kt's internal `parseFragmentAndImportSession`, but awaited. */
    private suspend fun importSessionFromFragment(fragment: String) {
        val session = auth.parseSessionFromFragment(fragment)
        val user = auth.retrieveUser(session.accessToken)
        auth.importSession(session.copy(user = user), source = SessionSource.External)
    }
}
