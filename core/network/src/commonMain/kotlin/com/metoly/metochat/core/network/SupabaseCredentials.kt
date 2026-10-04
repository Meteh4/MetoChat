package com.metoly.metochat.core.network

/**
 * Resolved Supabase credentials. When `local.properties` has no values yet, a syntactically valid
 * placeholder is used so the app still starts; every request then fails with a network error.
 */
internal object SupabaseCredentials {

    private const val PLACEHOLDER_URL = "https://your-project-ref.supabase.co"
    private const val PLACEHOLDER_KEY = "missing-supabase-publishable-key"

    val isConfigured: Boolean =
        SupabaseBuildConfig.SUPABASE_URL.isNotBlank() && SupabaseBuildConfig.SUPABASE_PUBLISHABLE_KEY.isNotBlank()

    val url: String = SupabaseBuildConfig.SUPABASE_URL.ifBlank { PLACEHOLDER_URL }

    val publishableKey: String = SupabaseBuildConfig.SUPABASE_PUBLISHABLE_KEY.ifBlank { PLACEHOLDER_KEY }
}
