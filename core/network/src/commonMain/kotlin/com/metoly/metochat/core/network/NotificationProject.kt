@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network

/**
 * The project's public REST address and publishable key. The iOS Notification Service Extension
 * needs these to download a photo under the signed-in recipient's session. No service-role
 * credential is ever sent to Supabase by this helper.
 */
public object NotificationProject {
    public val url: String get() = SupabaseCredentials.url
    public val publishableKey: String get() = SupabaseCredentials.publishableKey
    public val isConfigured: Boolean get() = SupabaseCredentials.isConfigured
}
