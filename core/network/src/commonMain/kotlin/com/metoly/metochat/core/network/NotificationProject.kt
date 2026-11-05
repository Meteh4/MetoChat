@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network

/**
 * The project's public REST address and publishable key. The iOS Notification Service Extension
 * needs these to download an already-encrypted photo under the signed-in recipient's session.
 * No service-role credential, identity key or plaintext is ever sent to Supabase by this helper.
 */
public object NotificationProject {
    public val url: String get() = SupabaseCredentials.url
    public val publishableKey: String get() = SupabaseCredentials.publishableKey
    public val isConfigured: Boolean get() = SupabaseCredentials.isConfigured
}
