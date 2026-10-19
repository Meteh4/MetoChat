@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network

/**
 * Supabase credentials from `local.properties` (`SUPABASE_URL`, `SUPABASE_PUBLISHABLE_KEY`),
 * compiled into [SupabaseBuildConfig] by `core/network/build.gradle.kts`.
 *
 * If they are missing, a syntactically valid placeholder keeps the app from crashing at startup;
 * every request then fails with a network error and a warning is logged.
 */
internal object SupabaseCredentials {

    private const val PLACEHOLDER_URL = "https://your-project-ref.supabase.co"
    private const val PLACEHOLDER_KEY = "missing-supabase-publishable-key"

    val isConfigured: Boolean =
        SupabaseBuildConfig.SUPABASE_URL.isNotBlank() && SupabaseBuildConfig.SUPABASE_PUBLISHABLE_KEY.isNotBlank()

    val url: String = SupabaseBuildConfig.SUPABASE_URL.ifBlank { PLACEHOLDER_URL }

    val publishableKey: String = SupabaseBuildConfig.SUPABASE_PUBLISHABLE_KEY.ifBlank { PLACEHOLDER_KEY }

    /** Project host for logs, e.g. `abcd.supabase.co`. Never log the key. */
    val host: String = url.substringAfter("://").substringBefore('/')
}
