@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network

/**
 * Public OAuth client identifiers used by native social sign-in.
 *
 * Provided through Koin (see `networkModule`); values come from `local.properties` via
 * [SupabaseBuildConfig]. A blank value disables the native flow for that provider and the app
 * falls back to the browser OAuth flow.
 *
 * @property googleWebClientId Google Cloud *Web application* client ID. Used as the Android
 * Credential Manager `serverClientId`, so it is the `aud` claim of the ID token Supabase verifies.
 */
public class OAuthClientIds(
    public val googleWebClientId: String,
)

internal fun oAuthClientIdsFromBuildConfig(): OAuthClientIds = OAuthClientIds(
    googleWebClientId = SupabaseBuildConfig.GOOGLE_WEB_CLIENT_ID.trim(),
)
